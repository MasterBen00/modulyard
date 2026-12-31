package com.modulyard.laundry.internal;

import static com.modulyard.laundry.Laundry.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LaundryTypes {

    static final String COUNTER = "laundry.counter.work", FLOOR = "laundry.floor.work", DRIVE = "laundry.round.drive", MONEY = "laundry.money.record", REPORTS = "laundry.reports.see", SETTINGS = "laundry.settings.manage", CREDIT_SALE = "laundry.account.allow", DECIDE = "laundry.claim.decide";
    static final List<String> NEEDS = List.of("contacts", "catalogue", "accounting");
    private static final String LOCKED = "Use the Laundry pages to change this record.";

    @Bean ModuleTables laundryTables() { return new ModuleTables("laundry", NEEDS); }
    @Bean NumberSeries laundryOrderNumbers() { return new NumberSeries("LDY", "Laundry orders"); }
    @Bean NumberSeries laundryRoundNumbers() { return new NumberSeries("LRT", "Laundry rounds"); }
    @Bean NumberSeries laundryLinenNumbers() { return new NumberSeries("LNC", "Linen deliveries"); }

    @Bean
    ModuleManifest laundryManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(COUNTER, "Take and hand out laundry orders", false), new Permission(FLOOR, "Scan pieces and run machines", false),
                new Permission(DRIVE, "Work on collection and delivery rounds", false), new Permission(MONEY, "Record laundry money", false, Staff.NOTHING),
                new Permission(DECIDE, "Decide laundry claims", false, Staff.NOTHING),
                new Permission(REPORTS, "See laundry reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change laundry settings", false, Staff.NOTHING),
                new Permission(CREDIT_SALE, "Allow an order to go out on account", false, Staff.NOTHING)));
        types.stream().filter(t -> t.key().startsWith("laundry.")).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("laundry", "Laundry", NEEDS, all);
    }

    @Bean RunningBillType laundryOrderBill() {
        return new RunningBillType(TICKET, "Laundry order", MONEY, MONEY, MONEY, r -> r.number("total"), r -> "The counter price is fixed.", null);
    }

    @Bean PersonalData laundryPersonalData() {
        return new PersonalData(
                Place.of("Laundry orders", TICKET).where("t.contact_id = who.contact").erase("note").busyWhen("t.state NOT IN ('OUT', 'CANCELLED')", "There are pieces of this order still at the laundry."),
                Place.of("Laundry pieces", PIECE).where("t.ticket_id IN (SELECT id FROM laundry.ticket WHERE contact_id = who.contact)").erase("brand", "stains", "damage", "photo", "wishes"),
                Place.of("Laundry claims", CLAIM).where("t.piece_id IN (SELECT p.id FROM laundry.piece p JOIN laundry.ticket o ON o.id = p.ticket_id WHERE o.contact_id = who.contact)").erase("reason = 'Erased'", "decision_note").busyWhen("t.decision = 'OPEN'", "There is an open laundry claim."),
                Place.of("Laundry visits", STOP).where("lower(t.email) = lower(who.email)").erase("name = 'Erased'", "address = 'Erased'", "phone", "email", "photo", "signature", "note")
                        .busyWhen("t.state = 'WAITING' OR t.weekly", "A collection or delivery is still scheduled."));
    }

    private static Field name() { return Field.text("name", "Name").asRequired().searchable(); }
    private static Field amount(String key, String title) { return Field.of(key, title, Kind.MONEY); }
    private static Field number(String key, String title) { return Field.of(key, title, Kind.DECIMAL); }
    private static Field whole(String key, String title) { return Field.of(key, title, Kind.WHOLE_NUMBER); }
    private static Field yes(String key, String title) { return Field.of(key, title, Kind.YES_NO); }
    private static Field date(String key, String title) { return Field.of(key, title, Kind.DATE); }
    private static Field note(String key, String title) { return Field.of(key, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field file() { return Field.of("photo", "Photo", Kind.FILE).hiddenInList(); }
    private static Field item() { return Field.link("itemId", "Item on the invoice", Catalogue.ITEM); }
    private static Field customer() { return Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true"); }
    private static Field serial() { return Field.text("number", "Number").searchable(); }
    private static Field unit() { return Field.choice("unit", "Charge by", "PIECE", "Piece", "KG", "Kg").asRequired().startingWith("PIECE"); }
    private static Field service() { return Field.choice("service", "Service", "WASH", "Wash", "DRY_CLEAN", "Dry clean", "IRON", "Iron", "REPAIR", "Repair"); }

    private static RecordType system(String key, String title, String plural, String name, Field... fields) {
        return new RecordType(key, title, plural, key, name, java.util.Arrays.stream(fields).map(Field::asReadOnly).toArray(Field[]::new))
                .createdBySystem().lockedWhen(r -> Optional.of(LOCKED)).beforeArchive(r -> { throw Problem.conflict(LOCKED); });
    }

    @Bean RecordType laundryRate(DSLContext db) {
        return RecordType.forSetUp(RATE, "Laundry price", "Laundry prices", RATE, "name", name(), service().asRequired(), unit(),
                date("startsOn", "Starts on").asRequired().startingWith("TODAY"), number("minimum", "Quantity from").asRequired().startingWith("0"), amount("price", "Price with tax").asRequired(), item())
                .sortedBy("name").beforeSave(d -> {
                    named(d, "name", 80);
                    bounded(d, "minimum", 0, 10000, "PIECE".equals(d.text("unit")) ? 0 : 3);
                    bounded(d, "price", 0, 1000000, 4);
                    if (!d.isNew() && List.of("name", "service", "unit").stream().anyMatch(k -> !Objects.equals(d.get(k), d.before().get(k))) &&
                            db.fetchOne("SELECT 1 FROM laundry.prepaid WHERE rate_id = ?::uuid LIMIT 1", d.before().id()) != null)
                        d.problem("name", "A package uses this price. Add a new price instead.");
                    if (d.problems().isEmpty() && db.fetchOne("SELECT 1 FROM laundry.rate WHERE lower(name) = lower(?) AND service = ? AND unit = ? AND starts_on = ?::date AND minimum = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1",
                            d.text("name"), d.text("service"), d.text("unit"), d.date("startsOn"), d.number("minimum"), d.isNew() ? null : d.before().id()) != null)
                        d.problem("minimum", "There is already a price from this quantity on this date.");
                });
    }

    @Bean RecordType laundryProgram() {
        return RecordType.forSetUp(PROGRAM, "Machine program", "Machine programs", PROGRAM, "name", name(), Field.text("machine", "Machine").asRequired(), whole("heat", "Set temperature in °C").asRequired(),
                yes("tumble", "Tumble").startingWith("false"), yes("bleach", "Uses bleach").startingWith("false"), Field.text("chemical", "Chemical used"))
                .sortedBy("machine").beforeSave(d -> { named(d, "name", 80); named(d, "machine", 80); bounded(d, "heat", 0, 120, 0); });
    }

    @Bean RecordType laundryWindow(DSLContext db, LaundryStore store) {
        return RecordType.forSetUp(WINDOW, "Collection window", "Collection windows", WINDOW, "name", name(), whole("weekday", "Day of week (1 for Monday)").asRequired(),
                Field.text("startsAt", "Start (HH:MM)").asRequired(), Field.text("endsAt", "End (HH:MM)").asRequired(), whole("capacity", "Bookings allowed").asRequired())
                .sortedBy("weekday").beforeSave(d -> {
                    named(d, "name", 80);
                    bounded(d, "weekday", 1, 7, 0);
                    bounded(d, "capacity", 1, 100, 0);
                    for (var k : List.of("startsAt", "endsAt")) if (d.text(k) == null || !d.text(k).matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")) d.problem(k, "Use a time like 09:30.");
                    if (d.problems().isEmpty() && d.text("startsAt").compareTo(d.text("endsAt")) >= 0) d.problem("endsAt", "Choose a time after the start.");
                    if (d.isNew() || !d.problems().isEmpty()) return;
                    int booked = db.fetchSingle("""
                            SELECT coalesce(max(used),0)::int FROM (SELECT count(*) AS used FROM laundry.stop
                            WHERE window_id = ?::uuid AND on_date >= ?::date AND state <> 'CANCELLED' GROUP BY on_date) days
                            """, d.before().id(), store.today()).get(0, Integer.class);
                    if (booked > (int) d.get("capacity")) d.problem("capacity", "This is less than the number of stops already booked.");
                    if (booked > 0) for (var k : List.of("weekday", "startsAt", "endsAt")) if (!Objects.equals(d.get(k), d.before().get(k)))
                        d.problem(k, "There are already stops booked in this window. Add a new window.");
                }).beforeArchive(r -> {
                    if (db.fetchOne("SELECT 1 FROM laundry.stop WHERE window_id = ?::uuid AND on_date >= ?::date AND state = 'WAITING' LIMIT 1", r.id(), store.today()) != null)
                        throw Problem.conflict("There are still stops booked in this window.");
                });
    }

    @Bean RecordType laundryContract(DSLContext db, LaundryStore store) {
        return RecordType.forSetUp(CONTRACT, "Linen contract", "Linen contracts", CONTRACT, "name", name(), customer().asRequired(), item(), unit(), amount("price", "Wash price with tax").asRequired(),
                yes("rented", "Laundry owns the linen").startingWith("false"), amount("rent", "Rent per unit delivered").asRequired().startingWith("0"), amount("lossPrice", "Price per unit lost").asRequired().startingWith("0"),
                whole("weekday", "Delivery day (1 for Monday)").asRequired(), date("startsOn", "Starts on").asRequired().startingWith("TODAY"), date("endsOn", "Ends on"), number("openingStock", "Linen at the customer when starting").asRequired().startingWith("0"))
                .sortedBy("name").beforeSave(d -> {
                    named(d, "name", 100);
                    for (var key : List.of("price", "rent", "lossPrice")) bounded(d, key, 0, 1000000, 4);
                    bounded(d, "openingStock", 0, 10000, "PIECE".equals(d.text("unit")) ? 0 : 3);
                    bounded(d, "weekday", 1, 7, 0);
                    if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "Choose a date on or after the start.");
                    if (!d.yes("rented") && d.number("rent") != null && d.number("lossPrice") != null && (d.number("rent").signum() > 0 || d.number("lossPrice").signum() > 0)) d.problem("rented", "Rent and loss prices apply only to linen you own.");
                    if (!d.isNew() && db.fetchOne("SELECT 1 FROM laundry.linen WHERE contract_id = ?::uuid LIMIT 1", d.before().id()) != null) {
                        for (var k : List.of("unit", "contactId", "openingStock", "rented", "startsOn")) if (!Objects.equals(d.get(k), d.before().get(k))) d.problem(k, "This is fixed after the first delivery.");
                    }
                    if (d.link("contactId") != null && db.fetchOne("SELECT 1 FROM contacts.contact WHERE id = ?::uuid AND customer AND NOT blocked AND archived_at IS NULL LIMIT 1", d.link("contactId")) == null)
                        d.problem("contactId", "Choose a customer who can place orders.");
                }).beforeArchive(r -> {
                    if (r.date("endsOn") == null || !r.date("endsOn").isBefore(store.today()) || db.fetchOne("""
                            SELECT 1 FROM laundry.linen l WHERE contract_id = ?::uuid AND service_amount + rent_amount + loss_amount > 0
                              AND NOT EXISTS (SELECT 1 FROM laundry.linen_month m WHERE m.contract_id = l.contract_id AND m.month = date_trunc('month',l.on_date)::date) LIMIT 1
                            """, r.id()) != null) throw Problem.conflict("End the contract and bill its deliveries first.");
                });
    }

    @Bean RecordType laundryTicket() {
        return system(TICKET, "Laundry order", "Laundry orders", "number", serial(), customer(), date("takenOn", "Taken on"), date("promisedOn", "Promised on"),
                whole("pieceCount", "Pieces"), yes("express", "Express"), yes("accountSale", "On account"), date("readyOn", "Ready on"),
                Field.choice("state", "State", "WORK", "In work", "READY", "Ready", "PART", "Part collected", "OUT", "Collected", "CANCELLED", "Cancelled"), amount("total", "Total"), note("note", "Order note"))
                .sortedBy("-number").printed(r -> "Laundry order " + r.text("number"), r -> "Bring this ticket when you collect.", "note");
    }

    @Bean RecordType laundryPiece() {
        return system(PIECE, "Tagged piece", "Tagged pieces", "tag", Field.text("tag", "Tag").searchable(), Field.text("name", "Piece"), service(),
                Field.link("ticketId", "Order", TICKET), Field.link("rateId", "Price", RATE).hiddenInList(), Field.link("prepaidId", "Package", PREPAID).hiddenInList(),
                number("quantity", "Pieces or kg"), amount("amount", "Charge"), Field.text("step", "Step"), Field.text("place", "Rail or shelf"), yes("handedOut", "Handed out"),
                yes("missing", "Missing"), yes("writtenOff", "Written off"), Field.text("colour", "Colour"), Field.text("brand", "Brand"), note("stains", "Stains"), note("damage", "Damage"),
                file(), amount("declaredValue", "Declared value"), Field.of("wishes", "Wishes", Kind.TAGS), yes("noTumble", "Do not tumble"), yes("noBleach", "Do not bleach"),
                Field.of("noChemicals", "Chemicals to avoid", Kind.TAGS), whole("maxHeat", "Highest temperature in °C"), whole("progress", "Steps complete").hiddenInList()).sortedBy("tag");
    }

    @Bean RecordType laundryPrepaid() {
        return system(PREPAID, "Prepaid package", "Prepaid packages", "name", name(), customer(), Field.link("rateId", "Price", RATE), whole("originalCount", "Pieces bought"), whole("remaining", "Pieces left"),
                date("expiresOn", "Expires on"), amount("price", "Paid"), Field.link("invoiceId", "Invoice", Accounting.INVOICE), Field.link("paymentId", "Receipt", Accounting.RECEIPT));
    }

    @Bean RecordType laundryLoad() {
        return system(LOAD, "Machine load", "Machine loads", "name", Field.text("name", "Program"), Field.link("programId", "Machine program", PROGRAM), Field.text("machine", "Machine"),
                whole("heat", "Set temperature in °C"), whole("checkedHeat", "Checked temperature in °C"), yes("tumble", "Tumble"), yes("bleach", "Bleach"),
                Field.text("chemical", "Chemical"), Field.of("startedAt", "Started", Kind.MOMENT), Field.of("finishedAt", "Finished", Kind.MOMENT)).sortedBy("-startedAt");
    }

    @Bean RecordType laundryClaim() {
        return system(CLAIM, "Laundry claim", "Laundry claims", "name", Field.text("name", "Tag").searchable(), Field.link("pieceId", "Piece", PIECE),
                Field.choice("kind", "Claim", "DAMAGE", "Damage", "LOSS", "Loss"), note("reason", "Reason"), date("openedOn", "Opened on"), amount("value", "Claimed value"),
                Field.choice("decision", "Decision", "OPEN", "Open", "DECLINED", "Declined", "CREDIT", "Credited", "PAID", "Paid"), note("decisionNote", "Decision note"), amount("award", "Award"), date("decidedOn", "Decided on"),
                Field.link("entryId", "Payment entry", Accounting.ENTRY), Field.link("creditId", "Credit note", Accounting.INVOICE)).sortedBy("-openedOn");
    }

    @Bean RecordType laundryRound() {
        return system(ROUND, "Laundry round", "Laundry rounds", "number", serial(), date("onDate", "Date"), Field.text("driver", "Driver")).sortedBy("-onDate");
    }

    @Bean RecordType laundryStop() {
        return system(STOP, "Laundry stop", "Laundry stops", "name", name(), Field.link("roundId", "Round", ROUND), Field.link("windowId", "Window", WINDOW), Field.link("ticketId", "Order", TICKET),
                Field.link("repeatOf", "First stop", STOP).hiddenInList(), yes("weekly", "Repeats weekly"), date("onDate", "Date"), note("address", "Address"), Field.of("phone", "Phone", Kind.PHONE),
                Field.of("email", "Email", Kind.EMAIL), Field.text("windowName", "Time"), Field.choice("kind", "Kind", "COLLECT", "Collection", "DELIVER", "Delivery"),
                Field.choice("state", "State", "WAITING", "Waiting", "DONE", "Done", "MISSED", "Missed", "CANCELLED", "Cancelled"), whole("bags", "Bags"), file(), note("signature", "Signature"),
                note("note", "Stop note"), Field.of("doneAt", "Done at", Kind.MOMENT)).sortedBy("onDate");
    }

    @Bean RecordType laundryLinen() {
        return system(LINEN, "Linen delivery", "Linen deliveries", "number", serial(), Field.link("contractId", "Contract", CONTRACT), date("onDate", "Date"),
                item().hiddenInList(), number("dirty", "Dirty in"), number("clean", "Clean out"), number("shrinkage", "Linen lost"), amount("serviceAmount", "Wash charge"),
                amount("rentAmount", "Rent"), amount("lossAmount", "Loss charge"), note("note", "Delivery note")).sortedBy("-onDate");
    }

    private static void named(Draft d, String field, int max) {
        var s = d.text(field) == null ? "" : d.text(field).strip();
        if (s.isEmpty() || s.length() > max) d.problem(field, "Enter a name up to " + max + " characters.");
        else d.set(field, s);
    }
    private static void bounded(Draft d, String field, int min, int max, int scale) {
        if (d.get(field) == null) { d.problem(field, "Enter a number."); return; }
        var n = new java.math.BigDecimal(d.get(field).toString()).stripTrailingZeros();
        if (n.compareTo(java.math.BigDecimal.valueOf(min)) < 0 || n.compareTo(java.math.BigDecimal.valueOf(max)) > 0 || n.scale() > scale)
            d.problem(field, "Enter " + min + " to " + max + (scale == 0 ? " without decimals." : ", with at most " + scale + " decimals."));
    }
}
