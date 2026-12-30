package com.modulyard.farm.internal;

import static com.modulyard.farm.Farm.*;
import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.platform.reports.Report.sheet;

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
class FarmReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);

    private final DSLContext db;
    private final Company.Current companies;

    FarmReports(DSLContext db, Company.Current companies) {
        this.db = db;
        this.companies = companies;
    }

    private static BigDecimal part(BigDecimal of, BigDecimal by, int digits) { return of == null || by == null || by.signum() == 0 ? null : of.divide(by, digits, RoundingMode.HALF_UP); }

    @Bean
    Report farmCropsReport() {
        return new Report("farm.crops", "Harvest and cost of each planting", "Plantings that were sown in these days: how much came in, against what you expected, and what one unit of it cost.", FarmTypes.MONEY, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Planting"), text("Crop"), number("Area"), number("Expected"), number("Harvested"), text("Unit"), number("For one unit of area"), money("Goods"), money("Work"), money("Other"), money("Cost"), money("Cost of one"));
            for (var r : db.fetch("""
                    SELECT p.id, p.number || ', ' || p.title, c.name, p.area, p.expected, p.harvested, u.symbol, coalesce(sum(k.amount) FILTER (WHERE k.kind = 'GOODS'), 0), coalesce(sum(k.amount) FILTER (WHERE k.kind = 'WORK'), 0), coalesce(sum(k.amount) FILTER (WHERE k.kind = 'OTHER'), 0), coalesce(sum(k.amount), 0)
                      FROM farm.planting p JOIN farm.crop c ON c.id = p.crop_id JOIN catalogue.item i ON i.id = c.item_id JOIN catalogue.unit u ON u.id = i.unit_id LEFT JOIN farm.cost k ON k.planting_id = p.id
                     WHERE p.archived_at IS NULL AND p.sown_on BETWEEN ?::date AND ?::date GROUP BY p.id, c.name, u.symbol ORDER BY c.name, p.number""", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + PLANTING + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), part(r.get(5, BigDecimal.class), r.get(3, BigDecimal.class), 1), r.get(7), r.get(8), r.get(9), r.get(10), part(r.get(10, BigDecimal.class), r.get(5, BigDecimal.class), 2));
            return sheet.done();
        });
    }
    @Bean
    Report farmSpraysReport() {
        return new Report("farm.sprays", "Register of sprays and fertilisers", "What was used on which field, how much, by whom and in what weather. Inspectors ask for this list.", TASK + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Field"), text("Planting"), number("Area"), text("Used"), text("Active substance"), text("Approval"), number("How much"), text("Unit"), text("Batch"), text("By"), text("Weather"), date("Harvest from"));
            for (var r : db.fetch("""
                    SELECT t.id, (t.done_at AT TIME ZONE ?)::date, f.name, p.title, coalesce(p.area, f.area), i.name, x.substance, x.approval, l.quantity, u.symbol, l.lot, w.name, t.weather, CASE WHEN x.harvest_days > 0 THEN (t.done_at AT TIME ZONE ?)::date + x.harvest_days END
                      FROM farm.task t JOIN farm.task_line l ON l.parent_id = t.id JOIN catalogue.item i ON i.id = l.item_id JOIN catalogue.unit u ON u.id = i.unit_id JOIN farm.field f ON f.id = t.field_id LEFT JOIN farm.planting p ON p.id = t.planting_id LEFT JOIN farm.product x ON x.item_id = l.item_id AND x.archived_at IS NULL LEFT JOIN platform.app_user w ON w.id = t.person_id
                     WHERE t.archived_at IS NULL AND t.state = 'DONE' AND (t.kind IN ('SPRAY', 'FERTILISE') OR x.id IS NOT NULL) AND (t.done_at AT TIME ZONE ?)::date BETWEEN ?::date AND ?::date ORDER BY t.done_at, t.number, l.position""", zone(), zone(), zone(), a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + TASK + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), r.get(10), r.get(11), r.get(12), r.get(13));
            return sheet.done();
        });
    }
    private String zone() { return companies.get().timeZone().getId(); }
    @Bean
    Report farmMedicinesReport() {
        return new Report("farm.medicines", "Register of medicines", "Every treatment of these days, with the days until milk, eggs and meat may be used again.", TREATMENT + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("Number"), text("Animal or group"), text("Medicine"), text("Dose"), number("Days"), text("Batch"), text("Why"), text("Given by"), text("Vet"), date("Milk and eggs from"), date("Meat from"));
            for (var r : db.fetch("SELECT t.id, t.given_on, t.number, coalesce(a.tag, h.name), p.name, t.dose, t.days, t.lot, t.reason, t.given_by, c.name, t.milk_from, t.meat_from FROM farm.treatment t JOIN farm.product p ON p.id = t.product_id LEFT JOIN farm.animal a ON a.id = t.animal_id LEFT JOIN farm.herd h ON h.id = t.herd_id LEFT JOIN contacts.contact c ON c.id = t.vet_id WHERE t.archived_at IS NULL AND t.given_on BETWEEN ?::date AND ?::date ORDER BY t.given_on, t.number", a.date("from"), a.date("to")))
                sheet.row(0, "/r/" + TREATMENT + "/" + r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), r.get(10), r.get(11), r.get(12));
            return sheet.done();
        });
    }
    @Bean
    Report farmHerdsReport() {
        return new Report("farm.herds", "What the animals gave and cost", "Milk, eggs and more of each group in these days, with the feed and care, and what one unit cost.", FarmTypes.MONEY, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Group"), number("Animals"), text("What"), number("Into the stock"), text("Unit"), number("Thrown away"), number("For one animal"), money("Feed and goods"), money("Work and other"), money("Cost"), money("Cost of one"));
            for (var r : db.fetch("""
                    SELECT h.id, h.name, h.heads, i.name, u.symbol, coalesce((SELECT sum(g.quantity) FROM farm.gathered g WHERE g.herd_id = h.id AND g.item_id = h.item_id AND g.day BETWEEN ?::date AND ?::date), 0), coalesce((SELECT sum(g.thrown) FROM farm.gathered g WHERE g.herd_id = h.id AND g.item_id = h.item_id AND g.day BETWEEN ?::date AND ?::date), 0),
                           coalesce((SELECT sum(c.amount) FROM farm.cost c WHERE c.herd_id = h.id AND c.kind = 'GOODS' AND c.day BETWEEN ?::date AND ?::date), 0), coalesce((SELECT sum(c.amount) FROM farm.cost c WHERE c.herd_id = h.id AND c.kind IN ('WORK', 'OTHER') AND c.day BETWEEN ?::date AND ?::date), 0)
                      FROM farm.herd h LEFT JOIN catalogue.item i ON i.id = h.item_id LEFT JOIN catalogue.unit u ON u.id = i.unit_id WHERE h.archived_at IS NULL ORDER BY h.name""", a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"), a.date("from"), a.date("to"))) {
                var got = r.get(5, BigDecimal.class);
                var cost = r.get(7, BigDecimal.class).add(r.get(8, BigDecimal.class));
                sheet.row(0, "/r/" + HERD + "/" + r.get(0), r.get(1), r.get(2), r.get(3), got, r.get(4), r.get(6), part(got, BigDecimal.valueOf(r.get(2, Integer.class)), 1), r.get(7), r.get(8), cost, part(cost, got, 2));
            }
            return sheet.done();
        });
    }
    @Bean
    Report farmAnimalsReport() {
        return new Report("farm.register", "Register of animals", "Animals that came or left in these days, with their tag, parents and where they went.", ANIMAL + ".view", List.of(FROM, TO), a -> {
            var sheet = sheet(text("Tag"), text("Name"), text("Group"), text("Sex"), text("Breed"), date("Born"), text("Mother"), text("Father"), date("Came"), text("From"), date("Left"), text("What became of it"), text("Went to"));
            for (var r : db.fetch("""
                    SELECT a.id, a.tag, a.name, h.name, a.sex, a.breed, a.born_on, m.tag, coalesce(f.tag, a.father_text), coalesce(a.came_on, a.born_on), c.name, a.left_on, a.state, o.name FROM farm.animal a JOIN farm.herd h ON h.id = a.herd_id LEFT JOIN farm.animal m ON m.id = a.mother_id LEFT JOIN farm.animal f ON f.id = a.father_id
                      LEFT JOIN contacts.contact c ON c.id = a.came_from LEFT JOIN contacts.contact o ON o.id = a.left_to WHERE coalesce(a.came_on, a.born_on, a.created_at::date) BETWEEN ?::date AND ?::date OR a.left_on BETWEEN ?::date AND ?::date ORDER BY a.tag""", a.date("from"), a.date("to"), a.date("from"), a.date("to"))) {
                var state = Herds.GONE.get(r.get(12, String.class));
                sheet.row(0, "/r/" + ANIMAL + "/" + r.get(0), r.get(1), r.get(2), r.get(3), switch (r.get(4, String.class)) { case "MALE" -> "Male"; case "FEMALE" -> "Female"; default -> "Castrated"; }, r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), r.get(10), r.get(11), state == null ? "" : Character.toUpperCase(state.charAt(0)) + state.substring(1), r.get(13));
            }
            return sheet.done();
        });
    }
}
