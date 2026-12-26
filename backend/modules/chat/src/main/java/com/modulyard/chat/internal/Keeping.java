package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** How long messages stay, and the one way to read chats of others: with a reason, the yes of a second person, and a trace. */
@Component
class Keeping implements Daily {

    static final String RULE = "chat.keep_rule";
    static final String HOLD = "chat.hold";
    static final String EVIDENCE = "chat.evidence";
    private static final int AT_ONCE = 5000;
    private static final int OPEN_DAYS = 7;

    private final DSLContext db;
    private final ChatFiles files;
    private final Company.Current companies;
    private final ObjectProvider<Records> records;

    Keeping(DSLContext db, ChatFiles files, Company.Current companies, ObjectProvider<Records> records) {
        this.db = db;
        this.files = files;
        this.companies = companies;
        this.records = records;
    }

    /** The strictest rule counts. What is under a hold stays, for everybody in that chat. */
    @Override
    public void run(LocalDate today) {
        while (true) {
            var old = db.fetch("""
                    SELECT m.id FROM chat.message m JOIN chat.channel c ON c.id = m.channel_id
                     WHERE m.deleted_at IS NULL
                       AND m.created_at < now() - make_interval(days => (SELECT min(k.days) FROM chat.keep_rule k WHERE k.archived_at IS NULL AND k.chats IN ('ALL', c.kind)))
                       AND NOT EXISTS (SELECT 1 FROM chat.hold h WHERE h.archived_at IS NULL AND (h.until IS NULL OR h.until >= ?::date)
                                          AND (h.person_id = m.user_id OR h.person_id IN (SELECT p.user_id FROM chat.member p WHERE p.channel_id = m.channel_id)))
                     ORDER BY m.id LIMIT ?""", today, AT_ONCE).getValues(0, UUID.class);
            if (old.isEmpty()) return;
            var ids = old.toArray(UUID[]::new);
            files.removeOf(ids);
            for (var table : List.of("reaction", "mention", "record_link", "poll")) db.execute("DELETE FROM chat." + table + " WHERE message_id = ANY(?::uuid[])", (Object) ids);
            db.execute("UPDATE chat.message SET text = '', deleted_at = now(), pinned_at = NULL, pinned_by = NULL WHERE id = ANY(?::uuid[])", (Object) ids);
        }
    }

    void ask(Draft d) {
        if (d.isNew()) {
            if (Actor.current().userId() == null) throw Problem.notAllowed("Only a person can ask for this.");
            d.set("state", "ASKED");
            d.set("askedBy", Actor.current().userId());
        }
        if (d.date("fromDate") != null && d.date("toDate") != null && d.date("toDate").isBefore(d.date("fromDate"))) d.problem("toDate", "The end has to be after the start.");
    }

    void agree(Rec r) { decide(r, Map.of("state", "AGREED", "decidedBy", second(r), "openUntil", companies.get().today().plusDays(OPEN_DAYS)), "agreed"); }
    void refuse(Rec r) { decide(r, Map.of("state", "REFUSED", "decidedBy", second(r)), "refused"); }

    private void decide(Rec r, Map<String, Object> values, String done) { records.getObject().set(EVIDENCE, r.id(), values, done); }

    private static UUID second(Rec r) {
        var me = Actor.current().userId();
        if (me == null || me.equals(r.link("askedBy"))) throw Problem.notAllowed("Somebody else has to decide this.");
        if (me.equals(r.link("personId"))) throw Problem.notAllowed("You cannot decide about your own chats.");
        return me;
    }

    /** Everything in the chats this person was in, at the time they were in them. */
    String text(Rec r) {
        var c = companies.get();
        var from = r.date("fromDate").atStartOfDay(c.timeZone()).toOffsetDateTime();
        var to = r.date("toDate").plusDays(1).atStartOfDay(c.timeZone()).toOffsetDateTime();
        var rows = db.resultQuery("""
                SELECT coalesce(c.name, 'Chat of ' || (SELECT string_agg(u.name, ', ' ORDER BY u.name) FROM chat.member x JOIN platform.app_user u ON u.id = x.user_id WHERE x.channel_id = c.id)), c.kind, m.created_at, coalesce((SELECT o.name || ' (bot)' FROM chat.bot o WHERE o.id = m.bot_id), a.name),
                       CASE WHEN m.deleted_at IS NULL THEN m.text ELSE '(deleted)' END, (SELECT string_agg(f.name, ', ' ORDER BY f.name) FROM chat.file f WHERE f.message_id = m.id)
                  FROM chat.message m JOIN chat.channel c ON c.id = m.channel_id JOIN platform.app_user a ON a.id = m.user_id
                 WHERE m.created_at >= ?::timestamptz AND m.created_at < ?::timestamptz
                   AND (m.user_id = ?::uuid AND m.bot_id IS NULL OR EXISTS (SELECT 1 FROM chat.member p WHERE p.channel_id = c.id AND p.user_id = ?::uuid AND p.joined_at <= m.created_at AND (p.left_at IS NULL OR p.left_at >= m.created_at)))
                 ORDER BY 1, c.id, m.seq""", from, to, r.link("personId"), r.link("personId"));
        var head = line("Chat", "Kind", "When", "Who", "Message", "Files");
        return "\uFEFF" + head + rows.fetch(x -> line(x.get(0, String.class), x.get(1, String.class), c.moment(x.get(2, OffsetDateTime.class)), x.get(3, String.class), x.get(4, String.class), x.get(5, String.class))).stream().collect(Collectors.joining());
    }

    /** A cell that starts like a formula gets a mark in front, so a spreadsheet does not run it. */
    private static String line(String... cells) {
        return java.util.Arrays.stream(cells).map(c -> c == null ? "" : c).map(c -> !c.isEmpty() && "=+-@\t\r".indexOf(c.charAt(0)) >= 0 ? "'" + c : c).map(c -> "\"" + c.replace("\"", "\"\"") + "\"").collect(Collectors.joining(",", "", "\r\n"));
    }

    @Configuration(proxyBeanMethods = false)
    static class Types {

        @Bean
        RecordType chatKeepRule() {
            return RecordType.forSetUp(RULE, "How long chats stay", "How long chats stay", "chat.keep_rule", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("chats", "For", "ALL", "All chats", "PUBLIC", "Public channels", "ANNOUNCEMENT", "Announcements", "PRIVATE", "Private channels", "GROUP", "Groups", "DIRECT", "Chats of two people").asRequired().startingWith("ALL"),
                    Field.of("days", "Delete messages after this many days", Kind.WHOLE_NUMBER).asRequired(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList()).beforeSave(d -> {
                        if (d.get("days") instanceof Integer n && (n < 30 || n > 36_500)) d.problem("days", "Enter 30 to 36500 days.");
                    });
        }

        @Bean
        RecordType chatHold() {
            return RecordType.forSetUp(HOLD, "Hold on deleting chats", "Holds on deleting chats", "chat.hold", "name", Field.text("name", "Why").asRequired().searchable(), Field.link("personId", "Person", Field.MEMBER).asRequired(), Field.of("until", "Until, empty until it is archived", Kind.DATE), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList());
        }

        @Bean
        RecordType chatEvidence(ObjectProvider<Keeping> keeping) {
            return RecordType.forSetUp(EVIDENCE, "Request to read chats", "Requests to read chats", "chat.evidence", "name", Field.text("name", "Case").asRequired().searchable(), Field.link("personId", "Chats of", Field.MEMBER).asRequired(), Field.of("fromDate", "First day", Kind.DATE).asRequired(), Field.of("toDate", "Last day", Kind.DATE).asRequired(),
                    Field.of("reason", "Why this is needed", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.choice("state", "State", "ASKED", "Waits for a second person", "AGREED", "Agreed", "REFUSED", "Refused").asReadOnly(), Field.link("askedBy", "Asked by", Field.MEMBER).asReadOnly(), Field.link("decidedBy", "Decided by", Field.MEMBER).asReadOnly(),
                    Field.of("openUntil", "Can be downloaded until", Kind.DATE).asReadOnly()).sortedBy("-createdAt").beforeSave(d -> keeping.getObject().ask(d)).lockedWhen(r -> r.is("state", "ASKED") ? Optional.empty() : Optional.of("This request is decided."))
                    .beforeArchive(r -> { if (!r.is("state", "ASKED")) throw Problem.conflict("A decided request stays, so it is known who read what."); })
                    .action(new Action("agree", "Agree", EVIDENCE + ".edit", true, r -> r.is("state", "ASKED") && !r.archived(), r -> keeping.getObject().agree(r))).action(new Action("refuse", "Refuse", EVIDENCE + ".edit", true, r -> r.is("state", "ASKED") && !r.archived(), r -> keeping.getObject().refuse(r)));
        }
    }

    @RestController
    static class Download {

        private final Keeping keeping;
        private final Records records;
        private final History history;
        private final TransactionTemplate transaction;

        Download(Keeping keeping, Records records, History history, TransactionTemplate transaction) {
            this.keeping = keeping;
            this.records = records;
            this.history = history;
            this.transaction = transaction;
        }

        @GetMapping("/api/chat/evidence/{id}")
        ResponseEntity<byte[]> file(@PathVariable UUID id) {
            var me = Actor.current();
            var asked = transaction.execute(s -> {
                var r = records.get(EVIDENCE, id);
                if (me.keyRole() != null || !r.link("askedBy").equals(me.userId())) throw Problem.notAllowed("Only the person who asked can download it.");
                if (!r.is("state", "AGREED")) throw Problem.conflict("A second person has not agreed to this.");
                if (r.date("openUntil").isBefore(keeping.companies.get().today())) throw Problem.conflict("The time to download it is over. Ask again.");
                history.add(EVIDENCE, id, "chats downloaded");
                return r;
            });
            String text;
            // Not in the transaction above: only the system may read chats somebody is not in.
            try (var ignored = Actor.enter(Actor.system(me.requireCompany()))) {
                text = transaction.execute(s -> keeping.text(asked));
            }
            return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"chats.csv\"").header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store").body(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
