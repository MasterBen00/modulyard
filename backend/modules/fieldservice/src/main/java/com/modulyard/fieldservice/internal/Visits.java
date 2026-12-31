package com.modulyard.fieldservice.internal;

import static com.modulyard.fieldservice.FieldService.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A visit from the first call to the signed report. */
@Component
class Visits {

    static final String DESK = "fieldservice.desk.work", WORKING = "fieldservice.visits.work";
    static final List<String> OPEN = List.of("ASKED", "PLANNED", "ON_WAY", "WORKING");

    /** @param outcome how it ended; @param signature a picture, or null; @param next what is still to do, for a visit that needs another one; @param worked minutes, or null for what the clock says */
    record End(String outcome, String found, String advice, String signedBy, String signature, String next, Integer worked) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final Settings settings;
    private final Parts parts;
    private final Planner planner;
    private final ObjectProvider<Notifications> notifications;
    private final Texting texting;
    private final String webUrl;

    Visits(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, Settings settings, Parts parts, Planner planner, ObjectProvider<Notifications> notifications, Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.settings = settings;
        this.parts = parts;
        this.planner = planner;
        this.notifications = notifications;
        this.texting = texting;
        this.webUrl = webUrl;
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    /** A list of words, however the record holds it. */
    static List<String> tags(Object value) { return value instanceof String[] all ? List.of(all) : value instanceof List<?> all ? all.stream().map(String::valueOf).toList() : List.of(); }
    static String blank(String text) { return text == null || text.isBlank() ? null : text.strip(); }
    private LocalDate today() { return companies.get().today(); }
    void set(Rec visit, Map<String, Object> values, String did) { records.getObject().set(VISIT, visit.id(), values, did); }
    /** Two clicks at the same moment come one after the other, and the second sees what the first did. */
    void hold(UUID id) { db.execute("SELECT 1 FROM fieldservice.visit WHERE id = ?::uuid FOR UPDATE", id); }
    Rec visit(UUID id) { return records.getObject().get(VISIT, id); }
    private BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    // ---- what is written down

    /** What was agreed to, or what we may do without asking. Work by the hour was agreed to with its price. */
    static boolean needsYes(Rec visit) {
        var agreed = visit.number("agreed") == null ? BigDecimal.ZERO : visit.number("agreed");
        var most = visit.number("most") == null ? BigDecimal.ZERO : visit.number("most");
        return visit.number("total").subtract(time(visit.lines("lines"))).compareTo(agreed.max(most)) > 0;
    }
    private static BigDecimal time(List<Map<String, Object>> lines) {
        return lines.stream().filter(l -> "TIME".equals(l.get("kind")) && !Boolean.TRUE.equals(l.get("free"))).map(l -> ((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price")).setScale(2, RoundingMode.HALF_UP)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
    /** @return what the customer pays, and what the work is worth */
    private BigDecimal[] sums(List<Map<String, Object>> lines) {
        BigDecimal pays = BigDecimal.ZERO, worth = BigDecimal.ZERO;
        for (var l : lines) {
            var amount = round(((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price")));
            worth = worth.add(amount);
            if (!Boolean.TRUE.equals(l.get("free"))) pays = pays.add(amount);
        }
        return new BigDecimal[] {pays.max(BigDecimal.ZERO), worth.max(BigDecimal.ZERO)};
    }

    void check(Draft d) {
        var id = Places.id(d);
        if (d.isNew()) d.set("number", numbers.next("FSV", today()));
        d.setIfEmpty("priority", "NORMAL");
        d.setIfEmpty("pays", "CUSTOMER");
        if (d.link("siteId") != null) {
            var site = db.fetchSingle("SELECT contact_id FROM fieldservice.site WHERE id = ?::uuid", d.link("siteId"));
            d.setIfEmpty("contactId", site.get(0));
            if (d.link("equipmentId") != null && db.fetchOne("SELECT 1 FROM fieldservice.equipment WHERE id = ?::uuid AND site_id = ?::uuid LIMIT 1", d.link("equipmentId"), d.link("siteId")) == null) d.problem("equipmentId", "This stands at another place.");
            // A plan that pays for other visits too is found by itself.
            if (d.isNew() && d.link("planId") == null && "CUSTOMER".equals(d.text("pays"))) {
                var plan = db.fetchOne("SELECT id FROM fieldservice.plan WHERE site_id = ?::uuid AND state = 'ACTIVE' AND calls_free AND archived_at IS NULL AND (equipment_id IS NULL OR equipment_id = ?::uuid) ORDER BY number LIMIT 1", d.link("siteId"), d.link("equipmentId"));
                if (plan != null) { d.set("planId", plan.get(0)); d.set("pays", "PLAN"); }
            }
        }
        if (d.link("planId") != null && d.link("siteId") != null && db.fetchOne("SELECT 1 FROM fieldservice.plan WHERE id = ?::uuid AND site_id = ?::uuid LIMIT 1", d.link("planId"), d.link("siteId")) == null) d.problem("planId", "This plan is for another place.");
        if ("PLAN".equals(d.text("pays")) && d.link("planId") == null) d.problem("planId", "Choose the plan that pays for it.");
        if (d.link("kindId") != null) {
            var k = db.fetchSingle("SELECT name, minutes, price, item_id, tax_group_id FROM fieldservice.kind WHERE id = ?::uuid", d.link("kindId"));
            d.setIfEmpty("minutes", k.get(1));
            boolean other = !d.isNew() && !d.link("kindId").equals(d.before().link("kindId"));
            if (d.isNew() && d.lines("lines").isEmpty() && k.get(2, BigDecimal.class).signum() > 0) d.set("lines", new ArrayList<>(List.of(with("kind", "WORK", "text", k.get(0), "itemId", k.get(3), "quantity", BigDecimal.ONE, "price", k.get(2), "taxGroupId", k.get(4)))));
            if (d.isNew() && d.lines("checks").isEmpty() || other && d.lines("checks").stream().allMatch(c -> c.get("result") == null))
                d.set("checks", new ArrayList<>(db.fetch("SELECT text, must FROM fieldservice.kind_check WHERE parent_id = ?::uuid ORDER BY position", d.link("kindId")).map(r -> with("text", r.get(0), "must", r.get(1)))));
        }
        for (var c : d.lines("checks")) if (c.get("must") == null) c.put("must", false);
        if (d.get("minutes") instanceof Integer n && (n < 5 || n > 1440)) d.problem("minutes", "Use 5 to 1440.");
        if (d.get("most") != null && d.number("most").signum() < 0) d.problem("most", "Use 0 or more.");
        var state = d.isNew() ? "ASKED" : d.text("state") == null ? d.before().text("state") : d.text("state");
        if (List.of("ASKED", "PLANNED").contains(state)) state = d.link("workerId") != null && d.get("startsAt") != null ? "PLANNED" : "ASKED";
        else if (OPEN.contains(state) && (d.link("workerId") == null || d.get("startsAt") == null)) d.problem(d.link("workerId") == null ? "workerId" : "startsAt", "Somebody is on it already.");
        d.set("state", state);
        boolean moved = d.isNew() || !java.util.Objects.equals(d.link("workerId"), d.before().link("workerId")) || !same(d.get("startsAt"), d.before().get("startsAt")) || !java.util.Objects.equals(d.get("minutes"), d.before().get("minutes"));
        if (state.equals("PLANNED") && moved && d.get("minutes") instanceof Integer n && d.problems().isEmpty()) {
            var clash = planner.clash(id, d.link("workerId"), (OffsetDateTime) d.get("startsAt"), n);
            if (clash != null) d.problem("startsAt", clash);
        }
        lines(d);
    }
    private static boolean same(Object a, Object b) { return a instanceof OffsetDateTime x && b instanceof OffsetDateTime y ? x.isEqual(y) : java.util.Objects.equals(a, b); }
    private void lines(Draft d) {
        var lines = d.lines("lines");
        boolean turned = d.isNew() || !d.before().is("pays", d.text("pays")) || !java.util.Objects.equals(d.before().link("planId"), d.link("planId"));
        var pays = d.text("pays");
        boolean partsFree = "WARRANTY".equals(pays) || "PLAN".equals(pays) && d.link("planId") != null && db.fetchSingle("SELECT parts_free FROM fieldservice.plan WHERE id = ?::uuid", d.link("planId")).get(0, Boolean.class);
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            // New lines and a new payer follow the rule. What somebody chose for a line stays.
            if (l.get("free") == null || turned) l.put("free", !"CUSTOMER".equals(pays) && (!"PART".equals(l.get("kind")) || partsFree));
            if (l.get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            if (l.get("price") == null) l.put("price", l.get("itemId") == null ? BigDecimal.ZERO : db.fetchSingle("SELECT coalesce(sales_price, 0) FROM catalogue.item WHERE id = ?::uuid", l.get("itemId")).get(0, BigDecimal.class));
            if (((BigDecimal) l.get("price")).signum() < 0 && !"OTHER".equals(l.get("kind"))) d.problem("lines." + i + ".price", "Only a line of the kind Other can take something off.");
        }
        if (!d.problems().isEmpty() || lines.stream().anyMatch(l -> l.get("quantity") == null)) return;
        var sums = sums(lines);
        d.set("total", sums[0]);
        d.set("worth", sums[1]);
    }
    void saved(Rec visit) {
        bills.open(VISIT, visit.id(), visit.link("contactId"), visit.text("number"), null);
        db.execute("INSERT INTO fieldservice.page_key (company_id, visit_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), visit.id());
    }
    void checkArchive(Rec visit) { if (OPEN.contains(visit.text("state"))) throw Problem.conflict("Finish the visit first, or cancel it."); }

    // ---- telling people

    void event(UUID visit, String kind, String text, boolean open) {
        db.execute("INSERT INTO fieldservice.event (company_id, visit_id, kind, text, user_id, open) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid, ?)", Actor.current().requireCompany(), visit, kind, text, Actor.current().userId(), open);
    }
    String page(UUID visit) { return webUrl + "/visit/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM fieldservice.page_key WHERE visit_id = ?::uuid", visit).get(0); }
    private org.jooq.Record to(Rec visit) { return db.fetchSingle("SELECT c.name, c.email, coalesce(s.phone, c.phone) FROM fieldservice.site s JOIN contacts.contact c ON c.id = ?::uuid WHERE s.id = ?::uuid", visit.link("contactId"), visit.link("siteId")); }
    void mail(Rec visit, String subject, String text) {
        var to = to(visit);
        if (to.get(1) != null) jobs.add(Email.KIND, new Email(to.get(1, String.class), subject + " (" + visit.text("number") + ")", "Hello " + to.get(0) + ",\n\n" + text + "\n\nSee everything about this visit here:\n" + page(visit.id()) + "\n\n" + companies.get().name()));
    }
    /** A short text to the phone too, for what the customer has to know now. */
    private void text(Rec visit, String text) { if (settings.get().texts()) texting.send(to(visit).get(2, String.class), text + " " + page(visit.id()) + " " + companies.get().name(), "field service " + visit.text("number")); }
    private String worker(Rec visit) { return visit.link("workerId") == null ? null : db.fetchSingle("SELECT name FROM fieldservice.worker WHERE id = ?::uuid", visit.link("workerId")).get(0, String.class); }
    private String kind(Rec visit) { return db.fetchSingle("SELECT name FROM fieldservice.kind WHERE id = ?::uuid", visit.link("kindId")).get(0, String.class); }
    private void tell(Rec visit, String text) {
        var who = db.fetchSingle("SELECT coalesce((SELECT w.person_id FROM fieldservice.worker w WHERE w.id = v.worker_id), v.owner_id) FROM fieldservice.visit v WHERE v.id = ?::uuid", visit.id()).get(0, UUID.class);
        if (who != null && !who.equals(Actor.current().userId())) notifications.getObject().send(Notifications.Kind.ALERT, List.of(who), text, VISIT, visit.id());
    }

    // ---- planning

    /** @param worker or null to take it off the plan */
    void plan(Rec visit, UUID worker, OffsetDateTime at, Integer minutes) {
        if (!List.of("ASKED", "PLANNED").contains(visit.text("state"))) throw Problem.conflict(OPEN.contains(visit.text("state")) ? "Somebody is on it already." : "This visit is over.");
        if (worker != null && at == null) throw Problem.invalidField("startsAt", "Choose the time.");
        int takes = minutes == null ? (Integer) visit.get("minutes") : minutes;
        if (takes < 5 || takes > 1440) throw Problem.invalidField("minutes", "Use 5 to 1440.");
        if (worker != null) {
            // Two people who plan at the same moment wait for each other here.
            db.execute("SELECT 1 FROM fieldservice.worker WHERE id = ?::uuid FOR UPDATE", worker);
            var clash = planner.clash(visit.id(), worker, at, takes);
            if (clash != null) throw Problem.invalidField("startsAt", clash);
        }
        boolean same = java.util.Objects.equals(worker, visit.link("workerId")) && same(at, visit.get("startsAt"));
        set(visit, with("workerId", worker, "startsAt", worker == null ? null : at, "minutes", takes, "state", worker == null ? "ASKED" : "PLANNED"), worker == null ? "taken off the plan" : "planned");
        if (same || worker == null) return;
        db.execute("UPDATE fieldservice.visit SET told_at = NULL WHERE id = ?::uuid", visit.id());
        var now = visit(visit.id());
        event(now.id(), "STEP", "Planned for " + companies.get().moment(at), true);
        tell(now, now.text("number") + " is planned for you: " + companies.get().moment(at) + ".");
        if (settings.get().tellPlanned()) mail(now, "Our visit is planned", worker(now) + " comes to you on " + companies.get().moment(at) + " for: " + kind(now) + ".\n\nWhen this does not suit you, tell us on the page below.");
    }
    void cancel(Rec visit, String why) {
        if (!OPEN.contains(visit.text("state"))) throw Problem.conflict("This visit is over.");
        if (visit.is("state", "WORKING")) throw Problem.conflict("Somebody is at work there. Finish the visit instead.");
        set(visit, with("state", "CANCELLED", "cancelledWhy", blank(why)), "cancelled");
        event(visit.id(), "STEP", "Cancelled" + (blank(why) == null ? "" : ": " + blank(why)), true);
        tell(visit, visit.text("number") + " was cancelled.");
        parts.sync(visit(visit.id()));
    }
    void restore(Rec visit) {
        if (!visit.is("state", "CANCELLED")) throw Problem.conflict("This visit was not cancelled.");
        set(visit, with("state", "ASKED", "workerId", null, "startsAt", null, "cancelledWhy", null), "to be planned again");
        event(visit.id(), "STEP", "It will be planned again", true);
    }

    // ---- the price

    void quote(Rec visit) {
        if (!OPEN.contains(visit.text("state"))) throw Problem.conflict("This visit is over.");
        if (visit.number("total").signum() == 0) throw Problem.invalidField("lines", "Add the work and the parts with their prices first.");
        set(visit, with("quotedAt", OffsetDateTime.now(), "answeredAt", null, "answeredBy", null, "agreed", null), "price sent");
        event(visit.id(), "STEP", "Price sent: " + money(visit.number("total")), true);
        text(visit, "Our work costs " + money(visit.number("total")) + ". May we do it?");
        var hour = hour(visit);
        mail(visit, "The price for our work", (blank(visit.text("found")) == null ? "" : visit.text("found") + "\n\n") + "It costs " + money(visit.number("total")) + (hour == null ? "" : ", and " + money(hour) + " for each hour of work") + ".\n\nPlease tell us on the page below whether we may do it.");
    }
    /** The price for an hour that the customer pays, or null. */
    BigDecimal hour(Rec visit) { return visit.is("pays", "CUSTOMER") ? db.fetchSingle("SELECT hour_price FROM fieldservice.kind WHERE id = ?::uuid", visit.link("kindId")).get(0, BigDecimal.class) : null; }
    void yes(Rec visit, String by) {
        if (!OPEN.contains(visit.text("state"))) throw Problem.conflict("This visit is over.");
        set(visit, with("agreed", visit.number("total"), "answeredAt", OffsetDateTime.now(), "answeredBy", by), "the customer said yes to " + companies.get().money(visit.number("total")));
        event(visit.id(), "STEP", "Agreed to " + money(visit.number("total")), true);
        tell(visit, by + " said yes to " + money(visit.number("total")) + " for " + visit.text("number") + ".");
    }
    void no(Rec visit, String why, String by) {
        if (!OPEN.contains(visit.text("state"))) throw Problem.conflict("This visit is over.");
        set(visit, with("answeredAt", OffsetDateTime.now(), "answeredBy", by, "agreed", null, "quotedAt", null), "the customer said no" + (blank(why) == null ? "" : ": " + blank(why)));
        event(visit.id(), "STEP", "The price was refused", true);
        if (blank(why) != null) event(visit.id(), "FROM", blank(why), true);
        tell(visit, by + " said no to the price of " + visit.text("number") + ".");
    }

    // ---- at the customer

    /** Only whoever goes there, or the desk. */
    private void mine(Rec visit) {
        if (visit.link("workerId") == null) throw Problem.conflict("Plan the visit first.");
        if (!Actor.current().can(DESK) && db.fetchOne("SELECT 1 FROM fieldservice.worker WHERE id = ?::uuid AND person_id = ?::uuid LIMIT 1", visit.link("workerId"), Actor.current().userId()) == null) throw Problem.notAllowed("Somebody else goes there.");
    }
    void way(Rec visit, Integer minutes) {
        mine(visit);
        if (!visit.is("state", "PLANNED")) throw Problem.conflict("This visit is not waiting to begin.");
        if (minutes != null && (minutes < 1 || minutes > 600)) throw Problem.invalidField("minutes", "Use 1 to 600.");
        free(visit);
        set(visit, with("state", "ON_WAY", "wayAt", OffsetDateTime.now()), "on the way");
        event(visit.id(), "STEP", worker(visit) + " is on the way" + (minutes == null ? "" : ", there in about " + minutes + " minutes"), true);
        if (!settings.get().tellWay()) return;
        var words = worker(visit) + " is on the way to you" + (minutes == null ? "." : " and arrives in about " + minutes + " minutes.");
        text(visit, words);
        mail(visit, "We are on the way", words);
    }
    void arrive(Rec visit) {
        mine(visit);
        if (!List.of("PLANNED", "ON_WAY").contains(visit.text("state"))) throw Problem.conflict("This visit is not waiting to begin.");
        free(visit);
        set(visit, with("state", "WORKING", "arrivedAt", OffsetDateTime.now(), "pauseMinutes", 0), "began");
        event(visit.id(), "STEP", worker(visit) + " is there", true);
    }
    /** Nobody is at two places. */
    private void free(Rec visit) {
        db.execute("SELECT 1 FROM fieldservice.worker WHERE id = ?::uuid FOR UPDATE", visit.link("workerId"));
        var other = db.fetchOne("SELECT number FROM fieldservice.visit WHERE worker_id = ?::uuid AND state IN ('ON_WAY', 'WORKING') AND id <> ?::uuid AND archived_at IS NULL LIMIT 1", visit.link("workerId"), visit.id());
        if (other != null) throw Problem.conflict("Finish " + other.get(0) + " first.");
    }
    /** Minutes that do not count, such as a break or a trip for a part. */
    void pause(Rec visit, int minutes) {
        mine(visit);
        if (!visit.is("state", "WORKING")) throw Problem.conflict("The work has not begun.");
        if (minutes < 0 || minutes > clock(visit)) throw Problem.invalidField("minutes", "Use 0 or more, and not more than the time since the start.");
        set(visit, with("pauseMinutes", minutes), "pause of " + minutes + " minutes");
    }
    static int clock(Rec visit) { return visit.get("arrivedAt") == null ? 0 : (int) Duration.between((OffsetDateTime) visit.get("arrivedAt"), visit.get("doneAt") == null ? OffsetDateTime.now() : (OffsetDateTime) visit.get("doneAt")).toMinutes(); }

    /** @return the visit that comes after this one, or null */
    UUID finish(Rec visit, End e) {
        mine(visit);
        boolean nobody = "NOBODY".equals(e.outcome());
        if (!visit.is("state", "WORKING") && !(nobody && List.of("PLANNED", "ON_WAY").contains(visit.text("state")))) throw Problem.conflict("Begin the work first.");
        if (e.outcome() == null || !List.of("FIXED", "AGAIN", "NOT_FIXED", "NOBODY").contains(e.outcome())) throw Problem.invalidField("outcome", "Choose how it ended.");
        if (blank(e.found()) == null && blank(visit.text("found")) == null && !nobody) throw Problem.invalidField("found", "Write what you did. The customer reads it.");
        if (e.outcome().equals("AGAIN") && blank(e.next()) == null) throw Problem.invalidField("next", "Write what is still to do.");
        if (e.outcome().equals("FIXED")) {
            var open = visit.lines("checks").stream().filter(c -> Boolean.TRUE.equals(c.get("must")) && c.get("result") == null).map(c -> (String) c.get("text")).toList();
            if (!open.isEmpty()) throw Problem.conflict("Answer this first: " + String.join(", ", open) + ".");
            if (settings.get().signature() && blank(e.signature()) == null && blank(visit.text("signedBy")) == null) throw Problem.invalidField("signature", "The customer has to sign.");
        }
        if (!nobody && needsYes(visit)) throw Problem.conflict("The customer has not agreed to this price yet. Show or send the price, or write down that they said yes.");
        int worked = nobody ? 0 : e.worked() != null ? e.worked() : Math.max(0, clock(visit) - (visit.get("pauseMinutes") instanceof Integer n ? n : 0));
        if (worked < 0 || worked > 1440) throw Problem.invalidField("worked", "Use 0 to 1440.");
        // Nobody pays for a visit where nobody was. A fee can be charged by hand.
        var lines = new ArrayList<Map<String, Object>>();
        if (!nobody) for (var l : visit.lines("lines")) if (!"TIME".equals(l.get("kind"))) lines.add(new HashMap<>(l));
        var k = db.fetchSingle("SELECT hour_price, item_id, tax_group_id FROM fieldservice.kind WHERE id = ?::uuid", visit.link("kindId"));
        if (!nobody && k.get(0) != null && worked > 0) {
            int step = settings.get().roundMinutes();
            var hours = new BigDecimal((worked + step - 1) / step * step).divide(new BigDecimal(60), 4, RoundingMode.HALF_UP).stripTrailingZeros();
            lines.add(with("kind", "TIME", "text", "Work, hours", "itemId", k.get(1), "quantity", hours, "price", k.get(0), "taxGroupId", k.get(2), "free", !visit.is("pays", "CUSTOMER")));
        }
        var sums = sums(lines);
        int days = settings.get().warrantyDays();
        var values = with("state", "DONE", "outcome", e.outcome(), "doneAt", OffsetDateTime.now(), "worked", worked, "lines", lines, "total", sums[0], "worth", sums[1], "warrantyUntil", e.outcome().equals("FIXED") && days > 0 ? today().plusDays(days) : null);
        if (blank(e.found()) != null) values.put("found", blank(e.found()));
        if (blank(e.advice()) != null) values.put("advice", blank(e.advice()));
        if (blank(e.signedBy()) != null) values.put("signedBy", blank(e.signedBy()));
        set(visit, values, "done");
        var now = visit(visit.id());
        parts.sync(now);
        charge(now);
        if (now.link("equipmentId") != null && !nobody) records.getObject().set(EQUIPMENT, now.link("equipmentId"), with("servicedOn", today()), "visited with " + now.text("number"));
        event(now.id(), "STEP", nobody ? "We were there, and nobody opened" : e.outcome().equals("AGAIN") ? "Done for today. We come again" : e.outcome().equals("FIXED") ? "Finished" : "It could not be done", true);
        UUID next = null;
        if (e.outcome().equals("AGAIN") || nobody) next = again(now, nobody ? now.text("problem") : blank(e.next()), false);
        if (settings.get().billDone() && sums[0].signum() > 0) bill(now);
        mail(now, nobody ? "We missed you" : "Our report", nobody ? "we were at your door, and nobody was there. Please tell us when we can come again." : now.text("found") + (blank(now.text("advice")) == null ? "" : "\n\nOur advice: " + now.text("advice")) + (sums[0].signum() == 0 ? "" : "\n\nPrice: " + money(sums[0]) + "."));
        return next;
    }
    UUID bill(Rec visit) { return bills.charges(VISIT, visit.id()).stream().anyMatch(c -> c.invoice() == null && !c.undone() && !c.undoes()) ? Actor.withModuleRights(() -> bills.invoice(VISIT, visit)) : null; }
    private void charge(Rec visit) {
        var wanted = new ArrayList<Charge>();
        var on = ((OffsetDateTime) visit.get("doneAt")).atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        int n = 0;
        for (var l : visit.lines("lines")) {
            n++;
            if (Boolean.TRUE.equals(l.get("free")) || ((BigDecimal) l.get("price")).signum() == 0) continue;
            wanted.add(Charge.of("line:" + n, (String) l.get("text"), on, (BigDecimal) l.get("price")).times((BigDecimal) l.get("quantity")).item((UUID) l.get("itemId")).tax((UUID) l.get("taxGroupId")));
        }
        bills.sync(VISIT, visit.id(), "line:", wanted, "the visit changed");
    }
    void reopen(Rec visit) {
        if (!visit.is("state", "DONE")) throw Problem.conflict("This visit is not done.");
        if (visit.is("outcome", "NOBODY")) throw Problem.conflict("Nobody was there. A new visit waits to be planned already.");
        free(visit);
        bills.undoAll(VISIT, visit.id(), "line:", "opened again");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : visit.lines("lines")) if (!"TIME".equals(l.get("kind"))) lines.add(new HashMap<>(l));
        var sums = sums(lines);
        set(visit, with("state", "WORKING", "outcome", null, "doneAt", null, "worked", null, "warrantyUntil", null, "lines", lines, "total", sums[0], "worth", sums[1]), "opened again");
        event(visit.id(), "STEP", "We work on it again", true);
    }
    /** A new visit after this one. When the same fault is back in time, our warranty pays. */
    UUID again(Rec visit, String problem, boolean fault) {
        boolean ours = fault && visit.date("warrantyUntil") != null && !today().isAfter(visit.date("warrantyUntil"));
        // The price of coming is paid once.
        var values = with("contactId", visit.link("contactId"), "siteId", visit.link("siteId"), "equipmentId", visit.link("equipmentId"), "kindId", visit.link("kindId"), "againId", visit.id(), "planId", visit.link("planId"), "pays", ours ? "WARRANTY" : visit.text("pays"), "priority", ours ? "SOON" : "NORMAL", "problem", problem,
                "lines", List.of(with("kind", "WORK", "text", "Visit after " + visit.text("number"), "quantity", BigDecimal.ONE, "price", BigDecimal.ZERO)));
        // Whoever was there may not be allowed to write new visits, and this one is needed.
        var id = Actor.withModuleRights(() -> records.getObject().make(VISIT, values));
        event(id, "STEP", "We come again after " + visit.text("number"), true);
        return id;
    }

    // ---- words

    void say(Rec visit, String text, boolean open) {
        var words = blank(text);
        if (words == null || words.length() > 4000) throw Problem.invalidField("text", "Write something, at most 4000 characters.");
        event(visit.id(), open ? "TO" : "NOTE", words, open);
        seen(visit.id());
        if (open) mail(visit, "A message about our visit", words);
    }
    void heard(Rec visit, String text) {
        var words = blank(text);
        if (words == null || words.length() > 4000) throw Problem.invalidField("text", "Write something, at most 4000 characters.");
        event(visit.id(), "FROM", words, true);
        tell(visit, "A message from the customer of " + visit.text("number") + ".");
    }
    void seen(UUID visit) { db.execute("UPDATE fieldservice.event SET seen_at = now() WHERE visit_id = ?::uuid AND kind = 'FROM' AND seen_at IS NULL", visit); }

    // ---- every morning

    /** A word the day before. */
    void daily(LocalDate today) {
        if (!settings.get().tellDayBefore()) return;
        var from = planner.at(today.plusDays(1), java.time.LocalTime.MIN);
        for (var id : db.fetch("SELECT id FROM fieldservice.visit WHERE state = 'PLANNED' AND archived_at IS NULL AND told_at IS NULL AND starts_at >= ?::timestamptz AND starts_at < ?::timestamptz", from, from.plusDays(1)).getValues(0, UUID.class)) {
            var visit = visit(id);
            var words = "Tomorrow we come to you: " + companies.get().moment((OffsetDateTime) visit.get("startsAt")) + ", " + worker(visit) + ".";
            text(visit, words);
            mail(visit, "Tomorrow we come to you", words);
            db.execute("UPDATE fieldservice.visit SET told_at = now() WHERE id = ?::uuid", id);
        }
    }
}
