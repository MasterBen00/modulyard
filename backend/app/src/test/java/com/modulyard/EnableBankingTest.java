package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EnableBankingTest extends ConnectorKit {

    private static final String SESSION = "73100c65-c54d-46a1-87d1-aa3effde435a", APP = "3a57e2d3-2e0c-4336-af9b-7fa94f0606a3";
    private static final KeyPair PAIR = pair();

    private static KeyPair pair() {
        try {
            var maker = KeyPairGenerator.getInstance("RSA");
            maker.initialize(2048);
            return maker.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override protected String connector() { return "enable-banking"; }
    @Override protected Map<String, String> settings() {
        return Map.of("applicationId", APP, "privateKey", "-----BEGIN PRIVATE KEY----- " + Base64.getEncoder().encodeToString(PAIR.getPrivate().getEncoded()) + " -----END PRIVATE KEY-----", "bank", "Nordea", "country", "fi", Connector.ACCESS, SESSION);
    }
    @Override protected String operation() { return "accounts"; }
    @Override protected Map<String, Object> data() { return Map.of(); }
    @Override protected String answer() { return "{\"accounts_data\":[{\"identification_hash\":\"h/1=\",\"uid\":\"u-1\"}]}"; }

    /** The key is a sign-in here, so the settings of the kit hold more than what a person fills in. */
    @Override
    @Test
    void itSaysWhatItIsAndHidesItsKey() {
        assertThat(it().signIn()).isNotNull();
        assertThat(it().settings().stream().filter(Connector.Setting::secret).map(Connector.Setting::key)).containsExactly("privateKey");
        assertThat(it().wrongSettings(settings())).isEmpty();
        assertThat(it().wrongSettings(Map.of("applicationId", "x", "privateKey", "y", "country", "Finland"))).containsOnlyKeys("applicationId", "privateKey", "country");
    }

    /** It only reads, so a repeated call does no harm and no reference is needed. */
    @Override
    @Test
    void theWorkCarriesOurReference() throws Exception {
        answersAt("/accounts/u-1/details", "{\"name\":\"Main\",\"account_id\":{\"iban\":\"FI04\"},\"currency\":\"EUR\"}");
        assertThat(ask("accounts", Map.of(), "x").get("accounts")).isEqualTo(List.of(Map.of("id", "h/1=", "name", "Main", "number", "FI04", "currency", "EUR")));
        assertThat(asked).allMatch(a -> a.method().equals("GET"));
        var pass = asked.getFirst().headers().get("authorization").substring("Bearer ".length()).split("\\.");
        assertThat(new String(Base64.getUrlDecoder().decode(pass[0]), StandardCharsets.UTF_8)).contains("\"alg\":\"RS256\"", "\"kid\":\"" + APP + "\"");
        assertThat(new String(Base64.getUrlDecoder().decode(pass[1]), StandardCharsets.UTF_8)).contains("\"iss\":\"enablebanking.com\"", "\"aud\":\"api.enablebanking.com\"");
        var check = Signature.getInstance("SHA256withRSA");
        check.initVerify(PAIR.getPublic());
        check.update((pass[0] + "." + pass[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(check.verify(Base64.getUrlDecoder().decode(pass[2]))).isTrue();
    }

    @Test
    void bookedPaymentsOfEveryPageAreRead() throws Exception {
        answersAt("/accounts/u-1/transactions?date_from=2026-12-01&continuation_key=next%2F2", "{\"transactions\":[{\"status\":\"BOOK\",\"credit_debit_indicator\":\"DBIT\",\"transaction_amount\":{\"currency\":\"EUR\",\"amount\":\"9.99\"},\"value_date\":\"2026-12-03\",\"bank_transaction_code\":{\"description\":\"Fee\"}}],\"continuation_key\":null}");
        answersAt("/accounts/u-1/transactions?date_from=2026-12-01", "{\"transactions\":[{\"status\":\"BOOK\",\"credit_debit_indicator\":\"CRDT\",\"transaction_amount\":{\"currency\":\"EUR\",\"amount\":\"120.50\"},\"booking_date\":\"2026-12-02\",\"debtor\":{\"name\":\"Ann\"},\"remittance_information\":[\"INV 7\"],\"reference_number\":\"RF1\"},{\"status\":\"PDNG\"}],\"continuation_key\":\"next/2\"}");
        assertThat(ask("lines", Map.of("account", "h/1=", "from", "2026-12-01"), "x").get("lines")).isEqualTo(List.of(
                Map.of("date", "2026-12-02", "description", "Ann INV 7", "reference", "RF1", "amount", "120.50", "currency", "EUR"),
                Map.of("date", "2026-12-03", "description", "Fee", "reference", "", "amount", "-9.99", "currency", "EUR")));
        assertThatThrownBy(() -> ask("lines", Map.of("account", "other", "from", "2026-12-01"), "x")).isInstanceOf(Connector.Refused.class).hasMessageContaining("no longer shares");
        answers(401, "{\"error\":\"EXPIRED_SESSION\"}");
        assertThatThrownBy(() -> ask("accounts", Map.of(), "x")).isInstanceOf(Connector.KeyRefused.class);
        answers(422, "{\"error\":\"ASPSP_TIMEOUT\",\"message\":\"slow\"}");
        assertThatThrownBy(() -> ask("accounts", Map.of(), "x")).isNotInstanceOf(Connector.Refused.class);
    }

    @Test
    void thePersonSaysYesAtTheBank() throws Exception {
        answersAt("/aspsps?country=FI&psu_type=business", "{\"aspsps\":[{\"name\":\"Nordea\",\"maximum_consent_validity\":15552000},{\"name\":\"Nordea Corporate\"}]}");
        answersAt("/auth", "{\"url\":\"https://auth.enablebanking.com/ais/start?sessionid=1\"}");
        answersAt("/sessions", "{\"session_id\":\"" + SESSION + "\",\"access\":{\"valid_until\":\"" + OffsetDateTime.now().plusDays(100) + "\"}}");
        var here = new HashMap<>(settings());
        here.put(Connector.STAND_IN, address());
        var back = URI.create("https://app.example/settings/connections/back");
        assertThat(it().signIn().start(here, false, "state-1", "c", back)).hasHost("auth.enablebanking.com");
        assertThat(asked.getLast().body()).contains("\"state\":\"state-1\"", "\"redirect_url\":\"" + back + "\"", "\"name\":\"Nordea\"", "\"country\":\"FI\"");
        var tokens = it().signIn().finish(here, false, "code-1", "v", back);
        assertThat(tokens.access()).isEqualTo(SESSION);
        assertThat(tokens.lasts().toDays()).isBetween(98L, 100L);
        here.put("bank", "Nordeaa");
        here.put("bank", "Nordea Bank");
        assertThatThrownBy(() -> it().signIn().start(here, false, "s", "c", back)).isInstanceOf(Connector.Refused.class).hasMessageContaining("Nordea Corporate");
    }

    @Test
    void anOlderWayOfWritingTheKeyWorksToo() throws Exception {
        // The inner part of the key is what "BEGIN RSA PRIVATE KEY" holds.
        var whole = PAIR.getPrivate().getEncoded();
        int at = 26;
        var older = Arrays.copyOfRange(whole, at, whole.length);
        assertThat(older[0]).isEqualTo((byte) 0x30);
        var settings = new HashMap<>(settings());
        settings.put("privateKey", "-----BEGIN RSA PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(older) + "\n-----END RSA PRIVATE KEY-----");
        assertThat(it().wrongSettings(settings)).isEmpty();
    }
}
