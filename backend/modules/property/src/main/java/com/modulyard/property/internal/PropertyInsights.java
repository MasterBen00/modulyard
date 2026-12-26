package com.modulyard.property.internal;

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
import com.modulyard.property.Property;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PropertyInsights {

    private static final String SEE = Property.LEASE + ".view";
    private static final String NAMED = "SELECT l.number || ', ' || c.name || ', ' || u.name || coalesce(', ' || to_char(coalesce(l.last_on, l.ends_on), 'FMDD Mon YYYY'), ''), l.id FROM property.lease l JOIN contacts.contact c ON c.id = l.contact_id JOIN property.unit u ON u.id = l.unit_id ";

    @Bean
    Insights propertyFigures(DSLContext db) {
        return new Insights("property", List.of(
                new Watch("property.over", "Leases past their last day", Watch.Kind.LATE, "The last day has passed, but nobody said that the tenant left. End the lease, or give it a new last day.", SEE, day -> Watch.rows(db, Property.LEASE, NAMED
                        + "WHERE l.state IN ('ACTIVE', 'NOTICE') AND l.archived_at IS NULL AND coalesce(l.last_on, l.ends_on) < ?::date ORDER BY coalesce(l.last_on, l.ends_on), l.id", day)),
                new Watch("property.ending", "Leases that end within 60 days", Watch.Kind.CHECK, "Ask the tenant whether they stay. Then give the lease a new last day, or look for the next tenant.", SEE, day -> Watch.rows(db, Property.LEASE, NAMED
                        + "WHERE l.state = 'ACTIVE' AND l.archived_at IS NULL AND l.ends_on BETWEEN ?::date AND ?::date + 60 ORDER BY l.ends_on, l.id", day, day)),
                new Watch("property.deposit", "Deposit still held", Watch.Kind.UNPAID, "The lease ended more than 14 days ago and we still hold money of the tenant. Give it back, or keep some with a reason.", SEE, day -> Watch.rows(db, Property.LEASE, NAMED
                        + "WHERE l.state = 'ENDED' AND l.last_on < ?::date - 14 AND property.deposit_held(l.id) > 0 ORDER BY l.last_on, l.id", day)),
                new Watch("property.repairs", "Repairs that wait", Watch.Kind.LATE, "The planned day has passed, or nothing was planned for 3 days. Danger and urgent ones are listed at once.", Property.REPAIR + ".view", day -> Watch.rows(db, Property.REPAIR,
                        "SELECT r.number || ', ' || r.name, r.id FROM property.repair r WHERE r.archived_at IS NULL AND (r.state IN ('PLANNED', 'WORKING') AND r.planned_on < ?::date OR r.state = 'NEW' AND (r.urgent IN ('HIGH', 'DANGER') OR r.reported_on < ?::date - 3)) ORDER BY array_position(ARRAY['DANGER', 'HIGH', 'NORMAL', 'LOW'], r.urgent), r.id", day, day)),
                new Watch("property.costs", "Shared costs not charged", Watch.Kind.UNPAID, "The cost is approved, but nobody has paid their part. Open it and charge everyone.", Property.COST + ".view", day -> Watch.rows(db, Property.COST,
                        "SELECT c.number || ', ' || c.name, c.id FROM property.cost c WHERE c.state = 'APPROVED' AND c.archived_at IS NULL AND c.approved_at < ?::date - 2 ORDER BY c.id", day)),
                new Watch("property.parcels", "Parcels that nobody picks up", Watch.Kind.LATE, "They wait at the front desk for more than 5 days. Call the people, or send them back.", Property.PARCEL + ".view", day -> Watch.rows(db, Property.PARCEL,
                        "SELECT p.name || ', ' || u.name, p.id FROM property.parcel p JOIN property.unit u ON u.id = p.unit_id WHERE p.state = 'KEPT' AND p.archived_at IS NULL AND p.came_at < ?::date - 5 ORDER BY p.came_at, p.id", day)),
                new Watch("property.duties", "Regular work that is late", Watch.Kind.LATE, "The day has passed, and nobody marked it as done.", Property.DUTY + ".view", day -> Watch.rows(db, Property.DUTY,
                        "SELECT d.name || ', ' || p.name, d.id FROM property.duty d JOIN property.property p ON p.id = d.property_id WHERE d.archived_at IS NULL AND d.next_on < ?::date ORDER BY d.next_on, d.id", day)),
                new Watch("property.inside", "Visitors who did not leave", Watch.Kind.UNUSUAL, "They came in on an earlier day, and the gate did not write down that they left.", Property.VISITOR + ".view", day -> Watch.rows(db, Property.VISITOR,
                        "SELECT v.name || ', ' || u.name, v.id FROM property.visitor v JOIN property.unit u ON u.id = v.unit_id WHERE v.state = 'INSIDE' AND v.came_at < ?::date ORDER BY v.came_at, v.id", day))),
                List.of(
                        new Figure("property.income", "Property income", "What was charged for periods that begin on these days. With tax.", PropertyTypes.REPORTS, Kind.MONEY, Better.MORE, false, "/reports/property.income?from={from}&to={to}",
                                between(db, "SELECT sum(amount) FROM property.charge WHERE from_date BETWEEN ?::date AND ?::date")),
                        new Figure("property.started", "Leases started", "Leases with their first day on these days.", PropertyTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null,
                                between(db, "SELECT count(*) FROM property.lease WHERE state IN ('ACTIVE', 'NOTICE', 'ENDED') AND starts_on BETWEEN ?::date AND ?::date")),
                        new Figure("property.left", "Leases ended", "Tenants who left on these days.", PropertyTypes.REPORTS, Kind.WHOLE_NUMBER, Better.LESS, false, null,
                                between(db, "SELECT count(*) FROM property.lease WHERE state = 'ENDED' AND last_on BETWEEN ?::date AND ?::date")),
                        new Figure("property.repaired", "Repairs done", "Repair requests that were finished on these days.", PropertyTypes.REPORTS, Kind.WHOLE_NUMBER, Better.MORE, false, null,
                                between(db, "SELECT count(*) FROM property.repair WHERE state = 'DONE' AND done_on BETWEEN ?::date AND ?::date"))),
                List.of(
                        new Undo(Property.LEASE, r -> switch (r.text("state")) {
                            case "NOTICE" -> Step.by("withdraw", "The lease goes on as before the notice, if nobody else has the unit then.");
                            case "ACTIVE" -> Step.never("The tenant has the unit. Give notice or end the lease, and rent for later days is taken back.");
                            default -> Step.never("Make a new lease instead.");
                        }),
                        new Undo(Property.COST, r -> r.is("state", "SHARED") || r.is("state", "APPROVED") ? Step.by("again", "The cost is a draft again.", "Every part that was charged is taken back", "Invoices that were sent are corrected by the next ones") : Step.never("Nothing was charged yet. Change or cancel the draft.")),
                        new Undo(Property.READING, r -> r.is("state", "CHARGED") ? Step.by("back", "The charge is taken back, and the reading can be corrected.") : Step.never("Nothing was charged yet. Change the reading itself.")),
                        new Undo(Property.NOTICE, r -> Step.never(r.is("state", "SENT") ? "People have read it already. Send another one." : "It was not sent yet. Change the draft."))),
                new Dashboard("Property", List.of(number("property.income"), number("property.started"), number("property.left"), number("property.repaired"), trend("property.income", "BAR"), report("property.occupancy", "BAR", Map.of()))));
    }
}
