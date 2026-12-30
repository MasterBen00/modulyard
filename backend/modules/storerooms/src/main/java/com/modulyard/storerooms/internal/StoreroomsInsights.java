package com.modulyard.storerooms.internal;

import static com.modulyard.platform.insight.Dashboard.Widget.number;
import static com.modulyard.platform.insight.Dashboard.Widget.report;
import static com.modulyard.platform.insight.Dashboard.Widget.trend;
import static com.modulyard.platform.insight.Figure.between;
import static com.modulyard.storerooms.Storerooms.*;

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
class StoreroomsInsights {

    @Bean
    Insights storeroomsFigures(DSLContext db) {
        var see = StoreroomTypes.REPORTS;
        var who = " FROM storerooms.contract c JOIN contacts.contact k ON k.id = c.contact_id";
        return new Insights("storerooms", List.of(
                new Watch("storerooms.warned", "Last warning, and still not paid", Watch.Kind.LATE, "The last warning went out a week ago. Call them, or write down the next step.", StoreroomTypes.DEBT, d -> Watch.rows(db, CONTRACT, "SELECT DISTINCT c.name || ', ' || k.name, c.id" + who + " JOIN storerooms.debt_step x ON x.contract_id = c.id AND x.step = 'WARNING' JOIN accounting.invoice i ON i.id = x.invoice_id WHERE c.state = 'ACTIVE' AND i.state = 'OPEN' AND i.balance > 0 AND x.on_date <= ?::date - 7 AND NOT EXISTS (SELECT 1 FROM storerooms.debt_step y WHERE y.invoice_id = x.invoice_id AND y.step = 'LIEN') ORDER BY 1", d)),
                new Watch("storerooms.empty", "Rooms to check", Watch.Kind.LATE, "The rental has ended. Look at the room and give back the deposit.", CONTRACT + ".view", d -> Watch.rows(db, CONTRACT, "SELECT c.name || ', ' || k.name, c.id" + who + " WHERE c.state = 'ACTIVE' AND c.ends_on <= ?::date ORDER BY c.ends_on", d)),
                new Watch("storerooms.deposits", "Deposits to give back", Watch.Kind.LATE, "The room was checked, and we still hold money.", StoreroomTypes.MONEY, d -> Watch.rows(db, CONTRACT, "SELECT c.name || ', ' || k.name, c.id" + who + " WHERE c.state = 'ENDED' AND c.held > 0 ORDER BY c.ends_on")),
                new Watch("storerooms.orders", "Customers wait for their boxes", Watch.Kind.LATE, "Asked for more than two days ago.", ORDER + ".view", d -> Watch.rows(db, ORDER, "SELECT o.name || ', ' || g.name, o.id FROM storerooms.store_order o JOIN storerooms.goods g ON g.id = o.goods_id WHERE o.state = 'ASKED' AND o.asked_on < ?::date - 2 ORDER BY o.asked_on", d)),
                new Watch("storerooms.rounds", "Rooms that nobody looked at", Watch.Kind.LATE, "These tasks are past their day.", ROUND + ".view", d -> Watch.rows(db, ROUND, "SELECT name, id FROM storerooms.round WHERE done_on IS NULL AND archived_at IS NULL AND due_on < ?::date ORDER BY due_on", d))),
                List.of(
                        new Figure("storerooms.moved_in", "Rentals begun", "Contracts that began in this time.", see, Kind.WHOLE_NUMBER, Better.MORE, false, "/reports/storerooms.moves?from={from}&to={to}", between(db, "SELECT count(*) FROM storerooms.contract WHERE state IN ('ACTIVE', 'ENDED') AND starts_on BETWEEN ?::date AND ?::date")),
                        new Figure("storerooms.moved_out", "Rentals ended", "Contracts that ended in this time.", see, Kind.WHOLE_NUMBER, Better.LESS, false, "/reports/storerooms.moves?from={from}&to={to}", between(db, "SELECT count(*) FROM storerooms.contract WHERE state IN ('ACTIVE', 'ENDED') AND ends_on BETWEEN ?::date AND ?::date")),
                        new Figure("storerooms.charged", "Charged to storage customers", "Rent, cover, boxes and fees of this time, with tax.", see, Kind.MONEY, Better.MORE, false, null, between(db, "SELECT coalesce(sum(l.amount), 0) FROM accounting.running_charge l JOIN accounting.running_bill b ON b.id = l.bill_id WHERE b.record_type = 'storerooms.contract' AND l.on_date BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(CONTRACT, r -> r.is("state", "ACTIVE") ? Step.never("Give notice, check the room on the last day, and end the contract.") : Step.never("Start a new contract.")),
                        new Undo(ORDER, r -> r.is("state", "ASKED") ? Step.never("Cancel it on its page.") : Step.never("The boxes have left. Receive them again if they came back.")),
                        new Undo(ROUND, r -> Step.never("Add the task again."))),
                new Dashboard("Storage", List.of(number("storerooms.moved_in"), number("storerooms.moved_out"), number("storerooms.charged"), trend("storerooms.charged", "BAR"), report("storerooms.occupied", "TABLE", Map.of()), report("storerooms.late", "TABLE", Map.of()))));
    }
}
