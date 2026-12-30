package com.modulyard.platform.internal.web;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Streets under a map, and the place of an address. Both come from services whoever runs the app chooses; without them maps have no streets
 * and places are typed in. Browsers only talk to this app, so the service never sees who looks at which customer.
 */
@RestController
@RequestMapping("/api/map")
class Maps {

    record Setup(boolean streets, boolean find, String credit) {}
    record Question(String text) {}
    record Found(String name, BigDecimal lat, BigDecimal lng) {}
    private record Tile(byte[] content, MediaType type) {}

    private static final List<String> PICTURES = List.of("image/png", "image/jpeg", "image/webp");

    private final String tiles;
    private final URI find;
    private final String credit;
    private final JsonMapper json;
    private final Throttle throttle;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, Tile> kept = new LinkedHashMap<>(64, 0.75f, true);
    private long asked;

    Maps(@Value("${modulyard.map.tiles-url:${MAP_TILES_URL:}}") String tiles, @Value("${modulyard.map.find-url:${MAP_FIND_URL:}}") String find,
            @Value("${modulyard.map.credit:${MAP_CREDIT:}}") String credit, JsonMapper json, Throttle throttle) {
        this.json = json;
        this.throttle = throttle;
        this.tiles = tiles.strip();
        this.find = find.isBlank() ? null : URI.create(find.strip());
        this.credit = credit.isBlank() ? "\u00a9 OpenStreetMap contributors" : credit.strip();
        if (!this.tiles.isEmpty() && !(this.tiles.matches("https?://.+") && this.tiles.contains("{z}") && this.tiles.contains("{x}") && this.tiles.contains("{y}")))
            throw new IllegalArgumentException("MAP_TILES_URL needs {z}, {x} and {y}, such as https://tiles.example.com/{z}/{x}/{y}.png");
        if (this.find != null && (this.find.getHost() == null || !List.of("http", "https").contains(this.find.getScheme()))) throw new IllegalArgumentException("MAP_FIND_URL has to be a web address, such as https://places.example.com/search");
    }

    @GetMapping
    Setup setup() {
        Actor.current().requireCompany();
        return new Setup(!tiles.isEmpty(), find != null, credit);
    }

    @GetMapping("/streets/{z}/{x}/{y}")
    ResponseEntity<byte[]> tile(@PathVariable int z, @PathVariable int x, @PathVariable int y) {
        Actor.current().requireCompany();
        if (tiles.isEmpty() || z < 0 || z > 19 || x < 0 || y < 0 || x >= 1 << z || y >= 1 << z) throw Problem.notFound();
        var key = z + "/" + x + "/" + y;
        Tile tile;
        synchronized (kept) { tile = kept.get(key); }
        if (tile == null) {
            var answer = ask(URI.create(tiles.replace("{z}", "" + z).replace("{x}", "" + x).replace("{y}", "" + y)), 1_000_000);
            var type = answer.headers().firstValue("Content-Type").orElse("").replaceAll(";.*", "").strip().toLowerCase(java.util.Locale.ROOT);
            if (!PICTURES.contains(type)) throw Problem.unavailable("The map service sent no picture.");
            tile = new Tile(answer.body(), MediaType.parseMediaType(type));
            synchronized (kept) {
                kept.put(key, tile);
                if (kept.size() > 600) kept.remove(kept.keySet().iterator().next());
            }
        }
        return ResponseEntity.ok().contentType(tile.type()).cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate()).body(tile.content());
    }

    /** Sends the address to the service, so somebody has to ask for it each time. Nothing is looked up by itself. */
    @PostMapping("/find")
    List<Found> find(@RequestBody Question q) {
        var actor = Actor.current();
        actor.requireCompany();
        if (find == null) throw Problem.conflict("No service that finds addresses is set up. Type the place in, or ask whoever runs the app.");
        if (q.text() == null || q.text().isBlank() || q.text().length() > 400) throw Problem.invalidField("text", "Write the address first.");
        throttle.use("map find", String.valueOf(actor.userId()), 60);
        pause();
        var query = (find.getQuery() == null ? "?" : "&") + "format=jsonv2&limit=5&q=" + URLEncoder.encode(q.text().strip(), StandardCharsets.UTF_8);
        var found = new ArrayList<Found>();
        try {
            for (var place : json.readTree(ask(URI.create(find + query), 300_000).body())) {
                BigDecimal lat = number(place.path("lat").asString("")), lng = number(place.path("lon").asString(""));
                var name = place.path("display_name").asString("");
                if (lat == null || lng == null || lat.abs().intValue() > 90 || lng.abs().intValue() > 180 || name.isBlank()) continue;
                found.add(new Found(name.length() > 300 ? name.substring(0, 300) : name, lat, lng));
                if (found.size() == 5) break;
            }
        } catch (tools.jackson.core.JacksonException e) {
            throw Problem.unavailable("The service that finds addresses gave an answer nobody can read.");
        }
        return found;
    }

    /** Public services allow one question a second from the whole app. */
    private synchronized void pause() {
        long wait = asked + 1_000 - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        asked = System.currentTimeMillis();
    }

    private static BigDecimal number(String text) {
        return text.matches("-?\\d{1,3}(\\.\\d{1,20})?") ? new BigDecimal(text).setScale(6, RoundingMode.HALF_UP) : null;
    }

    private HttpResponse<byte[]> ask(URI uri, int most) {
        try {
            var answer = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8)).header("User-Agent", "Modulyard").GET().build(),
                    HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), most));
            if (answer.statusCode() != 200) throw Problem.unavailable("The map service answered " + answer.statusCode() + ". Try again later.");
            return answer;
        } catch (IOException e) {
            throw Problem.unavailable("The map service cannot be reached. Try again later.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw Problem.unavailable("The map service cannot be reached. Try again later.");
        }
    }
}
