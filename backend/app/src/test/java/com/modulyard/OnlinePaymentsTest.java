package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/** An invoice paid online, money given back, and what the service sends to the bank. */
class OnlinePaymentsTest extends IntegrationTest {

    @Autowired JobWorker worker;

    /** What the pretend service knows, by its own numbers. */
    static final Map<String, Map<String, Object>> KNOWN = new ConcurrentHashMap<>();

    @TestConfiguration
    static class Service {
        @Bean Connector testPayments(JsonMapper json) {
            return new Connector() {
                public String key() { return "test-payments"; }
                public String title() { return "Test payments"; }
                public Kind kind() { return Kind.PAYMENT; }
                public List<Setting> settings() { return List.of(new Setting("key", "Key", true)); }
                public Map<String, Object> call(Call call) {
                    var data = call.data();
                    return switch (call.operation()) {
                        case "page" -> {
                            var id = "page_" + data.get("reference");
                            KNOWN.put(id, Map.of("state", "OPEN", "amount", data.get("amount"), "currency", data.get("currency")));
                            yield Map.of("id", id, "url", "https://pay.test/" + id);
                        }
                        case "look", "payout" -> KNOWN.get(String.valueOf(data.get("id")));
                        case "payouts" -> Map.of("payouts", KNOWN.keySet().stream().filter(k -> k.startsWith("po_" + call.settings().get("key"))).toList());
                        case "refund" -> {
                            if (KNOWN.containsKey("no refunds")) throw new Refused("The money is not there any more.");
                            yield Map.of("id", "re_" + call.reference());
                        }
                        case "charge" -> {
                            if (String.valueOf(data.get("to")).startsWith("bad")) throw new Refused("The card was refused.");
                            yield Map.of("payment", "pi_" + call.reference());
                        }
                        case TEST -> Map.of();
                        default -> throw new Refused("Unknown");
                    };
                }
                public boolean listens() { return true; }
                public Message read(Incoming incoming) {
                    var said = json.readTree(incoming.body());
                    return new Message(said.get("event").asString(), said.get("about").asString(), said.has("refunded") ? Map.of("id", said.get("id").asString(), "payment", said.path("payment").asString("none"), "refunded", said.get("refunded").asString()) : Map.of("id", said.get("id").asString(), "payment", said.path("payment").asString("none")), null);
                }
            };
        }
    }

    private void message(Browser owner, String event, String about, String id, String payment) { message(owner, Map.of("event", event, "about", about, "id", id, "payment", payment)); }

    private void message(Browser owner, Map<String, String> message) {
        var address = owner.get("/api/connections").ok().body().get("connections").get(0).get("incoming").asString();
        assertThat(new Browser().send("POST", java.net.URI.create(address).getPath(), message).status()).isEqualTo(200);
        // The message, what it asks the service, and what follows from the answer.
        for (int i = 0; i < 3; i++) worker.runWaiting();
    }

    private void paid(String page, String payment, String amount) { KNOWN.put(page, Map.of("state", "PAID", "amount", amount, "currency", "BDT", "payment", payment)); }

    private tools.jackson.databind.JsonNode only(Browser owner, String type) {
        var rows = owner.post("/api/records/" + type + "/find", Map.of("sort", "-number")).ok().body().get("rows");
        return new Books(owner).get(type, rows.get(0).get("id").asString());
    }

    private String id(Browser owner, String type) { return owner.post("/api/records/" + type + "/find", Map.of("sort", "-number")).ok().body().get("rows").get(0).get("id").asString(); }

    @Test
    void anInvoiceIsPaidOnceGivenBackInPartAndMatchedWithThePayout() {
        KNOWN.remove("no refunds");
        var owner = signUp("Online money");
        var key = UUID.randomUUID().toString().substring(0, 8);
        var b = new Books(owner);
        var email = newEmail();
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Payer", "kind", "PERSON", "customer", true, "email", email));
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka")).toString();
        var invoice = b.post("accounting.invoice", Map.of("contactId", customer, "date", today, "dueOn", today, "lines", List.of(Map.of("description", "Work", "price", 1000))));
        b.act("accounting.invoice", invoice, "send").ok();
        var token = emailedToken(email);
        var guest = new Browser();
        // Without a payment service there is no button.
        assertThat(guest.get("/api/open/" + token).ok().body().get("pay").isNull()).isTrue();
        guest.post("/api/open/" + token + "/pay").is(409);
        owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", key))).ok();
        assertThat(guest.get("/api/open/" + token).ok().body().get("pay").asString()).contains("1,000");
        var url = guest.post("/api/open/" + token + "/pay").ok().body().get("url").asString();
        assertThat(url).startsWith("https://pay.test/page_");
        // Pressing again opens the same page.
        assertThat(guest.post("/api/open/" + token + "/pay").ok().body().get("url").asString()).isEqualTo(url);
        var page = url.substring(url.lastIndexOf('/') + 1);
        var payment = page.substring(5);
        var back = "/api/open/paid/" + owner.companyId() + "/" + payment;

        // Coming back proves nothing.
        assertThat(where(guest, back)).endsWith("paid=no");
        assertThat(b.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("OPEN");
        // Money on its way locks the button, and a page that turns out to be still open frees it again.
        KNOWN.put(page, Map.of("state", "PENDING"));
        assertThat(where(guest, back)).endsWith("paid=soon");
        guest.post("/api/open/" + token + "/pay").is(409);
        KNOWN.put(page, Map.of("state", "OPEN"));
        assertThat(where(guest, back)).endsWith("paid=no");
        assertThat(guest.post("/api/open/" + token + "/pay").ok().body().get("url").asString()).isEqualTo(url);
        paid(page, "pi_" + key, "1000");
        // The message comes twice, and the customer comes back as well.
        message(owner, "e1", "page", page, "none");
        assertThat(where(guest, back)).endsWith("paid=yes");
        message(owner, "e1", "page", page, "none");
        message(owner, "e2", "page", page, "none");
        assertThat(b.get("accounting.invoice", invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(owner.post("/api/records/accounting.receipt/find", Map.of()).ok().body().get("rows")).hasSize(1);
        assertThat(guest.get("/api/open/" + token).ok().body().get("pay").isNull()).isTrue();
        var clearing = b.account("1040");
        assertThat(balance(owner, clearing)).isEqualByComparingTo("1000");

        // A part goes back, against a credit note.
        var credit = b.post("accounting.invoice", Map.of("contactId", customer, "kind", "CREDIT", "againstId", invoice, "date", today, "lines", List.of(Map.of("description", "Less work", "price", 200))));
        owner.post("/api/records/accounting.online_refund", Map.of("paymentId", payment, "amount", 1001)).is(422);
        var refund = Fill.add(owner, "accounting.online_refund", Map.of("paymentId", payment, "amount", 200, "reason", "Less work"));
        b.act("accounting.online_refund", refund, "send").ok();
        b.act("accounting.online_refund", refund, "send").is(409);
        worker.runWaiting();
        assertThat(b.get("accounting.online_refund", refund).get("state").asString()).isEqualTo("DONE");
        assertThat(b.get("accounting.invoice", credit).get("state").asString()).isEqualTo("PAID");
        assertThat(Books.number(b.get("accounting.online_payment", payment).get("refunded"))).isEqualByComparingTo("200");
        assertThat(balance(owner, clearing)).isEqualByComparingTo("800");
        // Our own refund comes back as a message and needs no look.
        message(owner, "e3", "refunded", "ch_1", "pi_" + key);
        assertThat(b.get("accounting.online_payment", payment).get("state").asString()).isEqualTo("PAID");

        // What the service sends to the bank: the payment less its fee and less the refund. The message is lost, and the next morning finds it.
        var outsideRefund = everything().sql("SELECT outside_id FROM accounting.online_refund WHERE id = ?::uuid").param(refund).query(String.class).single();
        KNOWN.put("po_" + key, Map.of("id", "po_" + key, "state", "PAID", "currency", "BDT", "amount", "770", "arrives", today, "lines", List.of(
                Map.of("id", "t1", "kind", "PAYMENT", "payment", "pi_" + key, "amount", "1000", "fee", "30"), Map.of("id", "t2", "kind", "REFUND", "refund", outsideRefund, "amount", "-200", "fee", "0"))));
        owner.daily();
        for (int i = 0; i < 3; i++) worker.runWaiting();
        var payout = only(owner, "accounting.online_payout");
        assertThat(payout.get("state").asString()).isEqualTo("POSTED");
        assertThat(balance(owner, clearing)).isEqualByComparingTo("0");
        assertThat(balance(owner, b.account("1020"))).isEqualByComparingTo("770");
        assertThat(balance(owner, b.account("6900"))).isEqualByComparingTo("30");
        assertThat(Books.number(b.get("accounting.online_payment", payment).get("fee"))).isEqualByComparingTo("30");
        message(owner, "e4", "payout", "po_" + key, "none");
        assertThat(owner.post("/api/records/accounting.online_payout/find", Map.of()).ok().body().get("rows")).hasSize(1);

        // The bank sends it back.
        KNOWN.put("po_" + key, new java.util.HashMap<>(KNOWN.get("po_" + key)) {{ put("state", "FAILED"); }});
        message(owner, "e5", "payout", "po_" + key, "none");
        assertThat(only(owner, "accounting.online_payout").get("state").asString()).isEqualTo("RETURNED");
        assertThat(balance(owner, b.account("1020"))).isEqualByComparingTo("0");
        assertThat(balance(owner, clearing)).isEqualByComparingTo("800");
        b.check();

        // The service says how much went back in all. The 200 are ours, and anything above was done over there and is not booked here.
        message(owner, Map.of("event", "e6", "about", "refunded", "id", "ch_1", "payment", "pi_" + key, "refunded", "200.00"));
        assertThat(b.get("accounting.online_payment", payment).get("state").asString()).isEqualTo("PAID");
        message(owner, Map.of("event", "e7", "about", "refunded", "id", "ch_1", "payment", "pi_" + key, "refunded", "300.00"));
        assertThat(b.get("accounting.online_payment", payment).get("state").asString()).isEqualTo("REVIEW");
        assertThat(b.get("accounting.online_payment", payment).get("problem").asString()).contains("given back at the payment service");
    }

    @Test
    void moneyThatDoesNotFitIsKeptAndSomebodyIsTold() {
        var owner = signUp("Odd money");
        var key = UUID.randomUUID().toString().substring(0, 8);
        var b = new Books(owner);
        var email = newEmail();
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Payer", "kind", "PERSON", "customer", true, "email", email));
        owner.post("/api/connections", Map.of("connector", "test-payments", "settings", Map.of("key", key))).ok();
        var invoice = b.post("accounting.invoice", Map.of("contactId", customer, "lines", List.of(Map.of("description", "Work", "price", 500))));
        b.act("accounting.invoice", invoice, "send").ok();
        var token = emailedToken(email);
        var guest = new Browser();
        var page = last(guest.post("/api/open/" + token + "/pay").ok().body().get("url").asString());
        // Somebody pays it at the counter meanwhile.
        b.post("accounting.receipt", Map.of("contactId", customer, "accountId", b.account("1000"), "amount", 500, "lines", List.of(Map.of("documentId", invoice, "amount", 500))));
        paid(page, "pi_a" + key, "500");
        message(owner, "o1", "page", page, "none");
        var late = b.get("accounting.online_payment", page.substring(5));
        assertThat(late.get("state").asString()).isEqualTo("REVIEW");
        assertThat(late.get("problem").asString()).contains("paid ahead");
        assertThat(Books.number(b.get("accounting.receipt", late.get("receiptId").asString()).get("unused"))).isEqualByComparingTo("500");
        assertThat(owner.get("/api/notifications").ok().body().toString()).contains("needs a look");
        b.act("accounting.online_payment", page.substring(5), "reviewed").ok();

        // The service says no to giving it back, and nothing changes in the books.
        KNOWN.put("no refunds", Map.of());
        try {
            var refused = Fill.add(owner, "accounting.online_refund", Map.of("paymentId", page.substring(5)));
            b.act("accounting.online_refund", refused, "send").ok();
            worker.runWaiting();
            assertThat(b.get("accounting.online_refund", refused).get("state").asString()).isEqualTo("REFUSED");
        } finally {
            KNOWN.remove("no refunds");
        }
        assertThat(balance(owner, b.account("1040"))).isEqualByComparingTo("500");
        var again = Fill.add(owner, "accounting.online_refund", Map.of("paymentId", page.substring(5)));
        b.act("accounting.online_refund", again, "send").ok();
        worker.runWaiting();
        assertThat(balance(owner, b.account("1040"))).isEqualByComparingTo("0");
        assertThat(Books.number(b.get("accounting.receipt", late.get("receiptId").asString()).get("unused"))).isEqualByComparingTo("0");

        // A payout with things nobody here knows waits for a person, and stays visible on the account in between.
        KNOWN.put("po_" + key, Map.of("id", "po_" + key, "state", "PAID", "currency", "BDT", "amount", "95", "arrives", "2026-02-01", "lines", List.of(Map.of("id", "t1", "kind", "PAYMENT", "payment", "pi_other", "amount", "100", "fee", "5"))));
        message(owner, "o2", "payout", "po_" + key, "none");
        var payout = only(owner, "accounting.online_payout");
        assertThat(payout.get("state").asString()).isEqualTo("REVIEW");
        assertThat(payout.get("lines").get(0).get("problem").asString()).contains("not known");
        b.act("accounting.online_payout", id(owner, "accounting.online_payout"), "post").ok();
        assertThat(balance(owner, b.account("1040"))).isEqualByComparingTo("-100");
        assertThat(balance(owner, b.account("1020"))).isEqualByComparingTo("95");

        message(owner, "o3", "dispute", "dp_1", "pi_a" + key);
        assertThat(b.get("accounting.online_payment", page.substring(5)).get("problem").asString()).contains("asked their bank");
        // Another company's payment cannot be opened through this one.
        var other = signUp("Next door");
        assertThat(new Browser().download("GET", "/api/open/paid/" + other.companyId() + "/" + page.substring(5), null).statusCode()).isEqualTo(404);
        // Paying online can be switched off.
        var second = b.post("accounting.invoice", Map.of("contactId", customer, "lines", List.of(Map.of("description", "More", "price", 50))));
        b.act("accounting.invoice", second, "send").ok();
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "payOnline", false)).ok();
        assertThat(guest.get("/api/open/" + emailedToken(email)).ok().body().get("pay").isNull()).isTrue();
        b.check();
    }

    private static String last(String url) { return url.substring(url.lastIndexOf('/') + 1); }

    /** Without following it, as the address belongs to the web app. */
    private static String where(Browser guest, String path) {
        HttpResponse<byte[]> answer = guest.download("GET", path, null);
        assertThat(answer.statusCode()).as(new String(answer.body(), StandardCharsets.UTF_8)).isEqualTo(303);
        return answer.headers().firstValue("Location").orElseThrow();
    }

    private static java.math.BigDecimal balance(Browser owner, String account) {
        return everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id WHERE e.state = 'POSTED' AND l.company_id = ? AND l.account_id = ?::uuid")
                .params(owner.companyId(), account).query(java.math.BigDecimal.class).single();
    }
}
