package com.modulyard.bookings.internal;

import com.modulyard.platform.Company;
import com.modulyard.platform.SiteOffers;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** What can be booked online, for the company's website. */
@Component
class SiteServices implements SiteOffers {

    private final DSLContext db;
    private final Settings settings;
    private final Places places;
    private final BookingRules rules;
    private final Company.Current companies;

    SiteServices(DSLContext db, Settings settings, Places places, BookingRules rules, Company.Current companies) {
        this.db = db;
        this.settings = settings;
        this.places = places;
        this.rules = rules;
        this.companies = companies;
    }

    @Override public String kind() { return "BOOKINGS"; }
    @Override public String module() { return "bookings"; }

    @Override
    public List<Offer> offers() {
        if (!settings.get().pageOn()) return List.of();
        return db.fetch("SELECT id FROM bookings.service WHERE online AND archived_at IS NULL ORDER BY name, id LIMIT 50").getValues(0, UUID.class).stream().map(places::service).filter(s -> !s.needs().isEmpty())
                .map(s -> new Offer(s.name(), s.about(), money(rules.price(s, 1, null, companies.get().today(), null, List.of()), s.perPerson()), settings.page())).toList();
    }

    private String money(BigDecimal price, boolean person) { return price == null || price.signum() == 0 ? null : companies.get().currencyCode() + " " + companies.get().money(price) + (person ? " a person" : ""); }
}
