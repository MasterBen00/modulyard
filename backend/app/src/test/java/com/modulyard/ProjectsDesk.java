package com.modulyard;

import com.modulyard.IntegrationTest.Answer;
import com.modulyard.IntegrationTest.Browser;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Project steps that several tests take. */
class ProjectsDesk {

    static final String PROJECT = "projects.project", TASK = "projects.task", TIME = "projects.time", RATE = "projects.rate", INVOICE = "accounting.invoice";
    final Browser owner;
    final String me;
    final String client;

    ProjectsDesk(Browser owner) {
        this.owner = owner;
        this.me = id(owner);
        this.client = Fill.add(owner, "contacts.contact", Map.of("name", "Client " + System.nanoTime(), "kind", "ORGANISATION", "customer", true));
    }

    static String id(Browser person) { return person.me().get("userId").asString(); }
    /** Yesterday is 1. Today is left out, as it may be another day where the company is. */
    static LocalDate day(int ago) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).minusDays(ago); }

    String project(String name, Map<String, Object> more) {
        var values = new HashMap<String, Object>(Map.of("name", name, "contactId", client, "startsOn", day(30)));
        values.putAll(more);
        return Fill.add(owner, PROJECT, values);
    }

    String task(String project, String name, Map<String, Object> more) {
        var values = new HashMap<String, Object>(Map.of("projectId", project, "name", name));
        values.putAll(more);
        return Fill.add(owner, TASK, values);
    }

    static Map<String, Object> time(String project, String task, int ago, Object hours) {
        var values = new HashMap<String, Object>(Map.of("projectId", project, "date", day(ago), "hours", hours));
        if (task != null) values.put("taskId", task);
        return values;
    }

    String sent(Browser person, String project, String task, int ago, Object hours) {
        var id = Fill.add(person, TIME, time(project, task, ago, hours));
        act(person, TIME, id, "send").ok();
        return id;
    }

    /** Entered by this person and approved by the owner. */
    String approved(Browser person, String project, String task, int ago, Object hours) {
        var id = sent(person, project, task, ago, hours);
        act(owner, TIME, id, "approve").ok();
        return id;
    }

    static Answer act(Browser person, String type, String id, String action) { return person.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    Answer act(String type, String id, String action) { return act(owner, type, id, action); }

    JsonNode one(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    JsonNode get(String type, String id) { return one(type, id).get("values"); }

    static Answer change(Browser person, String type, String id, Map<String, Object> values) {
        return person.put("/api/records/" + type + "/" + id, Map.of("version", person.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values));
    }
    Answer change(String type, String id, Map<String, Object> values) { return change(owner, type, id, values); }

    Answer waits(String task, String... others) { return change(TASK, task, Map.of("waits", java.util.Arrays.stream(others).map(o -> Map.of("taskId", o)).toList())); }

    Answer bill(String project) { return owner.post("/api/projects/" + project + "/bill", Map.of()); }
    String billed(String project) { return bill(project).ok().body().get("id").asString(); }

    JsonNode find(Browser person, String type, String field, Object value) {
        return person.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", field, "operator", "is", "value", value)))).ok().body().get("rows");
    }

    /** What is ready to go on an invoice now. */
    JsonNode ready(String project) { return owner.get("/api/projects/" + project + "/bill").ok().body(); }
    JsonNode money(String project) { return owner.get("/api/projects/" + project + "/money").ok().body(); }
}
