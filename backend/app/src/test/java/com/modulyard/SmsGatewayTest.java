package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.PhoneNumbers;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SmsGatewayTest extends ConnectorKit {

    private String body = "api_key={key}&number={digits}&id={reference}&message={text}";
    private String failed = "invalid, not enough";

    @Override protected String connector() { return "sms-gateway"; }
    @Override protected Map<String, String> settings() { return new HashMap<>(Map.of("address", "https://sms.example.com/api", "body", body, "key", "made-up-key", "failedWords", failed)); }
    @Override protected String operation() { return "send"; }
    @Override protected Map<String, Object> data() { return Map.of("to", "+8801712345678", "text", "Hello {key} \"Rima\" & friends"); }
    @Override protected String answer() { return "Accepted 1"; }

    @Test
    void whatIsSentIsWrittenByTheCompany() throws Exception {
        ask("send", data(), "r1");
        assertThat(asked.getLast().body()).isEqualTo("api_key=made-up-key&number=8801712345678&id=r1&message=Hello+%7Bkey%7D+%22Rima%22+%26+friends");
        body = "{\"to\":\"{to}\",\"text\":\"{text}\"}";
        ask("send", data(), "r2");
        assertThat(asked.getLast().body()).isEqualTo("{\"to\":\"+8801712345678\",\"text\":\"Hello {key} \\\"Rima\\\" & friends\"}");
        assertThat(asked.getLast().headers()).containsEntry("authorization", "made-up-key");
        // Many services say 200 and write the problem in the answer.
        answers(200, "{\"status\":\"Not enough credit\"}");
        assertThatThrownBy(() -> ask("send", data(), "r3")).isInstanceOf(Connector.Refused.class).hasMessageContaining("Not enough credit");
        body = "message=hello";
        assertThat(it().wrongSettings(settings())).containsKey("body");
    }

    @Test
    void numbersAreReadInEveryWay() {
        for (var written : new String[] {"01712-345678", "+880 1712 345678", "8801712345678", "(017) 12345678"}) assertThat(PhoneNumbers.international(written, "BD")).as(written).isEqualTo("+8801712345678");
        assertThat(PhoneNumbers.international("020 7946 0018", "GB")).isEqualTo("+442079460018");
        for (var written : new String[] {null, " ", "12", "call me", "017123456789999"}) assertThat(PhoneNumbers.international(written, "BD")).as(written).isNull();
    }
}
