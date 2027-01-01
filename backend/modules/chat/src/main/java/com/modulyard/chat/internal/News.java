package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.StaffFacts;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** News everybody in the company reads, who confirmed it, and the list of colleagues. */
@RestController
@RequestMapping("/api/news")
class News {

    static final String NEWS = "chat.news";
    /** Not a record type. Alerts carry it, and the web app opens the news page for it. */
    static final String STORY = "chat.story";

    record Story(UUID id, String title, String text, OffsetDateTime outAt, String writer, boolean confirm, boolean read, OffsetDateTime confirmedAt) {}
    record Reader(String name, OffsetDateTime readAt, OffsetDateTime confirmedAt) {}
    record Colleague(UUID id, String name, boolean chats, StaffFacts.Facts facts) {}

    private final DSLContext db;
    private final Company.Current companies;
    private final ObjectProvider<StaffFacts> facts;

    News(DSLContext db, Company.Current companies, ObjectProvider<StaffFacts> facts) {
        this.db = db;
        this.companies = companies;
        this.facts = facts;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Story> stories() {
        return db.fetch("""
                SELECT n.id, n.title, n.text, n.out_at, u.name, n.confirm, r.read_at IS NOT NULL, r.confirmed_at FROM chat.news n LEFT JOIN platform.app_user u ON u.id = n.owner_id LEFT JOIN chat.news_reading r ON r.news_id = n.id AND r.person_id = ?::uuid
                 WHERE n.state = 'OUT' AND n.archived_at IS NULL AND (n.until IS NULL OR n.until >= ?::date) ORDER BY n.confirm AND r.confirmed_at IS NULL DESC, n.out_at DESC LIMIT 100""", colleague(), companies.get().today())
                .map(r -> new Story(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class), r.get(4, String.class), r.get(5, Boolean.class), r.get(6, Boolean.class), r.get(7, OffsetDateTime.class)));
    }

    /** The page tells what it showed, so the next visit marks only what is new. */
    @PostMapping("/read")
    @Transactional
    public void read() {
        db.execute("INSERT INTO chat.news_reading (company_id, news_id, person_id) SELECT n.company_id, n.id, ?::uuid FROM chat.news n WHERE n.state = 'OUT' AND n.archived_at IS NULL AND (n.until IS NULL OR n.until >= ?::date) ON CONFLICT DO NOTHING",
                colleague(), companies.get().today());
    }

    @PostMapping("/{id}/confirm")
    @Transactional
    public void confirm(@PathVariable UUID id) {
        var me = colleague();
        if (db.fetchOne("SELECT 1 FROM chat.news WHERE id = ?::uuid AND state = 'OUT' AND confirm AND archived_at IS NULL LIMIT 1", id) == null) throw Problem.notFound();
        db.execute("INSERT INTO chat.news_reading (company_id, news_id, person_id, confirmed_at) VALUES (platform.current_company(), ?::uuid, ?::uuid, now()) ON CONFLICT (company_id, news_id, person_id) DO UPDATE SET confirmed_at = coalesce(chat.news_reading.confirmed_at, now())", id, me);
    }

    /** Everybody who can read it, those who still have to first. */
    @GetMapping("/{id}/readers")
    @Transactional(readOnly = true)
    public List<Reader> readers(@PathVariable UUID id) {
        Actor.current().require(NEWS + ".view");
        if (db.fetchOne("SELECT 1 FROM chat.news WHERE id = ?::uuid LIMIT 1", id) == null) throw Problem.notFound();
        return db.fetch("""
                SELECT u.name, r.read_at, r.confirmed_at FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id LEFT JOIN chat.news_reading r ON r.news_id = ?::uuid AND r.person_id = m.user_id
                 WHERE m.company_id = platform.current_company() AND m.active AND chat.may_use(m.user_id) AND NOT chat.is_guest(m.user_id) ORDER BY r.confirmed_at NULLS FIRST, r.read_at NULLS FIRST, lower(u.name) LIMIT 2000""", id)
                .map(r -> new Reader(r.get(0, String.class), r.get(1, OffsetDateTime.class), r.get(2, OffsetDateTime.class)));
    }

    /** News and the list of colleagues are for the company itself. */
    private UUID colleague() {
        var me = ChatTypes.person().userId();
        if (db.fetchSingle("SELECT chat.is_guest(?::uuid)", me).get(0, Boolean.class)) throw Problem.notAllowed("This is only for people of the company.");
        return me;
    }

    @GetMapping("/colleagues")
    @Transactional(readOnly = true)
    public List<Colleague> colleagues(@RequestParam(defaultValue = "") String search) {
        colleague();
        var known = new HashMap<UUID, StaffFacts.Facts>();
        facts.orderedStream().forEach(f -> known.putAll(f.all()));
        var words = search.strip().toLowerCase();
        return db.fetch("SELECT u.id, u.name, chat.may_use(u.id) FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id WHERE m.company_id = platform.current_company() AND m.active AND NOT chat.is_guest(u.id) ORDER BY lower(u.name), u.id")
                .map(r -> new Colleague(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Boolean.class), known.get(r.get(0, UUID.class)))).stream()
                .filter(c -> words.isEmpty() || said(c).contains(words)).limit(300).toList();
    }

    private static String said(Colleague c) {
        var f = c.facts();
        return (c.name() + (f == null ? "" : " " + f.job() + " " + f.team() + " " + f.place())).toLowerCase();
    }

    @Configuration
    static class Types {

        private final ObjectProvider<Records> records;
        private final DSLContext db;
        private final Notifications notifications;

        Types(ObjectProvider<Records> records, DSLContext db, Notifications notifications) {
            this.records = records;
            this.db = db;
            this.notifications = notifications;
        }

        private void publish(Rec r) {
            records.getObject().set(NEWS, r.id(), Map.of("state", "OUT", "outAt", OffsetDateTime.now(ZoneOffset.UTC)), "published");
            var people = db.fetch("SELECT m.user_id FROM platform.membership m WHERE m.company_id = platform.current_company() AND m.active AND chat.may_use(m.user_id) AND NOT chat.is_guest(m.user_id)").getValues(0, UUID.class);
            boolean confirm = Boolean.TRUE.equals(r.get("confirm"));
            notifications.send(confirm ? Notifications.Kind.TASK : Notifications.Kind.ALERT, people, (confirm ? "Read and confirm: " : "News: ") + r.text("title"), STORY, r.id());
        }

        /** Whoever writes news needs this list. Everybody else reads it on the news page. */
        @Bean
        RecordType chatNews() {
            return new RecordType(NEWS, "News post", "News posts", "chat.news", "title", Field.text("title", "Title").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Draft", "OUT", "Published", "ENDED", "Taken down").startingWith("DRAFT").asReadOnly(),
                    Field.of("text", "Text", Kind.LONG_TEXT).asRequired().hiddenInList(), Field.of("confirm", "Everybody has to confirm that they read it", Kind.YES_NO), Field.of("until", "Show until", Kind.DATE), Field.of("outAt", "Published at", Kind.MOMENT).asReadOnly())
                    .sortedBy("-createdAt").beforeSave(d -> { d.setIfEmpty("state", "DRAFT"); d.setIfEmpty("confirm", false); })
                    // What people confirmed stays as it was.
                    .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("People have read this already. Take it down and write a new one."))
                    .action(new Action("publish", "Publish", NEWS + ".edit", true, r -> r.is("state", "DRAFT"), this::publish))
                    .action(new Action("end", "Take down", NEWS + ".edit", true, r -> r.is("state", "OUT"), r -> records.getObject().set(NEWS, r.id(), Map.of("state", "ENDED"), "taken down")));
        }
    }
}
