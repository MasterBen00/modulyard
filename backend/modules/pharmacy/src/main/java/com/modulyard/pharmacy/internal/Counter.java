package com.modulyard.pharmacy.internal;

import static com.modulyard.pharmacy.Pharmacy.*;
import static com.modulyard.pharmacy.internal.Care.blank;
import static com.modulyard.pharmacy.internal.Care.plain;
import static com.modulyard.pharmacy.internal.Care.with;

import com.modulyard.accounting.RunningBills;
import com.modulyard.accounting.RunningBills.Charge;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.connections.Texting;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Prescriptions, and what is made ready and handed out for them. */
@Component
class Counter {

    /** @param line of the prescription; @param medicine another one that works the same, or null */
    record Want(UUID line, BigDecimal quantity, UUID medicine) {}
    /** @param id of the line; @param lots batch numbers, or empty for those that expire first; @param price of one, or null to leave it */
    record Change(UUID id, BigDecimal quantity, UUID medicine, List<String> lots, BigDecimal price) {}
    /** @param proof what they showed, for controlled medicines; @param later they pay another day */
    record Give(String to, String proof, boolean explained, boolean later, String signature) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final RunningBills bills;
    private final Jobs jobs;
    private final Settings settings;
    private final Care care;
    private final Book book;
    private final ObjectProvider<Goods> goods;
    private final ItemLookup items;
    private final Prices prices;
    private final Texting texting;
    private final String webUrl;

    Counter(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, RunningBills bills, Jobs jobs, Settings settings, Care care, Book book, ObjectProvider<Goods> goods, ItemLookup items, Prices prices, Texting texting, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.bills = bills;
        this.jobs = jobs;
        this.settings = settings;
        this.care = care;
        this.book = book;
        this.goods = goods;
        this.items = items;
        this.prices = prices;
        this.texting = texting;
        this.webUrl = webUrl;
    }

    private LocalDate today() { return companies.get().today(); }
    BigDecimal round(BigDecimal amount) { return amount.setScale(Company.decimals(companies.get().currencyCode()), RoundingMode.HALF_UP); }
    String money(BigDecimal amount) { return companies.get().currencyCode() + " " + companies.get().money(amount); }
    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : (BigDecimal) value; }
    /** Held until this change is done, so two people cannot do the same thing twice. */
    Rec hold(String type, UUID id) {
        if (db.fetchOne("SELECT 1 FROM " + type + " WHERE id = ?::uuid FOR UPDATE", id) == null) throw Problem.notFound();
        return records.getObject().get(type, id);
    }
    private static void only(Rec f, String text, String... states) { if (f.archived() || !List.of(states).contains(f.text("state"))) throw Problem.conflict(text); }

    // ---- prescriptions

    void check(Draft d) {
        if (d.isNew()) {
            d.set("number", numbers.next("RX", today()));
            d.set("state", "OPEN");
        }
        if (d.link("patientId") != null) {
            var p = db.fetchSingle("SELECT contact_id, plan_id FROM pharmacy.patient WHERE id = ?::uuid", d.link("patientId"));
            d.set("contactId", p.get(0));
            if (d.isNew()) d.setIfEmpty("planId", p.get(1));
        }
        if (d.date("date") != null) {
            if (d.date("date").isAfter(today())) d.problem("date", "This is in the future.");
            d.setIfEmpty("validUntil", d.date("date").plusDays(settings.get().validDays()));
            if (d.date("validUntil").isBefore(d.date("date"))) d.problem("validUntil", "This is before it was written.");
        }
        var lines = d.lines("lines");
        if (lines.isEmpty()) d.problem("lines", "Add at least one medicine.");
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            if (l.get("refills") == null) l.put("refills", 0);
            if (l.get("noSwap") == null) l.put("noSwap", false);
            if (l.get("used") == null) l.put("used", BigDecimal.ZERO);
            if (l.get("quantity") instanceof BigDecimal q && q.signum() <= 0) d.problem("lines." + i + ".quantity", "Enter more than 0.");
            if (l.get("refills") instanceof Integer n && (n < 0 || n > 99)) d.problem("lines." + i + ".refills", "Use 0 to 99.");
            if (l.get("days") instanceof Integer n && (n < 1 || n > 730)) d.problem("lines." + i + ".days", "Use 1 to 730.");
        }
    }
    void checkArchive(Rec rx) {
        if (db.fetchOne("SELECT 1 FROM pharmacy.fill WHERE prescription_id = ?::uuid AND state IN ('PREPARING', 'READY') LIMIT 1", rx.id()) != null) throw Problem.conflict("Something is being made ready for this prescription. Hand it out or cancel it first.");
    }
    boolean started(Rec rx) { return db.fetchOne("SELECT 1 FROM pharmacy.fill WHERE prescription_id = ?::uuid AND state <> 'CANCELLED' LIMIT 1", rx.id()) != null; }
    void cancelRx(Rec rx) {
        checkArchive(rx);
        records.getObject().set(PRESCRIPTION, rx.id(), with("state", "CANCELLED", "nextOn", null), "cancelled");
    }
    /** Counts what was used, and says whether there is more to come, and when. */
    private void settle(UUID rx) {
        db.execute("UPDATE pharmacy.prescription_line p SET used = coalesce((SELECT sum(l.quantity) FROM pharmacy.fill_line l JOIN pharmacy.fill f ON f.id = l.parent_id WHERE l.rx_line_id = p.id::text AND f.state <> 'CANCELLED'), 0) WHERE p.parent_id = ?::uuid", rx);
        boolean open = db.fetchOne("SELECT 1 FROM pharmacy.fill WHERE prescription_id = ?::uuid AND state IN ('PREPARING', 'READY') LIMIT 1", rx) != null;
        boolean more = db.fetchOne("SELECT 1 FROM pharmacy.prescription_line WHERE parent_id = ?::uuid AND used < quantity * (1 + refills) LIMIT 1", rx) != null;
        // The day on which the first of them is used up.
        var next = open || !more ? null : db.fetchSingle("""
                SELECT min(x.ends) FROM (SELECT max(f.date + l.days) AS ends FROM pharmacy.prescription_line p JOIN pharmacy.fill_line l ON l.rx_line_id = p.id::text JOIN pharmacy.fill f ON f.id = l.parent_id
                 WHERE p.parent_id = ?::uuid AND p.used < p.quantity * (1 + p.refills) AND f.state = 'GIVEN' AND l.days IS NOT NULL GROUP BY p.id) x""", rx).get(0, LocalDate.class);
        records.getObject().set(PRESCRIPTION, rx, with("state", open || more ? "OPEN" : "DONE", "nextOn", next), open ? "something is being made ready" : more ? "more can be handed out" : "everything was handed out");
    }

    // ---- making ready

    /** @param wants empty for everything that is due; @return the new one */
    UUID prepare(UUID prescription, List<Want> wants) {
        var rx = hold(PRESCRIPTION, prescription);
        only(rx, "This prescription is " + (rx.is("state", "CANCELLED") ? "cancelled." : "used up."), "OPEN");
        if (rx.date("validUntil").isBefore(today())) throw Problem.conflict("This prescription was valid until " + companies.get().date(rx.date("validUntil")) + ". Ask the doctor for a new one.");
        if (db.fetchOne("SELECT 1 FROM pharmacy.fill WHERE prescription_id = ?::uuid AND state IN ('PREPARING', 'READY') LIMIT 1", prescription) != null) throw Problem.conflict("Something is being made ready for this prescription already.");
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : rx.lines("lines")) {
            var want = wants.stream().filter(w -> l.get("id").equals(w.line())).findFirst().orElse(null);
            if (want == null && !wants.isEmpty()) continue;
            var left = left(l);
            if (left.signum() <= 0) {
                if (want != null) throw Problem.conflict("Everything on this line was handed out.");
                continue;
            }
            var line = with("rxLineId", l.get("id").toString(), "medicineId", l.get("medicineId"), "quantity", want == null || want.quantity() == null ? left.min((BigDecimal) l.get("quantity")) : want.quantity(), "dose", l.get("dose"), "days", l.get("days"), "lots", new String[0]);
            most(l, (BigDecimal) line.get("quantity"), left);
            if (want != null && want.medicine() != null) swap(l, line, want.medicine());
            lines.add(line);
        }
        if (lines.isEmpty()) throw Problem.conflict("Everything on this prescription was handed out.");
        for (var l : lines) l.put("price", price((UUID) l.get("medicineId"), (BigDecimal) l.get("quantity"), rx.link("contactId")));
        var values = with("number", numbers.next("FIL", today()), "prescriptionId", prescription, "patientId", rx.link("patientId"), "contactId", rx.link("contactId"), "date", today(), "state", "PREPARING", "planId", rx.link("planId"), "preparedBy", Actor.current().userId(), "explained", false);
        values.putAll(sums(lines, rx.link("planId")));
        var id = Actor.withModuleRights(() -> records.getObject().make(FILL, values));
        Actor.withModuleRights(() -> { settle(prescription); return null; });
        care.look(id);
        return id;
    }
    private static BigDecimal left(Map<String, Object> line) { return ((BigDecimal) line.get("quantity")).multiply(BigDecimal.valueOf(1L + (Integer) line.get("refills"))).subtract((BigDecimal) line.get("used")); }
    private void most(Map<String, Object> rxLine, BigDecimal quantity, BigDecimal left) {
        if (quantity == null || quantity.signum() <= 0) throw Problem.invalid("Enter a quantity above 0.");
        if (quantity.compareTo((BigDecimal) rxLine.get("quantity")) > 0) throw Problem.conflict("The doctor wrote " + plain((BigDecimal) rxLine.get("quantity")) + " each time, not more.");
        if (quantity.compareTo(left) > 0) throw Problem.conflict("Only " + plain(left) + " may still be handed out.");
    }
    private void swap(Map<String, Object> rxLine, Map<String, Object> line, UUID medicine) {
        if (medicine.equals(rxLine.get("medicineId"))) { line.put("medicineId", medicine); return; }
        if (Boolean.TRUE.equals(rxLine.get("noSwap"))) throw Problem.conflict("The doctor does not want another medicine instead of this one.");
        if (!care.same((UUID) rxLine.get("medicineId")).contains(medicine)) throw Problem.conflict("This medicine is not the same: the substances, their amounts and the form have to match.");
        line.put("medicineId", medicine);
    }
    private BigDecimal price(UUID medicine, BigDecimal quantity, UUID contact) {
        var item = db.fetchSingle("SELECT item_id FROM pharmacy.medicine WHERE id = ?::uuid", medicine).get(0, UUID.class);
        var found = prices.find(new Prices.Ask(item, null, quantity, contact, null, today()));
        return found == null || found.amount() == null ? BigDecimal.ZERO : found.amount();
    }
    /** Who pays what. The insurer pays its part of the medicines; the patient pays the rest, the fixed part and our fee. */
    private Map<String, Object> sums(List<Map<String, Object>> lines, UUID planId) {
        var plan = planId == null ? null : db.fetchSingle("SELECT patient_percent, patient_fixed, everything FROM pharmacy.plan WHERE id = ?::uuid", planId);
        var fixed = plan == null ? BigDecimal.ZERO : plan.get(1, BigDecimal.class);
        BigDecimal total = settings.get().fee(), pays = BigDecimal.ZERO;
        var hundred = BigDecimal.valueOf(100);
        for (var l : lines) {
            var amount = round(((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price")));
            var part = BigDecimal.ZERO;
            if (plan != null) {
                var own = db.fetchOne("SELECT covered, most, patient_percent FROM pharmacy.plan_line WHERE parent_id = ?::uuid AND medicine_id = ?::uuid LIMIT 1", planId, l.get("medicineId"));
                if (own == null ? plan.get(2, Boolean.class) : own.get(0, Boolean.class)) {
                    var base = own == null || own.get(1) == null ? amount : amount.min(round(((BigDecimal) l.get("quantity")).multiply(own.get(1, BigDecimal.class))));
                    var percent = own == null || own.get(2) == null ? plan.get(0, BigDecimal.class) : own.get(2, BigDecimal.class);
                    part = round(base.multiply(hundred.subtract(percent)).divide(hundred, 8, RoundingMode.HALF_UP));
                    var off = fixed.min(part);
                    part = part.subtract(off);
                    fixed = fixed.subtract(off);
                }
            }
            l.put("planPays", part);
            l.put("patientPays", amount.subtract(part));
            total = total.add(amount);
            pays = pays.add(part);
        }
        return with("lines", lines, "total", total, "planPays", pays, "patientPays", total.subtract(pays));
    }
    void change(Rec fill, List<Change> changes) {
        only(fill, "This was checked already. Open it again to change it.", "PREPARING");
        var rx = hold(PRESCRIPTION, fill.link("prescriptionId"));
        var lines = new ArrayList<Map<String, Object>>();
        for (var old : fill.lines("lines")) {
            var c = changes.stream().filter(x -> old.get("id").equals(x.id())).findFirst().orElse(null);
            var line = new HashMap<>(old);
            line.put("lots", tags(old.get("lots")).toArray(String[]::new));
            if (c != null) {
                var written = rx.lines("lines").stream().filter(l -> l.get("id").toString().equals(old.get("rxLineId"))).findFirst().orElseThrow(Problem::notFound);
                var quantity = c.quantity() == null ? (BigDecimal) old.get("quantity") : c.quantity();
                most(written, quantity, left(written).add((BigDecimal) old.get("quantity")));
                boolean other = c.medicine() != null && !c.medicine().equals(old.get("medicineId"));
                if (other) swap(written, line, c.medicine());
                line.put("quantity", quantity);
                if (other || c.lots() != null) line.put("lots", c.lots() == null || other ? new String[0] : c.lots().stream().map(Care::blank).filter(java.util.Objects::nonNull).distinct().toArray(String[]::new));
                if (c.price() != null && c.price().compareTo((BigDecimal) old.get("price")) != 0) {
                    Actor.current().require(PharmacyTypes.MONEY);
                    if (c.price().signum() < 0) throw Problem.invalid("A price is 0 or more.");
                    line.put("price", c.price());
                } else if (other || quantity.compareTo((BigDecimal) old.get("quantity")) != 0) line.put("price", price((UUID) line.get("medicineId"), quantity, fill.link("contactId")));
            }
            lines.add(line);
        }
        records.getObject().set(FILL, fill.id(), sums(lines, fill.link("planId")), "changed");
        settle(fill.link("prescriptionId"));
        care.look(fill.id());
    }
    static List<String> tags(Object value) { return value instanceof String[] all ? List.of(all) : value instanceof List<?> all ? all.stream().map(String::valueOf).toList() : List.of(); }

    /** The pharmacist looked at everything: the goods leave the shelf, and the patient hears that they are ready. */
    void checked(Rec fill) {
        only(fill, "This was checked already.", "PREPARING");
        if (settings.get().secondPerson() && Actor.current().userId().equals(fill.link("preparedBy"))) throw Problem.conflict("Whoever prepared this may not check it too. Ask a colleague.");
        care.look(fill.id());
        var open = care.findings(fill.id()).stream().filter(x -> x.answer() == null).count();
        if (open > 0) throw Problem.conflict(open == 1 ? "One finding has no answer yet." : open + " findings have no answer yet.");
        take(fill);
        records.getObject().set(FILL, fill.id(), with("state", "READY", "checkedBy", Actor.current().userId(), "checkedAt", OffsetDateTime.now()), "checked");
        bills.open(FILL, fill.id(), fill.link("contactId"), fill.text("number"), null);
        bills.sync(FILL, fill.id(), "", charges(hold(FILL, fill.id())), "changed");
        tell(fill, "Your medicine is ready", "your medicine lies ready for you. Please bring something that shows who you are.");
    }
    private List<Charge> charges(Rec fill) {
        var all = new ArrayList<Charge>();
        for (var l : fill.lines("lines")) {
            var m = db.fetchSingle("SELECT name, item_id FROM pharmacy.medicine WHERE id = ?::uuid", l.get("medicineId"));
            if (n(l.get("patientPays")).signum() > 0) all.add(Charge.of("line:" + l.get("id"), m.get(0) + ", " + plain((BigDecimal) l.get("quantity")) + (n(l.get("planPays")).signum() > 0 ? ", your part" : ""), fill.date("date"), (BigDecimal) l.get("patientPays")).item(m.get(1, UUID.class)));
        }
        var fee = fill.number("patientPays").subtract(fill.lines("lines").stream().map(l -> n(l.get("patientPays"))).reduce(BigDecimal.ZERO, BigDecimal::add));
        if (fee.signum() > 0) all.add(Charge.of("fee", "Service of the pharmacy", fill.date("date"), fee));
        return all;
    }
    /** Back to the bench: the goods go back on the shelf. */
    void reopen(Rec fill) {
        only(fill, "Only what lies ready can be opened again.", "READY");
        noMoney(fill);
        putBack(fill);
        bills.undoAll(FILL, fill.id(), "", "opened again");
        records.getObject().set(FILL, fill.id(), with("state", "PREPARING", "checkedBy", null, "checkedAt", null), "opened again");
    }
    void cancel(Rec fill) {
        only(fill, "Only what was not handed out can be cancelled.", "PREPARING", "READY");
        if (fill.is("state", "READY")) {
            noMoney(fill);
            putBack(fill);
            bills.undoAll(FILL, fill.id(), "", "cancelled");
        }
        records.getObject().set(FILL, fill.id(), with("state", "CANCELLED"), "cancelled");
        settle(fill.link("prescriptionId"));
    }
    private void noMoney(Rec fill) { if (bills.paid(FILL, fill.id()).signum() != 0) throw Problem.conflict("This was paid already. Give the money back first."); }
    BigDecimal toPay(Rec fill) { return fill.is("state", "PREPARING") || fill.is("state", "CANCELLED") ? BigDecimal.ZERO : bills.charged(FILL, fill.id()).subtract(bills.paid(FILL, fill.id())); }
    boolean controlled(Rec fill) { return db.fetchOne("SELECT 1 FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid AND m.controlled LIMIT 1", fill.id()) != null; }

    void give(Rec fill, Give g) {
        only(fill, fill.is("state", "GIVEN") ? "This was handed out already." : "The pharmacist has to check this first.", "READY");
        boolean controlled = controlled(fill);
        var wrong = new HashMap<String, String>();
        if (blank(g.to()) == null || g.to().length() > 200) wrong.put("to", "Who takes it?");
        if (!g.explained()) wrong.put("explained", "Say how to take it, or ask whether they know.");
        if (controlled && blank(g.proof()) == null) wrong.put("proof", "Write down what they showed, such as a passport.");
        if (g.signature() != null && g.signature().length() > 200_000) wrong.put("signature", "This signature is too large.");
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        if (controlled) Actor.current().require(PharmacyTypes.CHECK);
        var open = toPay(fill);
        if (open.signum() > 0 && !g.later()) throw Problem.conflict(money(open) + " is still to pay.");
        if (controlled) for (var l : db.fetch("SELECT l.medicine_id, sum(l.quantity) FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid AND m.controlled GROUP BY 1 ORDER BY 1", fill.id())) book.write(l.get(0, UUID.class), "OUT", l.get(1, BigDecimal.class).negate(), fill.id(), "Handed out to " + g.to().strip(), null);
        records.getObject().set(FILL, fill.id(), with("state", "GIVEN", "date", today(), "givenBy", Actor.current().userId(), "givenAt", OffsetDateTime.now(), "givenTo", g.to().strip(), "proof", blank(g.proof()), "explained", true, "signature", blank(g.signature())), "handed out to " + g.to().strip());
        settle(fill.link("prescriptionId"));
    }
    /** Somebody pressed too early: it lies ready again. */
    void notGiven(Rec fill) {
        only(fill, "This was not handed out.", "GIVEN");
        if (fill.link("claimId") != null) throw Problem.conflict("This is on a claim already. Take it off the claim first.");
        for (var l : db.fetch("SELECT l.medicine_id, sum(l.quantity) FROM pharmacy.fill_line l JOIN pharmacy.medicine m ON m.id = l.medicine_id WHERE l.parent_id = ?::uuid AND m.controlled GROUP BY 1 ORDER BY 1", fill.id())) book.write(l.get(0, UUID.class), "BACK", l.get(1, BigDecimal.class), fill.id(), "Was not handed out", null);
        records.getObject().set(FILL, fill.id(), with("state", "READY", "givenBy", null, "givenAt", null, "givenTo", null, "proof", null, "signature", null, "explained", false), "was not handed out");
        settle(fill.link("prescriptionId"));
    }

    // ---- the shelf

    /** The stock module, or null when the app has none or the company turned it off. */
    Goods stock() {
        var g = goods.getIfAvailable();
        return g == null || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'inventory' = ANY(modules_off) LIMIT 1") != null ? null : g;
    }
    private void take(Rec fill) {
        var stock = stock();
        if (stock == null) return;
        var place = settings.get().warehouseId();
        var wanted = new LinkedHashMap<UUID, BigDecimal>();
        var lots = new HashMap<UUID, List<String>>();
        for (var l : fill.lines("lines")) {
            var item = db.fetchSingle("SELECT item_id FROM pharmacy.medicine WHERE id = ?::uuid", l.get("medicineId")).get(0, UUID.class);
            if (!items.get(item).stocked()) continue;
            wanted.merge(item, (BigDecimal) l.get("quantity"), BigDecimal::add);
            lots.computeIfAbsent(item, k -> new ArrayList<>()).addAll(tags(l.get("lots")));
        }
        var lines = new ArrayList<Goods.Line>();
        var missing = new ArrayList<String>();
        wanted.forEach((item, quantity) -> {
            var free = stock.level(item, place).available().max(BigDecimal.ZERO);
            if (free.compareTo(quantity) < 0) missing.add(items.get(item).name() + " (" + plain(quantity) + " needed, " + plain(free) + " there)");
            for (var lot : lots.get(item)) {
                var here = stock.numbered(item, lot, place);
                if (here.isEmpty()) throw Problem.conflict("There is no batch " + lot + " of " + items.get(item).name() + " here.");
                if (here.getFirst().held()) throw Problem.conflict("Batch " + lot + " of " + items.get(item).name() + " is held or called back.");
                if (here.getFirst().expiresOn() != null && here.getFirst().expiresOn().isBefore(today())) throw Problem.conflict("Batch " + lot + " of " + items.get(item).name() + " has expired.");
            }
            lines.add(new Goods.Line(item, null, quantity, null, lots.get(item)));
        });
        if (!missing.isEmpty()) throw Problem.conflict("Not enough on the shelf: " + String.join(", ", missing) + ".");
        move(stock, Goods.Way.DELIVER, fill, place, lines);
        // The batch numbers belong on the label and in the history of the patient.
        for (var l : fill.lines("lines")) if (tags(l.get("lots")).isEmpty())
            db.execute("UPDATE pharmacy.fill_line SET lots = coalesce((SELECT t.lots FROM pharmacy.taken t JOIN pharmacy.medicine m ON m.item_id = t.item_id WHERE t.fill_id = ?::uuid AND m.id = ?::uuid AND t.quantity > 0 ORDER BY t.id DESC LIMIT 1), '{}') WHERE id = ?::uuid", fill.id(), l.get("medicineId"), l.get("id"));
    }
    private void putBack(Rec fill) {
        var stock = stock();
        if (stock == null) return;
        var from = new LinkedHashMap<UUID, List<Goods.Line>>();
        for (var r : db.fetch("SELECT t.item_id, t.warehouse_id, sum(t.quantity), (SELECT x.lots FROM pharmacy.taken x WHERE x.fill_id = ?::uuid AND x.item_id = t.item_id AND x.quantity > 0 ORDER BY x.id DESC LIMIT 1) FROM pharmacy.taken t WHERE t.fill_id = ?::uuid GROUP BY 1, 2 HAVING sum(t.quantity) > 0", fill.id(), fill.id()))
            from.computeIfAbsent(r.get(1, UUID.class), k -> new ArrayList<>()).add(new Goods.Line(r.get(0, UUID.class), null, r.get(2, BigDecimal.class), items.get(r.get(0, UUID.class)).cost(), List.of(r.get(3, String[].class))));
        from.forEach((place, lines) -> move(stock, Goods.Way.CUSTOMER_RETURN, fill, place, lines));
    }
    private void move(Goods stock, Goods.Way way, Rec fill, UUID place, List<Goods.Line> lines) {
        if (lines.isEmpty()) return;
        boolean out = way == Goods.Way.DELIVER;
        // The book of controlled medicines counts what is handed out, not what is put aside.
        book.quietly(() -> Actor.withModuleRights(() -> {
            var made = stock.start(new Goods.Order(way, fill.link("contactId"), today(), place, fill.text("number"), (out ? "Medicine for " : "Not handed out, ") + fill.text("number"), null, false, lines));
            stock.finish(made.type(), made.id());
            for (var l : lines) {
                var numbers = stock.tracked().containsKey(l.item()) ? stock.moved(made.id(), l.item()) : List.<String>of();
                db.execute("INSERT INTO pharmacy.taken (company_id, fill_id, item_id, quantity, lots, warehouse_id, document_type, document_id) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::text[], ?::uuid, ?, ?::uuid)",
                        Actor.current().requireCompany(), fill.id(), l.item(), out ? l.quantity() : l.quantity().negate(), numbers.toArray(String[]::new), place, made.type(), made.id());
            }
            return null;
        }));
    }

    // ---- telling patients

    String page(UUID patient) { return webUrl + "/medicines/" + Actor.current().requireCompany() + "/" + db.fetchSingle("SELECT key FROM pharmacy.page_key WHERE patient_id = ?::uuid", patient).get(0); }
    /** No medicine is named: others may read an email or a text. */
    private void tell(Rec fill, String subject, String text) { write(fill.link("patientId"), subject, text, "fill " + fill.id() + " " + OffsetDateTime.now().toEpochSecond()); }
    void write(UUID patient, String subject, String text, String key) {
        var to = db.fetchSingle("SELECT c.name, c.email, c.phone FROM pharmacy.patient p JOIN contacts.contact c ON c.id = p.contact_id WHERE p.id = ?::uuid", patient);
        if (to.get(1) != null) jobs.add(Email.KIND, new Email(to.get(1, String.class), subject, "Hello " + to.get(0) + ",\n\n" + text + "\n\nYour page:\n" + page(patient) + "\n\n" + companies.get().name()));
        if (settings.get().texts()) texting.send(to.get(2, String.class), subject + ". " + page(patient) + " " + companies.get().name(), key);
    }
    /** Once for each time that a medicine is nearly used up. */
    void remind(LocalDate today) {
        care.names();
        var s = settings.get();
        if (!s.remind()) return;
        for (var r : db.fetch("""
                SELECT r.id, r.patient_id, r.next_on FROM pharmacy.prescription r JOIN pharmacy.patient p ON p.id = r.patient_id
                 WHERE r.state = 'OPEN' AND r.archived_at IS NULL AND p.archived_at IS NULL AND p.remind AND r.next_on IS NOT NULL AND r.next_on - ? <= ?::date AND r.next_on > ?::date - 30 AND r.valid_until >= ?::date AND r.reminded_on IS DISTINCT FROM r.next_on ORDER BY r.id""", s.remindDays(), today, today, today)) {
            write(r.get(1, UUID.class), "Your medicine is used up soon", "your medicine is used up around " + companies.get().date(r.get(2, LocalDate.class)) + ". You can still get more with your prescription. Ask for it on your page, and we make it ready for you.", "refill " + r.get(0) + " " + r.get(2));
            db.execute("UPDATE pharmacy.prescription SET reminded_on = next_on WHERE id = ?::uuid", r.get(0, UUID.class));
        }
    }
}
