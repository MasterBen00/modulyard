package com.modulyard.rental.internal;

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
import com.modulyard.rental.Rental;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RentalInsights {

    private static final String SEE = Rental.CONTRACT + ".view";
    private static final String NAMED = "SELECT c.number || ', ' || p.name || ', until ' || to_char(c.end_date, 'FMDD Mon') || ' ' || c.end_time, c.id FROM rental.contract c JOIN contacts.contact p ON p.id = c.contact_id ";

    @Bean
    Insights rentalFigures(DSLContext db) {
        return new Insights("rental", List.of(
                new Watch("rental.hired_in", "Give back hired items", Watch.Kind.CHECK, "These belong to another company and their last day is today or was before. Give them back, or agree on more days.", SEE, day -> Watch.rows(db, Rental.HIRED_IN, "SELECT h.id, h.number || ', ' || i.name FROM rental.hired_in h JOIN rental.item i ON i.id = h.item_id WHERE h.state = 'AGREED' AND h.archived_at IS NULL AND h.ends_on <= ?::date ORDER BY h.ends_on, h.id", day)),
                new Watch("rental.late", "Not back in time", Watch.Kind.LATE, "The time is over and something is still with the customer. Call them, and extend the rental or take it back.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED
                        + "WHERE c.state = 'OUT' AND c.archived_at IS NULL AND c.start_date <= ?::date AND EXISTS (SELECT 1 FROM rental.hire h WHERE h.contract_id = c.id AND h.back_at IS NULL AND h.ends_at + (h.terms->>'grace')::int * interval '1 minute' < now()) ORDER BY c.ends_at, c.id", day)),
                new Watch("rental.clash", "The next customer waits for it", Watch.Kind.LATE, "A unit is still out, and the next rental with it starts within a day. Take it back, or give the next customer another unit.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED + """
                        WHERE c.state = 'RESERVED' AND c.archived_at IS NULL AND c.start_date <= ?::date + 1 AND EXISTS (SELECT 1 FROM rental.hire h JOIN rental.hire o ON o.unit_id = h.unit_id AND o.id <> h.id AND o.out_at IS NOT NULL AND o.back_at IS NULL
                              WHERE h.contract_id = c.id AND o.ends_at < now()) ORDER BY c.starts_at, c.id""", day)),
                new Watch("rental.elsewhere", "Its unit is in another branch", Watch.Kind.LATE, "The rental starts within 14 days, but its unit will be in another branch by then. Plan a move under Blocked days, or give the customer another unit.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED + """
                        WHERE c.state IN ('WAITING', 'RESERVED') AND c.archived_at IS NULL AND c.start_date <= ?::date + 14 AND EXISTS (SELECT 1 FROM rental.hire h WHERE h.contract_id = c.id AND h.unit_id IS NOT NULL
                              AND rental.unit_place(h.unit_id, h.starts_at, c.id) <> c.branch_id) ORDER BY c.starts_at, c.id""", day)),
                new Watch("rental.papers", "Papers are missing", Watch.Kind.CHECK, "The rental starts within 3 days, but not all papers of the customer are accepted.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED
                        + "WHERE c.state = 'WAITING' AND c.archived_at IS NULL AND c.start_date <= ?::date + 3 ORDER BY c.starts_at, c.id", day)),
                new Watch("rental.not_met", "Reserved but not picked up", Watch.Kind.CHECK, "The rental has started, but nothing was handed over. Hand it over, or cancel it so others can have it.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED
                        + "WHERE c.state IN ('WAITING', 'RESERVED') AND c.archived_at IS NULL AND c.start_date < ?::date ORDER BY c.starts_at, c.id", day)),
                new Watch("rental.settle", "Back, but not settled", Watch.Kind.UNPAID, "Everything came back more than a day ago. Make the invoice, settle the deposit and close it.", SEE, day -> Watch.rows(db, Rental.CONTRACT, NAMED
                        + "WHERE c.state = 'BACK' AND c.archived_at IS NULL AND (SELECT max(h.back_at) FROM rental.hire h WHERE h.contract_id = c.id) < ?::date - 1 ORDER BY c.ends_at, c.id", day)),
                new Watch("rental.damage", "Damage cases to decide", Watch.Kind.CHECK, "The case is open for more than 3 days. Charge it or drop it.", Rental.DAMAGE + ".view", day -> Watch.rows(db, Rental.DAMAGE,
                        "SELECT d.name, d.id FROM rental.damage d WHERE d.state = 'OPEN' AND d.archived_at IS NULL AND d.created_at < ?::date - 3 ORDER BY d.id", day))),
                List.of(
                        new Figure("rental.count", "Rentals", "Rentals that started on these days, without quotes and cancelled ones.", RentalTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null,
                                between(db, "SELECT count(*) FROM rental.contract WHERE archived_at IS NULL AND state NOT IN ('QUOTE', 'CANCELLED') AND start_date BETWEEN ?::date AND ?::date")),
                        new Figure("rental.income", "Rental income", "What was charged on these days, less what was taken back. With tax.", RentalTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/rental.income?from={from}&to={to}",
                                between(db, "SELECT sum(c.amount) FROM rental.charge c JOIN rental.contract t ON t.id = c.contract_id WHERE (c.made_at AT TIME ZONE t.time_zone)::date BETWEEN ?::date AND ?::date")),
                        new Figure("rental.returned_late", "Returned late %", "Of what came back on these days, how much came after its time.", RentalTypes.REPORTS, Kind.DECIMAL, Better.LESS, false, "/reports/rental.late?from={from}&to={to}",
                                between(db, "SELECT round(100.0 * count(*) FILTER (WHERE h.back_at > h.ends_at + (h.terms->>'grace')::int * interval '1 minute') / nullif(count(*), 0), 1) FROM rental.hire h JOIN rental.contract t ON t.id = h.contract_id WHERE NOT h.kit AND (h.back_at AT TIME ZONE t.time_zone)::date BETWEEN ?::date AND ?::date")).asAverage()),
                List.of(
                        new Undo(Rental.CONTRACT, r -> switch (r.text("state")) {
                            case "WAITING", "RESERVED" -> Step.by("again", "It is a quote again, and the items are free for others.", "A signature counts no more", "Charges are taken back");
                            case "CANCELLED" -> Step.by("again", "It is a quote again. Reserve it to take the items, if they are still free.");
                            default -> Step.never("It was handed over. Take the items back, and correct the money with a charge or a discount.");
                        }),
                        new Undo(Rental.DAMAGE, r -> r.is("state", "OPEN") ? Step.never("Nothing was charged yet. Drop the case if it is wrong.") : Step.by("again", "The case is open again.", "A charge is taken back"))),
                new Dashboard("Rental", List.of(number("rental.count"), number("rental.income"), number("rental.returned_late"), trend("rental.count", "BAR"), trend("rental.income", "BAR"), report("rental.use", "BAR", Map.of()))));
    }
}
