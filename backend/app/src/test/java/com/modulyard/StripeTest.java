package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.Signatures;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Against answers in the form that Stripe's documentation shows. Real payments need an account there. */
class StripeTest extends ConnectorKit {

    @Override protected String connector() { return "stripe"; }
    @Override protected Map<String, String> settings() { return Map.of("secretKey", "sk_test_madeUp123", "webhookSecret", "whsec_madeUp456"); }
    @Override protected String operation() { return "page"; }
    @Override protected Map<String, Object> data() { return Map.of("amount", "1250.50", "currency", "USD", "text", "Invoice INV-1", "back", "https://app.test/back", "email", "ann@example.test", "save", true); }
    @Override protected String answer() { return "{\"id\":\"cs_test_1\",\"url\":\"https://checkout.stripe.com/c/1\"}"; }

    private String sent(int n) { return URLDecoder.decode(asked.get(n).body(), StandardCharsets.UTF_8); }

    @Test
    void aPageAsksForTheRightAmountAndNamesOurPayment() throws Exception {
        assertThat(ask("page", data(), "r1")).containsEntry("id", "cs_test_1").containsEntry("url", "https://checkout.stripe.com/c/1");
        assertThat(asked.getFirst().path()).isEqualTo("/v1/checkout/sessions");
        assertThat(asked.getFirst().headers()).containsEntry("authorization", "Bearer sk_test_madeUp123").containsEntry("idempotency-key", "r1");
        assertThat(sent(0)).contains("[unit_amount]=125050", "[currency]=usd", "client_reference_id=r1", "customer_email=ann@example.test", "setup_future_usage]=off_session", "mode=payment");
        ask("page", Map.of("amount", "500", "currency", "JPY", "text", "x", "back", "https://app.test"), "r2");
        assertThat(sent(1)).contains("[unit_amount]=500&").doesNotContain("setup_future_usage");
        ask("page", Map.of("amount", "5.120", "currency", "KWD", "text", "x", "back", "https://app.test"), "r3");
        assertThat(sent(2)).contains("[unit_amount]=5120&");
        assertThatThrownBy(() -> ask("page", Map.of("amount", "5.125", "currency", "KWD", "text", "x", "back", "https://app.test"), "r4")).isInstanceOf(Connector.Refused.class);
    }

    /** A key with few rights may often not see the balance, and still take payments. */
    @Test
    void tryingTheConnectionAsksForWhatPaymentsNeed() throws Exception {
        ask(Connector.TEST, Map.of(), "t1");
        assertThat(asked.getFirst().path()).startsWith("/v1/checkout/sessions");
    }

    /** Stripe keeps the amount in the currency we asked for, also when the customer chose to pay in their own. */
    @Test
    void aCustomerMayPayInTheirOwnCurrency() throws Exception {
        answers(200, "{\"id\":\"cs_1\",\"status\":\"complete\",\"payment_status\":\"paid\",\"amount_total\":10000,\"currency\":\"gbp\",\"presentment_details\":{\"presentment_amount\":1655129,\"presentment_currency\":\"bdt\"},\"payment_intent\":{\"id\":\"pi_1\",\"status\":\"succeeded\"}}");
        assertThat(ask("look", Map.of("id", "cs_1"), "l1")).containsEntry("state", "PAID").containsEntry("amount", "100.00").containsEntry("currency", "GBP");
    }

    @Test
    void aPageIsPaidOnlyWhenStripeSaysSo() throws Exception {
        var intent = "\"payment_intent\":{\"id\":\"pi_1\",\"status\":\"succeeded\",\"setup_future_usage\":\"off_session\",\"payment_method\":\"pm_1\"}";
        answers(200, "{\"id\":\"cs_1\",\"status\":\"complete\",\"payment_status\":\"paid\",\"amount_total\":125050,\"currency\":\"usd\",\"customer\":\"cus_1\"," + intent + "}");
        assertThat(ask("look", Map.of("id", "cs_1"), "l1")).containsEntry("state", "PAID").containsEntry("amount", "1250.50").containsEntry("currency", "USD").containsEntry("payment", "pi_1").containsEntry("payRef", "cus_1/pm_1");
        for (var other : Map.of("open", "OPEN", "expired", "ENDED", "complete", "PENDING").entrySet()) {
            answers(200, "{\"id\":\"cs_1\",\"status\":\"" + other.getKey() + "\",\"payment_status\":\"unpaid\",\"amount_total\":100,\"currency\":\"usd\",\"payment_intent\":null}");
            assertThat(ask("look", Map.of("id", "cs_1"), "l2")).containsEntry("state", other.getValue()).doesNotContainKey("payment");
        }
        assertThatThrownBy(() -> ask("look", Map.of("id", "../balance"), "l3")).isInstanceOf(Connector.Refused.class);
    }

    @Test
    void aSavedCardIsChargedOnceAlsoWhenTheAnswerWasLost() throws Exception {
        var charge = Map.<String, Object>of("to", "cus_1/pm_1", "amount", "12", "currency", "USD", "text", "SUB-1");
        answersAt("/v1/payment_intents/search", "{\"data\":[]}");
        answers(200, "{\"id\":\"pi_2\",\"status\":\"succeeded\"}");
        assertThat(ask("charge", charge, "subscription invoice 1 try 1")).containsEntry("payment", "pi_2");
        assertThat(sent(1)).contains("amount=1200", "customer=cus_1", "payment_method=pm_1", "off_session=true", "confirm=true");
        // It was taken before, longer ago than Stripe remembers our reference.
        answersAt("/v1/payment_intents/search", "{\"data\":[{\"id\":\"pi_old\",\"status\":\"succeeded\"}]}");
        asked.clear();
        assertThat(ask("charge", charge, "subscription invoice 1 try 1")).containsEntry("payment", "pi_old");
        assertThat(asked).noneMatch(a -> a.method().equals("POST"));
        answersAt("/v1/payment_intents/search", "{\"data\":[]}");
        answers(200, "{\"id\":\"pi_3\",\"status\":\"requires_action\"}");
        assertThatThrownBy(() -> ask("charge", charge, "c3")).isInstanceOf(Connector.Refused.class).hasMessageContaining("confirm");
        answers(200, "{\"id\":\"pi_3\",\"status\":\"processing\"}");
        assertThatThrownBy(() -> ask("charge", charge, "c4")).isInstanceOf(java.io.IOException.class);
        answers(402, "{\"error\":{\"message\":\"Your card was declined.\"}}");
        assertThatThrownBy(() -> ask("charge", charge, "c5")).isInstanceOf(Connector.Refused.class).hasMessage("Your card was declined.");
    }

    @Test
    void aPayoutShowsPaymentsRefundsAndFees() throws Exception {
        answersAt("/v1/payouts/po_1", "{\"id\":\"po_1\",\"amount\":8650,\"currency\":\"usd\",\"status\":\"paid\",\"arrival_date\":1767225600}");
        answersAt("/v1/balance_transactions", "{\"has_more\":false,\"data\":[{\"id\":\"txn_0\",\"type\":\"payout\",\"amount\":-8650,\"fee\":0},{\"id\":\"txn_1\",\"type\":\"charge\",\"amount\":10000,\"fee\":320,\"source\":{\"id\":\"ch_1\",\"payment_intent\":\"pi_1\"}},"
                + "{\"id\":\"txn_2\",\"type\":\"refund\",\"amount\":-1000,\"fee\":0,\"source\":{\"id\":\"re_1\",\"payment_intent\":\"pi_1\"}},{\"id\":\"txn_3\",\"type\":\"stripe_fee\",\"amount\":-30,\"fee\":0,\"description\":\"Radar\",\"source\":null}]}");
        var payout = ask("payout", Map.of("id", "po_1"), "p1");
        assertThat(payout).containsEntry("amount", "86.50").containsEntry("state", "PAID").containsEntry("arrives", "2026-01-01").containsEntry("currency", "USD");
        var lines = (List<?>) payout.get("lines");
        assertThat(lines).hasSize(3);
        assertThat(((Map<?, ?>) lines.get(0)).get("kind")).isEqualTo("PAYMENT");
        assertThat(((Map<?, ?>) lines.get(0)).get("payment")).isEqualTo("pi_1");
        assertThat(((Map<?, ?>) lines.get(0)).get("fee")).isEqualTo("3.20");
        assertThat(((Map<?, ?>) lines.get(1)).get("refund")).isEqualTo("re_1");
        assertThat(((Map<?, ?>) lines.get(1)).get("amount")).isEqualTo("-10.00");
        assertThat(((Map<?, ?>) lines.get(2)).get("kind")).isEqualTo("OTHER");
    }

    private Connector.Message message(String body, long secondsAgo, String secret, boolean live) {
        var time = String.valueOf(System.currentTimeMillis() / 1000 - secondsAgo);
        var signature = HexFormat.of().formatHex(Signatures.hmacSha256(secret, (time + "." + body).getBytes(StandardCharsets.UTF_8)));
        return it().read(new Connector.Incoming(Map.of("stripe-signature", "t=" + time + ",v1=" + "0".repeat(64) + ",v1=" + signature + ",v0=old"), body.getBytes(StandardCharsets.UTF_8), settings(), live));
    }

    @Test
    void onlyFreshSignedMessagesOfTheRightModeCount() {
        var body = "{\"id\":\"evt_1\",\"type\":\"checkout.session.completed\",\"livemode\":false,\"data\":{\"object\":{\"id\":\"cs_1\"}}}";
        var good = message(body, 10, "whsec_madeUp456", false);
        assertThat(good.id()).isEqualTo("evt_1");
        assertThat(good.operation()).isEqualTo("page");
        assertThat(good.data()).containsEntry("id", "cs_1");
        assertThatThrownBy(() -> message(body, 10, "whsec_other", false)).isInstanceOf(Connector.Refused.class);
        assertThatThrownBy(() -> message(body, 900, "whsec_madeUp456", false)).isInstanceOf(Connector.Refused.class);
        assertThatThrownBy(() -> message(body, 10, "whsec_madeUp456", true)).isInstanceOf(Connector.Refused.class);
        assertThat(message("{\"id\":\"evt_2\",\"type\":\"charge.dispute.created\",\"livemode\":false,\"data\":{\"object\":{\"id\":\"dp_1\",\"payment_intent\":\"pi_1\",\"reason\":\"fraudulent\"}}}", 1, "whsec_madeUp456", false).data()).containsEntry("payment", "pi_1");
        assertThat(message("{\"id\":\"evt_3\",\"type\":\"charge.refunded\",\"livemode\":false,\"data\":{\"object\":{\"id\":\"ch_1\",\"payment_intent\":\"pi_1\",\"currency\":\"gbp\",\"amount_refunded\":3550}}}", 1, "whsec_madeUp456", false).data()).containsEntry("payment", "pi_1").containsEntry("refunded", "35.50");
        assertThat(it().wrongKeys(settings(), true)).isNotNull();
        for (var wrong : List.of("pk_test_1", "pk_live_1", "whsec_1", "hello")) assertThat(it().wrongSettings(Map.of("secretKey", wrong))).as(wrong).containsKey("secretKey");
        // Full keys, keys with fewer rights, and the kind of a test space that was made without an account.
        for (var good2 : List.of("sk_test_1", "sk_live_1", "rk_test_1", "rkcs_test_1")) assertThat(it().wrongSettings(Map.of("secretKey", good2))).as(good2).isEmpty();
    }
}
