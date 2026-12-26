package com.modulyard;

import com.modulyard.platform.Today;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Subscription steps that several tests take. */
class SubscriptionsDesk {

    static final String SUBSCRIPTION = "subscriptions.subscription", PLAN = "subscriptions.plan", PRICE = "subscriptions.price", COUPON = "subscriptions.coupon";

    final IntegrationTest.Browser owner;

    SubscriptionsDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        // Another module may have set up the books already, or not yet.
        owner.post("/api/accounting/setup", Map.of("template", "bangladesh"));
        // Most tests leave their invoices open for months.
        settings().ok();
        IntegrationTest.everything().sql("UPDATE catalogue.tax_rate SET starts_on = '2020-01-01' WHERE company_id = ?").param(owner.companyId()).update();
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }

    static void on(String day, Runnable work) {
        try (var ignored = Today.pretend(LocalDate.parse(day))) {
            work.run();
        } catch (Exception e) {
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    /** What happens by itself on this day. */
    void morning(String day, JobWorker worker) {
        on(day, () -> {
            owner.daily();
            worker.runWaiting();
        });
    }

    String customer(String name, String email) { return Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    String customer() { return customer("Customer " + System.nanoTime(), null); }

    /** Paid each month, for everybody from 2020 on. */
    String plan(String name, Object... more) {
        var values = with("name", name, "kind", "PLAN", "every", 1, "unit", "MONTH", "online", true);
        values.putAll(with(more));
        return Fill.add(owner, PLAN, values);
    }
    String price(String plan, Object... more) {
        var values = with("planId", plan, "kind", "FIXED", "startsOn", "2020-01-01");
        values.putAll(with(more));
        return Fill.add(owner, PRICE, values);
    }
    String fixed(String name, int amount, Object... more) {
        var plan = plan(name, more);
        price(plan, "basePrice", amount);
        return plan;
    }

    String draft(String plan, String day, Object... more) {
        var values = with("planId", plan, "startsOn", day);
        values.putAll(with(more));
        values.computeIfAbsent("contactId", k -> customer());
        return Fill.add(owner, SUBSCRIPTION, values);
    }
    String start(String plan, String day, Object... more) {
        var id = new String[1];
        on(day, () -> {
            id[0] = draft(plan, day, more);
            act(id[0], "start").ok();
        });
        return id[0];
    }

    IntegrationTest.Answer act(String id, String action) { return owner.post("/api/records/" + SUBSCRIPTION + "/" + id + "/actions/" + action); }
    JsonNode record(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode values(String id) { return record(SUBSCRIPTION, id).get("values"); }
    String text(String id, String field) { return values(id).get(field).isNull() ? null : values(id).get(field).asString(); }
    int version(String id) { return record(SUBSCRIPTION, id).get("version").asInt(); }
    IntegrationTest.Answer edit(String type, String id, Object... pairs) { return owner.put("/api/records/" + type + "/" + id, Map.of("version", record(type, id).get("version").asInt(), "values", with(pairs))); }

    /** @param action change, pause, cancel or clock */
    IntegrationTest.Answer ask(String id, String action, Object... pairs) {
        var body = with(pairs);
        body.put("version", version(id));
        return owner.post("/api/m/subscriptions/" + id + "/" + action, body);
    }
    IntegrationTest.Answer change(String id, Object... change) { return ask(id, "change", "change", with(change)); }
    JsonNode preview(String id, Object... change) { return ask(id, "change/preview", "change", with(change)).ok().body(); }

    JsonNode overview(String id) { return owner.get("/api/m/subscriptions/" + id + "/overview").ok().body(); }
    /** Oldest first, such as "2026-01-31 2026-02-27 310". */
    List<String> bills(String id) {
        var found = new ArrayList<String>();
        for (var b : overview(id).get("bills")) found.addFirst(b.get("from").asString() + " " + b.get("to").asString() + " " + plain(b.get("total")));
        return found;
    }
    static String plain(JsonNode n) { return new BigDecimal(n.asString()).stripTrailingZeros().toPlainString(); }
    /** Such as "TIME 310 Team (price version 1), ...". */
    static List<String> lines(JsonNode bill) {
        var found = new ArrayList<String>();
        for (var l : bill.get("lines")) found.add(l.get("kind").asString() + " " + plain(l.get("amount")) + " " + l.get("description").asString());
        return found;
    }

    IntegrationTest.Answer use(String subscription, String event, String unit, Object quantity, Object at) {
        return owner.post("/api/m/subscriptions/usage", Map.of("events", List.of(with("id", event, "subscription", subscription, "unit", unit, "quantity", quantity, "at", at))));
    }

    String account(String code) {
        return owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "code", "operator", "is", "value", code)))).ok().body().get("rows").get(0).get("id").asString();
    }
    IntegrationTest.Answer settings(Object... more) {
        var values = with("taxIncluded", false, "noticeDays", 7, "retryDays", List.of(3, 7, 12), "endDays", 14, "whenUnpaid", "NOTHING", "customerChange", true, "customerPause", true);
        values.putAll(with(more));
        return owner.put("/api/m/subscriptions/settings", values);
    }
    /** The practice payment service, with a place for the money. */
    void connect(String whenUnpaid) {
        owner.post("/api/connections", Map.of("connector", "fake-payment", "settings", Map.of("account", "a", "key", "k"))).ok();
        settings("paymentAccountId", account("1000"), "whenUnpaid", whenUnpaid).ok();
    }
    void pay(JsonNode bill) {
        var invoice = bill.get("invoiceId").asString();
        var contact = record("accounting.invoice", invoice).get("values").get("contactId").asString();
        var receipt = Fill.add(owner, "accounting.receipt", with("contactId", contact, "kind", "PAYMENT", "accountId", account("1000"), "amount", bill.get("balance"), "lines", List.of(with("documentId", invoice, "amount", bill.get("balance")))));
        owner.post("/api/records/accounting.receipt/" + receipt + "/actions/post").ok();
    }

    /** The changes of the monthly income, oldest first, such as "NEW 310 2026-01-31". */
    List<String> movements() {
        return IntegrationTest.everything().sql("SELECT kind || ' ' || trim_scale(amount) || ' ' || date FROM subscriptions.movement WHERE company_id = ? ORDER BY id").param(owner.companyId()).query(String.class).list();
    }
}
