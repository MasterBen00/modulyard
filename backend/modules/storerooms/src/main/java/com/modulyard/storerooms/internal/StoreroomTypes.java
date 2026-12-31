package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import org.springframework.beans.factory.ObjectProvider;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class StoreroomTypes {

    static final String DESK = "storerooms.desk.work", CARE = "storerooms.floor.work", STORE = "storerooms.store.work",
            MONEY = "storerooms.money.record", DEBT = "storerooms.debt.act", REPORTS = "storerooms.reports.see", SETTINGS = "storerooms.settings.manage";
    private static final List<String> NEEDS = List.of("contacts", "catalogue", "accounting");
    private static final List<String> TYPES = List.of(HOUSE, FLOOR, ROOM, CONTRACT, RUN, GOODS, ORDER, WAIT, ROUND);

    /** The contract itself stays, as the books point at it. Signed names, addresses and door codes go. */
    @Bean static com.modulyard.platform.PersonalData storeroomsPersonalData() {
        var mine = "t.contract_id IN (SELECT c.id FROM storerooms.contract c WHERE c.contact_id = who.contact)";
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Waiting for a storage room", "storerooms.waiting").where("lower(t.email) = who.email").delete(),
                com.modulyard.platform.PersonalData.Place.of("Door codes of a storage room", "storerooms.access_pass").where(mine).erase("person = 'Erased ' || t.id", "disabled = true"),
                com.modulyard.platform.PersonalData.Place.of("Goods kept in storage", "storerooms.goods").where(mine).erase("description = 'Erased'"),
                com.modulyard.platform.PersonalData.Place.of("Storage contracts", "storerooms.contract").erase("email", "phone", "second_name", "second_email", "signature = 'Erased'", "inspection")
                        .busyWhen("t.state IN ('HELD', 'ACTIVE') OR t.held > 0", "They still rent a storage room, or their deposit was not given back."));
    }

    @Bean ModuleTables storeroomsTables() { return new ModuleTables("storerooms", NEEDS); }
    @Bean NumberSeries storeroomsContractNumbers() { return new NumberSeries("STC", "Storage contracts"); }
    @Bean NumberSeries storeroomsRunNumbers() { return new NumberSeries("STB", "Storage bill runs"); }
    @Bean NumberSeries storeroomsGoodsNumbers() { return new NumberSeries("STK", "Kept goods"); }
    @Bean NumberSeries storeroomsOrderNumbers() { return new NumberSeries("STO", "Orders from store"); }

    @Bean ModuleManifest storeroomsManifest(List<RecordType> types) {
        var permissions = new ArrayList<>(List.of(
                permission(DESK, "Rent rooms and manage contracts"), permission(CARE, "Check rooms and do rounds"),
                permission(STORE, "Receive and move kept goods"), permission(MONEY, "Run bills and record money"),
                permission(DEBT, "Record proof of debt notices"), permission(REPORTS, "See storage reports"), permission(SETTINGS, "Manage storage settings and gate keys")));
        for (var type : types) if (TYPES.contains(type.key())) permissions.addAll(type.permissions());
        return new ModuleManifest("storerooms", "Storage for others", NEEDS, permissions, true);
    }

    @Bean RunningBillType storeroomsBill(ObjectProvider<StorageMoney> money) {
        return new RunningBillType(CONTRACT, "Storage", MONEY, MONEY, MONEY, r -> money.getObject().worth(r), r -> r.is("state", "EXPIRED") ? "This reservation has ended." : null, r -> money.getObject().paid(r));
    }

    private static Permission permission(String key, String title) { return new Permission(key, title, false, Staff.NOTHING); }
    private static Field name() { return Field.text("name", "Name").asRequired().searchable(); }
    private static Field text(String key, String label) { return Field.text(key, label); }
    private static Field note(String key, String label) { return Field.of(key, label, Kind.LONG_TEXT).hiddenInList(); }
    private static Field yes(String key, String label) { return Field.of(key, label, Kind.YES_NO).startingWith("false"); }
    private static Field whole(String key, String label, int initial) { return Field.of(key, label, Kind.WHOLE_NUMBER).asRequired().startingWith(String.valueOf(initial)); }
    private static Field money(String key, String label) { return Field.of(key, label, Kind.MONEY).asRequired().startingWith("0"); }
    private static Field date(String key, String label) { return Field.of(key, label, Kind.DATE); }
    private static Field link(String key, String label, String type) { return Field.link(key, label, type).asRequired(); }

    private static RecordType system(String key, String title, String plural, Field... fields) {
        return new RecordType(key, title, plural, key, "name", fields).createdBySystem().sortedBy("-name")
                .lockedWhen(r -> Optional.of("Use the storage controls to make changes."))
                .beforeArchive(r -> { throw Problem.conflict("Keep this record for the storage history."); });
    }

    @Bean RecordType storeroomsHouse(DSLContext db) {
        return RecordType.forSetUp(HOUSE, "House", "Houses", HOUSE, "name", name(), text("address", "Address"), yes("online", "Offer rooms online"), yes("payOnline", "Require payment online"), note("terms", "Rental terms"),
                text("opens", "Access opens (HH:mm)").asRequired().startingWith("07:00"), text("closes", "Access closes (HH:mm)").asRequired().startingWith("22:00"),
                whole("noticeDays", "Days of notice", 30), whole("riseDays", "Days before a price rise", 30), whole("reminderDays", "Days before a reminder", 3),
                whole("blockDays", "Days before blocking access", 14), whole("warningDays", "Days before the last warning", 28), whole("lateDays", "Days before the late fee", 7), money("lateFee", "Late fee"),
                Field.of("coverBasic", "Basic cover, percent of the value for a month", Kind.DECIMAL).asRequired().startingWith("0").hiddenInList(), Field.of("coverExtended", "Extended cover, percent of the value for a month", Kind.DECIMAL).asRequired().startingWith("0").hiddenInList(),
                Field.link("taxGroupId", "Tax on rent and cover", Catalogue.TAX_GROUP).hiddenInList())
                .beforeSave(d -> {
                    Actor.current().require(SETTINGS);
                    for (var key : List.of("opens", "closes")) {
                        try { if (d.text(key) == null || !d.text(key).matches("[0-9]{2}:[0-9]{2}")) throw new IllegalArgumentException(); LocalTime.parse(d.text(key)); }
                        catch (IllegalArgumentException | java.time.DateTimeException e) { d.problem(key, "Enter a time such as 07:00."); }
                    }
                    for (var key : List.of("noticeDays", "riseDays", "reminderDays", "blockDays", "warningDays", "lateDays")) range(d, key, key.equals("riseDays") ? 1 : 0, 365);
                    if (n(d, "blockDays") < n(d, "reminderDays")) d.problem("blockDays", "Allow time after the reminder.");
                    if (n(d, "warningDays") < n(d, "blockDays")) d.problem("warningDays", "Allow time after access is blocked.");
                    positive(d, "lateFee", false); positive(d, "coverBasic", false); positive(d, "coverExtended", false);
                    if (d.yes("online") && (d.text("terms") == null || d.text("terms").isBlank())) d.problem("terms", "Write the terms before offering rooms online.");
                }).beforeArchive(r -> {
                    Actor.current().require(SETTINGS);
                    children(db, "floor", "house_id", r.id());
                });
    }

    @Bean RecordType storeroomsFloor(DSLContext db) {
        return RecordType.forSetUp(FLOOR, "Floor", "Floors", FLOOR, "name", name(), link("houseId", "House", HOUSE))
                .beforeSave(d -> {
                    Actor.current().require(SETTINGS);
                    if (!d.isNew() && !Objects.equals(d.link("houseId"), d.before().link("houseId"))) d.problem("houseId", "Add a new floor in the other house.");
                    parent(db, d, "house", "houseId");
                }).beforeArchive(r -> {
                    Actor.current().require(SETTINGS);
                    children(db, "room", "floor_id", r.id());
                });
    }

    @Bean RecordType storeroomsRoom(DSLContext db) {
        return RecordType.forSetUp(ROOM, "Room", "Rooms", ROOM, "name", name(), link("floorId", "Floor", FLOOR),
                Field.choice("kind", "Kind", "ROOM", "Room", "CONTAINER", "Container", "BOAT", "Boat space", "CARAVAN", "Caravan space", "ARCHIVE", "Archive").asRequired().startingWith("ROOM"),
                Field.choice("size", "Size", "SMALL", "Small", "MEDIUM", "Medium", "LARGE", "Large").asRequired().startingWith("SMALL"),
                Field.of("area", "Area in square metres", Kind.DECIMAL).asRequired(), money("price", "Monthly list price"), money("deposit", "Deposit"),
                Field.of("features", "Features such as heated, drive-up or power", Kind.TAGS), whole("gridRow", "Row on the plan", 1),
                whole("gridColumn", "Column on the plan", 1), yes("outOfUse", "Out of use"))
                .beforeSave(d -> {
                    Actor.current().require(SETTINGS);
                    parent(db, d, "floor", "floorId");
                    if (!d.isNew() && !Objects.equals(d.link("floorId"), d.before().link("floorId"))) d.problem("floorId", "Add a new room on the other floor.");
                    positive(d, "area", true); positive(d, "price", false); positive(d, "deposit", false);
                    range(d, "gridRow", 1, 100); range(d, "gridColumn", 1, 12);
                    if (d.get("features") == null) d.set("features", new String[0]);
                }).beforeArchive(r -> {
                    Actor.current().require(SETTINGS);
                    children(db, "stay", "room_id", r.id());
                });
    }

    @Bean RecordType storeroomsContract() {
        return system(CONTRACT, "Storage contract", "Storage contracts", name(), link("contactId", "Customer", Contacts.CONTACT), link("houseId", "House", HOUSE),
                date("startsOn", "First day"), date("endsOn", "First day after rental"), Field.choice("state", "State", "HELD", "Reserved", "ACTIVE", "Active", "ENDED", "Ended", "EXPIRED", "Expired"),
                money("price", "Starting monthly price"), money("deposit", "Deposit"), money("held", "Deposit held"), whole("months", "Months per bill", 1),
                Field.of("discount", "First months discount, percent", Kind.DECIMAL), whole("discountMonths", "Months with discount", 0),
                whole("noticeDays", "Days of notice", 30), Field.choice("insurance", "Cover", "NONE", "No cover from us", "BASIC", "Basic cover", "EXTENDED", "Extended cover"), money("goodsValue", "Value of goods"),
                text("email", "Email"), text("phone", "Phone"), text("secondName", "Second person"), text("secondEmail", "Second person's email"),
                note("inspection", "Room check"));
    }

    @Bean RecordType storeroomsBillRun() { return system(RUN, "Bill run", "Bill runs", name(), date("onDate", "Run date"), whole("invoiceCount", "Invoices made", 0)); }
    @Bean RecordType storeroomsGoods() {
        return system(GOODS, "Batch of kept goods", "Kept goods", name(), link("contractId", "Contract", CONTRACT), note("description", "What is kept"),
                whole("quantity", "Boxes received", 1), whole("remaining", "Boxes here", 1), text("place", "Place"), date("receivedOn", "Received on"), money("monthly", "Per box per month"), money("movement", "Per box moved"));
    }
    @Bean RecordType storeroomsOrder() {
        return system(ORDER, "Order from store", "Orders from store", name(), link("goodsId", "Kept goods", GOODS), whole("quantity", "Boxes", 1),
                Field.choice("kind", "What to do", "RETURN", "Return", "DESTROY", "Destroy"), Field.choice("state", "State", "ASKED", "Asked", "DONE", "Done", "CANCELLED", "Cancelled"),
                date("askedOn", "Asked on"), date("doneOn", "Done on"), note("certificate", "Certificate"), note("note", "Request"));
    }
    @Bean RecordType storeroomsWaiting() {
        return system(WAIT, "Waiting customer", "Waiting list", name(), link("houseId", "House", HOUSE), text("size", "Size"), text("email", "Email"), text("phone", "Phone"),
                Field.of("askedAt", "Joined", Kind.MOMENT), Field.of("offeredAt", "Asked about a room", Kind.MOMENT));
    }
    @Bean RecordType storeroomsRound() {
        return new RecordType(ROUND, "Room task", "Room tasks", ROUND, "name", name(), link("roomId", "Room", ROOM), date("dueOn", "Due on").asRequired(),
                date("doneOn", "Done on").asReadOnly(), note("note", "What to check"))
                .beforeSave(d -> Actor.current().require(CARE)).beforeArchive(r -> Actor.current().require(CARE)).sortedBy("dueOn");
    }

    private static int n(Draft d, String key) { return d.get(key) instanceof Number n ? n.intValue() : -1; }
    private static void range(Draft d, String key, int low, int high) { if (n(d, key) < low || n(d, key) > high) d.problem(key, "Enter a number between " + low + " and " + high + "."); }
    private static void positive(Draft d, String key, boolean strict) {
        if (d.number(key) == null || d.number(key).signum() < (strict ? 1 : 0)) d.problem(key, strict ? "Enter a number above zero." : "Enter zero or more.");
    }
    private static void parent(DSLContext db, Draft d, String table, String key) {
        if (db.fetchOne("SELECT id FROM storerooms." + table + " WHERE id = ?::uuid AND archived_at IS NULL FOR SHARE", d.link(key)) == null) d.problem(key, "Choose an open record.");
    }
    private static void children(DSLContext db, String table, String key, java.util.UUID id) {
        if (db.fetchOne("SELECT 1 FROM storerooms." + table + " WHERE " + key + " = ?::uuid LIMIT 1", id) != null) throw Problem.conflict("Other storage records still use this one.");
    }
}
