package com.modulyard.platform.connections;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Checks that a message really comes from the service. */
public final class Signatures {

    private Signatures() {}

    public static byte[] hmacSha256(String key, byte[]... parts) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            for (var part : parts) mac.update(part);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Takes the same time for every wrong answer, so it cannot be guessed letter by letter. */
    public static boolean same(byte[] expected, String hex) {
        try {
            return hex != null && MessageDigest.isEqual(expected, HexFormat.of().parseHex(hex));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** An old message that somebody kept must not be sent again later. */
    public static boolean recent(String seconds, Duration most) {
        try {
            return Duration.between(Instant.ofEpochSecond(Long.parseLong(seconds)), Instant.now()).abs().compareTo(most) <= 0;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
