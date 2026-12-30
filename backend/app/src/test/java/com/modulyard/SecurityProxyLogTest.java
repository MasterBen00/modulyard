package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

class SecurityProxyLogTest extends IntegrationTest {

    @Test
    void webAccessLogsLeaveOutLinkTokensQueriesAndReferrers() throws Exception {
        try (var web = new GenericContainer<>("nginx:stable-alpine")
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../../web/nginx.conf").toAbsolutePath().normalize()),
                        "/etc/nginx/conf.d/default.conf")
                .withExposedPorts(8080).waitingFor(Wait.forHttp("/").forPort(8080))) {
            web.start();
            var origin = "http://" + web.getHost() + ":" + web.getMappedPort(8080);
            var page = origin + "/open/test-link-token";
            try (var browser = HttpClient.newHttpClient()) {
                var open = browser.send(HttpRequest.newBuilder(URI.create(page)).GET().build(), HttpResponse.BodyHandlers.discarding());
                assertThat(open.statusCode()).isEqualTo(200);
                var next = browser.send(HttpRequest.newBuilder(URI.create(origin + "/example?code=test-query-secret"))
                        .header("Referer", page).GET().build(), HttpResponse.BodyHandlers.discarding());
                assertThat(next.statusCode()).isEqualTo(200);
            }
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            String logs;
            while (!(logs = web.getLogs()).contains("/example") && System.nanoTime() < until) Thread.sleep(20);
            assertThat(logs).contains("/example").doesNotContain("test-link-token", "test-query-secret");
        }
    }
}
