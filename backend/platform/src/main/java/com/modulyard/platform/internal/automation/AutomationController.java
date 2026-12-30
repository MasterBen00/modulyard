package com.modulyard.platform.internal.automation;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Scope;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.internal.access.PlatformModule;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.automation.Automations.Condition;
import com.modulyard.platform.internal.automation.Automations.Rule;
import com.modulyard.platform.internal.automation.Automations.Settings;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/automations")
class AutomationController {

    private static final int MOST = 200;

    record Asked(String name, String type, String startsWhen, List<Condition> conditions, String action, Settings settings, boolean once, boolean active) {}
    record View(UUID id, String name, String type, String startsWhen, List<Condition> conditions, String action, Settings settings, boolean once, boolean active, String worksAs, OffsetDateTime lastRunAt, long failed, int revision) {}
    record Revision(int revision, String author, OffsetDateTime savedAt, Asked config) {}
    record Run(UUID id, UUID recordId, String recordName, String status, String result, int attempts, OffsetDateTime at, boolean canRepeat) {}
    /** @param secret only when a new one was made */
    record Saved(UUID id, String secret) {}
    record Preview(long matching, String record, String title, String text) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Records records;
    private final Automations automations;
    private final Company.Current company;
    private final Secrets secrets;
    private final History history;
    private final Jobs jobs;
    private final OutsideWeb web;

    AutomationController(DSLContext db, TransactionTemplate transaction, JsonMapper json, Records records, Automations automations, Company.Current company, Secrets secrets, History history, Jobs jobs, OutsideWeb web) {
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.records = records;
        this.automations = automations;
        this.company = company;
        this.secrets = secrets;
        this.history = history;
        this.jobs = jobs;
        this.web = web;
    }

    private static void mayManage() { Actor.current().require(PlatformModule.MANAGE_AUTOMATIONS); }

    @GetMapping
    @Transactional(readOnly = true)
    List<View> list() {
        mayManage();
        return db.fetch("""
                SELECT a.id, a.name, a.record_type, a.starts_when, a.conditions::text, a.action, a.settings::text, a.once, a.works_as, a.active, u.name,
                       (SELECT max(r.created_at) FROM platform.automation_run r WHERE r.automation_id = a.id),
                       (SELECT count(*) FROM platform.automation_run r WHERE r.automation_id = a.id AND r.status = 'failed' AND r.created_at > now() - interval '7 days'), a.revision
                  FROM platform.automation a JOIN platform.app_user u ON u.id = a.works_as ORDER BY a.name, a.id""").map(r -> {
            var x = automations.rule(r);
            return new View(x.id(), x.name(), x.type(), x.startsWhen(), x.conditions(), x.action(), x.settings(), x.once(), r.get(9, Boolean.class), r.get(10, String.class), r.get(11, OffsetDateTime.class), r.get(12, Long.class), r.get(13, Integer.class));
        });
    }

    @PostMapping
    @Transactional
    Saved add(@RequestBody Asked asked) {
        mayManage();
        return insert(asked);
    }

    Saved insert(Asked asked) {
        check(asked);
        if (db.fetchSingle("SELECT count(*) FROM platform.automation").get(0, Integer.class) >= MOST) throw Problem.invalid("A company can have at most " + MOST + " rules.");
        var secret = asked.action().equals("WEBHOOK") ? newSecret() : null;
        var id = db.fetchSingle("INSERT INTO platform.automation (company_id, name, record_type, starts_when, conditions, action, settings, once, active, secret, works_as) VALUES (?::uuid, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?, ?, ?::uuid) RETURNING id",
                Actor.current().companyId(), asked.name().strip(), asked.type(), asked.startsWhen(), json.writeValueAsString(asked.conditions()), asked.action(), json.writeValueAsString(asked.settings()), asked.once(), asked.active(), locked(secret), person()).get(0, UUID.class);
        history.add("platform.automation", id, "created");
        return new Saved(id, secret);
    }

    /** A rule keeps its record type, so its history stays true. */
    @PutMapping("/{id}")
    @Transactional
    Saved change(@PathVariable UUID id, @RequestBody Asked asked, @RequestParam(required = false) Integer revision) {
        mayManage();
        return update(id, asked, revision);
    }

    private Saved update(UUID id, Asked asked, Integer expectedRevision) {
        var current = db.fetchOne("SELECT revision FROM platform.automation WHERE id = ?::uuid FOR UPDATE", id);
        if (current == null) throw Problem.notFound();
        if (expectedRevision != null && !expectedRevision.equals(current.get(0, Integer.class)))
            throw Problem.conflict("This rule has a newer revision. Reload it before publishing changes.");
        var old = one(id);
        if (!old.type().equals(asked.type())) throw Problem.invalidField("type", "Make a new rule for other records.");
        check(asked);
        var secret = asked.action().equals("WEBHOOK") && !old.action().equals("WEBHOOK") ? newSecret() : null;
        db.execute("UPDATE platform.automation SET name = ?, starts_when = ?, conditions = ?::jsonb, action = ?, settings = ?::jsonb, once = ?, active = ?, secret = coalesce(?, secret), works_as = ?::uuid, revision = revision + 1 WHERE id = ?::uuid",
                asked.name().strip(), asked.startsWhen(), json.writeValueAsString(asked.conditions()), asked.action(), json.writeValueAsString(asked.settings()), asked.once(), asked.active(), locked(secret), person(), id);
        history.add("platform.automation", id, "changed");
        return new Saved(id, secret);
    }

    @GetMapping("/{id}/revisions")
    @Transactional(readOnly = true)
    List<Revision> revisions(@PathVariable UUID id) {
        mayManage();
        var rule = one(id);
        if (Actor.current().require(rule.type() + ".view") != Scope.ALL)
            throw Problem.notAllowed("Seeing all records of this kind is required to view past rules.");
        return db.fetch("""
                SELECT r.revision, u.name, r.saved_at, r.config::text FROM platform.automation_revision r
                  JOIN platform.app_user u ON u.id = r.saved_by WHERE r.automation_id = ?::uuid ORDER BY r.revision DESC
                """, id).map(r -> new Revision(r.get(0, Integer.class), r.get(1, String.class), r.get(2, OffsetDateTime.class),
                json.readValue(r.get(3, String.class), Asked.class)));
    }

    @PostMapping("/{id}/secret")
    @Transactional
    Saved renew(@PathVariable UUID id) {
        mayManage();
        if (!one(id).action().equals("WEBHOOK")) throw Problem.notFound();
        var secret = newSecret();
        db.execute("UPDATE platform.automation SET secret = ? WHERE id = ?::uuid", locked(secret), id);
        history.add("platform.automation", id, "got a new signing key");
        return new Saved(id, secret);
    }

    @DeleteMapping("/{id}")
    @Transactional
    void remove(@PathVariable UUID id) {
        mayManage();
        one(id);
        history.add("platform.automation", id, "removed");
        db.execute("DELETE FROM platform.automation WHERE id = ?::uuid", id);
    }

    /** What the rule would do now, without doing it. */
    @PostMapping("/preview")
    @Transactional(readOnly = true)
    Preview preview(@RequestBody Asked asked) {
        mayManage();
        check(asked);
        var found = records.find(asked.type(), new Records.Query(null, automations.filters(asked.conditions(), company.get().today()), "-createdAt", false, 0, 1));
        if (found.rows().isEmpty()) return new Preview(0, null, null, null);
        var record = records.get(asked.type(), found.rows().getFirst().id());
        var fields = records.fields(asked.type());
        var s = asked.settings();
        var name = automations.nameOf(asked.type(), record);
        return new Preview(found.total(), name, s.title() == null ? null : Automations.fill(s.title(), company.get(), fields, record),
                asked.action().equals("WEBHOOK") ? json.writerWithDefaultPrettyPrinter().writeValueAsString(automations.message(rule(null, asked), record, name)) : s.text() == null ? null : Automations.fill(s.text(), company.get(), fields, record));
    }

    /** Sends the newest fitting record to the other program right now. */
    @PostMapping("/{id}/test-call")
    Map<String, String> testCall(@PathVariable UUID id) {
        mayManage();
        record Test(String address, byte[] secret, String message) {}
        var test = transaction.execute(s -> {
            var rule = one(id);
            if (!rule.action().equals("WEBHOOK")) throw Problem.notFound();
            var found = records.find(rule.type(), new Records.Query(null, automations.filters(rule.conditions(), company.get().today()), "-createdAt", false, 0, 1)).rows();
            if (found.isEmpty()) throw Problem.invalid("No record fits the conditions, so there is nothing to send.");
            var record = records.get(rule.type(), found.getFirst().id());
            var message = automations.message(rule, record, automations.nameOf(rule.type(), record));
            message.put("test", true);
            return new Test(rule.settings().address(), db.fetchSingle("SELECT secret FROM platform.automation WHERE id = ?::uuid", id).get(0, byte[].class), json.writeValueAsString(message));
        });
        try {
            return Map.of("result", "It answered " + automations.send(test.address(), test.secret(), UUID.randomUUID(), test.message()) + ".");
        } catch (Exception e) {
            throw Problem.invalid("It did not work: " + e.getMessage());
        }
    }

    @GetMapping("/{id}/runs")
    @Transactional(readOnly = true)
    List<Run> runs(@PathVariable UUID id) {
        mayManage();
        var rule = one(id);
        // Names of records are shown only to those who may see all of them.
        boolean all = Actor.current().can(rule.type() + ".view") && Actor.current().require(rule.type() + ".view") == Scope.ALL;
        return db.fetch("""
                SELECT r.id, r.record_id, r.record_name, r.status, r.result, r.attempts, r.created_at,
                       r.message IS NOT NULL AND r.status <> 'waiting' AND r.revision = a.revision AND a.active
                  FROM platform.automation_run r JOIN platform.automation a ON a.id = r.automation_id
                 WHERE r.automation_id = ?::uuid ORDER BY r.id DESC LIMIT 100
                """, id)
                .map(r -> new Run(r.get(0, UUID.class), r.get(1, UUID.class), all ? r.get(2, String.class) : "Record", r.get(3, String.class), r.get(4, String.class), r.get(5, Integer.class), r.get(6, OffsetDateTime.class), r.get(7, Boolean.class)));
    }

    /** Sends the same message once more, with the same id. */
    @PostMapping("/runs/{run}/repeat")
    @Transactional
    void repeat(@PathVariable UUID run) {
        mayManage();
        if (db.execute("""
                UPDATE platform.automation_run r SET status = 'waiting', attempts = 0, result = NULL, finished_at = NULL
                  FROM platform.automation a WHERE r.id = ?::uuid AND r.message IS NOT NULL AND r.status <> 'waiting'
                   AND a.id = r.automation_id AND a.revision = r.revision AND a.active AND a.action = 'WEBHOOK'
                """, run) == 0) throw Problem.notFound();
        jobs.add(Automations.CALL, new Automations.Call(run));
    }

    // Help

    private Rule one(UUID id) {
        return db.fetchOptional(Automations.RULE + " WHERE id = ?::uuid", id).map(automations::rule).orElseThrow(Problem::notFound);
    }

    private static Rule rule(UUID id, Asked a) {
        return new Rule(id, a.name(), a.type(), a.startsWhen(), a.conditions(), a.action(), a.settings(), a.once(), null, 0);
    }

    private static UUID person() {
        var user = Actor.current().userId();
        if (user == null) throw Problem.notAllowed("A person has to make this rule.");
        return user;
    }

    private String newSecret() { return "mys_" + HexFormat.of().formatHex(secrets.bytes(24)); }

    private byte[] locked(String secret) { return secret == null ? null : secrets.encrypt(secret.getBytes(StandardCharsets.UTF_8)); }

    /** The rule works with this person's rights, so they need them all now: a rule must not reach further than its maker. */
    private void check(Asked a) {
        if (a.name() == null || a.name().isBlank() || a.name().length() > 120) throw Problem.invalidField("name", "Enter a name of up to 120 characters.");
        if (a.type() == null || a.type().isBlank()) throw Problem.invalidField("type", "Choose which records.");
        if (a.startsWhen() == null || !Set.of("CREATED", "CHANGED", "SAVED", "DAILY").contains(a.startsWhen())) throw Problem.invalidField("startsWhen", "Choose when it starts.");
        if (a.conditions() == null || a.conditions().size() > 10) throw Problem.invalid("Use at most 10 conditions.");
        if (a.action() == null || a.settings() == null) throw Problem.invalidField("action", "Choose what it does.");
        if (Actor.current().require(a.type() + ".view") != Scope.ALL) throw Problem.notAllowed("You see only some of these records, so you cannot make a rule for them.");
        if (a.startsWhen().equals("DAILY") && a.conditions().isEmpty()) throw Problem.invalid("Add a condition, or this rule would run for every record each day.");
        var fields = records.fields(a.type());
        for (var c : a.conditions()) {
            if (c.field() == null || c.operator() == null) throw Problem.invalid("Finish each condition.");
            if (c.days() != null && (Math.abs(c.days()) > 3650 || one(fields, c.field()).kind() != Kind.DATE)) throw Problem.invalid("A number of days works only with dates.");
        }
        // Checks the fields, rules and values.
        records.find(a.type(), new Records.Query(null, automations.filters(a.conditions(), company.get().today()), null, false, 0, 1));
        var s = a.settings();
        var texts = new ArrayList<String>();
        switch (a.action()) {
            case "TASK" -> { needed("title", s.title(), 300); texts.add(s.title()); someone(s, fields); }
            case "NOTICE" -> { needed("text", s.text(), 400); texts.add(s.text()); someone(s, fields); }
            case "EMAIL" -> {
                needed("title", s.title(), 200);
                needed("text", s.text(), 10_000);
                texts.addAll(List.of(s.title(), s.text()));
                if (s.to() != null) {
                    if (!s.to().matches("[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+")) throw Problem.invalidField("to", "Enter one email address.");
                } else {
                    var field = one(fields, s.toField());
                    if (field.kind() != Kind.EMAIL && !(field.kind() == Kind.LINK && records.fields(field.linkTo()).stream().anyMatch(f -> f.kind() == Kind.EMAIL))) throw Problem.invalidField("to", "This field has no email address.");
                }
            }
            case "FIELD" -> {
                Actor.current().require(a.type() + ".edit");
                var field = one(fields, s.field());
                if (field.readOnly() || field.kind() == Kind.LINES || field.kind() == Kind.FILE) throw Problem.invalidField("field", "This field cannot be changed by hand, so a rule cannot change it either.");
                if (s.days() != null && field.kind() != Kind.DATE) throw Problem.invalidField("field", "A number of days works only with dates.");
                if (field.required() && s.days() == null && (s.value() == null || s.value().toString().isBlank())) throw Problem.invalidField("value", "Fill this in.");
                // Reads the value the way a filter does, which refuses a wrong one.
                if (s.days() == null && s.value() != null) records.find(a.type(), new Records.Query(null, List.of(new Records.Filter(s.field(), "is", s.value())), null, false, 0, 1));
            }
            case "WEBHOOK" -> {
                needed("address", s.address(), 1000);
                try {
                    web.checked(s.address());
                } catch (Connector.Refused e) {
                    throw Problem.invalidField("address", e.getMessage());
                }
            }
            default -> throw Problem.invalidField("action", "Choose what it does.");
        }
        if (s.days() != null && Math.abs(s.days()) > 3650) throw Problem.invalidField("days", "Use at most 3650 days.");
        texts.stream().map(Automations::places).flatMap(List::stream).filter(p -> fields.stream().noneMatch(f -> f.name().equals(p) && f.kind() != Kind.LINES)).findFirst()
                .ifPresent(p -> { throw Problem.invalid("There is no field called {" + p + "}."); });
    }

    private static Field one(List<Field> fields, String name) {
        return fields.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow(() -> Problem.invalid("Choose a field from the list."));
    }

    private static void needed(String field, String value, int most) {
        if (value == null || value.isBlank() || value.length() > most) throw Problem.invalidField(field, "Fill this in, with at most " + most + " characters.");
    }

    private void someone(Settings s, List<Field> fields) {
        if (s.person() == null) {
            if (fields.stream().noneMatch(f -> f.name().equals("ownerId"))) throw Problem.invalidField("person", "These records have no owner. Choose a person.");
        } else if (db.fetchOne("SELECT 1 FROM platform.membership WHERE company_id = ?::uuid AND user_id = ?::uuid AND active LIMIT 1", Actor.current().companyId(), s.person()) == null) {
            throw Problem.invalidField("person", "Choose someone from the list.");
        }
    }
}
