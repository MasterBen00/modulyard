package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.Signatures;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WhatsAppTest extends ConnectorKit {

    @Override protected String connector() { return "whatsapp"; }
    @Override protected Map<String, String> settings() { return Map.of("phoneNumberId", "10001", "permanentToken", "made-up-token", "appSecret", "made-up-secret", "verifyToken", "made-up-hello"); }
    @Override protected String operation() { return "send"; }
    @Override protected Map<String, Object> data() { return Map.of("to", "+8801712345678", "text", "We found it"); }
    @Override protected String answer() { return "{\"messages\":[{\"id\":\"wamid.1\"}]}"; }

    @Test
    void anOldTalkIsExplained() throws Exception {
        assertThat(ask("send", data(), "r1")).containsEntry("id", "wamid.1");
        assertThat(asked.getLast().path()).isEqualTo("/10001/messages");
        assertThat(asked.getLast().body()).contains("\"to\":\"8801712345678\"", "\"biz_opaque_callback_data\":\"r1\"");
        answers(400, "{\"error\":{\"code\":131047,\"message\":\"Re-engagement message\"}}");
        assertThatThrownBy(() -> ask("send", data(), "r2")).isInstanceOf(Connector.Refused.class).hasMessageContaining("24 hours");
        answers(400, "{\"error\":{\"code\":190,\"message\":\"Expired\"}}");
        assertThatThrownBy(() -> ask("send", data(), "r3")).isInstanceOf(Connector.KeyRefused.class);
    }

    @Test
    void metaIsGreetedOnlyWithOurWords() {
        assertThat(it().greeted(Map.of("hub.mode", "subscribe", "hub.verify_token", "made-up-hello", "hub.challenge", "123"), settings())).isEqualTo("123");
        assertThat(it().greeted(Map.of("hub.mode", "subscribe", "hub.verify_token", "guess", "hub.challenge", "123"), settings())).isNull();
        assertThat(it().greeted(Map.of("hub.mode", "subscribe", "hub.challenge", "<script>"), settings())).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void messagesAreReadWhenTheyAreSigned() {
        var body = """
                {"entry":[{"changes":[{"value":{"metadata":{"phone_number_id":"10001"},"contacts":[{"wa_id":"8801712345678","profile":{"name":"Rima"}}],
                "messages":[{"from":"8801712345678","id":"wamid.A","type":"text","text":{"body":"Where is my order?"}},{"from":"8801712345678","id":"wamid.B","type":"image","image":{"id":"77","mime_type":"image/jpeg","caption":"This one"}},
                {"from":"8801712345678","id":"wamid.C","type":"reaction","reaction":{"emoji":"x"}}]}},
                {"value":{"metadata":{"phone_number_id":"20002"},"messages":[{"from":"1","id":"wamid.D","type":"text","text":{"body":"Not for us"}}]}},
                {"value":{"metadata":{"phone_number_id":"10001"},"statuses":[{"status":"delivered"},{"status":"failed","biz_opaque_callback_data":"r9","errors":[{"code":131047,"title":"Re-engagement"}]}]}}]}]}""".getBytes(StandardCharsets.UTF_8);
        var signature = "sha256=" + HexFormat.of().formatHex(Signatures.hmacSha256("made-up-secret", body));
        var message = it().read(new Connector.Incoming(Map.of("x-hub-signature-256", signature), body, settings(), true));
        var all = (List<Map<String, Object>>) message.data().get("messages");
        assertThat(all).hasSize(2);
        assertThat(all.getFirst()).containsEntry("from", "+8801712345678").containsEntry("name", "Rima").containsEntry("text", "Where is my order?");
        assertThat(all.getLast()).containsEntry("file", "77").containsEntry("text", "This one");
        assertThat((List<?>) message.data().get("failed")).hasSize(1).first().asString().contains("r9", "24 hours");
        assertThatThrownBy(() -> it().read(new Connector.Incoming(Map.of("x-hub-signature-256", signature.replace('a', 'b')), body, settings(), true))).isInstanceOf(Connector.Refused.class);
    }
}
