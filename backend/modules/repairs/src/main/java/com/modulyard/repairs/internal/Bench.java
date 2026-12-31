package com.modulyard.repairs.internal;

import static com.modulyard.repairs.Repairs.*;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Notifications;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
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

/** A repair from the counter to the workbench and back. */
@Component
class Bench {

    static final String DESK = "repairs.desk.work", WORKING = "repairs.bench.work";
    private static final String FEE = "Looking at it and working out the price";
    /** Here in the shop and not finished. */
    static final List<String> ACTIVE = List.of("RECEIVED", "CHECKING", "QUOTED", "AGREED", "PARTS", "WORKING", "TESTING");
    static final List<String> OVER = List.of("RETURNED", "CANCELLED");
    private static final Map<String, String> SAYS = Map.of("RECEIVED", "It is in our shop", "CHECKING", "We look at it now", "AGREED", "It waits for its turn", "PARTS", "We wait for parts", "WORKING", "We repair it now", "TESTING", "We test it");

    /** @param invoice whether an invoice is started; @param serviced the day of the next service moves on */
    record Back(String to, String signature, boolean invoice, boolean serviced, boolean unpaid) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final Settings settings;
    private final Parts parts;
    private final ObjectProvider<Notifications> notifications;
    private final String webUrl;

    private final com.modulyard.platform.connections.Texting texting;

    Bench(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, Settings settings, Parts parts, ObjectProvider<Notifications> notifications, com.modulyard.platform.connections.Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.texting = texting;
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.settings = settings;
        this.parts = parts;
        this.notifications = notifications;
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
    void set(Rec job, Map<String, Object> values, String did) { records.getObject().set(JOB, job.id(), values, did); }
    Rec job(UUID id) { return records.getObject().get(JOB, id); }
    private BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }

    // ---- what is written down

    private BigDecimal amount(Map<String, Object> line) { return round(((BigDecimal) line.get("quantity")).multiply((BigDecimal) line.get("price"))); }
    /** @return what the customer pays, and what the work is worth with what the warranty pays */
    private BigDecimal[] sums(List<Map<String, Object>> lines) {
        BigDecimal pays = BigDecimal.ZERO, worth = BigDecimal.ZERO;
        for (var l : lines) {
            if (!Parts.counts(l)) continue;
            worth = worth.add(amount(l));
            if (!Boolean.TRUE.equals(l.get("free"))) pays = pays.add(amount(l));
        }
        return new BigDecimal[] {pays.max(BigDecimal.ZERO), worth.max(BigDecimal.ZERO)};
    }
    /** What was agreed to, or what we may do without asking. */
    static boolean needsYes(Rec job) {
        var agreed = job.number("agreed") == null ? BigDecimal.ZERO : job.number("agreed");
        var most = job.number("most") == null ? BigDecimal.ZERO : job.number("most");
        return job.number("total").compareTo(agreed.max(most)) > 0;
    }

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("JOB", today()));
            d.setIfEmpty("state", "RECEIVED");
            d.set("movedAt", OffsetDateTime.now());
            if (!d.text("state").equals("BOOKED")) d.setIfEmpty("receivedAt", OffsetDateTime.now());
        }
        var id = d.isNew() ? null : d.before().id();
        if (d.link("deviceId") != null && d.link("contactId") != null) {
            var device = db.fetchSingle("SELECT contact_id, kind_id FROM repairs.device WHERE id = ?::uuid", d.link("deviceId"));
            if (!device.get(0).equals(d.link("contactId"))) d.problem("deviceId", "This belongs to somebody else. Change the owner on it first.");
            var open = db.fetchOne("SELECT number FROM repairs.job WHERE device_id = ?::uuid AND state NOT IN ('RETURNED', 'CANCELLED') AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("deviceId"), id);
            if (open != null) d.problem("deviceId", "This is here already, with repair " + open.get(0) + ".");
            if (d.isNew() && d.lines("checks").isEmpty()) d.set("checks", new ArrayList<>(db.fetch("SELECT text FROM repairs.kind_check WHERE parent_id = ?::uuid ORDER BY position", device.get(1)).map(r -> with("text", r.get(0)))));
        }
        if (d.link("againId") != null && d.link("deviceId") != null && db.fetchOne("SELECT 1 FROM repairs.job WHERE id = ?::uuid AND device_id = ?::uuid AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("againId"), d.link("deviceId"), id) == null) d.problem("againId", "Choose an earlier repair of the same thing.");
        if (d.get("meter") instanceof Integer n && n < 0) d.problem("meter", "Use 0 or more.");
        if (d.get("warrantyDays") instanceof Integer n && (n < 0 || n > 3650)) d.problem("warrantyDays", "Use 0 to 3650.");
        if (d.get("most") != null && d.number("most").signum() < 0) d.problem("most", "Use 0 or more.");
        var lines = d.lines("lines");
        boolean covered = d.text("warranty") != null && !d.text("warranty").equals("NONE");
        boolean turned = !d.isNew() && !d.before().is("warranty", d.text("warranty"));
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            if (l.get("answer") == null) l.put("answer", "OPEN");
            for (var f : List.of("free", "optional")) if (l.get(f) == null) l.put(f, false);
            if (l.get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            if (l.get("price") == null) l.put("price", BigDecimal.ZERO);
            if (((BigDecimal) l.get("price")).signum() < 0 && !"OTHER".equals(l.get("kind"))) d.problem("lines." + i + ".price", "Only a line of the kind Other can take something off.");
            if (turned) l.put("free", covered);
        }
        if (!d.problems().isEmpty() || lines.stream().anyMatch(l -> l.get("quantity") == null)) return;
        var sums = sums(lines);
        d.set("total", sums[0]);
        d.set("worth", sums[1]);
    }
    void saved(Rec job) {
        bills.open(JOB, job.id(), job.link("contactId"), job.text("number"), null);
        if (job.get("meter") instanceof Integer n) db.execute("UPDATE repairs.device SET meter = ?, meter_on = ?::date WHERE id = ?::uuid AND (meter IS NULL OR meter < ?)", n, today(), job.link("deviceId"), n);
        db.execute("INSERT INTO repairs.page_key (company_id, job_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), job.id());
    }
    void checkArchive(Rec job) {
        if (!OVER.contains(job.text("state"))) throw Problem.conflict("Give the thing back first, or cancel the repair.");
    }

    // ---- telling people

    void event(UUID job, String kind, String text, boolean open) {
        db.execute("INSERT INTO repairs.event (company_id, job_id, kind, text, user_id, open) VALUES (?::uuid, ?::uuid, ?, ?, ?::uuid, ?)", Actor.current().requireCompany(), job, kind, text, Actor.current().userId(), open);
    }
    String page(UUID job) { return webUrl + "/repair/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM repairs.page_key WHERE job_id = ?::uuid", job).get(0); }
    /** @return whether there was an address to write to */
    boolean mail(Rec job, String subject, String text) {
        var to = db.fetchSingle("SELECT email, name FROM contacts.contact WHERE id = ?::uuid", job.link("contactId"));
        if (to.get(0) == null) return false;
        jobs.add(Email.KIND, new Email(to.get(0, String.class), subject + " (" + job.text("number") + ")", "Hello " + to.get(1) + ",\n\n" + text + "\n\nSee everything about this repair here:\n" + page(job.id()) + "\n\n" + companies.get().name()));
        return true;
    }
    /** A short text to the phone too, for what the customer has to do. */
    private void text(Rec job, String text) {
        if (settings.get().texts()) texting.send(db.fetchSingle("SELECT phone FROM contacts.contact WHERE id = ?::uuid", job.link("contactId")).get(0, String.class), text + " " + page(job.id()) + " " + companies.get().name(), "repair " + job.id() + " " + OffsetDateTime.now().toEpochSecond());
    }
    private String thing(Rec job) { return db.fetchSingle("SELECT name FROM repairs.device WHERE id = ?::uuid", job.link("deviceId")).get(0, String.class); }
    private void tellStaff(Rec job, String text) {
        var who = job.link("technicianId") != null ? job.link("technicianId") : db.fetchSingle("SELECT owner_id FROM repairs.job WHERE id = ?::uuid", job.id()).get(0, UUID.class);
        if (who != null) notifications.getObject().send(Notifications.Kind.ALERT, List.of(who), text, JOB, job.id());
    }

    // ---- steps

    private void step(Rec job, String state, String did, Object... more) {
        var values = with(more);
        values.put("state", state);
        values.put("movedAt", OffsetDateTime.now());
        set(job, values, did);
    }
    private static void only(Rec job, String text, String... states) { if (!List.of(states).contains(job.text("state"))) throw Problem.conflict(text); }

    void arrive(Rec job) {
        only(job, "This is here already.", "BOOKED");
        step(job, "RECEIVED", "arrived", "receivedAt", OffsetDateTime.now());
        event(job.id(), "STEP", SAYS.get("RECEIVED"), true);
        if (settings.get().tellSteps()) mail(job, "We have your " + thing(job), "your " + thing(job) + " is in our shop now. We tell you as soon as we know more.");
    }
    /** Between the places in the shop. What needs a price, a yes or the customer has its own step. */
    void move(Rec job, String to) {
        if (to == null || !SAYS.containsKey(to)) throw Problem.invalidField("to", "Choose a step.");
        if (job.is("state", to)) return;
        if (job.is("state", "BOOKED")) {
            arrive(job);
            if (to.equals("RECEIVED")) return;
            job = job(job.id());
        }
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict(job.is("state", "READY") ? "It is ready. Open it again first." : "This repair is over.");
        if (List.of("AGREED", "PARTS", "WORKING", "TESTING").contains(to) && needsYes(job)) throw Problem.conflict("The customer has not agreed to this price yet. Send the price, or write down that they said yes.");
        step(job, to, SAYS.get(to).toLowerCase());
        event(job.id(), "STEP", SAYS.get(to), true);
    }
    /** Sends the price. The customer says yes or no on the page of the repair, or at the counter. */
    void quote(Rec job) {
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict("Open the repair first.");
        if (job.lines("lines").isEmpty()) throw Problem.invalidField("lines", "Add the work and the parts with their prices first.");
        var until = today().plusDays(settings.get().quoteDays());
        step(job, "QUOTED", "price sent", "quotedAt", OffsetDateTime.now(), "quoteUntil", until, "answeredAt", null, "answeredBy", null, "agreed", null);
        event(job.id(), "STEP", "Price sent: " + money(job.number("total")), true);
        var extras = job.lines("lines").stream().anyMatch(l -> Boolean.TRUE.equals(l.get("optional")));
        text(job, "The repair of your " + thing(job) + " costs " + money(job.number("total")) + ". May we do it?");
        mail(job, "The price for your " + thing(job), "we looked at your " + thing(job) + (job.text("found") == null ? "." : ":\n\n" + job.text("found")) + "\n\nThe repair costs " + money(job.number("total")) + "." + (extras ? " There are extras you can choose." : "")
                + "\n\nPlease tell us on the page below whether we may repair it. The price is good until " + companies.get().date(until) + ".");
    }
    /** @param chosen the extras the customer wants, by their line; @param by who said yes */
    void yes(Rec job, List<UUID> chosen, String by) {
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict("This repair is not open any more.");
        if (job.lines("lines").isEmpty()) throw Problem.invalidField("lines", "There is no price yet.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : job.lines("lines")) {
            var line = new HashMap<>(l);
            if (!"NO".equals(l.get("answer")) || Boolean.TRUE.equals(l.get("optional"))) line.put("answer", !Boolean.TRUE.equals(l.get("optional")) || (chosen == null ? "YES".equals(l.get("answer")) : chosen.contains(l.get("id"))) ? "YES" : "NO");
            lines.add(line);
        }
        var sums = sums(lines);
        var values = with("lines", lines, "total", sums[0], "worth", sums[1], "agreed", sums[0], "answeredAt", OffsetDateTime.now(), "answeredBy", by, "outcome", null);
        boolean waits = List.of("RECEIVED", "CHECKING", "QUOTED").contains(job.text("state"));
        if (waits) values.putAll(with("state", "AGREED", "movedAt", OffsetDateTime.now()));
        set(job, values, "the customer said yes to " + companies.get().money(sums[0]));
        event(job.id(), "STEP", "Agreed to " + money(sums[0]), true);
        tellStaff(job, by + " said yes to " + money(sums[0]) + " for " + job.text("number") + ".");
    }
    void no(Rec job, String why, String by) {
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict("This repair is not open any more.");
        var s = settings.get();
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : job.lines("lines")) { var line = new HashMap<>(l); line.put("answer", "NO"); lines.add(line); }
        if (s.checkFee() != null && s.checkFee().signum() > 0 && job.is("warranty", "NONE")) lines.add(with("kind", "OTHER", "text", FEE, "quantity", BigDecimal.ONE, "price", s.checkFee(), "taxGroupId", s.checkTaxId(), "answer", "YES", "free", false, "optional", false, "lots", List.of()));
        var sums = sums(lines);
        set(job, with("lines", lines, "total", sums[0], "worth", sums[1], "agreed", sums[0], "answeredAt", OffsetDateTime.now(), "answeredBy", by), "the customer said no" + (blank(why) == null ? "" : ": " + blank(why)));
        event(job.id(), "STEP", "The repair is not wanted", true);
        if (blank(why) != null) event(job.id(), "FROM", blank(why), true);
        ready(job(job.id()), "DECLINED");
        tellStaff(job, by + " said no to " + job.text("number") + ".");
    }
    /** @param outcome FIXED, NOT_FIXED or DECLINED */
    void ready(Rec job, String outcome) {
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict(job.is("state", "BOOKED") ? "It is not here yet." : "It is ready already.");
        if (!List.of("FIXED", "NOT_FIXED", "DECLINED").contains(outcome)) throw Problem.invalidField("outcome", "Choose how it ended.");
        if (needsYes(job)) throw Problem.conflict("The customer has not agreed to this price yet. Send the price, or write down that they said yes.");
        // What nobody asked about was within what we may do. Extras nobody chose are left out.
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : job.lines("lines")) { var line = new HashMap<>(l); if ("OPEN".equals(l.get("answer"))) line.put("answer", Boolean.TRUE.equals(l.get("optional")) ? "NO" : "YES"); lines.add(line); }
        for (var clock : db.fetch("SELECT id FROM repairs.work WHERE job_id = ?::uuid AND ended_at IS NULL AND archived_at IS NULL", job.id()).getValues(0, UUID.class)) stop(clock);
        step(job, "READY", outcome.equals("FIXED") ? "ready" : "ready to be collected, not repaired", "outcome", outcome, "readyAt", OffsetDateTime.now(), "lines", lines, "remindedAt", null, "reminders", 0);
        var now = job(job.id());
        parts.sync(now, true);
        charge(now);
        event(job.id(), "STEP", outcome.equals("FIXED") ? "It is ready for you" : "You can collect it", true);
        var left = now.number("total").subtract(bills.paid(JOB, job.id()));
        text(now, outcome.equals("FIXED") ? "Your " + thing(job) + " is ready." : "Please collect your " + thing(job) + ".");
        mail(now, outcome.equals("FIXED") ? "Your " + thing(job) + " is ready" : "Please collect your " + thing(job), (outcome.equals("FIXED") ? "good news: your " + thing(job) + " is ready." : outcome.equals("DECLINED") ? "as you wished, we did not repair your " + thing(job) + ". You can collect it." : "we are sorry, we could not repair your " + thing(job) + ". You can collect it.")
                + (blank(now.text("found")) == null || !outcome.equals("NOT_FIXED") ? "" : "\n\n" + now.text("found")) + (left.signum() > 0 ? "\n\nStill to pay: " + money(left) + "." : ""));
    }
    private void charge(Rec job) {
        var wanted = new ArrayList<Charge>();
        var on = ((OffsetDateTime) job.get("readyAt")).atZoneSameInstant(companies.get().timeZone()).toLocalDate();
        int n = 0;
        for (var l : job.lines("lines")) {
            n++;
            if (!Parts.counts(l) || Boolean.TRUE.equals(l.get("free"))) continue;
            wanted.add(Charge.of("line:" + n, (String) l.get("text"), on, (BigDecimal) l.get("price")).times((BigDecimal) l.get("quantity")).item((UUID) l.get("itemId")).tax((UUID) l.get("taxGroupId")));
        }
        bills.sync(JOB, job.id(), "line:", wanted, "the repair changed");
    }
    void reopen(Rec job) {
        only(job, "Only a repair that is ready can be opened again.", "READY");
        bills.undoAll(JOB, job.id(), "line:", "opened again");
        if (job.is("outcome", "DECLINED")) {
            // They changed their mind: the price is open again, and looking at it costs nothing.
            var lines = new ArrayList<Map<String, Object>>();
            for (var l : job.lines("lines")) if (!FEE.equals(l.get("text"))) { var line = new HashMap<>(l); line.put("answer", "OPEN"); lines.add(line); }
            var sums = sums(lines);
            step(job, "CHECKING", "opened again", "outcome", null, "readyAt", null, "lines", lines, "total", sums[0], "worth", sums[1], "agreed", null, "answeredAt", null, "answeredBy", null);
        } else step(job, "WORKING", "opened again", "outcome", null, "readyAt", null);
        event(job.id(), "STEP", "We work on it again", true);
    }
    void cancel(Rec job) {
        only(job, "It is here already. Say how it ended instead.", "BOOKED");
        step(job, "CANCELLED", "cancelled");
        event(job.id(), "STEP", "Cancelled", true);
    }
    /** Lets the customer know once more. */
    void remind(Rec job) {
        if (!job.is("state", "READY") && !job.is("state", "QUOTED")) throw Problem.conflict("There is nothing to remind of.");
        boolean ready = job.is("state", "READY");
        if (!mail(job, ready ? "Please collect your " + thing(job) : "May we repair your " + thing(job) + "?", ready ? "your " + thing(job) + " is ready and waits for you." : "we sent you a price of " + money(job.number("total")) + " and wait for your answer."))
            throw Problem.conflict("This customer has no email address. Call them instead.");
        set(job, with("remindedAt", OffsetDateTime.now(), "reminders", (job.get("reminders") instanceof Integer n ? n : 0) + 1), "reminded");
    }

    /** @return the invoice that was started, or null */
    UUID giveBack(Rec job, Back b) {
        only(job, "Say first that it is ready.", "READY");
        var loan = db.fetchOne("SELECT l.name FROM repairs.loan n JOIN repairs.loaner l ON l.id = n.loaner_id WHERE n.job_id = ?::uuid AND n.state = 'OUT' AND n.archived_at IS NULL LIMIT 1", job.id());
        if (loan != null) throw Problem.conflict("Take " + loan.get(0) + " back first. The customer still has it.");
        var left = bills.charged(JOB, job.id()).subtract(bills.paid(JOB, job.id()));
        if (left.signum() > 0 && settings.get().payFirst() && !b.unpaid()) throw Problem.conflict("There are " + money(left) + " to pay first.");
        LocalDate until = null;
        if (job.is("outcome", "FIXED")) {
            int days = warranty(job);
            if (days > 0) until = today().plusDays(days);
        }
        step(job, "RETURNED", "given back" + (blank(b.to()) == null ? "" : " to " + blank(b.to())), "returnedAt", OffsetDateTime.now(), "givenTo", blank(b.to()), "warrantyUntil", until);
        db.execute("UPDATE repairs.job SET code = NULL WHERE id = ?::uuid", job.id());
        if (b.serviced()) serviced(job);
        event(job.id(), "STEP", "Given back", true);
        UUID invoice = null;
        if (b.invoice() && bills.charges(JOB, job.id()).stream().anyMatch(c -> c.invoice() == null && !c.undone() && !c.undoes())) {
            invoice = bills.invoice(JOB, job);
            db.execute("UPDATE repairs.job SET billed = true WHERE id = ?::uuid", job.id());
        }
        if (settings.get().tellSteps() && job.is("outcome", "FIXED")) mail(job, "Thank you", "thank you for coming to us with your " + thing(job) + "." + (until == null ? "" : " Our work has a warranty until " + companies.get().date(until) + ".") + (job.text("advice") == null ? "" : "\n\nOur advice: " + job.text("advice")) + "\n\nHow did we do? You can tell us on the page below.");
        return invoice;
    }
    /** The customer does not want it back, so it stays with us. What is still to pay stays to pay. */
    void keep(Rec job) {
        only(job, "Say first that it is ready.", "READY");
        step(job, "RETURNED", "left with us", "returnedAt", OffsetDateTime.now(), "outcome", "KEPT");
        db.execute("UPDATE repairs.job SET code = NULL WHERE id = ?::uuid", job.id());
        event(job.id(), "STEP", "You left it with us", true);
    }
    /** The days written on the repair, the longest of the faults that were repaired, those of the kind, or our usual ones. */
    int warranty(Rec job) {
        if (job.get("warrantyDays") instanceof Integer n) return n;
        var faults = job.lines("lines").stream().filter(l -> Parts.counts(l) && l.get("faultId") != null).map(l -> (UUID) l.get("faultId")).toArray(UUID[]::new);
        var most = db.fetchSingle("SELECT max(warranty_days) FROM repairs.fault WHERE id = ANY(?::uuid[])", (Object) faults).get(0, Integer.class);
        if (most != null) return most;
        var kind = db.fetchSingle("SELECT k.warranty_days FROM repairs.device d JOIN repairs.kind k ON k.id = d.kind_id WHERE d.id = ?::uuid", job.link("deviceId")).get(0, Integer.class);
        return kind != null ? kind : settings.get().warrantyDays();
    }
    private void serviced(Rec job) {
        var k = db.fetchSingle("SELECT k.service_months, k.service_meter, d.meter FROM repairs.device d JOIN repairs.kind k ON k.id = d.kind_id WHERE d.id = ?::uuid", job.link("deviceId"));
        records.getObject().set(DEVICE, job.link("deviceId"), with("serviceOn", k.get(0) == null ? null : today().plusMonths(k.get(0, Integer.class)), "serviceMeter", k.get(1) == null || k.get(2) == null ? null : k.get(1, Integer.class) + k.get(2, Integer.class)), "service done");
    }
    /** It came back: a new repair of the same thing, which our warranty pays when it still runs. */
    UUID again(Rec job, String problem) {
        only(job, "Open this repair instead.", "RETURNED");
        boolean ours = job.date("warrantyUntil") != null && !today().isAfter(job.date("warrantyUntil"));
        var id = records.getObject().make(JOB, with("contactId", db.fetchSingle("SELECT contact_id FROM repairs.device WHERE id = ?::uuid", job.link("deviceId")).get(0), "deviceId", job.link("deviceId"), "problem", blank(problem) == null ? "Came back: " + job.text("problem") : blank(problem), "againId", job.id(), "warranty", ours ? "OURS" : "NONE", "technicianId", job.link("technicianId"), "how", "COUNTER", "priority", ours ? "SOON" : "NORMAL"));
        event(id, "STEP", SAYS.get("RECEIVED"), true);
        return id;
    }

    // ---- lines from the price list

    void addFaults(Rec job, List<UUID> faults, boolean optional) {
        if (!ACTIVE.contains(job.text("state")) && !job.is("state", "BOOKED")) throw Problem.conflict("This repair is not open any more.");
        var lines = new ArrayList<>(job.lines("lines"));
        lines.addAll(lines(faults, optional, !job.is("warranty", "NONE")));
        var sums = sums(lines);
        set(job, with("lines", lines, "total", sums[0], "worth", sums[1]), "added from the price list");
    }
    List<Map<String, Object>> lines(List<UUID> faults, boolean optional, boolean free) {
        var all = new ArrayList<Map<String, Object>>();
        for (var id : faults) {
            var f = db.fetchOne("SELECT name, price, item_id, tax_group_id FROM repairs.fault WHERE id = ?::uuid AND archived_at IS NULL", id);
            if (f == null) throw Problem.notFound();
            all.add(with("kind", "WORK", "text", f.get(0), "itemId", f.get(2), "quantity", BigDecimal.ONE, "price", f.get(1), "taxGroupId", f.get(3), "free", free, "optional", optional, "answer", "OPEN", "lots", List.of(), "faultId", id));
            for (var p : db.fetch("SELECT p.item_id, i.name, p.quantity, coalesce(p.price, 0) FROM repairs.fault_part p JOIN catalogue.item i ON i.id = p.item_id WHERE p.parent_id = ?::uuid ORDER BY p.position", id))
                all.add(with("kind", "PART", "text", p.get(1), "itemId", p.get(0), "quantity", p.get(2), "price", p.get(3), "taxGroupId", null, "free", free, "optional", optional, "answer", "OPEN", "lots", List.of(), "faultId", id));
        }
        return all;
    }

    // ---- the clock

    void start(Rec job) {
        if (!ACTIVE.contains(job.text("state"))) throw Problem.conflict("This repair is not open.");
        var me = Actor.current().userId();
        var running = db.fetchOne("SELECT id, job_id FROM repairs.work WHERE person_id = ?::uuid AND ended_at IS NULL AND archived_at IS NULL", me);
        if (running != null) {
            if (running.get(1).equals(job.id())) return;
            stop(running.get(0, UUID.class));
        }
        records.getObject().make(WORK, with("jobId", job.id(), "personId", me, "startedAt", OffsetDateTime.now()));
        if (job.link("technicianId") == null) set(job, with("technicianId", me), "taken");
        var now = job(job.id());
        if (now.is("state", "RECEIVED")) move(now, "CHECKING");
        else if (List.of("AGREED", "PARTS").contains(now.text("state")) && !needsYes(now)) move(now, "WORKING");
    }
    void stop(UUID clock) {
        var from = db.fetchSingle("SELECT started_at FROM repairs.work WHERE id = ?::uuid", clock).get(0, OffsetDateTime.class);
        var end = OffsetDateTime.now();
        records.getObject().set(WORK, clock, with("endedAt", end, "minutes", (int) Math.max(1, Math.round(java.time.Duration.between(from, end).toSeconds() / 60.0))), "stopped");
    }
    void checkWork(Draft d) {
        if (d.isNew()) {
            d.setIfEmpty("personId", Actor.current().userId());
            d.setIfEmpty("startedAt", OffsetDateTime.now());
        }
        if (d.link("jobId") != null) d.set("name", db.fetchSingle("SELECT number FROM repairs.job WHERE id = ?::uuid", d.link("jobId")).get(0));
        var from = (OffsetDateTime) d.get("startedAt");
        var to = (OffsetDateTime) d.get("endedAt");
        if (from != null && to != null) {
            if (to.isBefore(from)) d.problem("endedAt", "This is before the start.");
            else if (d.get("minutes") == null || !d.isNew() && !to.equals(d.before().get("endedAt"))) d.set("minutes", (int) Math.max(1, java.time.Duration.between(from, to).toMinutes()));
        }
        if (from != null && to == null && d.get("minutes") instanceof Integer n && n > 0) d.set("endedAt", from.plusMinutes(n));
        if (d.get("minutes") instanceof Integer n && n < 0) d.problem("minutes", "Use 0 or more.");
        if (d.get("endedAt") == null && d.link("personId") != null && db.fetchOne("SELECT 1 FROM repairs.work WHERE person_id = ?::uuid AND ended_at IS NULL AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.link("personId"), d.isNew() ? null : d.before().id()) != null) d.problem("endedAt", "Another clock of this person is running.");
    }

    // ---- words between the shop and the customer

    void say(Rec job, String text, boolean open) {
        var words = blank(text);
        if (words == null || words.length() > 4000) throw Problem.invalidField("text", "Write something, at most 4000 characters.");
        event(job.id(), open ? "TO" : "NOTE", words, open);
        seen(job.id());
        if (open) mail(job, "A message about your " + thing(job), words);
    }
    void heard(Rec job, String text) {
        var words = blank(text);
        if (words == null || words.length() > 4000) throw Problem.invalidField("text", "Write something, at most 4000 characters.");
        event(job.id(), "FROM", words, true);
        tellStaff(job, "A message from the customer of " + job.text("number") + ".");
    }
    void seen(UUID job) { db.execute("UPDATE repairs.event SET seen_at = now() WHERE job_id = ?::uuid AND kind = 'FROM' AND seen_at IS NULL", job); }

    // ---- every morning

    void daily(LocalDate today) {
        var s = settings.get();
        if (!s.remindMail()) return;
        for (var id : db.fetch("SELECT j.id FROM repairs.job j JOIN contacts.contact c ON c.id = j.contact_id WHERE j.state IN ('READY', 'QUOTED') AND j.archived_at IS NULL AND c.email IS NOT NULL AND j.reminders < 5 AND coalesce(j.reminded_at, j.ready_at, j.quoted_at) < now() - make_interval(days => ?) ORDER BY j.id", s.remindDays()).getValues(0, UUID.class)) remind(job(id));
    }
}
