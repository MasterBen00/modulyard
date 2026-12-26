package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.ITEM;

import com.modulyard.catalogue.Baskets;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** What is bought together, from the last twelve months. It looks at baskets only, never at who bought them. */
@Component
class Together implements Daily {

    private final DSLContext db;
    private final List<Baskets> baskets;

    Together(DSLContext db, List<Baskets> baskets) {
        this.db = db;
        this.baskets = baskets;
    }

    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM catalogue.bought_together");
        if (baskets.isEmpty()) return;
        var all = baskets.stream().map(b -> "(" + b.sql() + ")").collect(Collectors.joining(" UNION ALL "));
        // A shared best seller says little, so the pair counts against how often each of both is sold at all.
        // Baskets with more than 50 different items are orders of a shop, and say nothing either.
        db.execute("""
                INSERT INTO catalogue.bought_together (company_id, item_id, other_id, times, of_times, place)
                WITH sold AS (SELECT DISTINCT s.basket, s.item FROM (""" + all + """
                ) s JOIN catalogue.item i ON i.id = s.item WHERE s.day > ?::date - 365 AND i.archived_at IS NULL AND i.state = 'ACTIVE'),
                     fair AS (SELECT basket, item FROM (SELECT *, count(*) OVER (PARTITION BY basket) AS many FROM sold) x WHERE many BETWEEN 2 AND 50),
                     single AS (SELECT item, count(*) AS times FROM sold GROUP BY item),
                     pair AS (SELECT a.item, b.item AS other, count(*) AS times FROM fair a JOIN fair b ON b.basket = a.basket AND b.item <> a.item GROUP BY 1, 2 HAVING count(*) >= 3),
                     placed AS (SELECT p.*, s.times AS of_times, row_number() OVER (PARTITION BY p.item ORDER BY p.times / sqrt(s.times::float8 * o.times) DESC, p.times DESC, p.other) AS place
                                  FROM pair p JOIN single s ON s.item = p.item JOIN single o ON o.item = p.other)
                SELECT ?::uuid, item, other, times, of_times, place FROM placed WHERE place <= 8""", today, Actor.current().requireCompany());
    }

    @RestController
    static class Web {

        /** @param times how many of the {@code of} sales of the item had this one too */
        record Other(UUID id, String name, int times, int of) {}

        private final DSLContext db;
        private final Records records;

        Web(DSLContext db, Records records) {
            this.db = db;
            this.records = records;
        }

        @GetMapping("/api/catalogue/items/{id}/together")
        @Transactional(readOnly = true)
        public List<Other> together(@PathVariable UUID id) {
            records.get(ITEM, id);
            return db.resultQuery("SELECT i.id, i.name, t.times, t.of_times FROM catalogue.bought_together t JOIN catalogue.item i ON i.id = t.other_id WHERE t.item_id = ?::uuid AND i.archived_at IS NULL ORDER BY t.place", id)
                    .fetch(r -> new Other(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class)));
        }
    }
}
