package com.modulyard.platform;

import java.util.Map;

/** An expected problem with a message that is safe and useful to show to the person. */
public class Problem extends RuntimeException {

    private final int status;
    private final Map<String, String> fields;

    private Problem(int status, String message, Map<String, String> fields) {
        super(message, null, false, false);
        this.status = status;
        this.fields = Map.copyOf(fields);
    }

    public static Problem invalid(String message) {
        return new Problem(422, message, Map.of());
    }

    public static Problem invalidField(String field, String message) {
        return new Problem(422, message, Map.of(field, message));
    }

    public static Problem invalidFields(Map<String, String> fields) {
        return new Problem(422, "Check the marked fields.", fields);
    }

    public static Problem notSignedIn(String message) {
        return new Problem(401, message, Map.of());
    }

    public static Problem notAllowed(String message) {
        return new Problem(403, message, Map.of());
    }

    public static Problem notFound() {
        return new Problem(404, "This was not found, or you do not have access to it.", Map.of());
    }

    public static Problem conflict(String message) {
        return new Problem(409, message, Map.of());
    }

    public static Problem unavailable(String message) { return new Problem(503, message, Map.of()); }
    public static Problem tooMany(String message) {
        return new Problem(429, message, Map.of());
    }

    public int status() {
        return status;
    }

    public Map<String, String> fields() {
        return fields;
    }
}
