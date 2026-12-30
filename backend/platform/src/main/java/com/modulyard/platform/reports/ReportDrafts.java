package com.modulyard.platform.reports;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Lets the AI helper put a report together. It learns what the report looks like, never what is in it. */
public interface ReportDrafts {

    record Part(String title, String text) {}
    /** @param parts what a person reads before saying yes */
    record Draft(List<Part> parts, List<String> columns, int rows) {}

    /** How the definition is written, for the helper. */
    String howTo();

    /** Makes it once to see that it works. A problem says what is wrong. Not inside a transaction. */
    Draft tryOut(JsonNode definition);

    /** Keeps it for the person alone. */
    UUID save(String name, JsonNode definition);
}
