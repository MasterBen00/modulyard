package com.modulyard.website.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Writes once about a basket somebody left behind, if that person asked for it. */
@Component
class BasketReminders implements Daily {

    private static final int MOST = 500;

    private final DSLContext db;
    private final Sites sites;
    private final Shop shop;
    private final Jobs jobs;

    BasketReminders(DSLContext db, Sites sites, Shop shop, Jobs jobs) {
        this.db = db;
        this.sites = sites;
        this.shop = shop;
        this.jobs = jobs;
    }

    @Override
    public void run(LocalDate today) {
        var main = sites.get();
        if (main == null || !main.shop() || !main.remind()) return;
        // Not somebody who ordered since, and each address at most once a week, whatever it has in other baskets.
        for (var cart : db.fetch("""
                SELECT DISTINCT ON (lower(c.email)) c.id, c.email, c.site_id FROM website.cart c
                 WHERE c.state = 'OPEN' AND c.remind_me AND c.reminded_at IS NULL AND c.email IS NOT NULL AND c.updated_at BETWEEN now() - interval '7 days' AND now() - interval '12 hours'
                   AND NOT EXISTS (SELECT 1 FROM website.store_order o WHERE lower(o.email) = lower(c.email) AND o.created_at > c.updated_at)
                   AND NOT EXISTS (SELECT 1 FROM website.cart x WHERE lower(x.email) = lower(c.email) AND x.reminded_at > now() - interval '7 days')
                 ORDER BY lower(c.email), c.updated_at DESC LIMIT ?""", MOST)) {
            try (var here = sites.at(cart.get(2, UUID.class))) {
            var site = sites.get();
            if (!site.online() || !site.shop()) continue;
            var names = new ArrayList<String>();
            for (var item : db.fetch("SELECT item_id FROM website.cart_line WHERE cart_id = ?::uuid ORDER BY id", cart.get(0)).getValues(0, UUID.class)) {
                var sold = shop.sold(item);
                if (sold != null) names.add("- " + sold.name());
            }
            if (names.isEmpty()) continue;
            var token = Tokens.make();
            db.execute("UPDATE website.cart SET reminded_at = now(), back_hash = ? WHERE id = ?::uuid", Tokens.hash(token), cart.get(0));
            jobs.add(Email.KIND, new Email(cart.get(1, String.class), "Your basket at " + site.name(), "You left this in your basket and asked us to remind you:\n\n" + String.join("\n", names.subList(0, Math.min(10, names.size())))
                    + (names.size() > 10 ? "\nand " + (names.size() - 10) + " more" : "") + "\n\nOpen your basket again:\n" + sites.url(site) + "/basket/back?token=" + token
                    + "\n\nWe do not keep the goods for you, and prices can change. This is the only mail about this basket.\n\n" + site.name()));
            }
        }
    }
}
