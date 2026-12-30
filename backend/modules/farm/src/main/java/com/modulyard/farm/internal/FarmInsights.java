package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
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
class FarmInsights {

    @Bean
    Insights farmFigures(DSLContext db) {
        var see = FarmTypes.REPORTS;
        return new Insights("farm", List.of(
                new Watch("farm.late_work", "Work that is late", Watch.Kind.LATE, "It was planned for a day that has passed.", TASK + ".edit", d -> Watch.rows(db, TASK, "SELECT t.title || coalesce(', ' || p.title, ''), t.id FROM farm.task t LEFT JOIN farm.planting p ON p.id = t.planting_id WHERE t.archived_at IS NULL AND t.state = 'PLANNED' AND t.due_on < ?::date ORDER BY t.due_on, t.number", d)),
                new Watch("farm.overripe", "Ready and still on the field", Watch.Kind.LATE, "The harvest should have begun more than a week ago.", PLANTING + ".edit", d -> Watch.rows(db, PLANTING, "SELECT p.title, p.id FROM farm.planting p WHERE p.archived_at IS NULL AND p.state = 'GROWING' AND p.ready_on < ?::date - 7 ORDER BY p.ready_on", d)),
                new Watch("farm.births", "Births that are late", Watch.Kind.LATE, "The young should have been born by now. Look at the animal, or write the birth down.", ANIMAL + ".edit", d -> Watch.rows(db, ANIMAL, "SELECT a.tag || coalesce(' ' || a.name, ''), a.id FROM farm.animal a WHERE a.archived_at IS NULL AND a.state = 'HERE' AND a.due_on < ?::date - 3 ORDER BY a.due_on", d)),
                new Watch("farm.not_sown", "Planned and not sown", Watch.Kind.CHECK, "The day to sow passed more than a week ago.", PLANTING + ".edit", d -> Watch.rows(db, PLANTING, "SELECT p.title, p.id FROM farm.planting p WHERE p.archived_at IS NULL AND p.state = 'PLANNED' AND p.sow_on < ?::date - 7 ORDER BY p.sow_on", d)),
                new Watch("farm.approvals", "Sprays that may not be used much longer", Watch.Kind.CHECK, "Their approval ends within two months, or has ended.", PRODUCT + ".edit", d -> Watch.rows(db, PRODUCT, "SELECT p.name, p.id FROM farm.product p WHERE p.archived_at IS NULL AND p.approved_until < ?::date + 60 ORDER BY p.approved_until", d)),
                new Watch("farm.rents", "Rented fields that end soon", Watch.Kind.CHECK, "The contract ends within three months.", FIELD + ".edit", d -> Watch.rows(db, FIELD, "SELECT f.name, f.id FROM farm.field f WHERE f.archived_at IS NULL AND f.owned = 'RENTED' AND f.rent_until < ?::date + 90 ORDER BY f.rent_until", d))),
                List.of(
                        new Figure("farm.harvest_value", "Value of harvests", "What the harvests of this time cost to grow, as they went into the stock.", FarmTypes.MONEY, Kind.MONEY, Better.MORE, false, "/reports/farm.crops?from={from}&to={to}", between(db, "SELECT coalesce(sum(h.value), 0) FROM farm.harvest h WHERE h.day BETWEEN ?::date AND ?::date")),
                        new Figure("farm.cost", "Cost of fields and animals", "Goods, work and other costs written down in this time.", FarmTypes.MONEY, Kind.MONEY, Better.LESS, false, "/reports/farm.crops?from={from}&to={to}", between(db, "SELECT coalesce(sum(c.amount), 0) FROM farm.cost c WHERE c.day BETWEEN ?::date AND ?::date")),
                        new Figure("farm.hours", "Hours of work", "Hours written into the diary in this time.", see, Kind.DECIMAL, Better.LESS, false, "/r/" + TASK, between(db, "SELECT coalesce(sum(c.quantity), 0) FROM farm.cost c WHERE c.kind = 'WORK' AND c.day BETWEEN ?::date AND ?::date"))),
                List.of(new Undo(PLANTING, r -> r.is("state", "PLANNED") ? Step.by("cancel", "The field is free again, and the planned work goes away.") : Step.never("Say that it is finished, or that the crop was lost.")),
                        new Undo(TASK, r -> r.is("state", "PLANNED") ? Step.by("cancel", "Nobody has to do it any more.") : Step.never("The goods are used. Correct the stock with an adjustment.")),
                        new Undo(HARVEST, r -> Step.never("The harvest is in the stock. Correct the stock with an adjustment.")),
                        new Undo(GATHERED, r -> Step.never("It is in the stock. Correct the stock with an adjustment."))),
                new Dashboard("Farm", List.of(number("farm.harvest_value"), number("farm.cost"), number("farm.hours"), trend("farm.cost", "BAR"), report("farm.crops", "TABLE", Map.of()), report("farm.herds", "TABLE", Map.of()))));
    }
}
