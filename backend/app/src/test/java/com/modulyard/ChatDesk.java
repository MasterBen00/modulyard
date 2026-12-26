package com.modulyard;

import com.modulyard.IntegrationTest.Answer;
import com.modulyard.IntegrationTest.Browser;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import tools.jackson.databind.JsonNode;

/** Chat steps of one person, that tests of other modules can use too. */
record ChatDesk(Browser who) {

    String id() { return who.me().get("userId").asString(); }

    String channel(String kind, String name, String... people) {
        return who.post("/api/chat/channels", Map.of("kind", kind, "name", name, "people", List.of(people))).ok().body().get("id").asString();
    }

    String direct(String... people) { return who.post("/api/chat/direct", Map.of("people", List.of(people))).ok().body().get("id").asString(); }

    /** @param more pairs of name and value, such as "replyTo", id */
    static Map<String, Object> message(String text, Object... more) {
        var values = new HashMap<String, Object>(Map.of("clientId", UUID.randomUUID().toString(), "text", text));
        for (int i = 0; i < more.length; i += 2) values.put((String) more[i], more[i + 1]);
        return values;
    }

    Answer trySay(String channel, String text, Object... more) { return who.post("/api/chat/channels/" + channel + "/messages", message(text, more)); }
    JsonNode say(String channel, String text, Object... more) { return trySay(channel, text, more).ok().body(); }
    String sayId(String channel, String text, Object... more) { return say(channel, text, more).get("id").asString(); }

    Answer page(String channel) { return who.get("/api/chat/channels/" + channel + "/messages"); }

    List<String> texts(String channel) {
        var found = new ArrayList<String>();
        page(channel).ok().body().get("messages").forEach(m -> found.add(m.get("text").asString()));
        return found;
    }

    JsonNode home() { return who.get("/api/chat/home").ok().body(); }

    /** This chat in the list, or null. */
    JsonNode row(String channel) {
        for (var row : home().get("channels")) if (row.get("id").asString().equals(channel)) return row;
        return null;
    }

    JsonNode search(String text) { return who.post("/api/chat/search", Map.of("text", text)).ok().body(); }
    JsonNode notes() { return who.get("/api/notifications").ok().body(); }

    /** What an open page hears, until it is closed. */
    final class Ear implements AutoCloseable {
        final List<String> heard = new CopyOnWriteArrayList<>();
        volatile boolean ended;
        private final Thread thread;

        private Ear(String address) {
            thread = Thread.startVirtualThread(() -> {
                try (var lines = who.http.send(HttpRequest.newBuilder(URI.create(address)).build(), BodyHandlers.ofLines()).body()) {
                    lines.filter(l -> l.startsWith("data: ")).forEach(l -> heard.add(l.substring(6)));
                } catch (Exception e) {
                    // The server or the test closed it.
                }
                ended = true;
            });
            until(() -> hears("READY"));
        }

        boolean hears(String text) { return heard.stream().anyMatch(h -> h.contains(text)); }
        @Override public void close() { thread.interrupt(); }
    }

    Ear listen(int port) { return new Ear("http://localhost:" + port + "/api/chat/live"); }

    static void until(BooleanSupplier done) {
        for (int i = 0; i < 300; i++) {
            if (done.getAsBoolean()) return;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("It did not happen within 30 seconds");
    }
}
