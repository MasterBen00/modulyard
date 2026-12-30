package com.modulyard.hotel.internal;

import static com.modulyard.hotel.Hotel.*;
import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;

import com.modulyard.platform.insight.Dashboard;
import com.modulyard.platform.insight.Figure;
import com.modulyard.platform.insight.Figure.Better;
import com.modulyard.platform.insight.Insights;
import com.modulyard.platform.insight.Undo;
import com.modulyard.platform.insight.Undo.Step;
import com.modulyard.platform.insight.Watch;
import com.modulyard.platform.records.Field.Kind;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class HotelInsights {

    private static final String WHO = "SELECT r.number || ', ' || coalesce(r.guest, c.name) || ', ' || to_char(r.arrival, 'FMDD Mon'), r.id FROM hotel.reservation r JOIN contacts.contact c ON c.id = r.contact_id WHERE r.archived_at IS NULL AND ";
    /** Nights that are sold; bookings that are still to come count too. */
    private static final String SOLD = " FROM hotel.night n JOIN hotel.reservation r ON r.id = n.reservation_id WHERE r.state IN ('BOOKED', 'IN_HOUSE', 'OUT') AND r.archived_at IS NULL AND n.date BETWEEN ?::date AND ?::date";

    @Bean
    Insights hotelFigures(DSLContext db) {
        var see = HotelTypes.REPORTS;
        return new Insights("hotel", List.of(
                new Watch("hotel.no_room", "Arrivals without a room", Watch.Kind.CHECK, "These guests come today or tomorrow and have no room yet. Choose Give rooms on the room board.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, WHO + "r.state = 'BOOKED' AND r.room_id IS NULL AND r.arrival BETWEEN ?::date AND ?::date + 1 ORDER BY r.arrival, r.id", day, day)),
                new Watch("hotel.late_arrival", "Did they come?", Watch.Kind.LATE, "They should have arrived before today. Check them in, or say that they did not come.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, WHO + "r.state = 'BOOKED' AND r.arrival < ?::date ORDER BY r.arrival, r.id", day)),
                new Watch("hotel.overdue", "Should have left", Watch.Kind.LATE, "These guests are still checked in after their last day. Check them out, or change the departure.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, WHO + "r.state = 'IN_HOUSE' AND r.departure < ?::date ORDER BY r.departure, r.id", day)),
                new Watch("hotel.deposit", "Deposit not paid", Watch.Kind.UNPAID, "They come within 7 days and have not paid the deposit.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, WHO + "r.state = 'BOOKED' AND r.deposit > 0 AND r.arrival BETWEEN ?::date AND ?::date + 7 AND NOT EXISTS (SELECT 1 FROM accounting.running_bill b JOIN accounting.running_payment p ON p.bill_id = b.id WHERE b.record_type = 'hotel.reservation' AND b.record_id = r.id) ORDER BY r.arrival, r.id", day, day)),
                new Watch("hotel.not_paid", "Left without paying everything", Watch.Kind.UNPAID, "These guests left, and part of the bill is on no invoice. Make the invoice, or correct the bill.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, WHO + """
                        r.state IN ('OUT', 'NO_SHOW', 'CANCELLED') AND r.arrival > ?::date - 365 AND (SELECT coalesce(sum(k.amount), 0) FROM accounting.running_bill b JOIN accounting.running_charge k ON k.bill_id = b.id WHERE b.record_type = 'hotel.reservation' AND b.record_id = r.id AND NOT EXISTS (SELECT 1 FROM accounting.invoice i WHERE i.id = k.invoice_id AND i.archived_at IS NULL)) > 0
                         ORDER BY r.departure, r.id""", day)),
                new Watch("hotel.not_ready", "Rooms to clean first", Watch.Kind.CHECK, "Guests come today to these rooms, and they are not clean.", ROOM + ".view", day -> Watch.rows(db, ROOM, "SELECT m.name || coalesce(', guest comes at ' || r.comes_at, ''), m.id FROM hotel.reservation r JOIN hotel.room m ON m.id = r.room_id WHERE r.state = 'BOOKED' AND r.archived_at IS NULL AND r.arrival = ?::date AND m.clean = 'DIRTY' ORDER BY r.comes_at, m.name", day)),
                new Watch("hotel.too_many", "More rooms sold than there are", Watch.Kind.UNUSUAL, "On these nights more rooms are booked than the hotel has. Move somebody, or find them another hotel in time.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, """
                        SELECT to_char(d, 'FMDD Mon') || ', ' || y.name || ', ' || count(*) || ' sold', (array_agg(r.id ORDER BY r.created_at DESC))[1] FROM generate_series(?::date, ?::date + 60, interval '1 day') d JOIN hotel.reservation r ON r.state IN ('BOOKED', 'IN_HOUSE') AND r.archived_at IS NULL AND r.arrival <= d::date AND r.departure > d::date
                          LEFT JOIN hotel.room m ON m.id = r.room_id JOIN hotel.room_type y ON y.id = coalesce(m.type_id, r.type_id) GROUP BY d, y.id, y.name
                        HAVING count(*) > (SELECT count(*) FROM hotel.room x WHERE x.type_id = y.id AND x.archived_at IS NULL) - (SELECT count(DISTINCT b.room_id) FROM hotel.block b JOIN hotel.room x ON x.id = b.room_id WHERE x.type_id = y.id AND b.archived_at IS NULL AND d::date BETWEEN b.first_day AND b.last_day) ORDER BY d""", day, day)),
                new Watch("hotel.calendar", "Calendars with trouble", Watch.Kind.CHECK, "These calendars of other booking sites could not be read, or a room is taken twice.", CALENDAR + ".view", day -> Watch.rows(db, CALENDAR, "SELECT name || ': ' || trouble, id FROM hotel.calendar WHERE trouble IS NOT NULL AND archived_at IS NULL ORDER BY name, id")),
                new Watch("hotel.group_release", "Groups that lose their rooms", Watch.Kind.LATE, "In 7 days or less, rooms without a name go back on sale. Ask the group for its names.", GROUP + ".view", day -> Watch.rows(db, GROUP, "SELECT g.number || ', ' || g.name || ', ' || to_char(g.release_on, 'FMDD Mon'), g.id FROM hotel.stay_group g WHERE g.state IN ('OPEN', 'SURE') AND g.archived_at IS NULL AND g.release_on BETWEEN ?::date AND ?::date + 7 AND (SELECT coalesce(sum(rooms), 0) FROM hotel.group_rooms l WHERE l.parent_id = g.id) > (SELECT count(*) FROM hotel.reservation r WHERE r.group_id = g.id AND r.state <> 'CANCELLED' AND r.archived_at IS NULL) ORDER BY g.release_on, g.id", day, day)),
                new Watch("hotel.found_old", "Found things to give away", Watch.Kind.CHECK, "Nobody asked for these, and you do not have to keep them any longer.", FOUND + ".view", day -> Watch.rows(db, FOUND, "SELECT name, id FROM hotel.found WHERE state IN ('KEPT', 'ASKED') AND archived_at IS NULL AND keep_until < ?::date ORDER BY keep_until, id", day))),
                List.of(
                        new Figure("hotel.full", "Full %", "Of the rooms that could be sold on these nights, how many were.", see, Kind.DECIMAL, Better.MORE, false, "/reports/hotel.nights?from={from}&to={to}", between(db, "SELECT round(100.0 * sum(sold) / nullif(sum(rooms - blocked), 0), 1) FROM (" + HotelReports.NIGHTS + ") x")).asAverage(),
                        new Figure("hotel.price", "Price of a sold room", "The average for a night, with tax and without meals.", see, Kind.MONEY, Better.MORE, false, "/reports/hotel.nights?from={from}&to={to}", between(db, "SELECT round(avg(n.room), 2)" + SOLD)).asAverage(),
                        new Figure("hotel.each_room", "Income for each room", "What each room that could be sold brought in for a night.", see, Kind.MONEY, Better.MORE, false, "/reports/hotel.nights?from={from}&to={to}", between(db, "SELECT round(sum(room) / nullif(sum(rooms - blocked), 0), 2) FROM (" + HotelReports.NIGHTS + ") x")).asAverage(),
                        new Figure("hotel.income", "Income from rooms", "All sold nights, with tax.", see, Kind.MONEY, Better.MORE, false, "/reports/hotel.nights?from={from}&to={to}", between(db, "SELECT coalesce(sum(n.room), 0)" + SOLD)),
                        new Figure("hotel.nights", "Nights sold", "One room for one night.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/hotel.nights?from={from}&to={to}", between(db, "SELECT count(*)" + SOLD)),
                        new Figure("hotel.direct", "Booked with us %", "Nights that came without an agent or booking site.", see, Kind.DECIMAL, Better.MORE, false, "/reports/hotel.channels?from={from}&to={to}", between(db, "SELECT round(100.0 * count(*) FILTER (WHERE r.channel <> 'AGENT') / nullif(count(*), 0), 1)" + SOLD)).asAverage()),
                List.of(new Undo(RESERVATION, r -> switch (r.text("state")) {
                            case "BOOKED", "OFFER" -> Step.by("cancel", "The room is free again.", "The guest gets an email");
                            case "IN_HOUSE" -> Step.by("undo_arrive", "The nights are taken off the bill, and it is only booked again.");
                            case "OUT" -> Step.by("undo_leave", "The guest is in the hotel again.");
                            default -> Step.by("back", "It is booked again, if a room is still free.");
                        }),
                        new Undo(GROUP, r -> r.is("state", "OPEN") || r.is("state", "SURE") ? Step.by("cancel", "All its reservations are cancelled.") : Step.never("Make a new group."))),
                new Dashboard("Hotel", List.of(number("hotel.full"), number("hotel.price"), number("hotel.each_room"), number("hotel.direct"), trend("hotel.income", "BAR"), report("hotel.nights", "TABLE", Map.of()), report("hotel.channels", "TABLE", Map.of()))));
    }
}
