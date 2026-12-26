package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.CARE;
import static com.modulyard.crm.Crm.DEAL;

import com.modulyard.contacts.Contacts;
import com.modulyard.contacts.CustomerSign;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Looks after customers we have: how they are doing, with the reasons, and a deal in time before their contract is due again. */
@Configuration
class Cares implements Daily {

    private static final int QUIET_DAYS = 60;

    record Reason(String text, int points) {}
    record View(int score, String health, List<Reason> reasons) {}
    private record Sign(int points, String text, String permission) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<Pipelines> pipelines;
    private final ObjectProvider<CustomerSign> signs;
    private final Company.Current companies;
    private final Notifications notifications;

    Cares(DSLContext db, ObjectProvider<Records> records, ObjectProvider<Pipelines> pipelines, ObjectProvider<CustomerSign> signs, Company.Current companies, Notifications notifications) {
        this.db = db;
        this.records = records;
        this.pipelines = pipelines;
        this.signs = signs;
        this.companies = companies;
        this.notifications = notifications;
    }

    @Bean
    RecordType crmCare() {
        return new RecordType(CARE, "Customer in care", "Customers in care", "crm.care", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired().hiddenInList(),
                Field.choice("health", "Health", "GOOD", "Good", "WATCH", "Watch", "RISK", "At risk").asReadOnly(), Field.of("score", "Score of 100", Kind.WHOLE_NUMBER).asReadOnly(),
                Field.choice("feeling", "How it goes in your opinion", "GOOD", "Good", "UNSURE", "Not sure", "BAD", "Bad").asRequired().startingWith("GOOD").hiddenInList(),
                Field.of("renewsOn", "Contract is due again on", Kind.DATE), Field.of("everyMonths", "Then again every, months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("value", "Worth each time", Kind.MONEY),
                Field.of("daysAhead", "Start the renewal deal, days before", Kind.WHOLE_NUMBER).startingWith("60").hiddenInList(), Field.link("renewalId", "Renewal deal", DEAL).asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("score").beforeSave(this::check);
    }

    private void check(Draft d) {
        if (d.number("value") != null && d.number("value").signum() < 0) d.problem("value", "This cannot be below zero.");
        between(d, "everyMonths", 1, 120);
        between(d, "daysAhead", 0, 365);
        d.setIfEmpty("daysAhead", 60);
        if (d.get("everyMonths") != null && d.get("renewsOn") == null && d.get("renewalId") == null) d.problem("renewsOn", "Say when it is due the first time.");
        if (d.link("contactId") == null || d.text("feeling") == null) return;
        if (db.fetchOne("SELECT 1 FROM crm.care WHERE contact_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("contactId"), d.isNew() ? null : d.before().id()) != null) d.problem("contactId", "This customer is in the list already.");
        d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0));
        var score = score(find(companies.get().today(), d.link("contactId")).getOrDefault(d.link("contactId"), List.of()), d.text("feeling"));
        d.set("score", score);
        d.set("health", health(score));
    }

    private static void between(Draft d, String field, int from, int to) {
        if (d.get(field) instanceof Number n && (n.intValue() < from || n.intValue() > to)) d.problem(field, "Enter a number from " + from + " to " + to + ".");
    }

    private static int feels(String feeling) { return feeling.equals("BAD") ? 40 : feeling.equals("UNSURE") ? 15 : 0; }
    private static int score(List<Sign> signs, String feeling) { return Math.max(0, 100 - feels(feeling) - signs.stream().mapToInt(Sign::points).sum()); }
    static String health(int score) { return score >= 70 ? "GOOD" : score >= 40 ? "WATCH" : "RISK"; }

    /** What every module that is switched on knows, for one customer or all. */
    private Map<UUID, List<Sign>> find(LocalDate today, UUID contact) {
        var all = new HashMap<UUID, List<Sign>>();
        var off = Set.of(db.fetchSingle("SELECT modules_off FROM platform.company WHERE id = platform.current_company()").get(0, String[].class));
        for (var sign : signs) {
            if (off.contains(sign.permission().substring(0, sign.permission().indexOf('.')))) continue;
            for (var f : sign.finder().find(today, contact)) all.computeIfAbsent(f.contact(), c -> new ArrayList<>()).add(new Sign(f.points(), f.text(), sign.permission()));
        }
        for (var r : db.fetch("""
                SELECT k.contact_id, ?::date - max(a.date) FROM crm.care k LEFT JOIN (
                    SELECT coalesce(a.contact_id, d.contact_id) AS contact_id, a.date FROM crm.activity a LEFT JOIN crm.deal d ON d.id = a.deal_id WHERE a.done AND a.archived_at IS NULL AND a.kind <> 'NOTE') a ON a.contact_id = k.contact_id
                 WHERE k.archived_at IS NULL AND (?::uuid IS NULL OR k.contact_id = ?::uuid) AND (k.created_at < ?::date - ?::int OR a.contact_id IS NOT NULL)
                 GROUP BY k.contact_id HAVING max(a.date) IS NULL OR max(a.date) < ?::date - ?::int""", today, contact, contact, today, QUIET_DAYS, today, QUIET_DAYS))
            all.computeIfAbsent(r.get(0, UUID.class), c -> new ArrayList<>()).add(new Sign(20, r.get(1) == null ? "Nobody has talked to them here yet" : "Nobody has talked to them for " + r.get(1) + " days", null));
        return all;
    }

    @Transactional(readOnly = true)
    View view(UUID id) {
        var care = records.getObject().get(CARE, id);
        var found = find(companies.get().today(), care.link("contactId")).getOrDefault(care.link("contactId"), List.of());
        var reasons = new ArrayList<Reason>();
        if (feels(care.text("feeling")) > 0) reasons.add(new Reason(care.is("feeling", "BAD") ? "You say it goes badly" : "You are not sure about them", feels(care.text("feeling"))));
        for (var s : found) reasons.add(new Reason(s.permission() == null || Actor.current().can(s.permission()) ? s.text() : "Something you may not see", s.points()));
        reasons.sort(java.util.Comparator.comparingInt(Reason::points).reversed());
        int score = score(found, care.text("feeling"));
        return new View(score, health(score), reasons);
    }

    @Override
    public void run(LocalDate today) {
        var found = find(today, null);
        for (var r : db.fetch("SELECT id, contact_id, name, feeling, score, health, owner_id FROM crm.care WHERE archived_at IS NULL ORDER BY id")) {
            int score = score(found.getOrDefault(r.get(1, UUID.class), List.of()), r.get(3, String.class));
            if (score == r.get(4, Integer.class)) continue;
            var health = health(score);
            records.getObject().set(CARE, r.get(0, UUID.class), Map.of("score", score, "health", health), "health worked out again");
            boolean worse = !health.equals(r.get(5)) && score < r.get(4, Integer.class);
            if (worse && r.get(6) != null) notifications.remind(Notifications.Kind.ALERT, List.of(r.get(6, UUID.class)), r.get(2) + (health.equals("RISK") ? " may leave. Look at the reasons" : " needs attention"), CARE, r.get(0, UUID.class));
        }
        renew(today);
    }

    private void renew(LocalDate today) {
        var due = db.fetch("SELECT id, contact_id, name, renews_on, value, owner_id FROM crm.care WHERE archived_at IS NULL AND renewal_id IS NULL AND renews_on - days_ahead <= ?::date AND asked_for IS DISTINCT FROM renews_on ORDER BY id", today);
        if (due.isEmpty()) return;
        var stage = db.fetchOne("SELECT 1 FROM crm.stage s JOIN crm.pipeline p ON p.id = s.pipeline_id WHERE s.archived_at IS NULL AND p.archived_at IS NULL LIMIT 1") == null ? null : pipelines.getObject().first(null);
        var company = companies.get();
        for (var r : due) {
            var on = r.get(3, LocalDate.class);
            var owner = r.get(5, UUID.class);
            var values = new HashMap<String, Object>(Map.of("name", "Renewal of " + r.get(2) + ", " + company.date(on), "contactId", r.get(1), "expectedOn", on, "nextStep", "Talk about the renewal", "nextStepOn", today));
            if (r.get(4) != null) values.put("value", r.get(4, BigDecimal.class));
            if (owner != null) values.put("ownerId", owner);
            // A first stage can ask for something that only a person knows.
            if (stage == null || !pipelines.getObject().needsUpTo(stage).stream().allMatch(n -> values.containsKey(n.field()))) {
                db.execute("UPDATE crm.care SET asked_for = renews_on WHERE id = ?::uuid", r.get(0));
                if (owner != null) notifications.remind(Notifications.Kind.ALERT, List.of(owner), "The contract of " + r.get(2) + " is due again on " + company.date(on) + ". Make a deal for it", CARE, r.get(0, UUID.class));
                continue;
            }
            values.put("stageId", stage.id());
            var deal = records.getObject().make(DEAL, values);
            records.getObject().set(CARE, r.get(0, UUID.class), Map.of("renewalId", deal), "renewal deal made");
        }
    }

    /** A won renewal goes on to its next day. A lost one has no next day any more. */
    void closed(UUID deal, boolean won) {
        for (var r : db.fetch("SELECT id, renews_on, every_months FROM crm.care WHERE renewal_id = ?::uuid", deal)) {
            var values = new HashMap<String, Object>();
            values.put("renewalId", null);
            var on = r.get(1, LocalDate.class);
            values.put("renewsOn", won && on != null && r.get(2) != null ? on.plusMonths(r.get(2, Integer.class)) : null);
            if (!won) values.put("everyMonths", null);
            records.getObject().set(CARE, r.get(0, UUID.class), values, won ? "renewed" : "renewal lost");
        }
    }

    @RestController
    static class Web {

        private final Cares cares;

        Web(Cares cares) { this.cares = cares; }

        @GetMapping("/api/m/crm/care/{id}") View care(@PathVariable UUID id) { return cares.view(id); }
    }
}
