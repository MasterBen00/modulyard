package com.modulyard.platform.internal.automation;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Together;
import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.connections.Signatures;
import com.modulyard.platform.internal.ActorLookup;
import com.modulyard.platform.internal.access.Secrets;
import com.modulyard.platform.internal.records.Shown;
import com.modulyard.platform.internal.records.Types;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Runs the rules people made: when something happens to a record and the conditions fit, do one thing. */
@Component
class Automations implements Daily {

    static final String LOOK = "automation", MORNING = "automation_morning", CALL = "automation_call";
    /** The job worker stops after this many tries too. */
    static final int MOST_TRIES = 6;
    /** One rule handles at most this many records each morning. */
    static final int MOST_A_DAY = 1_000;
    private static final Pattern PLACE = Pattern.compile("\\{([A-Za-z][A-Za-z0-9_.]*)}");
    /** A change made by a rule starts no other rule, so two rules cannot keep each other busy for ever. */
    private static final ThreadLocal<Boolean> WORKING = ThreadLocal.withInitial(() -> false);

    /** @param days for a date: this many days from today, instead of a fixed value; @param label how a chosen record is called, only for the screen */
    /** Marks a rule that another program made with an API key. It is told only which record it is, and reads the rest with the rights of its key. */
    static final String HOOK = "hook";

    record Condition(String field, String operator, Object value, Integer days, String label) {}

    /**
     * @param person who gets the task or notice; null for the owner of the record
     * @param to the email address, or null when it comes from toField
     * @param toField an email field, or a link to a record that has one
     * @param label how the chosen person or record is called, only for the screen
     */
    record Settings(UUID person, String title, String text, Integer days, String to, String toField, String field, Object value, String address, String label) {}

    record Rule(UUID id, String name, String type, String startsWhen, List<Condition> conditions, String action, Settings settings, boolean once, UUID worksAs, int revision) {}

    record Look(UUID automation, UUID record, UUID key, int revision) {}
    record Morning(UUID automation, LocalDate day, int revision) {}
    record Call(UUID run) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Jobs jobs;
    private final Records records;
    private final Together together;
    private final Notifications notifications;
    private final ActorLookup people;
    private final Company.Current company;
    private final Secrets secrets;
    private final OutsideWeb web;
    private final Types types;

    Automations(DSLContext db, TransactionTemplate transaction, JsonMapper json, Jobs jobs, Records records, Together together, Notifications notifications, ActorLookup people, Company.Current company, Secrets secrets, OutsideWeb web, Types types) {
        this.types = types;
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.jobs = jobs;
        this.records = records;
        this.together = together;
        this.notifications = notifications;
        this.people = people;
        this.company = company;
        this.secrets = secrets;
        this.web = web;
    }

    static final String RULE = "SELECT id, name, record_type, starts_when, conditions::text, action, settings::text, once, works_as, revision FROM platform.automation";

    /** What a program asked for with its key ends with the key, and with the rights of the key. */
    private static final String KEY_WORKS = " " + """
             AND (a.api_key_id IS NULL OR EXISTS (SELECT 1 FROM platform.api_key k JOIN platform.role_permission p ON p.role_id = k.role_id
              WHERE k.id = a.api_key_id AND (k.expires_at IS NULL OR k.expires_at > now()) AND p.permission = a.record_type || '.view' AND p.scope = 'ALL'))""";

    Rule rule(org.jooq.Record r) {
        return new Rule(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                List.of(json.readValue(r.get(4, String.class), Condition[].class)), r.get(5, String.class), json.readValue(r.get(6, String.class), Settings.class), r.get(7, Boolean.class), r.get(8, UUID.class), r.get("revision", Integer.class));
    }

    /** Only notes that somebody should look: the person who saves does not wait for the rule, and cannot be stopped by it. Rules work in the order they were made, so two about one field always end the same. */
    @EventListener
    void changed(RecordChanged change) {
        if (WORKING.get() || change.action().equals("archived")) return;
        db.fetch("SELECT id, revision FROM platform.automation WHERE company_id = ?::uuid AND record_type = ? AND active AND starts_when IN ('SAVED', ?) ORDER BY id",
                Actor.current().requireCompany(), change.type(), change.created() ? "CREATED" : "CHANGED")
                .forEach(r -> jobs.add(LOOK, new Look(r.get(0, UUID.class), change.id(), UUID.randomUUID(), r.get(1, Integer.class))));
    }

    @Override
    public void run(LocalDate today) {
        db.execute("DELETE FROM platform.automation_run r USING platform.automation a WHERE a.id = r.automation_id AND NOT a.once AND r.created_at < now() - interval '90 days'");
        db.fetch("SELECT id, revision FROM platform.automation WHERE active AND starts_when = 'DAILY' ORDER BY id")
                .forEach(r -> jobs.add(MORNING, new Morning(r.get(0, UUID.class), today, r.get(1, Integer.class))));
    }

    /** Finds the records of a daily rule. */
    private void morning(Morning job) {
        try (var ignored = Actor.enter(Actor.system(Actor.current().requireCompany()))) {
            var rule = active(job.automation(), job.revision());
            if (rule == null) return;
            var today = job.day();
            try {
                as(rule, () -> {
                    int count = 0;
                    for (int page = 0; ; page++) {
                        var found = records.find(rule.type(), new Records.Query(null, filters(rule.conditions(), today), null, false, page, 100)).rows();
                        for (var row : found) {
                            if (rule.once() && ranBefore(rule, row.id())) continue;
                            if (count++ == MOST_A_DAY) return;
                            // The same day gives the same key, so a second start this morning changes nothing.
                            jobs.add(LOOK, new Look(rule.id(), row.id(), keyOf(rule.id() + " " + row.id() + " " + today), rule.revision()));
                        }
                        if (found.size() < 100) return;
                    }
                });
            } catch (Problem e) {
                failed(rule, keyOf(rule.id() + " " + today), rule.id(), "All records", e.getMessage());
            }
        }
    }

    private static UUID keyOf(String text) { return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)); }

    private Rule active(UUID id, int revision) {
        return transaction.execute(s -> db.fetchOptional(RULE + " a WHERE id = ?::uuid AND active AND revision = ?" + KEY_WORKS, id, Math.max(1, revision))
                .map(this::rule).orElse(null));
    }

    private boolean ranBefore(Rule rule, UUID record) {
        return db.fetchOne("SELECT 1 FROM platform.automation_run WHERE automation_id = ?::uuid AND record_id = ?::uuid AND status <> 'failed' LIMIT 1", rule.id(), record) != null;
    }

    /** Works with the rights the maker of the rule has today. */
    private void as(Rule rule, Runnable work) {
        try (var ignored = Actor.enter(people.actor(rule.worksAs(), Actor.current().requireCompany(), null))) {
            WORKING.set(true);
            transaction.executeWithoutResult(s -> work.run());
        } finally {
            WORKING.remove();
        }
    }

    List<Records.Filter> filters(List<Condition> conditions, LocalDate today) {
        return conditions.stream().map(c -> new Records.Filter(c.field(), c.operator(), c.days() == null ? c.value() : today.plusDays(c.days()).toString())).toList();
    }

    @Component
    static class Looker implements Jobs.Handler<Look> {
        private final Automations automations;
        Looker(Automations automations) { this.automations = automations; }
        @Override public String kind() { return LOOK; }
        @Override public Class<Look> payloadType() { return Look.class; }
        @Override public void run(Look job) { automations.look(job); }
    }

    @Component
    static class Starter implements Jobs.Handler<Morning> {
        private final Automations automations;
        Starter(Automations automations) { this.automations = automations; }
        @Override public String kind() { return MORNING; }
        @Override public Class<Morning> payloadType() { return Morning.class; }
        @Override public void run(Morning job) { automations.morning(job); }
    }

    @Component
    static class Caller implements Jobs.Handler<Call> {
        private final Automations automations;
        Caller(Automations automations) { this.automations = automations; }
        @Override public String kind() { return CALL; }
        @Override public Class<Call> payloadType() { return Call.class; }
        @Override public void run(Call job) throws Exception { automations.call(job.run()); }
    }

    private void look(Look job) {
        var companyId = Actor.current().requireCompany();
        try (var ignored = Actor.enter(Actor.system(companyId))) {
            var rule = active(job.automation(), job.revision());
            if (rule == null) return;
            var name = new String[] {"Record"};
            try {
                as(rule, () -> {
                    // One at a time for each rule, so "once for each record" stays true.
                    if (db.fetchOne("SELECT 1 FROM platform.automation WHERE id = ?::uuid AND revision = ? AND active FOR NO KEY UPDATE LIMIT 1",
                            rule.id(), rule.revision()) == null) return;
                    if (db.fetchOne("SELECT 1 FROM platform.automation_run WHERE automation_id = ?::uuid AND run_key = ?::uuid LIMIT 1", rule.id(), job.key()) != null) return;
                    if (rule.once() && ranBefore(rule, job.record())) return;
                    var asked = new ArrayList<>(filters(rule.conditions(), company.get().today()));
                    asked.add(new Records.Filter("id", "is", job.record()));
                    var found = records.find(rule.type(), new Records.Query(null, asked, null, false, 0, 1)).rows();
                    if (found.isEmpty()) return;
                    var record = records.get(rule.type(), job.record());
                    name[0] = nameOf(rule.type(), record);
                    act(rule, record, name[0], job.key());
                });
            } catch (Problem e) {
                failed(rule, job.key(), job.record(), name[0], e.getMessage());
            }
        }
    }

    private void act(Rule rule, Rec record, String name, UUID key) {
        var fields = records.fields(rule.type());
        var c = company.get();
        var s = rule.settings();
        String result;
        Map<String, Object> message = null;
        switch (rule.action()) {
            case "TASK" -> {
                together.task(rule.type(), record.id(), cut(fill(s.title(), c, fields, record), 500), person(s, record), s.days() == null ? null : c.today().plusDays(s.days()));
                result = "Added a task";
            }
            case "NOTICE" -> {
                notifications.remind(Notifications.Kind.ALERT, List.of(person(s, record)), cut(fill(s.text(), c, fields, record), 500), rule.type(), record.id());
                result = "Sent a notification";
            }
            case "EMAIL" -> {
                var to = address(s, fields, record);
                jobs.add(Email.KIND, new Email(to, cut(fill(s.title(), c, fields, record).replaceAll("\\s+", " "), 200), fill(s.text(), c, fields, record)));
                result = "Sent an email to " + to;
            }
            case "FIELD" -> {
                var values = new LinkedHashMap<String, Object>();
                values.put(s.field(), s.days() == null ? s.value() : c.today().plusDays(s.days()).toString());
                records.change(rule.type(), record.id(), record.version(), values);
                result = "Changed " + fields.stream().filter(f -> f.name().equals(s.field())).map(Field::title).findFirst().orElse("a field");
            }
            case "WEBHOOK" -> {
                message = HOOK.equals(s.label()) ? Map.of("rule", rule.name(), "type", rule.type(), "recordId", record.id()) : message(rule, record, name);
                result = null;
            }
            default -> throw new IllegalStateException(rule.action());
        }
        var run = db.fetchSingle("INSERT INTO platform.automation_run (company_id, automation_id, run_key, record_id, record_name, status, result, message, finished_at, revision) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?, ?, ?::jsonb, CASE WHEN ? THEN now() END, ?) RETURNING id",
                Actor.current().companyId(), rule.id(), key, record.id(), name, message == null ? "done" : "waiting", result, message == null ? null : json.writeValueAsString(message), message == null, rule.revision()).get(0, UUID.class);
        if (message != null) jobs.add(CALL, new Call(run));
    }

    Map<String, Object> message(Rule rule, Rec record, String name) {
        var message = new LinkedHashMap<String, Object>();
        message.put("rule", rule.name());
        message.put("type", rule.type());
        message.put("recordId", record.id());
        message.put("name", name);
        message.put("values", record.values());
        message.put("labels", record.labels());
        return message;
    }

    String nameOf(String type, Rec record) {
        var fields = records.fields(type);
        var name = fields.stream().filter(f -> f.name().equals(types.get(type).nameField())).findFirst().map(f -> Shown.text(company.get(), f, record.get(f.name()), record.labels().get(f.name()))).orElse("");
        return name.isBlank() ? "Record" : name;
    }

    private static UUID person(Settings s, Rec record) {
        if (s.person() != null) return s.person();
        if (record.get("ownerId") instanceof UUID owner) return owner;
        throw Problem.invalid("This record has no owner.");
    }

    private String address(Settings s, List<Field> fields, Rec record) {
        if (s.to() != null) return s.to();
        var field = fields.stream().filter(f -> f.name().equals(s.toField())).findFirst().orElseThrow(() -> Problem.invalid("The email field is not there any more."));
        var value = record.get(field.name());
        if (field.kind() == Kind.LINK && value instanceof UUID other) {
            var theirs = records.fields(field.linkTo()).stream().filter(f -> f.kind() == Kind.EMAIL).findFirst().orElseThrow(() -> Problem.invalid(field.title() + " has no email field."));
            value = records.get(field.linkTo(), other).get(theirs.name());
        }
        if (value == null || value.toString().isBlank()) throw Problem.invalid(field.title() + " has no email address.");
        return value.toString();
    }

    /** Puts the values of the record where the text says {field}. */
    static String fill(String text, Company c, List<Field> fields, Rec record) {
        return PLACE.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(fields.stream().filter(f -> f.name().equals(m.group(1)) && f.kind() != Kind.LINES).findFirst()
                .map(f -> Shown.text(c, f, record.get(f.name()), record.labels().get(f.name()))).orElse(m.group())));
    }

    static List<String> places(String text) {
        return text == null ? List.of() : PLACE.matcher(text).results().map(m -> m.group(1)).toList();
    }

    private static String cut(String text, int most) {
        return text.length() <= most ? text : text.substring(0, most - 1) + "…";
    }

    private void failed(Rule rule, UUID key, UUID record, String name, String why) {
        transaction.executeWithoutResult(s -> {
            if (db.execute("INSERT INTO platform.automation_run (company_id, automation_id, run_key, record_id, record_name, status, result, finished_at, revision) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, 'failed', ?, now(), ?) ON CONFLICT DO NOTHING",
                    Actor.current().companyId(), rule.id(), key, record, name, why, rule.revision()) == 1) warn(rule.id(), rule.name(), rule.worksAs());
        });
    }

    /** Tells the maker, at most once a day for each rule. */
    private void warn(UUID id, String name, UUID maker) {
        if (db.fetchOne("SELECT 1 FROM platform.notification WHERE record_type = 'platform.automation' AND record_id = ?::uuid AND created_at > now() - interval '1 day' LIMIT 1", id) != null) return;
        notifications.remind(Notifications.Kind.ALERT, List.of(maker), "The rule \"" + name + "\" could not do its work. See its history.", "platform.automation", id);
    }

    // Calling another program

    private record Waiting(UUID automation, String name, UUID maker, String address, byte[] secret, String message, int attempts) {}

    private void call(UUID run) throws Exception {
        try (var ignored = Actor.enter(Actor.system(Actor.current().requireCompany()))) {
            var w = transaction.execute(s -> db.fetchOptional("""
                    UPDATE platform.automation_run r SET attempts = r.attempts + 1 FROM platform.automation a
                     WHERE r.id = ?::uuid AND r.status = 'waiting' AND a.id = r.automation_id AND a.action = 'WEBHOOK'
                       AND a.revision = r.revision AND a.active""" + KEY_WORKS + """

                    RETURNING a.id, a.name, a.works_as, a.settings ->> 'address', a.secret, r.message::text, r.attempts""", run)
                    .map(r -> new Waiting(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), r.get(3, String.class), r.get(4, byte[].class), r.get(5, String.class), r.get(6, Integer.class))).orElse(null));
            if (w == null) return;
            try {
                int code = send(w.address(), w.secret(), run, w.message());
                transaction.executeWithoutResult(s -> db.execute("UPDATE platform.automation_run SET status = 'done', result = ?, finished_at = now() WHERE id = ?::uuid", "Answered " + code, run));
            } catch (Exception e) {
                boolean last = w.attempts() >= MOST_TRIES;
                transaction.executeWithoutResult(s -> {
                    db.execute("UPDATE platform.automation_run SET status = ?, result = ?, finished_at = CASE WHEN ? THEN now() END WHERE id = ?::uuid AND status = 'waiting'", last ? "failed" : "waiting", cut(String.valueOf(e.getMessage()), 300), last, run);
                    if (last) warn(w.automation(), w.name(), w.maker());
                });
                if (!last) throw e;
            }
        }
    }

    /** The receiver checks the signature over the time, a dot and the body, and can use the id to skip a message it already has. */
    int send(String address, byte[] secret, UUID id, String message) throws Exception {
        var seconds = String.valueOf(Instant.now().getEpochSecond());
        var body = message.getBytes(StandardCharsets.UTF_8);
        var signature = HexFormat.of().formatHex(Signatures.hmacSha256(new String(secrets.decrypt(secret), StandardCharsets.UTF_8), (seconds + ".").getBytes(StandardCharsets.UTF_8), body));
        return web.post(address, Map.of("Content-Type", "application/json", "X-Modulyard-Id", id.toString(), "X-Modulyard-Time", seconds, "X-Modulyard-Signature", signature), body);
    }
}
