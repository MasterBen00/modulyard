package com.modulyard;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Brings a file from other software in, the way the screen does: with what was suggested, and what was added by hand. */
class MoveDesk {

    private final IntegrationTest.Browser owner;
    private final com.modulyard.platform.internal.jobs.JobWorker worker;

    MoveDesk(IntegrationTest.Browser owner, com.modulyard.platform.internal.jobs.JobWorker worker) {
        this.owner = owner;
        this.worker = worker;
    }

    JsonNode upload(String type, String csv) {
        return owner.upload("/api/imports/" + type, "export.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)).ok().body();
    }

    /** @return how it ended */
    JsonNode bring(JsonNode uploaded, Map<String, String> more) {
        return start(uploaded, more, "start");
    }

    JsonNode check(JsonNode uploaded, Map<String, String> more) {
        return start(uploaded, more, "check");
    }

    static String path(JsonNode uploaded) {
        return "/api/imports/run/" + uploaded.get("id").asString();
    }

    private JsonNode start(JsonNode uploaded, Map<String, String> more, String action) {
        var fixed = new LinkedHashMap<String, String>();
        uploaded.get("fixed").properties().forEach(e -> fixed.put(e.getKey(), e.getValue().asString()));
        fixed.putAll(more);
        var run = path(uploaded);
        owner.post(run + "/" + action, Map.of("mapping", uploaded.get("suggested"), "source", uploaded.get("source").asString(), "fixed", fixed, "together", uploaded.get("together").asBoolean())).ok();
        worker.runLong();
        return owner.get(run).ok().body();
    }

    JsonNode one(String type, String name) {
        var rows = owner.post("/api/records/" + type + "/find", Map.of("filters", List.of(Map.of("field", "name", "operator", "is", "value", name)))).ok().body().get("rows");
        if (rows.size() != 1) throw new AssertionError(rows.size() + " called " + name);
        return owner.get("/api/records/" + type + "/" + rows.get(0).get("id").asString()).ok().body().get("record");
    }
}
