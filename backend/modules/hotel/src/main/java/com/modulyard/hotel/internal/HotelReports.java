package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.Company;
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
class HotelReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    /** Each night and what was sold. Closed days keep the rooms they had; the others count the rooms of today. */
    static final String NIGHTS = """
            SELECT d::date AS day, coalesce(z.rooms, (SELECT count(*) FROM hotel.room WHERE archived_at IS NULL)) AS rooms, coalesce(z.blocked, (SELECT count(DISTINCT room_id) FROM hotel.block WHERE archived_at IS NULL AND d::date BETWEEN first_day AND last_day)) AS blocked, s.sold, s.guests, s.room, s.board
              FROM generate_series(?::date, ?::date, interval '1 day') d LEFT JOIN hotel.closed_day z ON z.date = d::date
              CROSS JOIN LATERAL (SELECT count(*) AS sold, coalesce(sum(r.adults + r.children), 0) AS guests, coalesce(sum(n.room), 0) AS room, coalesce(sum(n.board), 0) AS board FROM hotel.night n JOIN hotel.reservation r ON r.id = n.reservation_id WHERE n.date = d::date AND r.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND r.archived_at IS NULL) s""";
    private final DSLContext db;

    HotelReports(DSLContext db) { this.db = db; }

    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }
    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return all.signum() <= 0 ? null : part.movePointRight(2).divide(all, 1, RoundingMode.HALF_UP); }
    private static BigDecimal each(BigDecimal amount, BigDecimal count) { return count.signum() <= 0 ? null : amount.divide(count, 2, RoundingMode.HALF_UP); }

    @Bean
    Report hotelNights() {
        return new Report("hotel.nights", "Rooms sold by night", "How full the hotel was or will be, the average price of a sold room, and what each room that could be sold brought in.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Night"), number("Rooms"), number("Out of order"), number("Sold"), number("Full, %"), number("Guests"), money("Rooms, with tax"), money("For a sold room"), money("For each room"), money("Meals"));
            BigDecimal rooms = BigDecimal.ZERO, off = BigDecimal.ZERO, sold = BigDecimal.ZERO, guests = BigDecimal.ZERO, income = BigDecimal.ZERO, board = BigDecimal.ZERO;
            for (var r : db.fetch(NIGHTS + " ORDER BY 1", a.date("from"), a.date("to"))) {
                var open = n(r.get(1)).subtract(n(r.get(2)));
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), percent(n(r.get(3)), open), r.get(4), r.get(5), each(n(r.get(5)), n(r.get(3))), each(n(r.get(5)), open), r.get(6));
                rooms = rooms.add(n(r.get(1)));
                off = off.add(n(r.get(2)));
                sold = sold.add(n(r.get(3)));
                guests = guests.add(n(r.get(4)));
                income = income.add(n(r.get(5)));
                board = board.add(n(r.get(6)));
            }
            var open = rooms.subtract(off);
            return sheet.total("Total", rooms, off, sold, percent(sold, open), guests, income, each(income, sold), each(income, open), board).done();
        });
    }

    private Report grouped(String key, String title, String about, String first, String what, String join) {
        return new Report(key, title, about, HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text(first), number("Reservations"), number("Nights"), number("Share, %"), money("Rooms, with tax"), money("For a night"), number("Nights each"), number("Cancelled, %"), number("Did not come, %"));
            var rows = db.fetch("SELECT " + what + ", count(DISTINCT r.id) FILTER (WHERE r.state IN ('BOOKED', 'IN_HOUSE', 'OUT')), count(*) FILTER (WHERE r.state IN ('BOOKED', 'IN_HOUSE', 'OUT')), coalesce(sum(n.room) FILTER (WHERE r.state IN ('BOOKED', 'IN_HOUSE', 'OUT')), 0), count(DISTINCT r.id), count(DISTINCT r.id) FILTER (WHERE r.state = 'CANCELLED'), count(DISTINCT r.id) FILTER (WHERE r.state = 'NO_SHOW')"
                    + " FROM hotel.night n JOIN hotel.reservation r ON r.id = n.reservation_id " + join + " WHERE n.date BETWEEN ?::date AND ?::date AND r.archived_at IS NULL AND r.state <> 'OFFER' GROUP BY 1 ORDER BY 4 DESC, 1", a.date("from"), a.date("to"));
            var nights = rows.stream().map(r -> n(r.get(2))).reduce(BigDecimal.ZERO, BigDecimal::add);
            var income = rows.stream().map(r -> n(r.get(3))).reduce(BigDecimal.ZERO, BigDecimal::add);
            var count = rows.stream().map(r -> n(r.get(1))).reduce(BigDecimal.ZERO, BigDecimal::add);
            for (var r : rows) sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(n(r.get(2)), nights), r.get(3), each(n(r.get(3)), n(r.get(2))), n(r.get(1)).signum() == 0 ? null : n(r.get(2)).divide(n(r.get(1)), 1, RoundingMode.HALF_UP), percent(n(r.get(5)), n(r.get(4))), percent(n(r.get(6)), n(r.get(4))));
            return sheet.total("Total", count, nights, null, income, each(income, nights), null, null, null).done();
        });
    }
    @Bean Report hotelChannels() { return grouped("hotel.channels", "Where guests come from", "Nights and prices by the way people booked, and how many of them cancelled or did not come.", "Booked", "CASE r.channel WHEN 'PHONE' THEN 'By phone or here' WHEN 'EMAIL' THEN 'By message' WHEN 'ONLINE' THEN 'On our site' WHEN 'WALK_IN' THEN 'Walked in' ELSE coalesce(g.name, 'Agents') END", "LEFT JOIN contacts.contact g ON g.id = r.agent_id"); }
    @Bean Report hotelRoomTypes() { return grouped("hotel.room_types", "Sales by room type", "Which kinds of rooms people book, and what a night brings in.", "Room type", "y.name", "JOIN hotel.room_type y ON y.id = r.type_id"); }
    @Bean Report hotelPlans() { return grouped("hotel.plans", "Sales by price plan", "Which prices people choose.", "Price plan", "coalesce(p.name, 'Agreed price')", "LEFT JOIN hotel.plan p ON p.id = r.plan_id"); }

    @Bean
    Report hotelPace() {
        return new Report("hotel.pace", "Bookings for the coming months", "What is booked for each month now, and what was booked for the same month of last year at the same moment.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Month"), number("Nights now"), money("Rooms now"), number("Nights a year ago"), money("Rooms a year ago"), number("More or less, %"));
            for (var r : db.fetch("""
                    SELECT to_char(m, 'FMMonth YYYY'), x.nights, x.room, y.nights, y.room FROM generate_series(date_trunc('month', ?::date), ?::date, interval '1 month') m
                     CROSS JOIN LATERAL (SELECT count(*) AS nights, coalesce(sum(n.room), 0) AS room FROM hotel.night n JOIN hotel.reservation r ON r.id = n.reservation_id WHERE n.date >= m AND n.date < m + interval '1 month' AND r.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND r.archived_at IS NULL) x
                     CROSS JOIN LATERAL (SELECT count(*) AS nights, coalesce(sum(n.room), 0) AS room FROM hotel.night n JOIN hotel.reservation r ON r.id = n.reservation_id WHERE n.date >= m - interval '1 year' AND n.date < m - interval '11 months' AND r.created_at < now() - interval '1 year'
                                             AND (r.state IN ('BOOKED', 'IN_HOUSE', 'OUT', 'NO_SHOW') OR r.cancelled_at > now() - interval '1 year') AND r.archived_at IS NULL) y ORDER BY m LIMIT 60""", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), n(r.get(3)).signum() == 0 ? null : percent(n(r.get(1)).subtract(n(r.get(3))), n(r.get(3))));
            return sheet.done();
        });
    }

    @Bean
    Report hotelTax() {
        return new Report("hotel.tax", "Tax of the town", "What was charged for the town on each day, for your declaration.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Night"), number("People"), money("Tax"));
            BigDecimal people = BigDecimal.ZERO, all = BigDecimal.ZERO;
            for (var r : db.fetch("""
                    SELECT c.on_date, sum(c.quantity), sum(c.amount) FROM accounting.running_charge c JOIN accounting.running_bill b ON b.id = c.bill_id WHERE b.record_type IN ('hotel.reservation', 'hotel.stay_group') AND c.charge_key ~ '^stay:([^:]+:)?tax:' AND c.on_date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 1""", a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2));
                people = people.add(n(r.get(1)));
                all = all.add(n(r.get(2)));
            }
            return sheet.total("Total", people, all).done();
        });
    }

    @Bean
    Report hotelNationalities() {
        return new Report("hotel.nationalities", "Guests by nationality", "Arrivals and nights by nationality, as many countries ask hotels to report. It counts registration cards.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Nationality"), number("Arrivals"), number("Nights"));
            BigDecimal came = BigDecimal.ZERO, nights = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT coalesce(initcap(nullif(btrim(g.nationality), '')), 'Not known'), count(*), sum(r.nights) FROM hotel.guest_card g JOIN hotel.reservation r ON r.id = g.reservation_id WHERE r.state IN ('IN_HOUSE', 'OUT') AND g.archived_at IS NULL AND r.arrival BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 2 DESC, 1", a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2));
                came = came.add(n(r.get(1)));
                nights = nights.add(n(r.get(2)));
            }
            return sheet.total("Total", came, nights).done();
        });
    }

    @Bean
    Report hotelCommission(Company.Current companies) {
        return new Report("hotel.commission", "Commission for agents", "What you owe agents and booking sites for guests who left on these days.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Agent"), text("Reservation"), text("Their number"), date("Left"), money("Rooms"), number("%"), money("Commission"));
            var decimals = Company.decimals(companies.get().currencyCode());
            BigDecimal rooms = BigDecimal.ZERO, all = BigDecimal.ZERO;
            for (var r : db.fetch("SELECT c.name, r.number, r.agent_ref, r.departure, r.room_total, r.commission, r.id FROM hotel.reservation r JOIN contacts.contact c ON c.id = r.agent_id WHERE r.state = 'OUT' AND r.archived_at IS NULL AND r.commission > 0 AND r.departure BETWEEN ?::date AND ?::date ORDER BY c.name, r.departure, r.id", a.date("from"), a.date("to"))) {
                var owed = n(r.get(4)).multiply(n(r.get(5))).movePointLeft(2).setScale(decimals, RoundingMode.HALF_UP);
                sheet.row(0, "/r/" + RESERVATION + "/" + r.get(6), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), owed);
                rooms = rooms.add(n(r.get(4)));
                all = all.add(owed);
            }
            return sheet.total("Total", null, null, null, rooms, null, all).done();
        });
    }

    @Bean
    Report hotelCleaning() {
        return new Report("hotel.cleaning", "Cleaning by person", "How many rooms each person cleaned, and how long a room took.", HotelTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Person"), number("Rooms"), number("Days"), number("Rooms a day"), number("Minutes for a room"));
            for (var r : db.fetch("""
                    SELECT coalesce(u.name, 'Nobody'), count(*), count(DISTINCT c.date), round(count(*)::numeric / count(DISTINCT c.date), 1), round(avg(extract(epoch FROM c.done_at - c.started_at) / 60) FILTER (WHERE c.started_at IS NOT NULL AND c.done_at > c.started_at))
                      FROM hotel.cleaning c LEFT JOIN platform.app_user u ON u.id = coalesce(c.done_by, c.member_id) WHERE c.state IN ('DONE', 'CHECKED') AND c.date BETWEEN ?::date AND ?::date GROUP BY 1 ORDER BY 2 DESC, 1""", a.date("from"), a.date("to"))) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4));
            return sheet.done();
        });
    }

    @Bean
    Report hotelHere() {
        return new Report("hotel.here", "Who is in the hotel", "Everybody who sleeps here now, room by room. Print it for an emergency.", RESERVATION + ".view", List.of(), a -> {
            var sheet = sheet(text("Room"), text("Floor"), text("Guest"), number("Adults"), number("Children"), text("Phone"), date("Leaves"));
            for (var r : db.fetch("SELECT m.name, m.floor, coalesce(r.guest, c.name) || coalesce((SELECT ' (' || string_agg(g.name, ', ' ORDER BY g.id) || ')' FROM hotel.guest_card g WHERE g.reservation_id = r.id AND g.archived_at IS NULL), ''), r.adults, r.children, c.phone, r.departure, r.id FROM hotel.reservation r JOIN contacts.contact c ON c.id = r.contact_id LEFT JOIN hotel.room m ON m.id = r.room_id WHERE r.state = 'IN_HOUSE' AND r.archived_at IS NULL ORDER BY m.floor NULLS FIRST, length(m.name), m.name"))
                sheet.row(0, "/r/" + RESERVATION + "/" + r.get(7), r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6));
            return sheet.done();
        });
    }
}
