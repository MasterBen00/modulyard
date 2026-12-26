package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.SUBSCRIPTION;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tells another system what a customer may use. Meant to be asked often, with a key for the API. */
@RestController
@RequestMapping("/api/m/subscriptions/features")
class Features {

    /** @param most null for no limit; @param used and left only for what is counted as usage */
    record Feature(String name, BigDecimal most, BigDecimal used, BigDecimal left) {}
    /** @param capReached the customer used as much as they want to spend at most: stop what costs money; @param running false once it is paused, ended or not started: then nothing is allowed and the list is empty */
    record Allowed(UUID id, String number, String state, boolean running, boolean unpaid, boolean capReached, LocalDate until, List<Feature> features) {}

    /** The plan and its add-ons together. An add-on that was bought three times gives three times as much, and no limit wins from any limit. */
    static final String GIVEN = """
            SELECT g.id, g.name, CASE WHEN bool_or(g.most IS NULL) THEN NULL ELSE sum(g.most) END AS most, max(g.used) AS used FROM (
                SELECT s.id, f.name, f.most * p.times AS most, (SELECT sum(e.quantity) FROM subscriptions.usage_event e WHERE e.subscription_id = s.id AND e.bill_id IS NULL AND lower(e.unit) = f.name) AS used
                  FROM subscriptions.subscription s CROSS JOIN LATERAL (SELECT s.plan_id, 1 AS times UNION ALL SELECT a.plan_id, a.quantity FROM subscriptions.subscription_add_on a WHERE a.parent_id = s.id AND a.since IS NOT NULL) p
                  JOIN subscriptions.plan_feature f ON f.parent_id = p.plan_id WHERE s.archived_at IS NULL AND s.state IN ('TRIAL', 'ACTIVE')) g GROUP BY g.id, g.name""";

    private final DSLContext db;
    private final Records records;
    private final Store store;
    private final Billing billing;

    Features(DSLContext db, Records records, Store store, Billing billing) {
        this.store = store;
        this.billing = billing;
        this.db = db;
        this.records = records;
    }

    /** @param subscription its number or id */
    @GetMapping
    @Transactional(readOnly = true)
    public Allowed features(@RequestParam String subscription) {
        var row = db.fetchOne("SELECT id FROM subscriptions.subscription WHERE number = ? OR id::text = lower(?)", subscription, subscription);
        if (row == null) throw Problem.notFound();
        var s = records.get(SUBSCRIPTION, row.get(0, UUID.class));
        boolean running = List.of("TRIAL", "ACTIVE").contains(s.text("state")) && !s.archived();
        // Something that is on the bill as usage starts at zero, even before the first event.
        var counted = List.of(db.fetchSingle("SELECT ARRAY(SELECT lower(p.unit) FROM subscriptions.price p JOIN subscriptions.subscription s ON s.id = ?::uuid WHERE p.kind = 'USAGE' AND (p.id = s.price_id OR p.id IN (SELECT a.price_id FROM subscriptions.subscription_add_on a WHERE a.parent_id = s.id)))", s.id()).get(0, String[].class));
        var features = !running ? List.<Feature>of() : db.resultQuery("SELECT * FROM (" + GIVEN + ") x WHERE id = ?::uuid ORDER BY name", s.id()).fetch(r -> {
            BigDecimal most = r.get(2, BigDecimal.class), used = r.get(3, BigDecimal.class);
            if (used == null && counted.contains(r.get(1, String.class))) used = BigDecimal.ZERO;
            return new Feature(r.get(1, String.class), most, used, most == null || used == null ? null : most.subtract(used).max(BigDecimal.ZERO));
        });
        return new Allowed(s.id(), s.text("number"), s.text("state"), running, s.yes("unpaid"), running && s.number("usageCap") != null && billing.usedMoney(store.sub(s, null)).compareTo(s.number("usageCap")) >= 0, s.date("periodEnd"), features);
    }
}
