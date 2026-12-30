package com.modulyard.contacts.internal;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The addresses with a place, of contacts the person may see. */
@RestController
@RequestMapping("/api/contacts/map")
class ContactMap {

    /** @param filters as in the list of contacts */
    record Ask(String search, List<Records.Filter> filters) {}
    record Spot(UUID contact, String name, String purpose, String address, BigDecimal lat, BigDecimal lng) {}
    /** @param missing contacts that match but have no place yet; @param more only the first ones are shown */
    record Shown(List<Spot> spots, long missing, boolean more) {}

    private static final int MOST = 2_000;

    private final DSLContext db;
    private final Records records;

    ContactMap(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    @PostMapping
    @Transactional(readOnly = true)
    Shown map(@RequestBody Ask ask) {
        var asked = ask.filters() == null ? List.<Records.Filter>of() : ask.filters();
        var all = records.find(Contacts.CONTACT, new Records.Query(ask.search(), asked, "name", false, 0, 1)).total();
        // The address field may be hidden from this person. Then the search refuses it, and so does the map.
        var with = new ArrayList<>(asked);
        with.add(new Records.Filter("addresses.lat", "filled", null));
        var ids = new ArrayList<UUID>();
        long total = 0;
        for (int page = 0; page * 500 < MOST; page++) {
            var found = records.find(Contacts.CONTACT, new Records.Query(ask.search(), with, "name", false, page, 500));
            total = found.total();
            found.rows().forEach(r -> ids.add(r.id()));
            if (found.rows().size() < 500) break;
        }
        var spots = db.resultQuery("""
                SELECT c.id, c.name, a.purpose, concat_ws(', ', a.line1, a.line2, a.city, a.district), a.lat, a.lng FROM contacts.address a JOIN contacts.contact c ON c.id = a.parent_id
                 WHERE a.parent_id = ANY(?::uuid[]) AND a.lat IS NOT NULL ORDER BY c.name, a.position""", (Object) ids.toArray(UUID[]::new))
                .fetch(r -> new Spot(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class)));
        return new Shown(spots, all - total, total > ids.size());
    }
}
