package com.modulyard;

import static com.modulyard.EventsDesk.*;
import static com.modulyard.Fill.add;
import static com.modulyard.Fill.with;

import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class EventsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new EventsDesk(owner);
        owner.put("/api/events/settings", with("pageOpen", true, "note", "Welcome", "howToPay", "Bank", "holdMinutes", 15, "offerHours", 24, "remind", true, "thanks", true)).ok();
        var event = d.event(9, List.of(kind("Seat", 20, "area", "Stalls"), kind("Stand", 10, "area", "Standing", "places", 1)), "hallId", d.hall(), "place", null, "questions", List.of(with("text", "What do you eat?", "kind", "TEXT", "each", true)),
                "programme", List.of(with("at", at(9, 19), "title", "Start", "who", "Ada")), "crew", List.of(with("name", "Tom", "job", "Door", "phone", "123")), "costs", List.of(with("text", "Hall", "planned", 100)));
        add(owner, CODE, with("name", "TEN", "eventId", event, "percent", 10, "amount", 0));
        var question = owner.get("/api/events/desk/" + event).ok().body().get("questions").get(0).get("id").asString();
        var booking = d.sold(event, d.pick(event, "Seat", 2), "name", "Ada", "email", IntegrationTest.newEmail(), "phone", "12345", "code", "ten", "answers", List.of(with("question", question, "ticket", 0, "text", "Fish")));
        d.scan(event, d.codes(booking).getFirst()).ok();
        d.sold(event, d.pick(event, "Stand", 1), "name", "Bo", "email", IntegrationTest.newEmail());
        owner.post(d.open() + "/show/" + event + "/wait", with("kind", d.kind(event, "Stand"), "places", 1, "name", "Cleo", "email", IntegrationTest.newEmail(), "agreed", true)).ok();
        owner.post("/api/events/events/" + event + "/letter", Map.of("subject", "Hello", "text", "See you")).ok();
    }
}
