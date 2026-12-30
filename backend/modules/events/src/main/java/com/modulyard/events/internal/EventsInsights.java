package com.modulyard.events.internal;

import static com.modulyard.events.Events.*;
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
class EventsInsights {

    private static final String SOLD = "FROM events.booking b WHERE b.archived_at IS NULL AND b.state = 'CONFIRMED' AND " + EventsReports.day("b.confirmed_at") + " BETWEEN ?::date AND ?::date";
    private static final String GONE = "FROM events.ticket t JOIN events.event e ON e.id = t.event_id WHERE e.archived_at IS NULL AND e.state <> 'CANCELLED' AND " + EventsReports.day("e.starts_at") + " BETWEEN ?::date AND ?::date";

    @Bean
    Insights eventsFigures(DSLContext db) {
        var see = EventTypes.REPORTS;
        return new Insights("events", List.of(
                new Watch("events.unpaid", "Reserved and not paid", Watch.Kind.CHECK, "The time to pay is over within two days, or somebody paid only a part.", BOOKING + ".view", d -> Watch.rows(db, BOOKING, "SELECT b.number || ', ' || b.name, b.id FROM events.booking b WHERE b.archived_at IS NULL AND b.state = 'RESERVED' AND b.hold_until < now() + interval '2 days' ORDER BY b.hold_until")),
                new Watch("events.waiting", "People on the waiting list", Watch.Kind.CHECK, "They want tickets for an event that is still to come. Is there room for more?", WAITING + ".view", d -> Watch.rows(db, WAITING, "SELECT w.name || ', ' || e.name, w.id FROM events.waiting w JOIN events.event e ON e.id = w.event_id WHERE w.archived_at IS NULL AND w.state = 'WAITING' AND e.starts_at > now() ORDER BY e.starts_at, w.id")),
                new Watch("events.draft", "Events that are not on sale", Watch.Kind.CHECK, "They start within a month, and nobody can buy a ticket.", EVENT + ".edit", d -> Watch.rows(db, EVENT, "SELECT e.name, e.id FROM events.event e WHERE e.archived_at IS NULL AND e.state = 'DRAFT' AND e.starts_at BETWEEN now() AND now() + interval '31 days' ORDER BY e.starts_at")),
                new Watch("events.books", "Events to put in the books", Watch.Kind.LATE, "They are over, and their sales have no invoice yet.", EventTypes.MONEY, d -> Watch.rows(db, EVENT, "SELECT e.name, e.id FROM events.event e WHERE e.archived_at IS NULL AND e.ends_at < now() AND EXISTS (SELECT 1 FROM events.booking b WHERE b.event_id = e.id AND b.confirmed_at IS NOT NULL AND NOT b.billed) ORDER BY e.ends_at"))),
                List.of(
                        new Figure("events.tickets", "Tickets sold", "Sold in this time, for any event.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/events.sales?from={from}&to={to}", between(db, "SELECT coalesce(sum(b.places), 0) " + SOLD)),
                        new Figure("events.money", "Price of the tickets", "What buyers pay for them, with fees.", see, Kind.MONEY, Better.MORE, false, "/reports/events.sales?from={from}&to={to}", between(db, "SELECT coalesce(sum(b.total), 0) " + SOLD)),
                        new Figure("events.guests", "Guests who came", "At the events in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/events.result?from={from}&to={to}", between(db, "SELECT count(*) " + GONE + " AND t.state = 'USED'")),
                        new Figure("events.missed", "Tickets nobody used", "At the events in this time.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/events.result?from={from}&to={to}", between(db, "SELECT count(*) " + GONE + " AND t.state = 'VALID' AND e.ends_at < now()"))),
                List.of(new Undo(EVENT, r -> r.is("state", "OPEN") ? Step.by("pause", "Nobody can buy tickets any more. Those that were sold stay valid.") : r.is("state", "DRAFT") ? Step.by("callOff", "Everybody with a ticket hears of it and gets the money back.") : Step.never("Make a new event.")),
                        new Undo(TICKET, r -> r.is("state", "VALID") ? Step.by("cancel", "The place is free again.") : r.is("state", "USED") ? Step.never("Take the guest out again at the door first.") : Step.never("Sell a new ticket."))),
                new Dashboard("Events and tickets", List.of(number("events.tickets"), number("events.money"), number("events.guests"), number("events.missed"), trend("events.tickets", "BAR"), report("events.result", "TABLE", Map.of()), report("events.kinds", "TABLE", Map.of()))));
    }
}
