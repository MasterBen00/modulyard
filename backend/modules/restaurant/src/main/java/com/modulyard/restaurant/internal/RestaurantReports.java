package com.modulyard.restaurant.internal;

import static com.modulyard.platform.reports.Report.date;
import static com.modulyard.platform.reports.Report.money;
import static com.modulyard.platform.reports.Report.number;
import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;
import static com.modulyard.restaurant.Restaurant.*;

import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RestaurantReports {

    private static final Field FROM = Field.of("from", "From", Kind.DATE), TO = Field.of("to", "To", Kind.DATE);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private final DSLContext db;

    RestaurantReports(DSLContext db) { this.db = db; }

    private static BigDecimal percent(BigDecimal part, BigDecimal all) { return part == null || all == null || all.signum() == 0 ? null : part.multiply(HUNDRED).divide(all, 1, RoundingMode.HALF_UP); }
    private static BigDecimal n(Object value) { return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString()); }

    @Bean
    Report restaurantGuests() {
        return new Report("restaurant.guests", "Guests by day", "How many guests came on each day, with and without a reservation, and how many did not come.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), number("Parties"), number("Guests"), number("With a reservation"), number("Walked in"), number("Did not come"), number("Cancelled"), number("Minutes at the table"));
            BigDecimal[] all = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
            for (var r : db.fetch("""
                    SELECT date, count(*) FILTER (WHERE state IN ('SEATED', 'DONE')), coalesce(sum(people) FILTER (WHERE state IN ('SEATED', 'DONE')), 0), coalesce(sum(people) FILTER (WHERE state IN ('SEATED', 'DONE') AND channel <> 'WALK_IN'), 0), coalesce(sum(people) FILTER (WHERE state IN ('SEATED', 'DONE') AND channel = 'WALK_IN'), 0),
                           coalesce(sum(people) FILTER (WHERE state = 'NO_SHOW'), 0), coalesce(sum(people) FILTER (WHERE state = 'CANCELLED'), 0), round(avg(extract(epoch FROM left_at - seated_at) / 60) FILTER (WHERE state = 'DONE' AND seated_at IS NOT NULL))
                      FROM restaurant.reservation WHERE date BETWEEN ?::date AND ?::date AND archived_at IS NULL GROUP BY date ORDER BY date""", a.date("from"), a.date("to"))) {
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5), r.get(6), r.get(7));
                for (int i = 0; i < 6; i++) all[i] = all[i].add(n(r.get(i + 1)));
            }
            return sheet.total("Total", all[0], all[1], all[2], all[3], all[4], all[5], null).done();
        });
    }

    @Bean
    Report restaurantChannels() {
        return new Report("restaurant.channels", "Where reservations come from", "Reservations by the way they were made, and how many of them did not come or cancelled.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Booked"), number("Reservations"), number("Guests"), number("Did not come, %"), number("Cancelled, %"), number("Days booked ahead"));
            for (var r : db.fetch("""
                    SELECT CASE channel WHEN 'PHONE' THEN 'By phone or here' WHEN 'ONLINE' THEN 'Online' WHEN 'EMAIL' THEN 'By message' ELSE 'Walked in' END, count(*), sum(people), count(*) FILTER (WHERE state = 'NO_SHOW'), count(*) FILTER (WHERE state = 'CANCELLED'), round(avg(greatest(date - created_at::date, 0)), 1)
                      FROM restaurant.reservation WHERE date BETWEEN ?::date AND ?::date AND archived_at IS NULL GROUP BY channel ORDER BY 2 DESC""", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), percent(n(r.get(3)), n(r.get(1))), percent(n(r.get(4)), n(r.get(1))), r.get(5));
            return sheet.done();
        });
    }

    private record Sold(UUID item, String name, BigDecimal count, BigDecimal net, BigDecimal cost) { BigDecimal margin() { return cost == null ? null : net.subtract(cost); } }

    /** Kasavana and Smith's way: a dish is popular when it sells at least 70% of an equal share, and earns well above the average margin of a portion. */
    @Bean
    Report menuEngineering(Kitchen kitchen, ItemLookup items) {
        return new Report("restaurant.menu", "Which dishes earn their place", "What each dish sold at the till, what one portion leaves after its ingredients, and what to do about it.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var all = new ArrayList<Sold>();
            for (var r : db.fetch("""
                    SELECT l.item_id, i.name, sum(l.quantity), sum(l.amount - CASE WHEN s.tax_included THEN l.tax ELSE 0 END) FROM pos.sale_line l JOIN pos.sale s ON s.id = l.parent_id JOIN catalogue.item i ON i.id = l.item_id
                     WHERE s.date BETWEEN ?::date AND ?::date AND EXISTS (SELECT 1 FROM restaurant.dish d WHERE d.item_id = l.item_id AND d.archived_at IS NULL) GROUP BY l.item_id, i.name HAVING sum(l.quantity) > 0""", a.date("from"), a.date("to"))) {
                var each = kitchen.dishCost(items.get(r.get(0, UUID.class))).orElse(null);
                all.add(new Sold(r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), each == null ? null : each.multiply(r.get(2, BigDecimal.class))));
            }
            var sheet = sheet(text("Dish"), number("Sold"), number("Share, %"), money("Sales"), money("Ingredients"), money("Left for one"), text("What to do"));
            var count = all.stream().map(Sold::count).reduce(BigDecimal.ZERO, BigDecimal::add);
            var known = all.stream().filter(d -> d.cost() != null).toList();
            var knownCount = known.stream().map(Sold::count).reduce(BigDecimal.ZERO, BigDecimal::add);
            var average = knownCount.signum() == 0 ? BigDecimal.ZERO : known.stream().map(Sold::margin).reduce(BigDecimal.ZERO, BigDecimal::add).divide(knownCount, 6, RoundingMode.HALF_UP);
            BigDecimal sales = BigDecimal.ZERO, cost = BigDecimal.ZERO;
            for (var d : all.stream().sorted(java.util.Comparator.comparing((Sold d) -> d.margin() == null ? BigDecimal.ZERO : d.margin()).reversed().thenComparing(Sold::name)).toList()) {
                boolean popular = d.count().multiply(BigDecimal.valueOf(all.size())).compareTo(count.multiply(new BigDecimal("0.7"))) >= 0;
                var one = d.margin() == null ? null : d.margin().divide(d.count(), 2, RoundingMode.HALF_UP);
                String advice = one == null ? "Add a recipe or a cost, to know what it earns" : one.compareTo(average) >= 0 ? popular ? "Star: keep it as it is" : "Earns well but sells little: show it better" : popular ? "Sells well but earns little: raise the price or lower the cost" : "Sells and earns little: change it or take it off";
                sheet.row(0, "/r/catalogue.item/" + d.item(), d.name(), d.count(), percent(d.count(), count), d.net(), d.cost() == null ? null : d.cost().setScale(2, RoundingMode.HALF_UP), one, advice);
                sales = sales.add(d.net());
                if (d.cost() != null) cost = cost.add(d.cost());
            }
            return sheet.total("Total", count, all.isEmpty() ? null : HUNDRED, sales, cost.setScale(2, RoundingMode.HALF_UP), null, null).note("Only items that are dishes. Sales are before tax. Popular means at least 70% of an equal share; the average dish leaves " + average.setScale(2, RoundingMode.HALF_UP).toPlainString() + " for one portion.").done();
        });
    }

    @Bean
    Report restaurantWasteReport() {
        return new Report("restaurant.waste", "What was thrown away", "Waste by reason and by what it was, with what it cost.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Reason and item"), number("Times"), number("Amount"), money("Cost"), number("Share, %"));
            var all = db.fetchSingle("SELECT coalesce(sum(cost), 0) FROM restaurant.waste WHERE date BETWEEN ?::date AND ?::date AND archived_at IS NULL", a.date("from"), a.date("to")).get(0, BigDecimal.class);
            String last = null;
            for (var r : db.fetch("""
                    SELECT CASE reason WHEN 'OLD' THEN 'Too old' WHEN 'SPOILED' THEN 'Went bad' WHEN 'MISTAKE' THEN 'Kitchen mistake' WHEN 'RETURNED' THEN 'Sent back by a guest' WHEN 'PLATE' THEN 'Left on plates' WHEN 'TOO_MUCH' THEN 'Made too much' WHEN 'DROPPED' THEN 'Dropped or broken' ELSE 'Something else' END,
                           name, count(*), sum(quantity), sum(cost), sum(sum(cost)) OVER (PARTITION BY reason) FROM restaurant.waste WHERE date BETWEEN ?::date AND ?::date AND archived_at IS NULL GROUP BY reason, name ORDER BY 6 DESC NULLS LAST, 1, 5 DESC NULLS LAST, 2""", a.date("from"), a.date("to"))) {
                if (!r.get(0).equals(last)) sheet.heading(last = r.get(0, String.class));
                sheet.row(1, null, r.get(1), r.get(2), r.get(3), r.get(4), percent(r.get(4, BigDecimal.class), all));
            }
            return sheet.total("Total", null, null, all, null).done();
        });
    }

    @Bean
    Report restaurantSafety() {
        return new Report("restaurant.safety", "Food safety book", "Every check with who did it and what was done when something was not fine. Print it for an inspector.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(date("Day"), text("What"), number("Temperature, °C"), text("Result"), text("What was done"), text("Checked by"));
            int bad = 0;
            for (var r : db.fetch("SELECT c.date, c.name, c.reading, c.fine, c.action, u.name, c.id FROM restaurant.safety_check c LEFT JOIN platform.app_user u ON u.id = c.created_by WHERE c.date BETWEEN ?::date AND ?::date AND c.archived_at IS NULL ORDER BY c.date, c.created_at", a.date("from"), a.date("to"))) {
                boolean fine = r.get(3, Boolean.class);
                if (!fine) bad++;
                sheet.row(0, "/r/" + SAFETY_CHECK + "/" + r.get(6), r.get(0), r.get(1), r.get(2), fine ? "Fine" : "Not fine", r.get(4), r.get(5));
            }
            return sheet.note(bad == 0 ? "Everything was fine." : bad + " checks were not fine.").done();
        });
    }

    @Bean
    Report restaurantProduction() {
        return new Report("restaurant.production", "Food for parties and catering", "How many portions of each dish the agreed events of these days need together.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Dish"), number("Portions"), number("Events"), date("First needed on"));
            for (var r : db.fetch("""
                    SELECT d.dish, sum(coalesce(m.people, e.people) * coalesce(d.each_makes, 1)), count(DISTINCT e.id), min(e.date) FROM restaurant.event e JOIN restaurant.event_menu m ON m.parent_id = e.id JOIN restaurant.set_menu_dish d ON d.parent_id = m.menu_id
                     WHERE e.state = 'AGREED' AND e.archived_at IS NULL AND e.date BETWEEN ?::date AND ?::date GROUP BY d.dish ORDER BY 4, 1""", a.date("from"), a.date("to"))) sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3));
            return sheet.done();
        });
    }

    @Bean
    Report restaurantOpinions() {
        return new Report("restaurant.opinions", "What guests think", "The average stars of each month.", RestaurantTypes.REPORTS, List.of(FROM, TO), a -> {
            var sheet = sheet(text("Month"), number("Answers"), number("Food"), number("Service"), number("Place"), number("Unhappy guests"));
            for (var r : db.fetch("SELECT to_char(date, 'YYYY-MM'), count(*), round(avg(food), 1), round(avg(service), 1), round(avg(place), 1), count(*) FILTER (WHERE least(food, service) <= 2) FROM restaurant.feedback WHERE date BETWEEN ?::date AND ?::date AND archived_at IS NULL GROUP BY 1 ORDER BY 1", a.date("from"), a.date("to")))
                sheet.row(0, null, r.get(0), r.get(1), r.get(2), r.get(3), r.get(4), r.get(5));
            return sheet.done();
        });
    }
}
