package com.modulyard.platform;

import java.util.Base64;
import java.util.UUID;

/** A picture from a phone or a signature, sent as base64. The id is new and can name its file. */
public record Photo(UUID id, String type, byte[] content) {

    private static final int MOST = 6 * 1024 * 1024;

    /** Looks at the first bytes, so nothing but a picture is kept. */
    public static Photo of(String text) {
        byte[] c;
        try {
            c = text == null || text.length() > MOST / 3 * 4 + 4 ? null : Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            c = null;
        }
        if (c == null) throw Problem.invalid("A picture is too large or did not arrive in one piece.");
        var type = c.length > 8 && c[0] == (byte) 0xff && c[1] == (byte) 0xd8 && c[2] == (byte) 0xff ? "image/jpeg" : c.length > 8 && c[0] == (byte) 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G' ? "image/png" : null;
        if (type == null) throw Problem.invalid("Only JPEG and PNG pictures can be used.");
        return new Photo(UUID.randomUUID(), type, c);
    }
}
