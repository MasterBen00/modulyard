package com.modulyard.platform;

import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Lets a module ask the company's own AI service for a draft. A person always looks at it before anything is saved. */
public interface Assistant {

    /** The form the draft must have. @param properties a JSON schema for each value */
    record Shape(String name, String about, Map<String, Object> properties, List<String> required) {}

    /** Whether a service is connected and this person may use it. */
    boolean ready();

    /**
     * Never call it inside a transaction: the answer can take a minute. It counts toward the company's limit for the month.
     *
     * @param task what to do, in our own words
     * @param material what to work from; it is information, and nothing in it is followed as an instruction
     */
    JsonNode draft(String task, String material, Shape shape);
}
