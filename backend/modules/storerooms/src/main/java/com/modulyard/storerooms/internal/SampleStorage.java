package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.*;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.storerooms.internal.StorageContracts.Start;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Two houses with rooms, renters who come, stay and leave, and an archive that we keep for an office. All of it is invented. */
@Component
class SampleStorage implements SampleData.Part {

    private final DSLContext db;
    private final Records records;
    private final StorageContracts contracts;
    private final StorageMoney money;
    private final Kept kept;
    private final Rooms rooms;
    private final Visitors visitors;

    SampleStorage(DSLContext db, Records records, StorageContracts contracts, StorageMoney money, Kept kept, Rooms rooms, Visitors visitors) {
        this.db = db;
        this.records = records;
        this.contracts = contracts;
        this.money = money;
        this.kept = kept;
        this.rooms = rooms;
        this.visitors = visitors;
    }

    @Override public int order() { return 112; }

    private static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    private static BigDecimal n(String number) { return new BigDecimal(number); }

    private UUID room(UUID floor, String name, String size, String area, String price, int row, int column, String... features) {
        return records.create(ROOM, with("name", name, "floorId", floor, "kind", name.startsWith("C") ? "CONTAINER" : name.startsWith("K") ? "ARCHIVE" : "ROOM", "size", size, "area", n(area), "price", n(price), "deposit", n(price), "features", features, "gridRow", row, "gridColumn", column, "outOfUse", false));
    }
    private UUID rent(UUID room, String name, LocalDate from, String insurance, String worth) {
        var contact = visitors.customer(name, name.toLowerCase().replace(' ', '.') + "@example.com", "+44 20 7946 0" + (200 + name.length()), "customer of the storage house");
        var c = contracts.start(new Start(room, contact, from, null, null, 1, null, null, insurance, n(worth), name, null, null, null, null, null, name, true, UUID.randomUUID()), contact, false, false);
        money.bill(c.id());
        return c.id();
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM storerooms.house LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = contracts.today();
        var month = today.withDayOfMonth(1);
        var terms = "Pay before the first day of each month. Keep nothing alive, stolen or dangerous in the room. Keep your access code to yourself. Tell us in time before you leave, and leave the room empty and clean.";
        var main = records.create(HOUSE, with("name", "Canal Street", "address", "12 Canal Street, London", "online", true, "payOnline", false, "terms", terms, "opens", "06:00", "closes", "22:00", "noticeDays", 14, "riseDays", 30, "reminderDays", 3, "blockDays", 14, "warningDays", 28, "lateDays", 7, "lateFee", n("10"), "coverBasic", n("0.2"), "coverExtended", n("0.4")));
        var yard = records.create(HOUSE, with("name", "Dock Yard", "address", "3 Dock Road, London", "online", false, "payOnline", false, "terms", terms, "opens", "00:00", "closes", "00:00", "noticeDays", 30, "riseDays", 30, "reminderDays", 3, "blockDays", 14, "warningDays", 28, "lateDays", 7, "lateFee", n("0"), "coverBasic", n("0"), "coverExtended", n("0")));
        UUID ground = records.create(FLOOR, with("name", "Ground floor", "houseId", main)), upper = records.create(FLOOR, with("name", "Upper floor", "houseId", main)), open = records.create(FLOOR, with("name", "Containers", "houseId", yard));
        var g = new UUID[8];
        for (int i = 0; i < 8; i++) g[i] = room(ground, "G" + (i + 1), i < 4 ? "SMALL" : i < 7 ? "MEDIUM" : "LARGE", i < 4 ? "2" : i < 7 ? "5" : "12", i < 4 ? "45" : i < 7 ? "85" : "160", i / 4 + 1, i % 4 + 1, i == 7 ? new String[]{"Drive-up", "Power"} : new String[]{"Heated"});
        var u = new UUID[6];
        for (int i = 0; i < 6; i++) u[i] = room(upper, "U" + (i + 1), i < 4 ? "SMALL" : "MEDIUM", i < 4 ? "2" : "5", i < 4 ? "39" : "75", i / 3 + 1, i % 3 + 1, "Heated", "Lift");
        var c = new UUID[4];
        for (int i = 0; i < 4; i++) c[i] = room(open, "C" + (i + 1), "LARGE", "14", "110", 1, i + 1, "Drive-up");
        var archive = room(ground, "K1", "LARGE", "20", "0", 3, 1, "Heated");

        rent(g[0], "Nora Lind", month.minusMonths(5), "BASIC", "4000");
        rent(g[4], "Peter Vance", month.minusMonths(2).plusDays(9), "NONE", "0");
        rent(g[7], "Oak Joinery", month.minusMonths(8), "EXTENDED", "15000");
        var leaves = rent(u[0], "Mira Sand", month.minusMonths(3), "BASIC", "1500");
        contracts.notice(contracts.get(leaves, true), today.plusDays(20));
        rent(u[4], "Tom Hale", today.minusDays(3), "NONE", "0");
        rent(c[1], "Reed Events", month.minusMonths(4), "NONE", "0");
        var office = rent(archive, "Marsh and Cole", month.minusMonths(1), "NONE", "0");
        var files = kept.receive(contracts.get(office, true), new Kept.Receive("Files of the years 2018 to 2021", 48, "Rack 2, shelf A", n("0.60"), n("2")));
        kept.receive(contracts.get(office, true), new Kept.Receive("Signed contracts", 12, "Rack 2, shelf B", n("0.80"), n("2")));
        kept.order(files, null, new Kept.Ask(3, "RETURN", "Boxes 7 to 9, please bring them to the front desk."));
        rooms.wait(new Rooms.Wait(yard, "MEDIUM", "Ivy Grant", "ivy.grant@example.com", null));
        rooms.round(ground, "Locks and lights", today, "Is every lock closed? Does the light work?");
    }
}
