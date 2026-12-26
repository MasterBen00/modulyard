package com.modulyard.platform.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OutsideWebTest {

    @Test
    void addressesInsideOurNetworkAreNeverReached() throws Exception {
        for (var inside : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "198.18.0.1", "224.0.0.1", "255.255.255.255",
                "::1", "::", "fe80::1", "fc00::1", "fd12::1", "::ffff:10.0.0.1", "64:ff9b::a00:1", "2002:a00:1::", "2001:0:a00:1::")) {
            assertThat(OutsideWeb.outside(InetAddress.getByName(inside))).as(inside).isFalse();
        }
        for (var outside : List.of("1.1.1.1", "8.8.8.8", "100.63.0.1", "172.32.0.1", "2606:4700:4700::1111")) assertThat(OutsideWeb.outside(InetAddress.getByName(outside))).as(outside).isTrue();
        try (var web = new OutsideWeb(false, org.mockito.Mockito.mock(com.modulyard.platform.Trial.class))) {
            for (var address : List.of("https://127.0.0.1/", "https://localhost/", "https://[::1]/", "https://2130706433/", "https://169.254.169.254/latest")) {
                assertThatThrownBy(() -> web.get(address, Map.of(), 1000)).as(address).hasMessageContaining("private network");
            }
            for (var address : List.of("http://example.com/", "file:///etc/passwd", "https://a:b@example.com/", "nothing", "https://")) {
                assertThatThrownBy(() -> web.get(address, Map.of(), 1000)).as(address).isInstanceOf(Connector.Refused.class);
            }
        }
    }

    @Test
    void signingInKeepsToTheStandard() throws Exception {
        var asked = new AtomicReference<String>();
        var status = new AtomicReference<>(200);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", e -> {
            asked.set(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = "{\"access_token\":\"a\",\"refresh_token\":\"r\",\"expires_in\":3600}".getBytes();
            e.sendResponseHeaders(status.get(), body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        server.start();
        try {
            var settings = Map.of("clientId", "me", "clientSecret", "s&=");
            var oauth = new OAuth(URI.create("https://service.example/login"), URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/token"), "read write", Map.of("prompt", "consent"));
            assertThat(oauth.start(settings, false, "st", "ch", URI.create("https://us.example/back")).toString())
                    .contains("state=st", "code_challenge=ch", "code_challenge_method=S256", "redirect_uri=https%3A%2F%2Fus.example%2Fback", "scope=read+write", "prompt=consent").doesNotContain("s%26");
            var tokens = oauth.finish(settings, false, "c0de", "ver", URI.create("https://us.example/back"));
            assertThat(asked.get()).contains("code_verifier=ver", "client_secret=s%26%3D", "code=c0de");
            assertThat(tokens.lasts()).hasHours(1);
            assertThat(oauth.renew(settings, false, "old").renewal()).isEqualTo("r");
            assertThat(asked.get()).contains("grant_type=refresh_token", "refresh_token=old");
            status.set(400);
            assertThatThrownBy(() -> oauth.renew(settings, false, "old")).isInstanceOf(Connector.KeyRefused.class);
            status.set(503);
            assertThatThrownBy(() -> oauth.renew(settings, false, "old")).isInstanceOf(java.io.IOException.class);
        } finally {
            server.stop(0);
        }
    }
}
