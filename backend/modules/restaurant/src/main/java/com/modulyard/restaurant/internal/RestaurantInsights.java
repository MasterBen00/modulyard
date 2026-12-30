package com.modulyard.restaurant.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.restaurant.Restaurant.*;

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
class RestaurantInsights {

    @Bean
    Insights restaurantFigures(DSLContext db) {
        var see = RestaurantTypes.REPORTS;
        return new Insights("restaurant", List.of(
                new Watch("restaurant.not_answered", "Did they come?", Watch.Kind.CHECK, "The day is over and these reservations are still open. Say whether the guests came, so the figures are right.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION,
                        "SELECT r.number || ', ' || c.name || ', ' || r.people || ' people', r.id FROM restaurant.reservation r JOIN contacts.contact c ON c.id = r.contact_id WHERE r.state IN ('BOOKED', 'CONFIRMED', 'SEATED') AND r.archived_at IS NULL AND r.date < ?::date ORDER BY r.starts_at, r.id", day)),
                new Watch("restaurant.deposit", "Deposit not paid", Watch.Kind.UNPAID, "These guests come within 3 days and have not paid the deposit you ask for.", RESERVATION + ".view", day -> Watch.rows(db, RESERVATION, """
                        SELECT r.number || ', ' || c.name || ', ' || to_char(r.date, 'FMDD Mon'), r.id FROM restaurant.reservation r JOIN contacts.contact c ON c.id = r.contact_id WHERE r.state IN ('BOOKED', 'CONFIRMED') AND r.archived_at IS NULL AND r.deposit > 0 AND r.date BETWEEN ?::date AND ?::date + 3
                           AND NOT EXISTS (SELECT 1 FROM accounting.running_bill b JOIN accounting.running_payment p ON p.bill_id = b.id WHERE b.record_type = 'restaurant.reservation' AND b.record_id = r.id) ORDER BY r.starts_at, r.id""", day, day)),
                new Watch("restaurant.event_soon", "Ask for the final number", Watch.Kind.LATE, "The number of guests of these events should be final by now. Ask the customer and correct it.", EVENT + ".view", day -> Watch.rows(db, EVENT,
                        "SELECT number || ', ' || name || ', ' || people || ' people', id FROM restaurant.event WHERE state = 'AGREED' AND archived_at IS NULL AND final_on = ?::date ORDER BY date, id", day)),
                new Watch("restaurant.event_open", "Events without an invoice", Watch.Kind.UNPAID, "These events are over, but not everything is on an invoice.", EVENT + ".view", day -> Watch.rows(db, EVENT, """
                        SELECT e.number || ', ' || e.name, e.id FROM restaurant.event e JOIN accounting.running_bill b ON b.record_type = 'restaurant.event' AND b.record_id = e.id WHERE e.state = 'DONE' AND e.archived_at IS NULL AND e.date < ?::date
                           AND (SELECT coalesce(sum(c.amount), 0) FROM accounting.running_charge c WHERE c.bill_id = b.id AND NOT EXISTS (SELECT 1 FROM accounting.invoice i WHERE i.id = c.invoice_id AND i.archived_at IS NULL)) > 0 ORDER BY e.date, e.id""", day)),
                new Watch("restaurant.safety_missing", "Food safety checks missing", Watch.Kind.LATE, "These were not checked as often as they should yesterday.", SAFETY_CHECK + ".view", day -> Watch.rows(db, SAFETY_POINT, """
                        SELECT p.name, p.id FROM restaurant.safety_point p WHERE p.archived_at IS NULL AND p.times > 0 AND p.created_at::date < ?::date AND (SELECT count(*) FROM restaurant.safety_check c WHERE c.point_id = p.id AND c.archived_at IS NULL AND c.date > ?::date - 1 - p.every_days AND c.date < ?::date) < p.times ORDER BY p.name, p.id""", day, day, day)),
                new Watch("restaurant.unhappy", "Unhappy guests", Watch.Kind.UNUSUAL, "They gave two stars or fewer. Call them, and write down what you did about it.", FEEDBACK + ".view", day -> Watch.rows(db, FEEDBACK,
                        "SELECT name || ', ' || to_char(date, 'FMDD Mon'), id FROM restaurant.feedback WHERE archived_at IS NULL AND answer IS NULL AND least(food, service) <= 2 AND date > ?::date - 30 ORDER BY date DESC, id", day)),
                new Watch("restaurant.old_allergens", "Allergens to check again", Watch.Kind.CHECK, "Nobody looked at the allergens of these dishes for a year, or ever. A changed ingredient can hurt a guest.", DISH + ".view", day -> Watch.rows(db, DISH,
                        "SELECT name, id FROM restaurant.dish WHERE archived_at IS NULL AND (checked_on IS NULL OR checked_on < ?::date - 365) ORDER BY checked_on NULLS FIRST, name, id", day))),
                List.of(
                        new Figure("restaurant.guests", "Guests", "People who sat down on these days.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/restaurant.guests?from={from}&to={to}", between(db, "SELECT coalesce(sum(people), 0) FROM restaurant.reservation WHERE archived_at IS NULL AND state IN ('SEATED', 'DONE') AND date BETWEEN ?::date AND ?::date")),
                        new Figure("restaurant.no_shows", "Did not come %", "Of the reserved parties of these days, how many did not come.", see, Kind.DECIMAL, Better.LESS, false, "/reports/restaurant.channels?from={from}&to={to}", between(db,
                                "SELECT round(100.0 * count(*) FILTER (WHERE state = 'NO_SHOW') / nullif(count(*), 0), 1) FROM restaurant.reservation WHERE archived_at IS NULL AND channel <> 'WALK_IN' AND state IN ('SEATED', 'DONE', 'NO_SHOW') AND date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("restaurant.wasted", "Waste", "What the food that was thrown away had cost.", see, Kind.MONEY, Better.LESS, false, "/reports/restaurant.waste?from={from}&to={to}", between(db, "SELECT coalesce(sum(cost), 0) FROM restaurant.waste WHERE archived_at IS NULL AND date BETWEEN ?::date AND ?::date")),
                        new Figure("restaurant.stars", "Stars from guests", "The average of food and service, from 1 to 5.", see, Kind.DECIMAL, Better.MORE, false, "/reports/restaurant.opinions?from={from}&to={to}", between(db, "SELECT round(avg((food + service) / 2.0), 1) FROM restaurant.feedback WHERE archived_at IS NULL AND date BETWEEN ?::date AND ?::date")).asAverage(),
                        new Figure("restaurant.events", "Parties and catering", "What the agreed events of these days are worth, with tax.", see, Kind.MONEY, Better.MORE, false, null, between(db, "SELECT coalesce(sum(total), 0) FROM restaurant.event WHERE archived_at IS NULL AND state IN ('AGREED', 'DONE') AND date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(RESERVATION, r -> r.is("state", "BOOKED") ? Step.by("cancel", "The table is free again.", "The guest gets an email") : Step.by("back", "It is booked again, if the table is still free.")),
                        new Undo(EVENT, r -> r.is("state", "AGREED") ? Step.by("cancel", "The charges are taken back.", "Payments stay and can be given back") : Step.never("Correct its bill with a charge or a discount.")),
                        new Undo(TIP_SHARE, r -> r.is("state", "FINAL") ? Step.by("again", "It is a draft again.") : Step.never("It is only a draft. Archive it."))),
                new Dashboard("Restaurant", List.of(number("restaurant.guests"), number("restaurant.no_shows"), number("restaurant.stars"), number("restaurant.wasted"), trend("restaurant.guests", "BAR"), report("restaurant.guests", "BAR", Map.of()), report("restaurant.menu", "TABLE", Map.of()))));
    }
}
