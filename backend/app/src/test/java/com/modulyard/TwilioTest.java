package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TwilioTest extends ConnectorKit {

    private static final String ACCOUNT = "AC" + "0123456789abcdef".repeat(2);

    @Override protected String connector() { return "twilio"; }
    @Override protected Map<String, String> settings() { return Map.of("accountSid", ACCOUNT, "authToken", "made-up-token", "from", "+15005550006"); }
    @Override protected String operation() { return "send"; }
    @Override protected Map<String, Object> data() { return Map.of("to", "+8801712345678", "text", "Your visit is at 10:00 & you can park"); }
    @Override protected String answer() { return "{\"sid\":\"SM1\",\"status\":\"queued\"}"; }

    /** Twilio has no place for our reference, so its page says that a message can come twice in rare cases. */
    @Override
    @Test
    void theWorkCarriesOurReference() throws Exception {
        assertThat(ask("send", data(), "ours")).containsEntry("id", "SM1");
        assertThat(asked).singleElement().satisfies(a -> {
            assertThat(a.path()).isEqualTo("/2010-04-01/Accounts/" + ACCOUNT + "/Messages.json");
            assertThat(a.body()).isEqualTo("To=%2B8801712345678&From=%2B15005550006&Body=Your+visit+is+at+10%3A00+%26+you+can+park");
            assertThat(a.headers().get("authorization")).startsWith("Basic ");
        });
        assertThat(it().about()).contains("twice");
    }

    @Test
    void aWrongNumberIsExplained() {
        answers(400, "{\"code\":21211,\"message\":\"The 'To' number is not a valid phone number.\"}");
        assertThatThrownBy(() -> ask("send", data(), "x")).isInstanceOf(Connector.Refused.class).hasMessageContaining("not a valid phone number");
        assertThat(it().wrongSettings(Map.of("accountSid", "SK1", "authToken", "x", "from", "none of these"))).containsKeys("accountSid", "from");
    }
}
