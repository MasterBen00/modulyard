package com.modulyard.bookings.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/** Long random codes for web addresses. The company comes first, so the row can be looked up inside that company like any other. */
final class Tokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET = 24;

    private Tokens() {}

    static String make() {
        var company = Actor.current().requireCompany();
        var secret = new byte[SECRET];
        RANDOM.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteBuffer.allocate(16 + SECRET).putLong(company.getMostSignificantBits()).putLong(company.getLeastSignificantBits()).put(secret).array());
    }

    static UUID company(String token) {
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
            // The platform's private links start with the company too, and are a little longer.
            if (bytes.remaining() == 16 + SECRET || bytes.remaining() == 48) return new UUID(bytes.getLong(), bytes.getLong());
        } catch (IllegalArgumentException e) { /* Not one of ours. */ }
        throw Problem.notFound();
    }

    static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
