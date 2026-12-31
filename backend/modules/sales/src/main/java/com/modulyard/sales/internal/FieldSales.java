package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sellers on the road. A round says which customers to visit on which day, and the phone takes their orders, also without a connection. */
@Configuration
class FieldSales {

    private static final String[] DAYS = {"MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday"};
    private static final Set<String> RESULTS = Set.of("ORDER", "NO_ORDER", "CLOSED", "NOT_THERE");
    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);

    private record Round(UUID id, String name, UUID member, DayOfWeek day, int every, LocalDate starts, LocalDate ends) {
        boolean on(LocalDate date) {
            if (date.getDayOfWeek() != day || date.isBefore(starts) || ends != null && date.isAfter(ends)) return false;
            var monday = TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY);
            return ChronoUnit.WEEKS.between(starts.with(monday), date.with(monday)) % every == 0;
        }
    }

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Prices prices;

    FieldSales(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Prices prices) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.prices = prices;
    }

    @Bean
    static PersonalData salesVisitData() {
        return new PersonalData(PersonalData.Place.of("Visits by sellers", "sales.visit").where("t.contact_id = who.contact").erase("name = 'Erased'", "note"));
    }

    @Bean
    RecordType salesRound() {
        return RecordType.forSetUp(ROUND, "Round", "Rounds", "sales.round", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("memberId", "Who goes", Field.MEMBER).asRequired(), Field.choice("weekday", "Day", DAYS).asRequired(),
                Field.of("everyWeeks", "Every how many weeks", Kind.WHOLE_NUMBER).startingWith("1"), Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Until", Kind.DATE).hiddenInList(),
                Field.lines("stops", "Customers, in the order of the visits", "sales.round_stop", Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.text("note", "What to know")))
                .beforeSave(this::checkRound);
    }

    private void checkRound(Draft d) {
        d.setIfEmpty("everyWeeks", 1);
        d.setIfEmpty("startsOn", companies.get().today());
        if (d.get("everyWeeks") instanceof Integer n && (n < 1 || n > 12)) d.problem("everyWeeks", "Enter 1 to 12.");
        if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before the first day.");
        var seen = new HashSet<Object>();
        for (int i = 0; i < d.lines("stops").size(); i++) if (d.lines("stops").get(i).get("contactId") != null && !seen.add(d.lines("stops").get(i).get("contactId"))) d.problem("stops." + i + ".contactId", "This customer is in the round already.");
        if (d.get("memberId") != null) d.set("ownerId", d.get("memberId"));
    }

    @Bean
    RecordType salesVisit() {
        return new RecordType(VISIT, "Visit by a seller", "Visits by sellers", "sales.visit", "name", Field.text("name", "Name").asReadOnly().hiddenInList(), Field.of("date", "Date", Kind.DATE).startingWith("TODAY"), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(),
                Field.link("memberId", "Who went", Field.MEMBER), Field.choice("result", "What came of it", "ORDER", "Order", "NO_ORDER", "No order", "CLOSED", "Closed", "NOT_THERE", "Nobody there").asRequired(), Field.of("note", "Note", Kind.LONG_TEXT).searchable(),
                Field.link("orderId", "Order", ORDER), Field.link("roundId", "Round", ROUND).asReadOnly().hiddenInList(), Field.of("at", "At", Kind.MOMENT).asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(d -> {
                    d.setIfEmpty("date", companies.get().today());
                    d.setIfEmpty("at", OffsetDateTime.now());
                    d.setIfEmpty("memberId", Actor.current().userId());
                    if (d.get("memberId") == null) d.problem("memberId", "Choose who went.");
                    if (d.get("orderId") != null && !"ORDER".equals(d.text("result"))) d.problem("result", "There is an order, so this must be Order.");
                    if (!d.problems().isEmpty() || d.get("contactId") == null) return;
                    if (d.date("date").isAfter(companies.get().today())) d.problem("date", "Write a visit down after it was made. Plan visits with a round.");
                    d.set("ownerId", d.get("memberId"));
                    d.set("name", db.fetchSingle("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId")).get(0, String.class) + ", " + companies.get().date(d.date("date")));
                });
    }

    private List<Round> rounds(UUID member) {
        return db.resultQuery("SELECT id, name, member_id, weekday, every_weeks, starts_on, ends_on FROM sales.round WHERE archived_at IS NULL AND (?::uuid IS NULL OR member_id = ?::uuid) ORDER BY name, id", member, member)
                .fetch(r -> new Round(r.get(0, UUID.class), r.get(1, String.class), r.get(2, UUID.class), DayOfWeek.valueOf(r.get(3, String.class)), r.get(4, Integer.class), r.get(5, LocalDate.class), r.get(6, LocalDate.class)));
    }

    @Bean
    Report salesRounds() {
        return new Report("sales.rounds", "Rounds of sellers", "How many planned visits were made, and what they brought. The value is that of orders that were not cancelled, before tax.", SalesTypes.REPORTS, List.of(FROM, TO), a -> {
            LocalDate from = a.date("from"), to = a.date("to").isAfter(companies.get().today()) ? companies.get().today() : a.date("to");
            var planned = new HashMap<UUID, Integer>();
            for (var round : rounds(null)) {
                int stops = db.fetchSingle("SELECT count(*) FROM sales.round_stop WHERE parent_id = ?::uuid", round.id()).get(0, Integer.class);
                for (var day = from; !day.isAfter(to); day = day.plusDays(1)) if (round.on(day)) planned.merge(round.member(), stops, Integer::sum);
            }
            var sheet = sheet(text("Seller"), number("Planned visits"), number("Planned and made"), number("All visits"), number("Orders"), number("Orders per 100 visits"), money("Worth"));
            BigDecimal worth = BigDecimal.ZERO;
            long all = 0, orders = 0;
            for (var r : db.fetch("""
                    SELECT u.id, u.name, count(v.id) FILTER (WHERE v.round_id IS NOT NULL), count(v.id), count(v.id) FILTER (WHERE v.result = 'ORDER'), coalesce(sum(o.net) FILTER (WHERE o.state <> 'CANCELLED'), 0)
                      FROM platform.app_user u LEFT JOIN sales.visit v ON v.member_id = u.id AND v.archived_at IS NULL AND v.date BETWEEN ?::date AND ?::date LEFT JOIN sales.sales_order o ON o.id = v.order_id
                     WHERE v.id IS NOT NULL OR u.id = ANY(?::uuid[]) GROUP BY u.id, u.name ORDER BY 6 DESC, u.name""", from, to, planned.keySet().toArray(UUID[]::new))) {
                long made = r.get(3, Long.class), sold = r.get(4, Long.class);
                sheet.row(0, null, r.get(1), BigDecimal.valueOf(planned.getOrDefault(r.get(0, UUID.class), 0)), BigDecimal.valueOf(r.get(2, Long.class)), BigDecimal.valueOf(made), BigDecimal.valueOf(sold),
                        made == 0 ? null : BigDecimal.valueOf(100 * sold).divide(BigDecimal.valueOf(made), 0, RoundingMode.HALF_UP), r.get(5));
                worth = worth.add(r.get(5, BigDecimal.class));
                all += made;
                orders += sold;
            }
            sheet.note("Planned visits follow the rounds as they are now.");
            sheet.total("Total", BigDecimal.valueOf(planned.values().stream().mapToInt(Integer::intValue).sum()), null, BigDecimal.valueOf(all), BigDecimal.valueOf(orders), null, worth);
            return sheet.done();
        });
    }

    record Line(UUID itemId, BigDecimal quantity) {}
    /** @param usual what this customer ordered last; @param last the day of that order */
    record Customer(UUID id, String name, String address, String phone, LocalDate last, List<Usual> usual) {}
    /** @param price what this customer pays today, or null when nobody set a price */
    record Usual(UUID itemId, BigDecimal quantity, BigDecimal price) {}
    record Stop(UUID contactId, UUID roundId, String note) {}
    record Day(LocalDate date, List<Stop> stops) {}
    record Item(UUID id, String name, String code, String unit, BigDecimal price) {}
    record Done(UUID key, UUID contactId, String result, String order) {}
    record Phone(String company, LocalDate today, List<Day> days, List<Customer> customers, List<Item> items, List<Done> done) {}
    /** @param key made by the phone, so the same visit never counts twice */
    record Made(UUID key, UUID contactId, UUID roundId, OffsetDateTime at, String result, String note, List<Line> lines) {}

    private Phone phone(UUID me) {
        var c = companies.get();
        var today = c.today();
        var mine = rounds(me);
        var days = new ArrayList<Day>();
        var known = new HashSet<UUID>();
        for (int i = 0; i < 7; i++) {
            var day = today.plusDays(i);
            var stops = new ArrayList<Stop>();
            for (var round : mine) if (round.on(day)) stops.addAll(db.resultQuery("SELECT s.contact_id, s.note FROM sales.round_stop s JOIN contacts.contact c ON c.id = s.contact_id WHERE s.parent_id = ?::uuid AND c.archived_at IS NULL ORDER BY s.position", round.id()).fetch(r -> new Stop(r.get(0, UUID.class), round.id(), r.get(1, String.class))));
            stops.forEach(s -> known.add(s.contactId()));
            days.add(new Day(day, stops));
        }
        var customers = db.resultQuery("""
                SELECT c.id, c.name, concat_ws(', ', nullif(a.line1, ''), nullif(a.line2, ''), nullif(concat_ws(' ', a.postcode, a.city), '')), c.phone, o.id, o.date
                  FROM contacts.contact c LEFT JOIN LATERAL (SELECT * FROM contacts.address a WHERE a.parent_id = c.id ORDER BY a.purpose = 'DELIVERY' DESC, a.position LIMIT 1) a ON true
                  LEFT JOIN LATERAL (SELECT id, date FROM sales.sales_order o WHERE o.contact_id = c.id AND o.state <> 'CANCELLED' AND o.archived_at IS NULL ORDER BY o.date DESC, o.id DESC LIMIT 1) o ON true
                 WHERE c.id = ANY(?::uuid[]) ORDER BY c.name, c.id""", (Object) known.toArray(UUID[]::new)).fetch(r -> new Customer(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(5, LocalDate.class), usual(r.get(4, UUID.class), r.get(0, UUID.class), today)));
        return new Phone(c.name(), today, days, customers,
                db.resultQuery("SELECT i.id, i.name, i.code, u.symbol, i.sales_price FROM catalogue.item i JOIN catalogue.unit u ON u.id = i.unit_id WHERE i.archived_at IS NULL AND i.state = 'ACTIVE' ORDER BY lower(i.name), i.id LIMIT 3000").fetch(r -> new Item(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class))),
                db.resultQuery("SELECT coalesce(v.phone_key, v.id), v.contact_id, v.result, CASE WHEN o.state <> 'DRAFT' THEN o.number END FROM sales.visit v LEFT JOIN sales.sales_order o ON o.id = v.order_id WHERE v.member_id = ?::uuid AND v.date = ?::date AND v.archived_at IS NULL ORDER BY v.at", me, today)
                        .fetch(r -> new Done(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, String.class))));
    }

    private List<Usual> usual(UUID order, UUID contact, LocalDate today) {
        if (order == null) return List.of();
        return db.resultQuery("SELECT l.item_id, l.quantity FROM sales.sales_order_line l JOIN catalogue.item i ON i.id = l.item_id WHERE l.parent_id = ?::uuid AND i.state = 'ACTIVE' AND i.archived_at IS NULL AND (l.unit_id IS NULL OR l.unit_id = i.unit_id) ORDER BY l.position", order).fetch(r -> {
            var found = prices.find(new Prices.Ask(r.get(0, UUID.class), null, r.get(1, BigDecimal.class), contact, null, today));
            return new Usual(r.get(0, UUID.class), r.get(1, BigDecimal.class), found == null ? null : found.amount());
        });
    }

    private void made(Made m) {
        var me = Actor.current().userId();
        if (m.key() == null || m.contactId() == null || m.result() == null || !RESULTS.contains(m.result())) throw Problem.invalid("Say what came of the visit.");
        db.execute("SELECT pg_advisory_xact_lock(hashtextextended('sales visit ' || ?, 0))", me.toString());
        if (db.fetchOne("SELECT 1 FROM sales.visit WHERE member_id = ?::uuid AND phone_key = ?::uuid LIMIT 1", me, m.key()) != null) return;
        var c = companies.get();
        var now = OffsetDateTime.now();
        var at = m.at() == null || m.at().isAfter(now) ? now : m.at();
        var date = at.atZoneSameInstant(c.timeZone()).toLocalDate();
        if (m.note() != null && m.note().length() > 2000) throw Problem.invalidField("note", "Use at most 2,000 characters.");
        var note = m.note() == null || m.note().isBlank() ? null : m.note().strip();
        // Without the right to see every contact, only the customers of their own rounds.
        if (db.fetchOne("SELECT 1 FROM sales.round_stop s JOIN sales.round r ON r.id = s.parent_id WHERE r.member_id = ?::uuid AND s.contact_id = ?::uuid LIMIT 1", me, m.contactId()) == null) records.getObject().get(Contacts.CONTACT, m.contactId());
        if (m.roundId() != null && db.fetchOne("SELECT 1 FROM sales.round WHERE id = ?::uuid AND member_id = ?::uuid LIMIT 1", m.roundId(), me) == null) throw Problem.conflict("This round is not yours any more.");
        UUID order = null;
        if (m.result().equals("ORDER")) {
            Actor.current().require(ORDER + ".create");
            if (m.lines() == null || m.lines().isEmpty() || m.lines().size() > 500) throw Problem.invalid("Choose what they order.");
            var lines = new ArrayList<Map<String, Object>>();
            for (var l : m.lines()) {
                if (l.itemId() == null || l.quantity() == null || l.quantity().signum() <= 0) throw Problem.invalid("Each item needs a quantity above 0.");
                lines.add(Map.of("itemId", l.itemId(), "quantity", l.quantity()));
            }
            var values = new HashMap<String, Object>(Map.of("contactId", m.contactId(), "date", date, "lines", lines, "ownerId", me));
            values.put("note", note);
            // Prices are found here, by the same rules as everywhere. The phone only shows what it knew.
            order = Actor.withModuleRights(() -> records.getObject().make(ORDER, values));
        }
        var visit = new HashMap<String, Object>(Map.of("contactId", m.contactId(), "memberId", me, "date", date, "at", at, "result", m.result()));
        visit.put("note", note);
        visit.put("orderId", order);
        visit.put("roundId", m.roundId());
        var id = Actor.withModuleRights(() -> records.getObject().make(VISIT, visit));
        db.execute("UPDATE sales.visit SET phone_key = ?::uuid WHERE id = ?::uuid", m.key(), id);
    }

    @RestController
    @RequestMapping("/api/sales/phone")
    static class Web {

        private final FieldSales field;

        Web(FieldSales field) { this.field = field; }

        @GetMapping
        @Transactional(readOnly = true)
        public Phone phone() {
            Actor.current().require(VISIT + ".create");
            return field.phone(Actor.current().userId());
        }

        @PostMapping
        @Transactional
        public void made(@RequestBody Made made) {
            Actor.current().require(VISIT + ".create");
            field.made(made);
        }
    }
}
