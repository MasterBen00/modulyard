package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Trial;
import com.modulyard.platform.connections.OutsideWeb;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** A public server that anybody may try. It has settings of its own, so it starts beside the app of the other tests. */
@TestPropertySource(properties = {"modulyard.demo=true", "modulyard.sign-up-open=false", "modulyard.fake-connectors=false", "spring.datasource.hikari.maximum-pool-size=5", "spring.datasource.hikari.minimum-idle=1"})
class DemoTest extends IntegrationTest {

    private static final String OWNER = "owner@modulyard.test";

    @Autowired Trial trial;
    @Autowired OutsideWeb web;

    @Test
    void anybodyComesInAndNobodyShutsOthersOut() {
        var visitor = new Browser();
        assertThat(visitor.get("/api/auth/start").ok().body().get("demo").asBoolean()).isTrue();
        visitor.post("/api/auth/demo").is(409);
        var id = UUID.randomUUID();
        everything().sql("INSERT INTO platform.app_user (id, email, name, password_hash, email_confirmed_at) VALUES (?, ?, 'Sam Owner', 'none', now())").params(id, OWNER).update();
        try {
            visitor.post("/api/auth/demo").ok();
            assertThat(visitor.me().get("email").asString()).isEqualTo(OWNER);

            visitor.post("/api/account/password", Map.of("password", "x", "next", PASSWORD)).is(403);
            visitor.post("/api/account/two-step", Map.of()).is(403);
            visitor.post("/api/companies", Map.of("companyName", "Mine", "countryCode", "GB", "currencyCode", "GBP")).is(403);
            visitor.get("/api/account/devices").is(403);
            visitor.get("/api/account/devices;x=1").is(403);
            visitor.upload("/api/files", "a.txt", "Hello".getBytes()).is(403);
            assertThat(visitor.post("/api/invitations", Map.of("email", newEmail())).is(403).body().get("detail").asString()).contains("switched off in the demo");
            new Browser().post("/api/auth/sign-up", Map.of("name", "A", "email", newEmail(), "password", PASSWORD, "companyName", "B", "countryCode", "GB", "currencyCode", "GBP")).is(403);

            // Another visitor stays when this one leaves.
            var other = new Browser();
            other.post("/api/auth/demo").ok();
            visitor.post("/api/auth/sign-out").ok();
            visitor.get("/api/auth/me").is(401);
            assertThat(other.me().get("email").asString()).isEqualTo(OWNER);
        } finally {
            everything().sql("DELETE FROM platform.app_user WHERE id = ?").params(id).update();
        }
    }

    @Test
    void nothingLeavesTheServer() {
        assertThat(trial.here()).isTrue();
        for (var address : List.of("https://example.com", "http://127.0.0.1:1")) assertThatThrownBy(() -> web.get(address, Map.of(), 100)).hasMessageContaining("never contacts anything outside");
    }
}
