package com.modulyard;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Help desk steps that several tests take. */
class HelpdeskDesk {

    static final String TICKET = "helpdesk.ticket", QUEUE = "helpdesk.queue";
    static final String ADDRESS = "help@desk.example.test";
    final IntegrationTest.Browser owner;

    HelpdeskDesk(IntegrationTest.Browser owner) { this.owner = owner; }

    /** Open day and night, so a test gives the same result at any hour. */
    HelpdeskDesk start() {
        var days = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY").stream().map(d -> Map.of("day", d, "opens", "00:00", "closes", "24:00")).toList();
        var hours = Fill.add(owner, "helpdesk.working_hours", Map.of("name", "Always", "days", days));
        var target = Fill.add(owner, "helpdesk.service_target", Map.of("name", "Standard", "workingHoursId", hours, "goals", List.of(
                Map.of("priority", "NORMAL", "firstReplyHours", 4, "solutionHours", 10), Map.of("priority", "URGENT", "firstReplyHours", 1, "solutionHours", 2))));
        var queue = queue("HAND", target, List.of(Map.of("memberId", userId(owner))));
        var settings = settings();
        settings.putAll(Map.of("queueId", queue, "address", ADDRESS, "formOpen", true));
        save(settings);
        return this;
    }

    static String userId(IntegrationTest.Browser person) { return person.me().get("userId").asString(); }

    String queue(String assignBy, String target, List<Map<String, Object>> members) {
        var team = Fill.add(owner, "helpdesk.team", Map.of("name", "Team " + System.nanoTime(), "leadId", userId(owner), "members", members));
        var values = new HashMap<String, Object>(Map.of("name", "Queue " + System.nanoTime(), "teamId", team, "assignBy", assignBy, "inForm", true));
        if (target != null) values.put("serviceTargetId", target);
        return Fill.add(owner, QUEUE, values);
    }

    Map<String, Object> settings() {
        var values = new HashMap<String, Object>();
        for (var entry : owner.get("/api/m/helpdesk/settings").ok().body().get("settings").properties()) values.put(entry.getKey(), entry.getValue());
        return values;
    }

    void save(Map<String, Object> settings) { owner.put("/api/m/helpdesk/settings", settings).ok(); }

    String ticket(String subject, String email) { return Fill.add(owner, TICKET, Map.of("subject", subject, "description", subject + " please", "requesterEmail", email, "requesterName", "Rima Das")); }

    IntegrationTest.Answer reply(String ticket, String text, String then) { return owner.post("/api/m/helpdesk/tickets/" + ticket + "/reply", Map.of("text", text, "then", then)); }

    JsonNode view(String ticket) { return owner.get("/api/m/helpdesk/tickets/" + ticket).ok().body(); }
    JsonNode values(String ticket) { return owner.get("/api/records/" + TICKET + "/" + ticket).ok().body().get("record").get("values"); }
    String state(String ticket) { return values(ticket).get("state").asString(); }

    IntegrationTest.Answer change(String type, String id, Map<String, Object> values) {
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values));
    }

    IntegrationTest.Answer act(String ticket, String action) { return owner.post("/api/records/" + TICKET + "/" + ticket + "/actions/" + action); }

    /** What a customer uses to open the ticket. */
    String token(String ticket) { return view(ticket).get("customerPage").asString().replaceAll(".*/", ""); }

    IntegrationTest.Answer mail(String from, String to, String subject, String text, Map<String, String> headers) {
        return owner.post("/api/m/helpdesk/email", Map.of("from", from, "to", List.of(to), "subject", subject, "text", text, "headers", headers));
    }
}
