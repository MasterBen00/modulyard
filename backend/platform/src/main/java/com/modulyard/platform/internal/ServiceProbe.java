package com.modulyard.platform.internal;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/** Asks each local service whether it is ready, all at the same time. */
@Component
@EnableConfigurationProperties(ServiceProbe.Settings.class)
class ServiceProbe {

    @ConfigurationProperties("modulyard")
    record Settings(Map<String, URI> services) {}

    record Result(String name, boolean ready) {}

    private static final Duration LIMIT = Duration.ofSeconds(2);

    private final Map<String, URI> services;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(LIMIT).build();

    ServiceProbe(Settings settings) {
        this.services = new TreeMap<>(settings.services());
    }

    List<Result> check() {
        var checks = services.entrySet().stream().map(e -> check(e.getKey(), e.getValue())).toList();
        return checks.stream().map(CompletableFuture::join).toList();
    }

    private CompletableFuture<Result> check(String name, URI address) {
        // A mail server only says hello, so being able to call it is all that is asked.
        if (address.getScheme().equals("smtp")) return CompletableFuture.supplyAsync(() -> {
            try (var line = new Socket()) {
                line.connect(new InetSocketAddress(address.getHost(), address.getPort()), (int) LIMIT.toMillis());
                return new Result(name, true);
            } catch (java.io.IOException away) {
                return new Result(name, false);
            }
        });
        var request = HttpRequest.newBuilder(address).timeout(LIMIT).build();
        return http.sendAsync(request, BodyHandlers.discarding())
                .handle((response, error) -> new Result(name, error == null && response.statusCode() == 200));
    }
}
