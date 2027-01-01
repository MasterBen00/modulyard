package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SslCommerzTest extends ConnectorKit {

    private static final String LOOK = "/validator/api/merchantTransIDvalidationAPI.php", NOTHING = "{\"APIConnect\":\"DONE\",\"no_of_trans_found\":0,\"element\":[]}";

    @Override protected String connector() { return "sslcommerz"; }
    @Override protected Map<String, String> settings() { return Map.of("storeId", "teststore", "storePassword", "made-up@ssl"); }
    @Override protected String operation() { return "page"; }
    @Override protected Map<String, Object> data() { return new HashMap<>(Map.of("amount", "1250.50", "currency", "BDT", "text", "Invoice INV-1", "back", "https://shop.example.com/back")); }

    @Override
    protected String answer() {
        answersAt(LOOK, NOTHING);
        return "{\"status\":\"SUCCESS\",\"sessionkey\":\"A1\",\"GatewayPageURL\":\"https://sandbox.sslcommerz.com/pay/A1\"}";
    }

    private static String found(String status, String more) {
        return "{\"APIConnect\":\"DONE\",\"element\":[{\"status\":\"FAILED\",\"amount\":\"1250.50\"},{\"status\":\"" + status + "\",\"amount\":\"1250.50\",\"store_amount\":\"1219.24\",\"currency_type\":\"BDT\",\"bank_tran_id\":\"B77\"" + more + "}]}";
    }

    @Test
    void aPageIsMadeWithAShortNumber() throws Exception {
        var id = java.util.UUID.randomUUID().toString();
        var data = data();
        data.put("reference", id);
        var made = ask("page", data, "x");
        assertThat(made.get("url")).isEqualTo("https://sandbox.sslcommerz.com/pay/A1");
        assertThat(String.valueOf(made.get("id"))).hasSizeLessThanOrEqualTo(30).isEqualTo(ask("page", data, "y").get("id"));
        assertThat(asked.getFirst().body()).contains("total_amount=1250.50", "value_a=" + id, "tran_id=" + made.get("id"));
        answers(200, "{\"status\":\"FAILED\",\"failedreason\":\"Store Credential Error Or Store is De-active\"}");
        assertThatThrownBy(() -> ask("page", data(), "z")).isInstanceOf(Connector.KeyRefused.class);
    }

    @Test
    void whatHappenedIsAsked() throws Exception {
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "OPEN");
        answersAt(LOOK, found("VALID", ",\"risk_level\":\"0\""));
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "PAID").containsEntry("amount", "1250.50").containsEntry("payment", "B77").containsEntry("fee", "31.26").doesNotContainKey("warning");
        answersAt(LOOK, found("VALIDATED", ",\"risk_level\":\"1\""));
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsKey("warning");
        answersAt(LOOK, found("PENDING", ""));
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "PENDING");
        // Their sandbox says this for a page that was only opened. The customer may turn back and press the button again.
        answersAt(LOOK, "{\"APIConnect\":\"DONE\",\"no_of_trans_found\":1,\"element\":[{\"status\":\"PROCESSING\",\"val_id\":\"\",\"amount\":\"1250.50\",\"store_amount\":\"0.00\",\"currency_type\":\"BDT\",\"bank_tran_id\":null,\"risk_level\":\"0\"}]}");
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "OPEN");
        answersAt(LOOK, "{\"APIConnect\":\"DONE\",\"element\":[{\"status\":\"PROCESSING\",\"bank_tran_id\":\"B77\"}]}");
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "PENDING");
        // What it says for a number that it does not know.
        answersAt(LOOK, "{\"APIConnect\":\"DONE\",\"no_of_trans_found\":0,\"element\":[{\"tran_id\":\"M1\",\"status\":\"INVALID\"}]}");
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "OPEN");
        answersAt(LOOK, found("CANCELLED", ""));
        assertThat(ask("look", Map.of("id", "M1"), "a")).containsEntry("state", "ENDED");
        for (var no : java.util.List.of("FAILED", "INVALID_REQUEST", "INACTIVE")) {
            answersAt(LOOK, "{\"APIConnect\":\"" + no + "\",\"no_of_trans_found\":0,\"element\":[]}");
            assertThatThrownBy(() -> ask("look", Map.of("id", "M1"), "a")).as(no).isInstanceOf(Connector.KeyRefused.class).hasMessageContaining("store ID and the password");
        }
    }

    @Test
    void anUnansweredRefundIsNotRepeated() throws Exception {
        var data = Map.<String, Object>of("payment", "B77", "amount", "50.00", "currency", "BDT");
        answersAt(LOOK, "{\"APIConnect\":\"DONE\",\"status\":\"processing\",\"refund_ref_id\":\"R9\"}");
        assertThat(ask("refund", data, "refund-1")).containsEntry("id", "R9");
        assertThat(asked.getLast().path()).contains("bank_tran_id=B77", "refund_amount=50.00");
        answers(503, "");
        assertThatThrownBy(() -> ask("refund", data, "refund-1")).isInstanceOf(Connector.Refused.class).hasMessageContaining("before you try again");
        answers(200, "");
        answersAt(LOOK, "{\"APIConnect\":\"DONE\",\"status\":\"failed\",\"errorReason\":\"Not enough balance\"}");
        assertThatThrownBy(() -> ask("refund", data, "refund-1")).hasMessage("Not enough balance");
    }

    @Test
    void onlyTheirMessagesAreHeard() throws Exception {
        var secret = md5("made-up@ssl");
        var sign = md5("amount=1250.50&status=VALID&store_passwd=" + secret + "&tran_id=M1");
        var body = "tran_id=M1&amount=1250.50&status=VALID&val_id=V1&verify_key=amount,status,tran_id&verify_sign=";
        var message = it().read(new Connector.Incoming(Map.of(), (body + sign).getBytes(StandardCharsets.UTF_8), settings(), false));
        assertThat(message.operation()).isEqualTo("page");
        assertThat(message.data()).containsEntry("id", "M1");
        assertThatThrownBy(() -> it().read(new Connector.Incoming(Map.of(), (body.replace("M1", "M2") + sign).getBytes(StandardCharsets.UTF_8), settings(), false))).isInstanceOf(Connector.Refused.class);
        assertThatThrownBy(() -> it().read(new Connector.Incoming(Map.of(), "hello".getBytes(StandardCharsets.UTF_8), settings(), false))).isInstanceOf(Connector.Refused.class);
    }

    private static String md5(String text) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8))); }
}
