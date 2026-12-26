package com.modulyard.platform;

import java.util.Map;

/**
 * Queue one with {@code jobs.add(Email.KIND, new Email(...))}.
 *
 * @param headers more mail headers, such as Reply-To
 * @param file or null
 */
public record Email(String to, String subject, String text, Map<String, String> headers, Attachment file) {
    public static final String KIND = "email";
    /** Kept with the job until it is sent, so only for small files. */
    public record Attachment(String name, String type, byte[] content) {}

    public Email {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        headers.forEach((name, value) -> {
            if (!name.matches("[A-Za-z0-9-]+") || value.matches("(?s).*\\p{Cntrl}.*")) throw new IllegalArgumentException("Not a safe mail header: " + name);
        });
    }

    public Email(String to, String subject, String text) {
        this(to, subject, text, Map.of(), null);
    }

    public Email(String to, String subject, String text, Map<String, String> headers) {
        this(to, subject, text, headers, null);
    }
}
