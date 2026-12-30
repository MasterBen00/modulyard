package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.OldData;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Membership cards. A card is only as good as its subscription, and every door says which plans it lets in, when and how often. */
@Configuration
class Cards {

    static final String DOOR_CHECK = "subscriptions.door_check.view";
    /** Without letters and digits that look alike. */
    private static final String SIGNS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Bean
    static PersonalData cardsPersonalData() {
        return new PersonalData(PersonalData.Place.of("Membership cards", "subscriptions.card").where("t.subscription_id IN (SELECT s.id FROM subscriptions.subscription s WHERE s.contact_id = who.contact)").erase("name = 'Erased'", "note"),
                PersonalData.Place.of("Visits with a membership card", "subscriptions.visit").where("t.card_id IN (SELECT c.id FROM subscriptions.card c JOIN subscriptions.subscription s ON s.id = c.subscription_id WHERE s.contact_id = who.contact)"));
    }

    @Bean
    static OldData cardsOldData() { return new OldData(OldData.Place.of("subscriptions.visit", "Visits with a membership card", "subscriptions.visit", "at")); }

    private static String code() {
        var code = new StringBuilder("M");
        for (int i = 0; i < 12; i++) code.append(SIGNS.charAt(RANDOM.nextInt(SIGNS.length())));
        return code.toString();
    }

    @Bean
    RecordType membershipCard(DSLContext db, ObjectProvider<Records> records) {
        return new RecordType(CARD, "Membership card", "Membership cards", "subscriptions.card", "name", Field.text("name", "Name on the card").asRequired().searchable(), Field.link("subscriptionId", "Subscription", SUBSCRIPTION).asRequired(),
                Field.text("code", "Code").asReadOnly().searchable(), Field.choice("state", "State", "ACTIVE", "Works", "BLOCKED", "Blocked").asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .beforeSave(d -> {
                    if (d.isNew()) {
                        d.set("code", code());
                        d.set("state", "ACTIVE");
                    } else if (!d.get("subscriptionId").equals(d.before().get("subscriptionId"))) d.problem("subscriptionId", "A card stays with its subscription. Make a new card instead.");
                    if (d.link("subscriptionId") != null && d.text("state").equals("ACTIVE")) room(db, d.link("subscriptionId"), d.isNew() ? null : d.before().id());
                })
                .action(new Action("block", "Block", CARD + ".edit", true, r -> r.is("state", "ACTIVE"), r -> records.getObject().set(CARD, r.id(), Map.of("state", "BLOCKED"), "blocked")))
                .action(new Action("unblock", "Let it work again", CARD + ".edit", false, r -> r.is("state", "BLOCKED"), r -> {
                    room(db, r.link("subscriptionId"), r.id());
                    records.getObject().set(CARD, r.id(), Map.of("state", "ACTIVE"), "works again");
                }))
                .action(new Action("renew", "New code, the old card stops", CARD + ".edit", true, r -> true, r -> records.getObject().set(CARD, r.id(), Map.of("code", code()), "got a new code")));
    }

    /** As many cards as the subscription has people. The row lock keeps two cards made at once from both taking the last place. */
    private static void room(DSLContext db, UUID subscription, UUID not) {
        var people = db.fetchSingle("SELECT people FROM subscriptions.subscription WHERE id = ?::uuid FOR UPDATE", subscription).get(0, Integer.class);
        var cards = db.fetchSingle("SELECT count(*)::int FROM subscriptions.card WHERE subscription_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid", subscription, not).get(0, Integer.class);
        if (cards >= people) throw Problem.invalidField("subscriptionId", people == 1 ? "This subscription is for one person, who has a card." : "This subscription is for " + people + " people, and all have a card.");
    }

    @Bean
    RecordType membershipDoor() {
        return RecordType.forSetUp(DOOR, "Door or desk", "Doors and desks", "subscriptions.door", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("fromTime", "Open from. Empty for always"), Field.text("toTime", "Open until"),
                Field.lines("plans", "Plans that may come in. Empty for every plan", "subscriptions.door_plan", Field.link("planId", "Plan", PLAN).asRequired(), Field.of("most", "Visits of one card in each period, empty for no limit", Kind.WHOLE_NUMBER)))
                .beforeSave(d -> {
                    for (var time : List.of("fromTime", "toTime")) {
                        if (d.get(time) == null) continue;
                        var text = d.text(time).matches("\\d:\\d\\d") ? "0" + d.text(time) : d.text(time);
                        if (text.matches("([01]\\d|2[0-3]):[0-5]\\d")) d.set(time, text);
                        else d.problem(time, "Write the time like 14:30.");
                    }
                    if (!d.problems().isEmpty()) return;
                    if ((d.get("fromTime") == null) != (d.get("toTime") == null)) d.problem("toTime", "Fill in both times, or none.");
                    else if (d.get("toTime") != null && d.text("toTime").compareTo(d.text("fromTime")) <= 0) d.problem("toTime", "This must be later than the start.");
                    for (int i = 0; i < d.lines("plans").size(); i++) if (d.lines("plans").get(i).get("most") instanceof Number n && n.intValue() < 1) d.problem("plans." + i + ".most", "Use 1 or more.");
                    if (d.lines("plans").stream().map(l -> l.get("planId")).distinct().count() < d.lines("plans").size()) d.problem("plans", "A plan is here twice.");
                });
    }

    record Ask(String code) {}
    /** @param left visits left in this period, or null without a limit; @param note something the desk may want to say, or null */
    record Answer(boolean in, String reason, String name, String plan, Integer left, String note, UUID card) {}
    record Visit(String name, String door, OffsetDateTime at, String refused, UUID card) {}
    record Door(UUID id, String name) {}
    record Mine(String name, String code, boolean works) {}

    @RestController
    static class Web {

        private final DSLContext db;
        private final TransactionTemplate transaction;
        private final Company.Current companies;
        private final Messages messages;
        private final Throttle throttle;
        private final Records records;

        Web(DSLContext db, TransactionTemplate transaction, Company.Current companies, Messages messages, Throttle throttle, Records records) {
            this.db = db;
            this.transaction = transaction;
            this.companies = companies;
            this.messages = messages;
            this.throttle = throttle;
            this.records = records;
        }

        @GetMapping("/api/m/subscriptions/doors")
        @Transactional(readOnly = true)
        public List<Door> doors() {
            Actor.current().require(DOOR_CHECK);
            return db.resultQuery("SELECT id, name FROM subscriptions.door WHERE archived_at IS NULL ORDER BY name LIMIT 200").fetch(r -> new Door(r.get(0, UUID.class), r.get(1, String.class)));
        }

        /** For the desk screen, and for a turnstile with an API key. */
        @PostMapping("/api/m/subscriptions/doors/{door}/check")
        @Transactional
        public Answer check(@PathVariable UUID door, @RequestBody Ask ask) {
            Actor.current().require(DOOR_CHECK);
            var d = db.fetchOne("SELECT from_time, to_time, EXISTS (SELECT 1 FROM subscriptions.door_plan p WHERE p.parent_id = d.id) FROM subscriptions.door d WHERE id = ?::uuid AND archived_at IS NULL", door);
            if (d == null) throw Problem.notFound();
            var code = ask.code() == null ? "" : ask.code().replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
            // The lock makes the same card at two doors come one after the other, so a limit holds.
            var c = db.fetchOne("SELECT c.id, c.name, c.state, c.archived_at IS NOT NULL, c.subscription_id FROM subscriptions.card c WHERE c.code = ? FOR UPDATE", code);
            if (c == null) return new Answer(false, "This card is not known.", null, null, null, null, null);
            var s = db.fetchSingle("SELECT s.state, s.unpaid, s.period_start, s.period_end, p.name, l.id IS NOT NULL, l.most, s.test FROM subscriptions.subscription s JOIN subscriptions.plan p ON p.id = s.plan_id LEFT JOIN subscriptions.door_plan l ON l.parent_id = ?::uuid AND l.plan_id = s.plan_id WHERE s.id = ?::uuid", door, c.get(4));
            var zone = companies.get().timeZone();
            var now = OffsetDateTime.now(zone).format(DateTimeFormatter.ofPattern("HH:mm"));
            var most = s.get(6, Integer.class);
            var from = s.get(2, LocalDate.class);
            var used = most == null || from == null ? 0 : db.fetchSingle("SELECT count(*)::int FROM subscriptions.visit WHERE card_id = ?::uuid AND door_id = ?::uuid AND refused IS NULL AND at >= ?::timestamptz", c.get(0), door, from.atStartOfDay(zone).toOffsetDateTime()).get(0, Integer.class);
            // Held to the reader twice, or two readers at one door: one visit.
            var again = db.fetchOne("SELECT 1 FROM subscriptions.visit WHERE card_id = ?::uuid AND door_id = ?::uuid AND refused IS NULL AND at > now() - interval '1 minute' LIMIT 1", c.get(0), door) != null;
            String no = null;
            if (c.get(2).equals("BLOCKED") || c.get(3, Boolean.class)) no = "This card is blocked.";
            else if (s.get(7, Boolean.class)) no = "This is only a test subscription.";
            else if (!List.of("TRIAL", "ACTIVE").contains(s.get(0, String.class))) no = switch (s.get(0, String.class)) { case "PAUSED" -> "The subscription is paused."; case "ENDED" -> "The subscription has ended."; default -> "The subscription has not started yet."; };
            else if (d.get(2, Boolean.class) && !s.get(5, Boolean.class)) no = "The plan " + s.get(4) + " does not include this.";
            else if (d.get(0) != null && (now.compareTo(d.get(0, String.class)) < 0 || now.compareTo(d.get(1, String.class)) >= 0)) no = "Open from " + d.get(0) + " until " + d.get(1) + ".";
            else if (most != null && used >= most && !again) no = "All " + most + " visits of this period are used.";
            if (no != null || !again) db.execute("INSERT INTO subscriptions.visit (company_id, card_id, door_id, refused) VALUES (platform.current_company(), ?::uuid, ?::uuid, ?)", c.get(0), door, no);
            return new Answer(no == null, no, c.get(1, String.class), s.get(4, String.class), no != null || most == null ? null : Math.max(0, most - used - (again ? 0 : 1)), s.get(1, Boolean.class) ? "A payment is late." : null, c.get(0, UUID.class));
        }

        private static final String VISITS = "SELECT c.name, d.name, v.at, v.refused, c.id FROM subscriptions.visit v JOIN subscriptions.card c ON c.id = v.card_id JOIN subscriptions.door d ON d.id = v.door_id WHERE ";

        private List<Visit> visits(String which, UUID id) { return db.resultQuery(VISITS + which + " ORDER BY v.at DESC, v.id DESC LIMIT 20", id).fetch(r -> new Visit(r.get(0, String.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, String.class), r.get(4, UUID.class))); }

        @GetMapping("/api/m/subscriptions/doors/{door}/visits")
        @Transactional(readOnly = true)
        public List<Visit> atDoor(@PathVariable UUID door) {
            Actor.current().require(DOOR_CHECK);
            return visits("v.door_id = ?::uuid", door);
        }

        @GetMapping("/api/m/subscriptions/cards/{card}/visits")
        @Transactional(readOnly = true)
        public List<Visit> ofCard(@PathVariable UUID card) {
            records.get(CARD, card);
            return visits("v.card_id = ?::uuid", card);
        }

        /** The customer shows these on their phone. */
        @GetMapping("/api/open/subscriptions/{token}/cards")
        ResponseEntity<List<Mine>> mine(@PathVariable String token, HttpServletRequest request) {
            throttle.use("subscriptions cards", request.getRemoteAddr(), 300);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(transaction.execute(t -> {
                    if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'subscriptions' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                    return db.resultQuery("SELECT c.name, c.code, c.state = 'ACTIVE' AND s.state IN ('TRIAL', 'ACTIVE') FROM subscriptions.card c JOIN subscriptions.subscription s ON s.id = c.subscription_id WHERE s.id = ?::uuid AND c.archived_at IS NULL ORDER BY c.name", messages.opened(token))
                            .fetch(r -> new Mine(r.get(0, String.class), r.get(1, String.class), r.get(2, Boolean.class)));
                }));
            }
        }
    }
}
