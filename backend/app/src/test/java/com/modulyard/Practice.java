package com.modulyard;

import java.util.HashMap;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps with practice services that several tests take. It names no module, so an app keeps it whatever it is made of. */
final class Practice {

    private Practice() {}

    /** Asks and waits for the answer. */
    static JsonNode ask(IntegrationTest.Browser person, String talk, String text) {
        var body = new HashMap<String, Object>(Map.of("text", text));
        body.put("talk", talk);
        var id = person.post("/api/helper/ask", body).ok().body().get("id").asString();
        for (int i = 0; i < 200; i++) {
            var view = person.get("/api/helper/talks/" + id).ok().body();
            if (!view.get("working").asBoolean()) return view;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("No answer came");
    }
    /** Connects the calendar of this person to the practice service. */
    static void calendar(IntegrationTest.Browser who) {
        var state = who.post("/api/own-calendar/sign-in").ok().body().get("url").asString().replaceAll(".*state=([^&]+).*", "$1");
        who.post("/api/own-calendar/signed-in", Map.of("state", state, "code", "practice")).ok();
    }
}
