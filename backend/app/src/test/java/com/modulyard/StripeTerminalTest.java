package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Against answers in the form that Stripe's documentation shows. A real reader needs an account there. */
class StripeTerminalTest extends ConnectorKit {

    private static final Map<String, Object> PAYMENT = Map.of("reader", "tmr_1", "id", "pi_1");
    private static final String INTENT = "/v1/payment_intents/pi_1", READER = "/v1/terminal/readers/tmr_1";

    @Override protected String connector() { return "stripe-terminal"; }
    @Override protected Map<String, String> settings() { return Map.of("secretKey", "sk_test_madeUp123"); }
    @Override protected String operation() { return "refund"; }
    @Override protected Map<String, Object> data() { return Map.of("payment", "pi_1", "amount", "2.50", "currency", "USD"); }
    @Override protected String answer() { return "{\"id\":\"pi_1\",\"data\":[]}"; }

    private static String intent(String status, int received) { return "{\"id\":\"pi_1\",\"status\":\"" + status + "\",\"currency\":\"usd\",\"amount_received\":" + received + "}"; }
    private static String reader(String payment, String status, String why) {
        return "{\"id\":\"tmr_1\",\"status\":\"online\",\"action\":{\"type\":\"process_payment_intent\",\"status\":\"" + status + "\",\"failure_message\":" + (why == null ? "null" : "\"" + why + "\"") + ",\"process_payment_intent\":{\"payment_intent\":\"" + payment + "\"}}}";
    }
    private String sent(int n) { return URLDecoder.decode(asked.get(n).body(), StandardCharsets.UTF_8); }

    @Test
    void aPaymentIsMadeOnceForACardThatIsThere() throws Exception {
        assertThat(ask("prepare", Map.of("amount", "12.50", "currency", "USD", "text", "T1 12.50", "reference", "our-payment-1"), "try 1")).containsEntry("id", "pi_1");
        assertThat(asked.getFirst().path()).isEqualTo("/v1/payment_intents");
        // The key is our payment and not the try, so asking again finds the same one.
        assertThat(asked.getFirst().headers()).containsEntry("idempotency-key", "our-payment-1").containsEntry("stripe-version", "2026-12-16.endive");
        assertThat(sent(0)).contains("amount=1250&", "currency=usd", "allowed_payment_method_types[0]=card_present", "capture_method=automatic").doesNotContain("interac");
        ask("prepare", Map.of("amount", "3", "currency", "CAD", "text", "x", "reference", "p2"), "try 2");
        assertThat(sent(1)).contains("allowed_payment_method_types[1]=interac_present");
    }

    @Test
    void theReaderShowsIt() throws Exception {
        ask("show", PAYMENT, "s1");
        assertThat(asked.getFirst().path()).isEqualTo(READER + "/process_payment_intent");
        assertThat(sent(0)).contains("payment_intent=pi_1", "process_config[enable_customer_cancellation]=true");
        assertThatThrownBy(() -> ask("show", Map.of("reader", "../x", "id", "pi_1"), "s2")).isInstanceOf(Connector.Refused.class);
    }

    @Test
    void onlyThePaymentSaysThatMoneyCame() throws Exception {
        answersAt(INTENT, intent("succeeded", 1250));
        assertThat(ask("look", PAYMENT, "l1")).containsEntry("state", "PAID").containsEntry("amount", "12.50").containsEntry("currency", "USD");
        answersAt(INTENT, intent("requires_payment_method", 0));
        answersAt(READER, reader("pi_1", "in_progress", null));
        assertThat(ask("look", PAYMENT, "l2")).containsEntry("state", "WAITING");
        answersAt(READER, reader("pi_1", "failed", "Your card has insufficient funds."));
        assertThat(ask("look", PAYMENT, "l3")).containsEntry("state", "FAILED").containsEntry("problem", "Your card has insufficient funds.");
        // The reader works for somebody else by now.
        answersAt(READER, reader("pi_other", "in_progress", null));
        assertThat(ask("look", PAYMENT, "l4")).containsEntry("state", "FAILED");
        answersAt(INTENT, intent("processing", 0));
        assertThat(ask("look", PAYMENT, "l5")).containsEntry("state", "WAITING");
    }

    @Test
    void cancellingLeavesThePaymentOfSomebodyElseAlone() throws Exception {
        answersAt(INTENT, intent("requires_payment_method", 0));
        answersAt(READER, reader("pi_1", "in_progress", null));
        ask("cancel", PAYMENT, "c1");
        assertThat(asked).extracting(Asked::path).contains(READER + "/cancel_action", INTENT + "/cancel");
        asked.clear();
        answersAt(READER, reader("pi_other", "in_progress", null));
        ask("cancel", PAYMENT, "c2");
        assertThat(asked).extracting(Asked::path).contains(INTENT + "/cancel").doesNotContain(READER + "/cancel_action");
        asked.clear();
        answersAt(INTENT, intent("succeeded", 1250));
        assertThat(ask("cancel", PAYMENT, "c3")).containsEntry("state", "PAID");
        assertThat(asked).noneMatch(a -> a.method().equals("POST"));
    }

    @Test
    void readersThatNeedAPhoneAreLeftOut() throws Exception {
        answersAt("/v1/terminal/readers", "{\"data\":[{\"id\":\"tmr_1\",\"label\":\"Front\",\"device_type\":\"stripe_s700\",\"status\":\"online\"},{\"id\":\"tmr_2\",\"label\":\"\",\"device_type\":\"bbpos_wisepos_e\",\"status\":\"offline\"},{\"id\":\"tmr_3\",\"label\":\"Pocket\",\"device_type\":\"stripe_m2\"}]}");
        assertThat(ask("readers", Map.of(), "r1").get("readers")).isEqualTo(List.of(Map.of("id", "tmr_1", "name", "Front", "online", true), Map.of("id", "tmr_2", "name", "tmr_2", "online", false)));
    }

    @Test
    void moneyGoesBack() throws Exception {
        answersAt("/v1/refunds", "{\"id\":\"re_1\",\"status\":\"succeeded\"}");
        assertThat(ask("refund", data(), "refund 1")).containsEntry("id", "re_1");
        assertThat(sent(0)).contains("payment_intent=pi_1", "amount=250");
        assertThat(asked.getFirst().headers()).containsEntry("idempotency-key", "refund 1");
    }
}
