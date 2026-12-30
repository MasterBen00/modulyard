package com.modulyard.delivery.internal;

import com.modulyard.delivery.internal.Geo.Point;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Ordered road legs from an operator-configured OSRM endpoint. */
@Component
class RoadRouting {
    record Leg(double km, long seconds) {}
    private record Cached(Instant expires, List<Leg> legs) {}

    private final URI endpoint;
    private final JsonMapper json;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final LinkedHashMap<List<Point>, Cached> cache = new LinkedHashMap<>(64, 0.75f, true);
    private volatile Instant retryAfter = Instant.EPOCH;

    RoadRouting(@Value("${modulyard.delivery.routing-url:${DELIVERY_ROUTING_URL:}}") String url, JsonMapper json) {
        this.json = json;
        endpoint = url.isBlank() ? null : URI.create(url.strip().replaceAll("/+$", ""));
        if (endpoint != null && (!List.of("http", "https").contains(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null))
            throw new IllegalArgumentException("Configure an HTTP or HTTPS base URL for delivery routing.");
    }

    boolean enabled() { return endpoint != null; }

    List<Leg> legs(List<Point> points) {
        if (endpoint == null || points.size() < 2 || points.size() > 80 || points.stream().anyMatch(java.util.Objects::isNull)) return List.of();
        var key = List.copyOf(points);
        var now = Instant.now();
        synchronized (cache) {
            var saved = cache.get(key);
            if (saved != null && saved.expires().isAfter(now)) return saved.legs();
        }
        if (retryAfter.isAfter(now)) return List.of();
        var legs = fetch(key);
        synchronized (cache) {
            cache.put(key, new Cached(now.plusSeconds(legs.isEmpty() ? 20 : 300), legs));
            if (cache.size() > 256) cache.pollFirstEntry();
        }
        return legs;
    }

    private List<Leg> fetch(List<Point> points) {
        var coordinates = points.stream().map(p -> p.lng() + "," + p.lat()).collect(Collectors.joining(";"));
        var uri = URI.create(endpoint + "/route/v1/driving/" + coordinates + "?overview=false&steps=false");
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(1)).GET().build();
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), 256_000));
        try {
            var response = pending.get(1, TimeUnit.SECONDS);
            if (response.statusCode() >= 500) retryAfter = Instant.now().plusSeconds(20);
            if (response.statusCode() != 200) return List.of();
            var reply = json.readTree(response.body());
            if (!"Ok".equals(reply.path("code").asString())) return List.of();
            var legs = reply.path("routes").path(0).path("legs");
            if (legs.size() != points.size() - 1) return List.of();
            var found = new ArrayList<Leg>();
            for (var leg : legs) {
                var distance = leg.path("distance");
                var duration = leg.path("duration");
                if (!distance.isNumber() || !duration.isNumber() || !Double.isFinite(distance.asDouble()) || !Double.isFinite(duration.asDouble())
                        || distance.asDouble() < 0 || duration.asDouble() < 0 || duration.asDouble() > 604_800) return List.of();
                found.add(new Leg(distance.asDouble() / 1000, Math.round(duration.asDouble())));
            }
            return List.copyOf(found);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | tools.jackson.core.JacksonException e) {
            pending.cancel(true);
            retryAfter = Instant.now().plusSeconds(20);
        }
        return List.of();
    }
}
