package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.COURSE;
import static com.modulyard.learning.Learning.ENROLMENT;
import static com.modulyard.learning.Learning.OFFER;
import static com.modulyard.learning.Learning.PURCHASE;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.ItemsPaid;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Courses that are sold as an item. Whoever has paid for the item gets them: one person at once, and a buyer of several places, or an
 * organisation, hands them out on a page of their own. Paying again adds time, so a subscription works as a membership.
 */
@Component
class SoldCourses implements Jobs.Handler<ItemsPaid>, Daily {

    private static final int MOST_PLACES = 10_000, LINK_DAYS = 400;

    record Taken(String name) {}
    record Places(String company, String offer, List<String> courses, Integer days, int places, List<Taken> taken) {}
    record Give(String name, String email) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final ObjectProvider<Records> records;
    private final Enrolments enrolments;
    private final OpenLearning open;
    private final Progress progress;
    private final Messages messages;
    private final Notifications notifications;
    private final Company.Current companies;
    private final Jobs jobs;
    private final String webUrl;

    SoldCourses(DSLContext db, TransactionTemplate transaction, ObjectProvider<Records> records, @Lazy Enrolments enrolments, @Lazy OpenLearning open, @Lazy Progress progress, Messages messages, Notifications notifications, Company.Current companies, @Lazy Jobs jobs, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.enrolments = enrolments;
        this.open = open;
        this.progress = progress;
        this.messages = messages;
        this.notifications = notifications;
        this.companies = companies;
        this.jobs = jobs;
        this.webUrl = webUrl;
    }

    // What was paid

    /** Only noted here, so nothing about a course can ever stop a payment. */
    @EventListener
    void paid(ItemsPaid p) {
        if (p.contact() == null) return;
        var items = p.lines().stream().map(ItemsPaid.Line::item).toArray(UUID[]::new);
        if (db.fetchOne("SELECT 1 FROM learning.offer WHERE item_id = ANY(?::uuid[]) UNION ALL SELECT 1 FROM learning.purchase WHERE source_type = ? AND source_id = ?::uuid::text LIMIT 1", items, p.type(), p.source()) != null) jobs.add(kind(), p);
    }

    @Override public String kind() { return "learning.paid"; }
    @Override public Class<ItemsPaid> payloadType() { return ItemsPaid.class; }

    @Override
    public void run(ItemsPaid p) { transaction.executeWithoutResult(s -> Actor.withModuleRights(() -> { take(p); return null; })); }

    private void take(ItemsPaid p) {
        // One after the other for each document.
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('learning paid ' || ?, 0))", p.source().toString());
        var now = new LinkedHashMap<UUID, Integer>();
        for (var l : p.lines()) for (var r : db.fetch("SELECT id FROM learning.offer WHERE item_id = ?::uuid AND active AND archived_at IS NULL", l.item()))
            now.put(r.get(0, UUID.class), l.quantity().setScale(0, RoundingMode.DOWN).min(BigDecimal.valueOf(MOST_PLACES)).intValue());
        var before = new HashMap<UUID, UUID>();
        for (var r : db.fetch("SELECT offer_id, id FROM learning.purchase WHERE source_type = ? AND source_id = ?::uuid::text", p.type(), p.source())) before.put(r.get(0, UUID.class), r.get(1, UUID.class));
        for (var offer : before.keySet()) if (!now.containsKey(offer)) {
            // An offer that is not sold any more takes nothing from those who have paid.
            var line = p.lines().stream().filter(l -> db.fetchOne("SELECT 1 FROM learning.offer WHERE id = ?::uuid AND item_id = ?::uuid LIMIT 1", offer, l.item()) != null).findFirst();
            now.put(offer, line.map(l -> l.quantity().intValue()).orElse(0));
        }
        now.forEach((offer, places) -> {
            var id = before.get(offer);
            if (id == null && places == 0) return;
            if (id == null) id = first(p, offer, places);
            else records.getObject().set(PURCHASE, id, Map.of("places", places, "state", places == 0 ? "ENDED" : "PAID"), places == 0 ? "no longer paid" : "paid for " + places);
            settle(id);
        });
    }

    private UUID first(ItemsPaid p, UUID offer, int places) {
        var about = db.fetchSingle("SELECT o.name, o.owner_id, c.name, c.kind, c.email FROM learning.offer o, contacts.contact c WHERE o.id = ?::uuid AND c.id = ?::uuid", offer, p.contact());
        var id = records.getObject().make(PURCHASE, Map.of("name", about.get(2) + ", " + about.get(0), "offerId", offer, "contactId", p.contact(), "sourceType", p.type(), "sourceId", p.source().toString(), "places", places, "paidOn", p.date(), "state", "PAID"));
        if (about.get(4) == null) {
            if (about.get(1) != null) notifications.send(Notifications.Kind.TASK, List.of(about.get(1, UUID.class)), about.get(2) + " paid for " + about.get(0) + ", but has no email address. Add one, then send the page to hand out places.", PURCHASE, id);
        } else if (places == 1 && about.get(3).equals("PERSON")) {
            db.execute("INSERT INTO learning.seat (company_id, purchase_id, contact_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), id, p.contact());
        } else send(id);
        return id;
    }

    /** A new page to hand out places. Older ones keep working. */
    void send(UUID purchase) {
        var p = db.fetchSingle("SELECT c.name, c.email, o.name, p.places FROM learning.purchase p JOIN contacts.contact c ON c.id = p.contact_id JOIN learning.offer o ON o.id = p.offer_id WHERE p.id = ?::uuid", purchase);
        if (p.get(1) == null) throw Problem.conflict("This buyer has no email address. Add one to the contact first.");
        var token = Tokens.make();
        db.execute("INSERT INTO learning.seat_link (company_id, purchase_id, token_hash, ends_at) VALUES (?::uuid, ?::uuid, ?, now() + make_interval(days => ?))", Actor.current().requireCompany(), purchase, Tokens.hash(token), LINK_DAYS);
        int places = p.get(3, Integer.class);
        messages.mail(p.get(1, String.class), p.get(0, String.class), "Your places: " + p.get(2), "Thank you. You have " + (places == 1 ? "1 place" : places + " places") + " for “" + p.get(2) + "”.\n\nSay who takes " + (places == 1 ? "it" : "them") + ", yourself or somebody else:\n"
                + webUrl + "/open/learning/places/" + token);
    }

    // Who may learn

    /** Gives and ends courses for everybody with a place, as it should be today. */
    private void settle(UUID purchase) {
        var offer = db.fetchSingle("SELECT offer_id FROM learning.purchase WHERE id = ?::uuid", purchase).get(0, UUID.class);
        var people = db.fetch("SELECT contact_id FROM learning.seat WHERE purchase_id = ?::uuid ORDER BY created_at, id", purchase).getValues(0, UUID.class);
        db.execute("UPDATE learning.purchase SET given = least(places, ?::integer) WHERE id = ?::uuid", people.size(), purchase);
        for (var who : people) give(who, courses(offer));
    }

    private List<UUID> courses(UUID offer) { return db.fetch("SELECT course_id FROM learning.offer_course WHERE parent_id = ?::uuid ORDER BY position", offer).getValues(0, UUID.class); }

    private void give(UUID contact, List<UUID> courses) {
        var fresh = new ArrayList<UUID>();
        for (var course : new LinkedHashSet<>(courses)) {
            var id = give(contact, course);
            if (id != null) fresh.add(id);
        }
        if (fresh.isEmpty()) return;
        var first = progress.get(fresh.getFirst());
        var names = fresh.stream().map(e -> "- " + progress.get(e).courseName()).toList();
        messages.tell(first, fresh.size() == 1 ? "Your course: " + first.courseName() : "Your courses", "Thank you. You can start now:\n\n" + String.join("\n", names) + "\n\nOpen it here:");
    }

    /** @param forever whether one payment has no end; @param until the last day that is paid */
    private record Time(boolean forever, LocalDate until) {}

    /** Time that was paid ahead is added to the end, never lost. Null when nothing is paid. Places count in the order they were given. */
    private Time time(UUID contact, UUID course) {
        LocalDate until = null;
        for (var r : db.fetch("""
                SELECT p.paid_on, o.days FROM learning.purchase p JOIN learning.offer o ON o.id = p.offer_id JOIN learning.offer_course c ON c.parent_id = o.id AND c.course_id = ?::uuid
                 WHERE p.state = 'PAID' AND ?::uuid IN (SELECT s.contact_id FROM learning.seat s WHERE s.purchase_id = p.id ORDER BY s.created_at, s.id LIMIT p.places) ORDER BY p.paid_on, p.id""", course, contact)) {
            if (r.get(1) == null) return new Time(true, null);
            var from = until == null || until.isBefore(r.get(0, LocalDate.class)) ? r.get(0, LocalDate.class) : until.plusDays(1);
            until = from.plusDays(r.get(1, Integer.class) - 1);
        }
        return until == null ? null : new Time(false, until);
    }

    /** @return a new enrolment, or null when they have one or get none */
    private UUID give(UUID contact, UUID course) {
        var time = time(contact, course);
        boolean may = time != null && (time.forever() || !time.until().isBefore(companies.get().today()));
        var has = db.fetchOne("SELECT id, state, how FROM learning.enrolment WHERE contact_id = ?::uuid AND course_id = ?::uuid AND archived_at IS NULL ORDER BY state = 'ACTIVE' DESC, how = 'BOUGHT' DESC, id DESC LIMIT 1", contact, course);
        // Somebody we added ourselves keeps the course, whatever happens to a payment.
        if (has != null && !has.get(2).equals("BOUGHT") && has.get(1).equals("ACTIVE")) return null;
        boolean bought = has != null && has.get(2).equals("BOUGHT");
        if (bought) {
            var e = has.get(0, UUID.class);
            db.execute("UPDATE learning.enrolment SET open_until = ?::date WHERE id = ?::uuid", time == null ? null : time.until(), e);
            if (has.get(1).equals("ACTIVE") && !may) enrolments.stop(records.getObject().get(ENROLMENT, e));
            else if (has.get(1).equals("STOPPED") && may) enrolments.again(records.getObject().get(ENROLMENT, e));
            return null;
        }
        if (!may) return null;
        var c = db.fetchSingle("SELECT name, state, owner_id FROM learning.course WHERE id = ?::uuid", course);
        var name = db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", contact).get(0, String.class);
        if (!c.get(1).equals("LIVE")) return null;
        var id = enrolments.bought(course, new Progress.Who(null, contact), name);
        db.execute("UPDATE learning.enrolment SET open_until = ?::date WHERE id = ?::uuid", time.until(), id);
        return id;
    }

    /** Ends what was paid until yesterday, and gives courses that were added or published since. */
    @Override
    public void run(LocalDate today) {
        for (var r : db.fetch("SELECT contact_id, course_id FROM learning.enrolment WHERE how = 'BOUGHT' AND state = 'ACTIVE' AND archived_at IS NULL AND open_until < ?::date", today)) give(r.get(0, UUID.class), List.of(r.get(1, UUID.class)));
        var missing = new LinkedHashMap<UUID, List<UUID>>();
        for (var r : db.fetch("""
                SELECT DISTINCT s.contact_id, c.course_id FROM learning.purchase p JOIN learning.seat s ON s.purchase_id = p.id JOIN learning.offer_course c ON c.parent_id = p.offer_id JOIN learning.course k ON k.id = c.course_id AND k.state = 'LIVE'
                 WHERE p.state = 'PAID' AND NOT EXISTS (SELECT 1 FROM learning.enrolment e WHERE e.contact_id = s.contact_id AND e.course_id = c.course_id AND e.archived_at IS NULL)""")) missing.computeIfAbsent(r.get(0, UUID.class), x -> new ArrayList<>()).add(r.get(1, UUID.class));
        missing.forEach(this::give);
        db.execute("DELETE FROM learning.seat_link WHERE ends_at < now()");
    }

    // The buyer's page

    private UUID purchase(String token) {
        var row = db.fetchOne("SELECT l.purchase_id FROM learning.seat_link l JOIN learning.purchase p ON p.id = l.purchase_id WHERE l.token_hash = ? AND l.ends_at > now() AND p.state = 'PAID' FOR UPDATE OF p", Tokens.hash(token));
        if (row == null) throw Problem.notFound();
        return row.get(0, UUID.class);
    }

    Places places(String token) { return places(purchase(token)); }

    private Places places(UUID id) {
        var p = db.fetchSingle("SELECT o.name, o.days, p.places, o.id FROM learning.purchase p JOIN learning.offer o ON o.id = p.offer_id WHERE p.id = ?::uuid", id);
        return new Places(companies.get().name(), p.get(0, String.class), db.fetch("SELECT c.name FROM learning.offer_course x JOIN learning.course c ON c.id = x.course_id WHERE x.parent_id = ?::uuid ORDER BY x.position", p.get(3)).getValues(0, String.class), p.get(1, Integer.class), p.get(2, Integer.class),
                db.fetch("SELECT coalesce(s.name, c.name) FROM learning.seat s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.purchase_id = ?::uuid ORDER BY s.created_at, s.id", id).map(r -> new Taken(r.get(0, String.class))));
    }

    Places give(String token, Give wish) {
        var id = purchase(token);
        var problems = new LinkedHashMap<String, String>();
        var name = Content.line(wish.name(), 200);
        var email = wish.email() == null ? "" : wish.email().strip();
        if (name == null) problems.put("name", "Enter the name.");
        if (email.length() > 254 || !email.matches("[^\\s@<>,;\"]+@[^\\s@<>,;\"]+\\.[^\\s@<>,;\"]+")) problems.put("email", "Enter a complete email address.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        var p = places(id);
        if (p.taken().size() >= p.places()) throw Problem.conflict("All places are taken.");
        var contact = open.contact(name, email);
        if (db.execute("INSERT INTO learning.seat (company_id, purchase_id, contact_id, name) VALUES (?::uuid, ?::uuid, ?::uuid, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), id, contact, name) == 0) throw Problem.invalidField("email", "This person has a place already.");
        settle(id);
        return places(id);
    }

    @RestController
    @RequestMapping("/api/open/learning/places/{token}")
    static class Web {

        private final SoldCourses sold;
        private final TransactionTemplate transaction;
        private final Settings settings;
        private final Throttle throttle;

        Web(SoldCourses sold, TransactionTemplate transaction, Settings settings, Throttle throttle) {
            this.sold = sold;
            this.transaction = transaction;
            this.settings = settings;
            this.throttle = throttle;
        }

        private ResponseEntity<Places> inside(String token, HttpServletRequest request, Supplier<Places> work) {
            throttle.use("learning places", request.getRemoteAddr(), 200);
            try (var ignored = Actor.enter(Actor.system(Tokens.company(token)))) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Robots-Tag", "noindex").body(transaction.execute(s -> {
                    if (settings.off()) throw Problem.notFound();
                    return work.get();
                }));
            }
        }

        @GetMapping ResponseEntity<Places> show(@PathVariable String token, HttpServletRequest request) { return inside(token, request, () -> sold.places(token)); }
        @PostMapping ResponseEntity<Places> give(@PathVariable String token, @RequestBody Give wish, HttpServletRequest request) { return inside(token, request, () -> sold.give(token, wish)); }
    }

    @Configuration
    static class Types {

        @Bean
        RecordType learningOffer(DSLContext db) {
            return new RecordType(OFFER, "Course for sale", "Courses for sale", "learning.offer", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("itemId", "Sold as this item", Catalogue.ITEM).asRequired(),
                    Field.of("days", "Days it can be used, empty for always", Kind.WHOLE_NUMBER), Field.of("active", "On sale", Kind.YES_NO).startingWith("true"),
                    Field.lines("courses", "Courses", "learning.offer_course", Field.link("courseId", "Course", COURSE).asRequired()))
                    .beforeSave(d -> {
                        if (d.lines("courses").isEmpty()) d.problem("courses", "Add at least one course.");
                        if (d.get("days") instanceof Number n && (n.intValue() < 1 || n.intValue() > 3660)) d.problem("days", "Use between 1 and 3,660 days.");
                        if (db.fetchOne("SELECT 1 FROM learning.offer WHERE item_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.get("itemId"), d.isNew() ? null : d.before().id()) != null) d.problem("itemId", "This item sells other courses already.");
                    });
        }

        @Bean
        RecordType learningPurchase(ObjectProvider<SoldCourses> sold, Access access) {
            return new RecordType(PURCHASE, "Bought course", "Bought courses", "learning.purchase", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("offerId", "What", OFFER).asReadOnly(), Field.link("contactId", "Buyer", Contacts.CONTACT).asReadOnly(),
                    Field.of("places", "Places", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("given", "Given to somebody", Kind.WHOLE_NUMBER).asReadOnly(), Field.of("paidOn", "Paid with a document of", Kind.DATE).asReadOnly(), Field.choice("state", "State", "PAID", "Paid", "ENDED", "Not paid any more").asReadOnly(),
                    Field.text("sourceType", "Kind of document").asReadOnly().hiddenInList(), Field.text("sourceId", "Document").asReadOnly().hiddenInList())
                    .createdBySystem().sortedBy("-createdAt").lockedWhen(r -> Optional.of("This follows the payment of its document.")).beforeArchive(r -> { throw Problem.conflict("Credit the invoice instead, so access ends by itself."); })
                    .action(new Action("send", "Send the page for places", PURCHASE + ".edit", true, r -> r.is("state", "PAID"), r -> { access.edit(PURCHASE, r.id()); sold.getObject().send(r.id()); }));
        }
    }
}
