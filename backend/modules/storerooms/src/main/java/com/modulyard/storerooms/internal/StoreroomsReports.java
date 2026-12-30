package com.modulyard.storerooms.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.storerooms.Storerooms.*;

import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class StoreroomsReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE), ON = Field.of("on", "On", Kind.DATE);
    /** What a stay s costs each month on a day, which is asked for twice. */
    static final String RATE = "coalesce((SELECT p.price FROM storerooms.price_change p WHERE p.contract_id = s.contract_id AND p.starts_on <= ?::date AND p.starts_on >= s.from_on ORDER BY p.starts_on DESC LIMIT 1), s.price)";
    private static final String ROOMS = " FROM storerooms.room r JOIN storerooms.floor f ON f.id = r.floor_id JOIN storerooms.house h ON h.id = f.house_id LEFT JOIN storerooms.stay s ON s.room_id = r.id AND " + StorageContracts.LIVE + " AND EXISTS (SELECT 1 FROM storerooms.contract c WHERE c.id = s.contract_id AND c.state IN ('ACTIVE', 'ENDED')) WHERE r.archived_at IS NULL AND NOT r.out_of_use";

    private final DSLContext db;
    private final LatePayers late;

    StoreroomsReports(DSLContext db, LatePayers late) {
        this.db = db;
        this.late = late;
    }

    private static Object percent(BigDecimal part, BigDecimal whole) { return whole == null || part == null || whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP); }

    @Bean
    Report storeroomsOccupiedReport() {
        return new Report("storerooms.occupied", "How full the houses are", "Rented rooms on this day, counted by rooms, by area and by money. Money compares what renters pay with the list price of every room.", StoreroomTypes.REPORTS, List.of(ON), a -> {
            var sheet = sheet(text("House"), text("Size"), number("Rooms"), number("Rented"), number("Rented, %"), number("Area, m²"), number("Area rented, %"), money("List price a month"), money("Rent a month"), number("Money, %"));
            var on = a.date("on");
            for (var r : db.fetch("SELECT h.name, r.size, count(*)::numeric, count(s.id)::numeric, sum(r.area), sum(r.area) FILTER (WHERE s.id IS NOT NULL), sum(r.price), sum(" + RATE + ")" + ROOMS + " GROUP BY h.id, h.name, r.size ORDER BY h.name, min(r.area)", on, on))
                sheet.row(0, null, r.get(0), size(r.get(1, String.class)), r.get(2), r.get(3), percent(r.get(3, BigDecimal.class), r.get(2, BigDecimal.class)), r.get(4), percent(nothing(r.get(5, BigDecimal.class)), r.get(4, BigDecimal.class)), r.get(6), nothing(r.get(7, BigDecimal.class)), percent(nothing(r.get(7, BigDecimal.class)), r.get(6, BigDecimal.class)));
            return sheet.done();
        });
    }
    private static BigDecimal nothing(BigDecimal n) { return n == null ? BigDecimal.ZERO : n; }
    private static String size(String size) { return size.charAt(0) + size.substring(1).toLowerCase(java.util.Locale.ROOT); }

    @Bean
    Report storeroomsRentRollReport() {
        return new Report("storerooms.rent_roll", "Rent roll", "Every rented room on this day, with its renter, what they pay, the list price and the deposit that we hold.", CONTRACT + ".view", List.of(ON), a -> {
            var sheet = sheet(text("House"), text("Room"), text("Contract"), text("Customer"), date("Since"), date("Until"), money("Rent"), money("List price"), number("Of the list, %"), money("Deposit held"));
            var on = a.date("on");
            for (var r : db.fetch("SELECT c.id, h.name, r.name, c.name, k.name, c.starts_on, c.ends_on, " + RATE + ", r.price, c.held FROM storerooms.stay s JOIN storerooms.contract c ON c.id = s.contract_id AND c.state IN ('ACTIVE', 'ENDED') JOIN contacts.contact k ON k.id = c.contact_id JOIN storerooms.room r ON r.id = s.room_id JOIN storerooms.floor f ON f.id = r.floor_id JOIN storerooms.house h ON h.id = f.house_id WHERE " + StorageContracts.LIVE + " ORDER BY h.name, r.name", on, on))
                sheet.row(0, "/r/" + CONTRACT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8), percent(r.get(7, BigDecimal.class), r.get(8, BigDecimal.class)), r.get(9));
            return sheet.done();
        });
    }
    @Bean
    Report storeroomsLateReport() {
        return new Report("storerooms.late", "Late payers", "Bills of storage customers that are past their day, the longest first, with the last step that was taken.", CONTRACT + ".view", List.of(), a -> {
            var sheet = sheet(text("Contract"), text("Customer"), text("Phone"), text("Oldest bill"), date("Due"), number("Days late"), money("Open"), text("Last step"));
            for (var l : late.list("", List.of())) sheet.row(0, "/r/" + CONTRACT + "/" + l.contract(), l.number(), l.customer(), l.phone(), l.invoice(), l.due(), l.days(), l.open(), l.step() == null ? "" : step(l.step()));
            return sheet.done();
        });
    }
    static String step(String step) { return switch (step) { case "REMINDER" -> "Reminded"; case "BLOCK" -> "Access blocked"; case "WARNING" -> "Last warning"; case "LIEN" -> "Goods kept as security"; default -> "Room may be cleared"; }; }

    @Bean
    Report storeroomsMovesReport() {
        return new Report("storerooms.moves", "Moves in and out", "Rentals that began or ended in these days, and how long those who left had stayed.", CONTRACT + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(date("On"), text("What"), text("Contract"), text("Customer"), text("House"), number("Days stayed"));
            for (var r : db.fetch("""
                    SELECT * FROM (SELECT c.starts_on AS on_day, 'In', c.id, c.name, k.name, h.name, NULL::int FROM storerooms.contract c JOIN contacts.contact k ON k.id = c.contact_id JOIN storerooms.house h ON h.id = c.house_id WHERE c.state IN ('ACTIVE', 'ENDED') AND c.starts_on BETWEEN ?::date AND ?::date
                    UNION ALL SELECT c.ends_on, 'Out', c.id, c.name, k.name, h.name, c.ends_on - c.starts_on FROM storerooms.contract c JOIN contacts.contact k ON k.id = c.contact_id JOIN storerooms.house h ON h.id = c.house_id WHERE c.state IN ('ACTIVE', 'ENDED') AND c.ends_on BETWEEN ?::date AND ?::date) x ORDER BY 1, 2, 4""", a.date("from"), a.date("to"), a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + CONTRACT + "/" + r.get(2), r.get(0), r.get(1), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }
    @Bean
    Report storeroomsStaysReport() {
        return new Report("storerooms.stays", "How long renters stay", "The average stay for each house and size, for rentals that ended in these days.", StoreroomTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("House"), text("Size"), number("Rentals"), number("Average days"), number("Longest"));
            for (var r : db.fetch("SELECT h.name, r.size, count(*)::int, round(avg(c.ends_on - c.starts_on), 0), max(c.ends_on - c.starts_on) FROM storerooms.contract c JOIN storerooms.house h ON h.id = c.house_id JOIN LATERAL (SELECT s.room_id FROM storerooms.stay s WHERE s.contract_id = c.id AND s.live ORDER BY s.from_on DESC LIMIT 1) s ON true JOIN storerooms.room r ON r.id = s.room_id WHERE c.state = 'ENDED' AND c.ends_on BETWEEN ?::date AND ?::date GROUP BY h.name, r.size ORDER BY 1, 4 DESC", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), size(r.get(1, String.class)), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }
    @Bean
    Report storeroomsKeptReport() {
        return new Report("storerooms.kept", "Goods we keep", "Every batch that is here, by its place.", GOODS + ".view", List.of(), a -> {
            var sheet = sheet(text("Place"), text("Number"), text("What"), text("Customer"), text("Contract"), number("Boxes"), date("Since"), money("A month"));
            for (var r : db.fetch("SELECT g.id, g.place, g.name, g.description, k.name, c.name, g.remaining, g.received_on, g.monthly * g.remaining FROM storerooms.goods g JOIN storerooms.contract c ON c.id = g.contract_id JOIN contacts.contact k ON k.id = c.contact_id WHERE g.remaining > 0 ORDER BY g.place, g.name"))
                sheet.row(0, "/r/" + GOODS + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8));
            return sheet.done();
        });
    }
}
