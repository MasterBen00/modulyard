package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/** Lists and reports of a company with 100,000 records of each kind. The limits are generous, as other work runs on the same computer. A slow computer, such as the ones of GitHub, can set MODULYARD_TEST_SLOWER=2 for twice the time. */
class BigCompanyTest extends IntegrationTest {

    private static final int MANY = 100_000, CUSTOMERS = 5_000;
    private static final int SLOWER = Integer.parseInt(System.getenv().getOrDefault("MODULYARD_TEST_SLOWER", "1"));

    /** An id that is replaced in each copy. @param of how many copies it has itself */
    private record Swap(String id, int of) {}

    /** Copies real rows with new ids and numbers. What the rows say about each other stays true in every copy. */
    private static void copy(int times, List<Swap> others, String... tablesAndRows) {
        var db = everything();
        var rows = new LinkedHashMap<String, List<String>>();
        var swaps = new ArrayList<>(others);
        var numbers = new ArrayList<String>();
        for (int i = 0; i < tablesAndRows.length; i += 2) {
            var from = " FROM " + tablesAndRows[i] + " t WHERE " + tablesAndRows[i + 1];
            rows.put(tablesAndRows[i], db.sql("SELECT to_jsonb(t)::text" + from).query(String.class).list());
            assertThat(rows.get(tablesAndRows[i])).as(tablesAndRows[i]).isNotEmpty();
            for (var id : db.sql("SELECT id::text" + from).query(String.class).list()) swaps.add(new Swap(id, times));
            for (var number : db.sql("SELECT coalesce(to_jsonb(t)->>'number', to_jsonb(t)->>'code')" + from + " AND coalesce(to_jsonb(t)->>'number', to_jsonb(t)->>'code') LIKE '%-%'").query(String.class).list()) if (!numbers.contains(number)) numbers.add(number);
        }
        var text = new StringBuilder("?");
        var params = new ArrayList<Object>();
        for (var s : swaps) {
            text.insert(0, "replace(").append(", ?, md5(? || (1 + n % ").append(s.of()).append("))::uuid::text)");
            params.addAll(List.of(s.id(), s.id()));
        }
        for (var number : numbers) {
            text.insert(0, "replace(").append(", ?, ? || '-' || n)");
            params.addAll(List.of(number, number));
        }
        db.sql("SET session_replication_role = replica").update();
        try {
            for (var table : rows.entrySet()) for (var row : table.getValue()) {
                var at = table.getKey().split("\\.");
                var columns = String.join(", ", db.sql("SELECT quote_ident(column_name) FROM information_schema.columns WHERE table_schema = ? AND table_name = ? AND is_generated = 'NEVER'").params(at[0], at[1]).query(String.class).list());
                var all = new ArrayList<Object>(List.of(row));
                all.addAll(params);
                // Spread over two years.
                db.sql("INSERT INTO " + table.getKey() + " (" + columns + ") SELECT " + columns + " FROM (SELECT n, " + text + "::jsonb AS j FROM generate_series(1, " + times + ") n) x CROSS JOIN LATERAL jsonb_populate_record(NULL::" + table.getKey()
                        + ", CASE WHEN j->>'date' IS NULL THEN j ELSE j || jsonb_build_object('date', (j->>'date')::date - n % 700) END) r").params(all).update();
            }
        } finally {
            db.sql("SET session_replication_role = DEFAULT").update();
        }
        db.sql("ANALYZE " + String.join(", ", rows.keySet())).update();
    }

    private final Map<String, long[]> times = new LinkedHashMap<>();

    /** Asks 20 times after two warm-ups. 95 of 100 answers have to be faster than this. */
    private void quick(String what, long most, Supplier<Answer> work) {
        for (int i = 0; i < 2; i++) work.get().ok();
        var each = new long[20];
        for (int i = 0; i < each.length; i++) {
            long start = System.nanoTime();
            work.get().ok();
            each[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(each);
        times.put(what, new long[] {each[10], each[18], most * SLOWER});
    }

    private static Map<String, Object> filter(String field, String operator, Object value) { return Map.of("field", field, "operator", operator, "value", value); }

    private void list(Browser who, String type, String word, String sort, Map<String, Object> filter) {
        var path = "/api/records/" + type + "/find";
        assertThat(who.post(path, Map.of()).ok().body().get("total").asInt()).as(type).isGreaterThanOrEqualTo(MANY);
        quick(type + ", first page", 1000, () -> who.post(path, Map.of()));
        quick(type + ", page 1,000", 1500, () -> who.post(path, Map.of("page", 1000)));
        quick(type + ", search a rare word", 1000, () -> who.post(path, Map.of("search", word)));
        quick(type + ", sorted", 1000, () -> who.post(path, Map.of("sort", sort)));
        quick(type + ", filtered", 1000, () -> who.post(path, Map.of("filters", List.of(filter))));
    }

    @Test
    void listsAndReportsStayQuick() throws Exception {
        var owner = signUp("Very big");
        var books = new Books(owner);
        var s = new SalesDesk(owner);
        var order = s.order(Map.of("reference", "PO-first"), work("Fitting", 100), work("Checking", 50));
        var invoice = s.bill(order);
        var ticket = Fill.add(owner, "helpdesk.ticket", Map.of("subject", "Lamp is broken", "contactId", s.customer));
        var p = new ProjectsDesk(owner);
        var task = p.task(p.project("Big building", Map.of()), "Lay bricks", Map.of("plannedHours", 3));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Blue chair", "code", "BC-0", "kind", "SERVICE", "state", "ACTIVE", "salesPrice", 10,
                "unitId", Fill.add(owner, "catalogue.unit", Map.of("name", "Piece", "symbol", "pc"))));

        long started = System.nanoTime();
        copy(MANY, List.of(), "contacts.contact", "id = '" + s.customer + "'");
        everything().sql("UPDATE contacts.contact SET name = name || ' ' || right(id::text, 9), email = right(id::text, 9) || email WHERE company_id = ?::uuid").param(owner.companyId().toString()).update();
        copy(MANY, List.of(), "catalogue.item", "id = '" + item + "'");
        everything().sql("UPDATE catalogue.item SET name = name || ' ' || right(id::text, 9) WHERE company_id = ?::uuid").param(owner.companyId().toString()).update();
        var customer = List.of(new Swap(s.customer, CUSTOMERS));
        copy(MANY, customer, "sales.sales_order", "id = '" + order + "'", "sales.sales_order_line", "parent_id = '" + order + "'");
        var entry = "(SELECT entry_id FROM accounting.invoice WHERE id = '" + invoice + "')";
        copy(MANY, customer, "accounting.invoice", "id = '" + invoice + "'", "accounting.invoice_line", "parent_id = '" + invoice + "'", "accounting.entry", "id = " + entry, "accounting.entry_line", "parent_id = " + entry,
                "accounting.open_item", "entry_id = " + entry);
        copy(MANY, customer, "helpdesk.ticket", "id = '" + ticket + "'");
        copy(MANY, List.of(), "projects.task", "id = '" + task + "'");
        LoggerFactory.getLogger(BigCompanyTest.class).info("Made the company in {} s", (System.nanoTime() - started) / 1_000_000_000);

        var today = java.time.LocalDate.now();
        list(owner, "contacts.contact", "nothing like this", "-name", filter("customer", "is", true));
        list(owner, "catalogue.item", "nothing like this", "name", filter("state", "is", "ACTIVE"));
        list(owner, "sales.order", "PO-nothing", "-total", filter("contactId", "is", s.customer));
        list(owner, "accounting.invoice", "nothing like this", "dueOn", filter("state", "is", "OPEN"));
        list(owner, "helpdesk.ticket", "nothing like this", "subject", filter("state", "is", "NEW"));
        list(owner, "projects.task", "nothing like this", "name", filter("state", "is", "TODO"));
        quick("search everything", 1500, () -> owner.post("/api/search", Map.of("text", "broken")));
        var year = "from=" + today.minusYears(1) + "&to=" + today;
        quick("trial balance", 3000, () -> owner.get("/api/reports/accounting.trial_balance?on=" + today));
        quick("profit and loss", 3000, () -> owner.get("/api/reports/accounting.profit_and_loss?" + year));
        quick("who owes us", 3000, () -> owner.get("/api/reports/accounting.ageing?side=CUSTOMER&on=" + today));
        quick("sales report", 3000, () -> owner.get("/api/reports/sales.sales?" + year));
        quick("the morning on Home", 3000, () -> owner.get("/api/morning"));
        quick("health check", 5000, () -> owner.get("/api/health-check"));
        quick("months to close", 2000, () -> owner.get("/api/accounting/months"));
        quick("one customer's order", 1000, () -> owner.get("/api/records/sales.order/" + order));

        long export = System.nanoTime();
        assertThat(new String(owner.download("POST", "/api/records/contacts.contact/export", Map.of("excel", false)).body(), java.nio.charset.StandardCharsets.UTF_8).lines().count()).isGreaterThan(MANY);
        times.put("all contacts as a file", new long[] {(System.nanoTime() - export) / 1_000_000, (System.nanoTime() - export) / 1_000_000, 20_000L * SLOWER});

        // Fifty people at once, each opening one list after the other without a pause.
        var together = new ArrayList<Long>();
        try (var pool = Executors.newFixedThreadPool(50)) {
            var work = new ArrayList<java.util.concurrent.Future<List<Long>>>();
            for (int i = 0; i < 50; i++) {
                int at = i;
                work.add(pool.submit(() -> {
                    var mine = new ArrayList<Long>();
                    for (int j = 0; j < 8; j++) {
                        long start = System.nanoTime();
                        owner.post("/api/records/" + List.of("contacts.contact", "sales.order", "accounting.invoice", "helpdesk.ticket").get((at + j) % 4) + "/find", new HashMap<>(Map.of("page", j))).ok();
                        mine.add((System.nanoTime() - start) / 1_000_000);
                    }
                    return mine;
                }));
            }
            for (var w : work) together.addAll(w.get());
        }
        var sorted = together.stream().sorted().toList();
        times.put("fifty people opening lists at once", new long[] {sorted.get(sorted.size() / 2), sorted.get(sorted.size() * 95 / 100), 4000L * SLOWER});

        var said = new StringBuilder("With 100,000 records of each kind (median, 95 of 100, limit in ms):");
        times.forEach((what, t) -> said.append("\n  ").append(String.format("%-45s %6d %6d %6d", what, t[0], t[1], t[2])));
        LoggerFactory.getLogger(BigCompanyTest.class).info(said.toString());
        assertThat(times.entrySet().stream().filter(t -> t.getValue()[1] > t.getValue()[2]).map(t -> t.getKey() + ": " + t.getValue()[1] + " ms").toList()).isEmpty();
        assertThat((JsonNode) books.report("trial_balance", "on=" + today)).isNotNull();
    }

    private static Map<String, Object> work(String what, Object price) { return SalesDesk.work(what, price); }
}
