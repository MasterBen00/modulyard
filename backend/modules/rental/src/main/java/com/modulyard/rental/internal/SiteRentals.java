package com.modulyard.rental.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SiteOffers;
import java.math.BigDecimal;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** What can be rented online, for the company's website. */
@Component
class SiteRentals implements SiteOffers {

    private final DSLContext db;
    private final Settings settings;
    private final Company.Current companies;
    private final String webUrl;

    SiteRentals(DSLContext db, Settings settings, Company.Current companies, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.settings = settings;
        this.companies = companies;
        this.webUrl = webUrl;
    }

    @Override public String kind() { return "RENTALS"; }
    @Override public String module() { return "rental"; }

    /** The lowest price without a season, for the shortest time it is let for. */
    @Override
    public List<Offer> offers() {
        if (!settings.get().online()) return List.of();
        var c = companies.get();
        return db.fetch("""
                SELECT i.name, i.about, p.price, lower(p.per) FROM rental.item i LEFT JOIN LATERAL (SELECT x.price, x.per FROM rental.rate_price x WHERE x.parent_id = i.rate_id AND x.season_id IS NULL
                       ORDER BY array_position(ARRAY['HOUR', 'DAY', 'WEEK', 'MONTH'], x.per), x.price LIMIT 1) p ON true
                 WHERE i.online AND i.archived_at IS NULL ORDER BY lower(i.name), i.id LIMIT 50""")
                .map(r -> new Offer(r.get(0, String.class), r.get(1, String.class), r.get(2) == null ? null : c.currencyCode() + " " + c.money(r.get(2, BigDecimal.class)) + (r.get(3).equals("hour") ? " an " : " a ") + r.get(3), webUrl + "/rent/" + Actor.current().requireCompany()));
    }
}
