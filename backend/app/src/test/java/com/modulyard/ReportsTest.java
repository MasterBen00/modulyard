package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.SampleData;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Figures, dashboards, built reports, the morning summary, the health check and undo, over all the sample data. */
class ReportsTest extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
    private static Browser shared;

    @Autowired List<SampleData.Part> parts;
    @Autowired List<Jobs.Handler<?>> handlers;
    private Browser owner;

    @BeforeEach
    void company() {
        if (shared == null) {
            shared = signUp("Everything");
            var actor = new Actor(userOf(shared), shared.companyId(), null, true, Map.of());
            try (var ignored = Actor.enter(actor)) {
                parts.stream().sorted(Comparator.comparingInt(SampleData.Part::order)).forEach(p -> dailyTransaction.executeWithoutResult(s -> p.load("Harbour Wholesale")));
            }
        }
        owner = shared;
    }

    private static UUID userOf(Browser b) { return everything().sql("SELECT id FROM platform.app_user WHERE email = ?").param(b.email).query(UUID.class).single(); }
    private static BigDecimal number(JsonNode n) { return Books.number(n); }

    private BigDecimal figure(String key, String days) { return number(owner.get("/api/figures/" + key + "/value?" + days).ok().body().get("value")); }

    private BigDecimal total(String report, String questions, int column) {
        BigDecimal last = null;
        for (var row : owner.get("/api/reports/" + report + "?" + questions).ok().body().get("result").get("rows")) if (row.get("look").asString().equals("TOTAL")) last = number(row.get("values").get(column));
        return last;
    }

    private BigDecimal named(String report, String questions, String row, int column) {
        for (var r : owner.get("/api/reports/" + report + "?" + questions).ok().body().get("result").get("rows")) if (r.get("values").get(0).asString("").equals(row)) return number(r.get("values").get(column));
        return BigDecimal.ZERO;
    }

    // The same figure is equal wherever it is shown.

    @Test
    void everyFigureEqualsTheReportBehindIt() {
        var from = TODAY.minusYears(1);
        var days = "preset=CUSTOM&from=" + from + "&to=" + TODAY;
        var asked = "from=" + from + "&to=" + TODAY;
        assertThat(figure("accounting.income", days)).isPositive().isEqualByComparingTo(named("accounting.profit_and_loss", asked, "Total sales", 1));
        assertThat(figure("accounting.profit", days)).isEqualByComparingTo(named("accounting.profit_and_loss", asked, "Net profit", 1));
        assertThat(figure("accounting.receivable", days)).isEqualByComparingTo(total("accounting.ageing", "side=CUSTOMER&on=" + TODAY, 7));
        assertThat(figure("accounting.payable", days)).isEqualByComparingTo(total("accounting.ageing", "side=SUPPLIER&on=" + TODAY, 7));
        var late = BigDecimal.ZERO;
        for (int i = 2; i <= 5; i++) late = late.add(total("accounting.ageing", "side=CUSTOMER&on=" + TODAY, i));
        assertThat(figure("accounting.overdue", days)).isEqualByComparingTo(late);
        assertThat(figure("sales.sold", days)).isPositive().isEqualByComparingTo(total("sales.sales", asked, 2));
        assertThat(figure("sales.margin", days)).isEqualByComparingTo(total("sales.margin", asked, 3));
        assertThat(figure("purchasing.spend", days)).isPositive().isEqualByComparingTo(total("purchasing.spend", asked, 2));
        assertThat(figure("inventory.value", days)).isPositive().isEqualByComparingTo(total("inventory.value", "on=" + TODAY, 5));
        assertThat(figure("inventory.losses", days).negate()).isEqualByComparingTo(total("inventory.losses", asked, 3));
        assertThat(figure("helpdesk.kept", days)).isEqualByComparingTo(total("helpdesk.targets", asked, 4));
        assertThat(figure("projects.hours", days)).isPositive();

        var all = owner.get("/api/figures").ok().body();
        assertThat(all.size()).isGreaterThan(25);
        for (var f : all) for (var preset : List.of("TODAY", "THIS_MONTH", "LAST_12")) {
            var key = f.get("key").asString();
            var value = owner.get("/api/figures/" + key + "/value?preset=" + preset).ok().body();
            var trend = owner.get("/api/figures/" + key + "/trend?preset=" + preset).ok().body().get("points");
            assertThat(value.get("madeAt").isNull()).isFalse();
            if (f.get("onDay").asBoolean()) assertThat(number(trend.get(trend.size() - 1).get("value"))).as(key).isEqualByComparingTo(number(value.get("value")));
            // The parts of a period add up to the whole. An order that spans days counts once, so only sums are checked.
            else if (f.get("kind").asString().equals("MONEY")) assertThat(trend.valueStream().map(p -> number(p.get("value"))).reduce(BigDecimal.ZERO, BigDecimal::add)).as(key + " " + preset).isEqualByComparingTo(number(value.get("value")));
        }
    }

    @Test
    void everyWatchAndDashboardWorks() {
        for (var path : List.of("/api/morning", "/api/health-check")) for (var result : owner.get(path).ok().body()) {
            assertThat(result.get("failed").asBoolean()).as(result.get("key").asString()).isFalse();
            // Every line opens the place to fix it.
            for (var found : result.get("findings")) if (found.get("link").asString().startsWith("/r/")) owner.get("/api/records" + found.get("link").asString().substring(2)).ok();
        }
        assertThat(owner.get("/api/morning").ok().body().toString()).contains("accounting.overdue");
        assertThat(owner.get("/api/health-check").ok().body().size()).isGreaterThan(12);
        var dashboards = owner.get("/api/dashboards").ok().body();
        for (var d : dashboards) if (d.get("ready").asBoolean()) for (var w : d.get("widgets")) {
            var report = w.get("report").asString(null);
            if (report != null) {
                var answers = new ArrayList<String>();
                for (var name : w.get("answers").propertyNames()) answers.add(name + "=" + w.get("answers").get(name).asString());
                owner.get("/api/reports/" + report + "?" + String.join("&", answers)).ok();
            } else owner.get("/api/figures/" + w.get("figure").asString() + "/value").ok();
        }
        assertThat(dashboards.findValuesAsString("key")).contains("accounting", "sales", "inventory", "crm", "helpdesk", "projects", "purchasing");
    }

    // A report shows only records its viewer may see, including totals.

    private Map<String, Object> definition(String source, Object... more) {
        var d = new HashMap<String, Object>(Map.of("source", source));
        for (int i = 0; i < more.length; i += 2) d.put((String) more[i], more[i + 1]);
        return d;
    }

    private JsonNode make(Browser who, Map<String, Object> definition) { return who.post("/api/saved-reports/try", definition).ok().body().get("result"); }
    private static JsonNode last(JsonNode result) { return result.get("rows").get(result.get("rows").size() - 1).get("values"); }

    @Test
    void builtReportsAddUpAndOpenTheirRecords() {
        new SalesDesk(owner).order(Map.of(), SalesDesk.work("Fitting", 50, "quantity", 2));
        var measures = List.of(Map.of("how", "SUM", "field", "total"), Map.of("how", "COUNT"));
        var filters = List.of(Map.of("field", "state", "operator", "one_of", "value", List.of("CONFIRMED", "DONE")));
        var byCustomer = make(owner, definition("sales.order", "by", List.of(Map.of("field", "contactId")), "measures", measures, "filters", filters, "sort", "0"));
        var orders = owner.post("/api/records/sales.order/find", Map.of("filters", filters, "size", 500)).ok().body();
        var all = orders.get("rows").valueStream().map(r -> number(r.get("values").get("total"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(number(last(byCustomer).get(1))).isPositive().isEqualByComparingTo(all);
        assertThat(number(last(byCustomer).get(2))).isEqualByComparingTo(new BigDecimal(orders.get("total").asString()));
        // Highest first, and each row leads to exactly the records behind it.
        var first = byCustomer.get("rows").get(0);
        assertThat(number(first.get("values").get(1))).isGreaterThanOrEqualTo(number(byCustomer.get("rows").get(1).get("values").get(1)));
        assertThat(behind("sales.order", first)).isEqualByComparingTo(number(first.get("values").get(2)));

        // Amounts of lines, by item. One order with three lines counts once in the total.
        var byItem = make(owner, definition("sales.order", "by", List.of(Map.of("field", "lines.itemId")), "measures", List.of(Map.of("how", "SUM", "field", "lines.quantity"), Map.of("how", "COUNT")), "filters", filters));
        assertThat(number(last(byItem).get(2))).isEqualByComparingTo(new BigDecimal(orders.get("total").asString()));
        assertThat(behind("sales.order", byItem.get("rows").get(0))).isEqualByComparingTo(number(byItem.get("rows").get(0).get("values").get(2)));
        owner.post("/api/saved-reports/try", definition("sales.order", "by", List.of(Map.of("field", "lines.itemId")), "measures", List.of(Map.of("how", "SUM", "field", "total")))).is(422);

        // Months down, states across.
        var pivot = make(owner, definition("sales.order", "by", List.of(Map.of("field", "date", "step", "MONTH"), Map.of("field", "state")), "across", true, "measures", List.of(Map.of("how", "COUNT"))));
        var total = last(pivot);
        var across = BigDecimal.ZERO;
        for (int i = 1; i < total.size() - 1; i++) across = across.add(number(total.get(i)));
        assertThat(number(total.get(total.size() - 1))).isPositive().isEqualByComparingTo(across);
        assertThat(behind("sales.order", pivot.get("rows").get(0))).isEqualByComparingTo(number(pivot.get("rows").get(0).get("values").get(total.size() - 1)));

        // Compared with the time before.
        var compared = make(owner, definition("sales.order", "by", List.of(Map.of("field", "date", "step", "MONTH")), "measures", measures, "period", Map.of("field", "date", "preset", "LAST_12"), "compare", "YEAR"));
        assertThat(compared.get("columns").findValuesAsString("title")).containsExactly("Date", "Total", "A year before", "Change %", "Number of sales orders", "A year before", "Change %");
        assertThat(compared.get("note").asString()).startsWith("Compared with ");

        // A date with a time counts on its day in the company. A plain list has a total too.
        var list = make(owner, definition("helpdesk.ticket", "columns", List.of("subject", "state", "solvedAt"), "period", Map.of("field", "solvedAt", "preset", "LAST_12")));
        assertThat(list.get("rows").size()).isPositive();
        make(owner, definition("accounting.invoice", "columns", List.of("number", "contactId", "date", "total"), "sort", "-date"));
    }

    @Test
    void reportsUseLinkedRecordsAndWorkOutColumns() {
        new SalesDesk(owner).order(Map.of(), SalesDesk.work("Fitting", 50, "quantity", 2));
        var byKind = make(owner, definition("sales.order", "by", List.of(Map.of("field", "contactId>kind")), "measures", List.of(Map.of("how", "SUM", "field", "total"), Map.of("how", "COUNT")),
                "extra", List.of(Map.of("title", "For one", "formula", "a / b", "kind", "MONEY"), Map.of("title", "Never", "formula", "a / (b - b)", "kind", "PERCENT"))));
        var first = byKind.get("rows").get(0);
        assertThat(first.get("values").get(0).asString()).isIn("Person", "Organisation");
        assertThat(number(first.get("values").get(3))).isEqualByComparingTo(number(first.get("values").get(1)).divide(number(first.get("values").get(2)), 2, java.math.RoundingMode.HALF_UP));
        assertThat(first.get("values").get(4).isNull()).isTrue();
        assertThat(behind("sales.order", first)).isEqualByComparingTo(number(first.get("values").get(2)));
        // The category of the item on each line.
        var byCategory = make(owner, definition("sales.order", "by", List.of(Map.of("field", "lines.itemId>categoryId")), "measures", List.of(Map.of("how", "SUM", "field", "lines.quantity"), Map.of("how", "COUNT"))));
        assertThat(behind("sales.order", byCategory.get("rows").get(0))).isEqualByComparingTo(number(byCategory.get("rows").get(0).get("values").get(2)));
        var list = make(owner, definition("sales.order", "columns", List.of("number", "total", "contactId>name"), "sort", "contactId>name", "extra", List.of(Map.of("title", "Half", "formula", "a / 2", "kind", "MONEY"))));
        assertThat(list.get("columns").findValuesAsString("title")).containsExactly("Number", "Total", "Name (customer)", "Half");
        owner.post("/api/saved-reports/try", definition("sales.order", "columns", List.of("number"), "extra", List.of(Map.of("title", "X", "formula", "a", "kind", "NUMBER")))).is(422);
        owner.post("/api/saved-reports/try", definition("sales.order", "columns", List.of("ownerId>email"))).is(422);
        owner.post("/api/saved-reports/try", definition("sales.order", "columns", List.of("contactId>nothing"))).is(422);
    }

    private BigDecimal behind(String type, JsonNode row) {
        var link = row.get("link").asString();
        var filters = json.readTree(java.net.URLDecoder.decode(link.substring(link.indexOf("filters=") + 8), java.nio.charset.StandardCharsets.UTF_8));
        return new BigDecimal(owner.post("/api/records/" + type + "/find", Map.of("filters", filters)).ok().body().get("total").asString());
    }

    @Test
    void peopleSeeOnlyTheirOwnRecordsInAReport() {
        owner.post("/api/roles", Map.of("name", "Own orders", "permissions", Map.of("sales.order.view", "OWN", "sales.order.create", "ALL"))).ok();
        var seller = addMember(owner, "Own orders");
        var count = definition("sales.order", "measures", List.of(Map.of("how", "COUNT")));
        assertThat(number(last(make(seller, count)).get(1))).isZero();
        assertThat(number(last(make(owner, count)).get(1))).isPositive();
        seller.post("/api/saved-reports/try", definition("accounting.invoice", "measures", List.of(Map.of("how", "COUNT")))).is(403);
        assertThat(seller.get("/api/figures").ok().body().size()).isZero();
        seller.get("/api/figures/sales.sold/value").is(403);
        assertThat(seller.get("/api/dashboards").ok().body().size()).isZero();
        assertThat(seller.get("/api/health-check").ok().body().size()).isZero();
        assertThat(seller.get("/api/undo?mine=false").ok().body().size()).isZero();

        // Shared means shared with those who may see the records in it.
        var saved = owner.post("/api/saved-reports", Map.of("name", "All orders", "shared", true, "definition", count)).ok().body().get("id").asString();
        var secret = owner.post("/api/saved-reports", Map.of("name", "Mine", "shared", false, "definition", count)).ok().body().get("id").asString();
        var invoices = owner.post("/api/saved-reports", Map.of("name", "All invoices", "shared", true, "definition", definition("accounting.invoice", "measures", List.of(Map.of("how", "COUNT"))))).ok().body().get("id").asString();
        assertThat(number(last(seller.get("/api/saved-reports/" + saved + "/made").ok().body().get("result")).get(1))).isZero();
        seller.get("/api/saved-reports/" + secret).is(404);
        seller.get("/api/saved-reports/" + invoices + "/made").is(403);
        assertThat(seller.get("/api/saved-reports").ok().body().findValuesAsString("name")).containsExactly("All orders");
        seller.post("/api/saved-reports", Map.of("name", "Look", "shared", true, "definition", count)).is(403);
        seller.delete("/api/saved-reports/" + saved).is(403);
        assertThat(owner.get("/api/saved-reports/" + saved + "/file?format=csv").status()).isEqualTo(200);
    }

    @Test
    void targetsAndDashboardsAreKept() {
        var month = TODAY.withDayOfMonth(1);
        owner.put("/api/figures/targets", Map.of("figure", "sales.sold", "month", month.toString(), "amount", 500000)).ok();
        assertThat(number(owner.get("/api/figures/sales.sold/value?preset=THIS_MONTH").ok().body().get("target"))).isEqualByComparingTo("500000");
        // Without a target for every month there is none for the whole time.
        assertThat(owner.get("/api/figures/sales.sold/value?preset=LAST_12").ok().body().get("target").isNull()).isTrue();
        var staff = addMember(owner, "Staff");
        staff.put("/api/figures/targets", Map.of("figure", "sales.sold", "month", month.toString(), "amount", 1)).is(403);

        var widgets = List.of(Map.of("kind", "NUMBER", "figure", "sales.sold", "answers", Map.of(), "width", 1, "height", 1), Map.of("kind", "TREND", "figure", "sales.sold", "answers", Map.of(), "look", "LINE", "width", 2, "height", 2));
        var made = owner.post("/api/dashboards", Map.of("name", "Morning", "shared", true, "widgets", widgets)).ok().body();
        assertThat(staff.get("/api/dashboards").ok().body().findValuesAsString("name")).contains("Morning");
        staff.put("/api/dashboards/" + made.get("key").asString(), Map.of("name", "X", "shared", false, "widgets", widgets, "version", 1)).is(403);
        owner.put("/api/dashboards/" + made.get("key").asString(), Map.of("name", "Evening", "shared", false, "widgets", widgets, "version", 1)).ok();
        owner.put("/api/dashboards/" + made.get("key").asString(), Map.of("name", "Old window", "shared", false, "widgets", widgets, "version", 1)).is(409);
        assertThat(staff.get("/api/dashboards").ok().body().findValuesAsString("name")).doesNotContain("Evening");
        owner.post("/api/dashboards", Map.of("name", "Bad", "shared", false, "widgets", List.of(Map.of("kind", "NUMBER", "figure", "sales.sold", "width", 9, "height", 1)))).is(422);
    }

    @Test
    void anAlertComesOnceWhenAFigureCrossesItsLimit() {
        owner.post("/api/figure-alerts", Map.of("figure", "sales.sold", "way", "ABOVE")).is(422);
        owner.post("/api/figure-alerts", Map.of("figure", "no.such", "way", "ABOVE", "amount", 1)).is(404);
        addMember(owner, "Staff").post("/api/figure-alerts", Map.of("figure", "sales.sold", "way", "ABOVE", "amount", 1)).is(403);
        var id = owner.post("/api/figure-alerts", Map.of("figure", "contacts.new_customers", "way", "ABOVE", "amount", 0, "preset", "THIS_YEAR")).ok().body().get("id").asString();
        Fill.add(owner, "contacts.contact", Map.of("name", "One more", "kind", "PERSON", "customer", true));
        check(id);
        check(id);
        assertThat(told(id)).isEqualTo(1);
        assertThat(owner.get("/api/figure-alerts").ok().body().get(0).get("crossed").asBoolean()).isTrue();
        // Back under the limit, and over it again: that is news.
        everything().sql("UPDATE reports.alert SET amount = 100000 WHERE id = ?::uuid").param(id).update();
        check(id);
        assertThat(owner.get("/api/figure-alerts").ok().body().get(0).get("crossed").asBoolean()).isFalse();
        everything().sql("UPDATE reports.alert SET amount = 0 WHERE id = ?::uuid").param(id).update();
        check(id);
        assertThat(told(id)).isEqualTo(2);
        addMember(owner, "Staff").delete("/api/figure-alerts/" + id).is(404);
        owner.delete("/api/figure-alerts/" + id).ok();
        owner.post("/api/figure-alerts", Map.of("figure", "contacts.new_customers", "way", "UNUSUAL")).ok();
        check(owner.get("/api/figure-alerts").ok().body().get(0).get("id").asString());
        assertThat(owner.get("/api/figure-alerts").ok().body().get(0).get("problem").isNull()).isTrue();
    }

    @Test
    void aGoalTellsItsOwnerHowItGoes() {
        var fresh = signUp("Goals");
        var staff = addMember(fresh, "Staff");
        var me = fresh.me().get("userId").asString();
        var goal = new java.util.HashMap<String, Object>(Map.of("name", "New customers", "figure", "contacts.new_customers", "way", "AT_LEAST", "amount", 2, "from", TODAY.minusDays(9).toString(), "to", TODAY.plusDays(10).toString(), "ownerId", me));
        staff.post("/api/goals", goal).is(403);
        goal.put("to", TODAY.minusDays(20).toString());
        fresh.post("/api/goals", goal).is(422);
        goal.put("to", TODAY.plusDays(10).toString());
        var id = fresh.post("/api/goals", goal).ok().body().get("id").asString();
        java.util.function.Supplier<tools.jackson.databind.JsonNode> now = () -> fresh.get("/api/goals").ok().body().get(0);
        // Half of the time is gone, and one of two would be on track.
        assertThat(now.get().get("state").asString()).isEqualTo("BEHIND");
        assertThat(Books.number(now.get().get("expected"))).isEqualByComparingTo("1");
        goalCheck(fresh, id);
        goalCheck(fresh, id);
        assertThat(told(id)).isEqualTo(1);
        Fill.add(fresh, "contacts.contact", Map.of("name", "First", "kind", "PERSON", "customer", true));
        assertThat(now.get().get("state").asString()).isEqualTo("ON_TRACK");
        assertThat(now.get().get("percent").asInt()).isEqualTo(50);
        goalCheck(fresh, id);
        assertThat(told(id)).isEqualTo(1);
        Fill.add(fresh, "contacts.contact", Map.of("name", "Second", "kind", "PERSON", "customer", true));
        goalCheck(fresh, id);
        assertThat(told(id)).isEqualTo(2);
        assertThat(now.get().get("state").asString()).isEqualTo("REACHED");
        // At most one: with two it is lost, whatever comes later.
        goal.putAll(Map.of("way", "AT_MOST", "amount", 1));
        fresh.put("/api/goals/" + id, goal).ok();
        assertThat(now.get().get("state").asString()).isEqualTo("MISSED");
        staff.put("/api/goals/" + id + "/note", Map.of("note", "Mine")).is(403);
        fresh.put("/api/goals/" + id + "/note", Map.of("note", "The fair helped")).ok();
        assertThat(now.get().get("note").asString()).isEqualTo("The fair helped");
        signUp("Other goals").delete("/api/goals/" + id).is(404);
        fresh.delete("/api/goals/" + id).ok();
        assertThat(fresh.get("/api/goals").ok().body()).isEmpty();
    }

    private void goalCheck(Browser of, String id) { runJob(of, "reports.goal", "{\"goal\": \"" + id + "\", \"day\": \"" + TODAY + "\"}"); }
    private void check(String id) { runJob("reports.alert", "{\"alert\": \"" + id + "\", \"day\": \"" + TODAY + "\"}"); }
    private static int told(String id) { return everything().sql("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid").param(id).query(Integer.class).single(); }

    // Scheduled reports use the receiver's permissions at sending time.

    @Test
    void emailedReportsFollowTheReceiver() {
        owner.post("/api/roles", Map.of("name", "Sales reports", "permissions", Map.of("sales.reports.view", "ALL"))).ok();
        var allowed = addMember(owner, "Sales reports");
        var other = addMember(owner, "Staff");
        owner.post("/api/report-emails", Map.of("report", "sales.sales", "answers", Map.of("by", "CUSTOMER"), "preset", "LAST_MONTH", "format", "XLSX", "every", "DAILY",
                "receivers", List.of(userOf(allowed).toString(), userOf(other).toString()))).ok();
        owner.daily();
        owner.daily();
        var jobs = everything().sql("SELECT payload::text FROM platform.job WHERE kind = 'reports.email' AND company_id = ?").param(owner.companyId()).query(String.class).list();
        assertThat(jobs).hasSize(2);
        for (var job : jobs) runJob("reports.email", job);
        assertThat(mail(allowed)).contains("Sales").contains("Sales.xlsx");
        assertThat(mail(other)).isNull();
        var view = owner.get("/api/report-emails").ok().body().get(0);
        assertThat(view.get("problem").asString()).contains("did not get it");
        // Who gets it can stop it. Who may not share can only send to themselves.
        allowed.delete("/api/report-emails/" + view.get("id").asString()).ok();
        assertThat(allowed.get("/api/report-emails").ok().body().size()).isZero();
        allowed.post("/api/report-emails", Map.of("report", "sales.sales", "preset", "LAST_MONTH", "format", "CSV", "every", "WEEKLY", "onDay", 1, "receivers", List.of(userOf(other).toString()))).is(403);
        allowed.post("/api/report-emails", Map.of("report", "accounting.balance_sheet", "preset", "LAST_MONTH", "format", "CSV", "every", "WEEKLY", "onDay", 1, "receivers", List.of(userOf(allowed).toString()))).is(403);
    }

    private static String mail(Browser to) {
        return everything().sql("SELECT payload::text FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? AND payload->'file'->>'name' IS NOT NULL").param(to.email).query(String.class).optional().orElse(null);
    }

    @SuppressWarnings("unchecked")
    private void runJob(String kind, String payload) { runJob(owner, kind, payload); }

    private void runJob(Browser of, String kind, String payload) {
        var handler = (Jobs.Handler<Object>) handlers.stream().filter(h -> h.kind().equals(kind)).findFirst().orElseThrow();
        try (var ignored = Actor.enter(new Actor(null, of.companyId(), null, true, Map.of()))) {
            handler.run(json.readValue(payload, handler.payloadType()));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // Undoing adds a correction and never erases.

    @Test
    void whatWasDoneCanBeUndone() {
        var mine = signUp("Undo");
        var books = new Books(mine);
        var contact = Fill.add(mine, "contacts.contact", Map.of("name", "Undo customer", "kind", "ORGANISATION", "customer", true));
        var receipt = books.post("accounting.receipt", Map.of("contactId", contact, "date", TODAY.toString(), "accountId", books.account("1010"), "amount", 700));
        var version = mine.get("/api/records/contacts.contact/" + contact).ok().body().get("record").get("version").asInt();
        assertThat(version).isPositive();
        var step = step(mine, receipt);
        assertThat(step.get("action").asString()).isEqualTo("reverse");
        assertThat(step.get("also").toString()).contains("What the customer owes");
        mine.post("/api/undo/accounting.receipt/" + receipt).ok();
        assertThat(books.get("accounting.receipt", receipt).get("state").asString()).isEqualTo("REVERSED");
        mine.post("/api/undo/accounting.receipt/" + receipt).is(409);
        books.check();
        // An archived record comes back, for those who may.
        var viewer = addMember(mine, "Staff");
        mine.post("/api/records/contacts.contact/bulk", Map.of("ids", List.of(contact), "archived", true)).ok();
        assertThat(step(mine, contact).get("action").asString()).isEqualTo("restore");
        viewer.post("/api/undo/contacts.contact/" + contact).is(409);
        mine.post("/api/undo/contacts.contact/" + contact).ok();
        assertThat(mine.get("/api/records/contacts.contact/" + contact).ok().body().get("record").get("archived").asBoolean()).isFalse();
    }

    private static JsonNode step(Browser who, String id) {
        return who.get("/api/undo").ok().body().valueStream().filter(c -> c.get("id").asString().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void aMonthIsReviewedInWords() {
        var owner = signUp("Review");
        var staff = addMember(owner, "Staff");
        var key = "contacts.new_customers";
        assertThat(owner.get("/api/figure-review?month=2026-03-01").ok().body().get("saved").asBoolean()).isFalse();
        owner.put("/api/figure-review", Map.of("month", "2026-03-01", "summary", "Calm", "parts", List.of(Map.of("figure", key, "note", "A fair helped"), Map.of("figure", key)))).is(422);
        owner.put("/api/figure-review", Map.of("month", "2026-03-01", "summary", "Calm", "parts", List.of(Map.of("figure", key, "note", "A fair helped")))).ok();
        assertThat(owner.get("/api/figure-review?month=2026-03-01").ok().body().get("parts").get(0).get("note").asString()).isEqualTo("A fair helped");
        // The next month starts with the same figures and no words.
        var next = owner.get("/api/figure-review?month=2026-04-01").ok().body();
        assertThat(next.get("parts")).hasSize(1);
        assertThat(next.get("parts").get(0).get("note").isNull()).isTrue();
        assertThat(next.get("summary").isNull()).isTrue();
        staff.put("/api/figure-review", Map.of("month", "2026-03-01", "parts", List.of(Map.of("figure", key)))).is(403);
        assertThat(owner.get("/api/figures/" + key + "/forecast?after=2026-03-01").ok().body().get("low").isNull()).isTrue();
        // One new customer in each of the 8 months before April, so April has 1 too.
        for (int i = 1; i <= 8; i++) everything().sql("INSERT INTO contacts.contact (company_id, name, kind, customer, created_at) SELECT id, 'Month ' || ?, 'PERSON', true, date '2026-04-15' - make_interval(months => ?) FROM platform.company WHERE id = ?::uuid").params(i, i, owner.companyId()).update();
        var guess = owner.get("/api/figures/" + key + "/forecast?after=2026-03-01").ok().body();
        assertThat(guess.get("months").asInt()).isEqualTo(8);
        assertThat(new java.math.BigDecimal(guess.get("low").asString())).isEqualByComparingTo("1");
        assertThat(new java.math.BigDecimal(guess.get("high").asString())).isEqualByComparingTo("1");
    }

    @Test
    void anotherProgramReadsASavedReportWithAKey() throws Exception {
        var owner = signUp("Feed");
        var id = owner.post("/api/saved-reports", Map.of("name", "People", "shared", true, "definition", definition("contacts.contact", "by", List.of(), "measures", List.of(Map.of("how", "COUNT"))))).ok().body().get("id").asString();
        var key = owner.post("/api/api-keys", Map.of("name", "Tool", "roleId", owner.roleId("Staff"))).ok().body().get("key").asString();
        var ask = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/api/saved-reports/" + id + "/file?format=csv")).header("Authorization", "Bearer " + key).build();
        var answer = java.net.http.HttpClient.newHttpClient().send(ask, java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).isNotBlank();
        var remove = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + "/api/saved-reports/" + id)).header("Authorization", "Bearer " + key).DELETE().build();
        assertThat(java.net.http.HttpClient.newHttpClient().send(remove, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isIn(401, 403);
    }
}
