package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.CONCERN;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reports of people who may not want to say who they are. Neither a network address nor an account is kept, also when they are signed in.
 * They get a code once, which is the only way back to their report.
 */
@Component
class Concerns {

    record Message(boolean mine, String person, String text, OffsetDateTime at) {}
    record View(List<Message> messages, boolean mayAnswer) {}
    record Page(boolean active, String intro, String address) {}
    record Open(String company, String intro) {}
    /** @param website a trap: people do not see this field, and programs fill it in */
    record Wish(String subject, String text, String sender, String reach, String website) {}
    record Sent(String number, String code) {}
    record Followed(String number, String state, String outcome, List<Message> messages) {}

    /** Without letters and digits that look alike. */
    private static final String LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int CODE = 16;

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final People people;
    private final SecureRandom random = new SecureRandom();

    Concerns(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, People people) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.people = people;
    }

    // ---- inside

    Page page() {
        var row = db.fetchOne("SELECT active, intro FROM risk.concern_page");
        return new Page(row != null && row.get(0, Boolean.class), row == null ? null : row.get(1, String.class), "/concerns/" + Actor.current().requireCompany());
    }

    void save(Page page) {
        if (page.intro() != null && page.intro().length() > 2000) throw Problem.invalidField("intro", "Use at most 2,000 characters.");
        db.execute("INSERT INTO risk.concern_page (company_id, active, intro) VALUES (platform.current_company(), ?, ?) ON CONFLICT (company_id) DO UPDATE SET active = excluded.active, intro = excluded.intro",
                page.active(), page.intro() == null || page.intro().isBlank() ? null : page.intro().strip());
    }

    View view(UUID id) {
        var c = records.getObject().get(CONCERN, id);
        return new View(messages(id, false), !c.is("state", "CLOSED") && Actor.current().can(CONCERN + ".edit"));
    }

    void answer(UUID id, String text) {
        records.getObject().need(CONCERN, id, ".edit");
        var c = records.getObject().lock(CONCERN, id);
        if (c.is("state", "CLOSED")) throw Problem.conflict("This report is closed.");
        db.execute("INSERT INTO risk.concern_message (company_id, concern_id, user_id, text) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?)", id, Actor.current().userId(), text(text));
        records.getObject().set(CONCERN, id, c.is("state", "NEW") ? Map.of("unread", false, "state", "WORKING") : Map.of("unread", false), "answered");
    }

    void work(Rec c) { records.getObject().set(CONCERN, c.id(), Map.of("state", "WORKING", "handlerId", Actor.current().userId(), "unread", false), "started to look into it"); }

    void close(Rec c) {
        if (c.text("outcome") == null) throw Problem.conflict("Write the outcome first. The person who reported reads it.");
        records.getObject().set(CONCERN, c.id(), Map.of("state", "CLOSED", "unread", false), "closed");
    }

    /** @param outside for the person who reported: they see no names of staff */
    private List<Message> messages(UUID id, boolean outside) {
        return db.resultQuery("SELECT m.user_id IS NULL, u.name, m.text, m.at FROM risk.concern_message m LEFT JOIN platform.app_user u ON u.id = m.user_id WHERE m.concern_id = ?::uuid ORDER BY m.id", id)
                .fetch(r -> new Message(r.get(0, Boolean.class) == outside, outside ? null : r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
    }

    private static String text(String text) {
        if (text == null || text.isBlank()) throw Problem.invalidField("text", "Write something first.");
        if (text.length() > 10_000) throw Problem.invalidField("text", "Use at most 10,000 characters.");
        return text.strip();
    }

    // ---- outside, as the system

    Open open() {
        var page = page();
        if (!page.active()) throw Problem.notFound();
        return new Open(companies.get().name(), page.intro());
    }

    Sent send(Wish wish) {
        open();
        if (wish.website() != null && !wish.website().isBlank()) throw Problem.invalid("This did not work. Try again.");
        if (wish.subject() == null || !List.of("SAFETY", "FRAUD", "TREATMENT", "LAW", "DATA", "OTHER").contains(wish.subject())) throw Problem.invalidField("subject", "Choose what it is about.");
        for (var f : new String[][] {{"sender", wish.sender()}, {"reach", wish.reach()}}) if (f[1] != null && f[1].length() > 200) throw Problem.invalidField(f[0], "Use at most 200 characters.");
        var code = new StringBuilder();
        for (int i = 0; i < CODE; i++) code.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
        var values = new HashMap<String, Object>(Map.of("subject", wish.subject(), "text", text(wish.text()), "state", "NEW", "unread", true));
        values.put("number", numbers.next("PRV", companies.get().today(), null));
        values.put("sender", wish.sender() == null || wish.sender().isBlank() ? null : wish.sender().strip());
        values.put("reach", wish.reach() == null || wish.reach().isBlank() ? null : wish.reach().strip());
        var id = records.getObject().make(CONCERN, values);
        db.execute("UPDATE risk.concern SET code_hash = ? WHERE id = ?::uuid", hash(code.toString()), id);
        people.tell(people.holders(CONCERN + ".view"), "A private report came in", CONCERN, id);
        return new Sent((String) values.get("number"), code.toString().replaceAll("(.{4})(?=.)", "$1-"));
    }

    private UUID find(String code) {
        open();
        var found = code == null || code.length() > 100 ? null : db.fetchOne("SELECT id FROM risk.concern WHERE code_hash = ? AND archived_at IS NULL", hash(code.replaceAll("[^A-Za-z0-9]", "").toUpperCase(java.util.Locale.ROOT)));
        if (found == null) throw Problem.invalidField("code", "No report has this code. Check each letter.");
        return found.get(0, UUID.class);
    }

    Followed follow(String code) {
        var id = find(code);
        var c = db.fetchSingle("SELECT number, state, CASE WHEN state = 'CLOSED' THEN outcome END FROM risk.concern WHERE id = ?::uuid", id);
        return new Followed(c.get(0, String.class), c.get(1, String.class), c.get(2, String.class), messages(id, true));
    }

    void more(String code, String text) {
        var id = find(code);
        var c = records.getObject().lock(CONCERN, id);
        if (c.is("state", "CLOSED")) throw Problem.conflict("This report is closed. You can send a new one.");
        db.execute("INSERT INTO risk.concern_message (company_id, concern_id, text) VALUES (platform.current_company(), ?::uuid, ?)", id, text(text));
        records.getObject().set(CONCERN, id, Map.of("unread", true), "the person who reported wrote again");
        people.tell(c.link("handlerId") == null ? people.holders(CONCERN + ".view") : List.of(c.link("handlerId")), "There is more about the private report " + c.text("number"), CONCERN, id);
    }

    private static String hash(String code) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Configuration
    static class Types {

        @Bean
        RecordType riskConcern(ObjectProvider<Concerns> concerns) {
            return new RecordType(CONCERN, "Private report", "Private reports", "risk.concern", "number", Field.text("number", "Number").asReadOnly().searchable(),
                    Field.choice("subject", "About", "SAFETY", "Safety and health", "FRAUD", "Fraud, theft or bribes", "TREATMENT", "How people are treated", "LAW", "Breaking a law or rule", "DATA", "Private data", "OTHER", "Something else").asReadOnly(),
                    Field.choice("state", "State", "NEW", "New", "WORKING", "Being looked into", "CLOSED", "Closed").asReadOnly(), Field.of("unread", "Waits for us", Kind.YES_NO).asReadOnly(),
                    Field.of("text", "What happened", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.text("sender", "Name they gave").asReadOnly().hiddenInList(), Field.text("reach", "How to reach them").asReadOnly().hiddenInList(),
                    Field.link("handlerId", "Looks into it", Field.MEMBER), Field.of("outcome", "Outcome, for the person who reported", Kind.LONG_TEXT).hiddenInList())
                    .sortedBy("-number").createdBySystem().printed(r -> "Private report", r -> null, "sender", "reach")
                    .lockedWhen(r -> r.is("state", "CLOSED") ? Optional.of("This report is closed.") : Optional.empty())
                    .action(new Action("work", "Look into it", CONCERN + ".edit", false, r -> r.is("state", "NEW"), r -> concerns.getObject().work(r)))
                    .action(new Action("close", "Close the report", CONCERN + ".edit", true, r -> r.is("state", "WORKING"), r -> concerns.getObject().close(r)));
        }

        @Bean NumberSeries concernNumbers() { return new NumberSeries("PRV", "Private reports"); }
    }

    @RestController
    static class Web {

        record Text(String text) {}
        record Code(String code, String text) {}

        private final Concerns concerns;
        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Throttle throttle;

        Web(Concerns concerns, DSLContext db, TransactionTemplate transaction, Throttle throttle) {
            this.concerns = concerns;
            this.db = db;
            this.transaction = transaction;
            this.throttle = throttle;
        }

        @GetMapping("/api/risk/concerns/page") Page page() { return transaction.execute(s -> { Actor.current().require(RiskTypes.SETTINGS); return concerns.page(); }); }
        @PutMapping("/api/risk/concerns/page") void save(@RequestBody Page page) { transaction.executeWithoutResult(s -> { Actor.current().require(RiskTypes.SETTINGS); concerns.save(page); }); }
        @GetMapping("/api/risk/concerns/{id}") View view(@PathVariable UUID id) { return transaction.execute(s -> concerns.view(id)); }
        @PostMapping("/api/risk/concerns/{id}/answers") void answer(@PathVariable UUID id, @RequestBody Text text) { transaction.executeWithoutResult(s -> concerns.answer(id, text.text())); }

        /** The address slows down programs that try codes. It is only counted in memory for some minutes, and never saved. */
        private <T> T outside(UUID company, HttpServletRequest request, Supplier<T> work) {
            throttle.use("private report", request.getRemoteAddr());
            try (var ignored = Actor.enter(Actor.system(company))) {
                return transaction.execute(s -> {
                    var off = db.fetchOne("SELECT 'risk' = ANY(modules_off) OR trial_of IS NOT NULL FROM platform.company WHERE id = ?::uuid", company);
                    if (off == null || off.get(0, Boolean.class)) throw Problem.notFound();
                    return work.get();
                });
            }
        }

        @GetMapping("/api/open/concerns/{company}") Open open(@PathVariable UUID company, HttpServletRequest request) { return outside(company, request, concerns::open); }
        @PostMapping("/api/open/concerns/{company}") Sent send(@PathVariable UUID company, @RequestBody Wish wish, HttpServletRequest request) { return outside(company, request, () -> concerns.send(wish)); }
        @PostMapping("/api/open/concerns/{company}/follow") Followed follow(@PathVariable UUID company, @RequestBody Code code, HttpServletRequest request) { return outside(company, request, () -> concerns.follow(code.code())); }
        @PostMapping("/api/open/concerns/{company}/more") Followed more(@PathVariable UUID company, @RequestBody Code code, HttpServletRequest request) { return outside(company, request, () -> { concerns.more(code.code(), code.text()); return concerns.follow(code.code()); }); }
    }
}
