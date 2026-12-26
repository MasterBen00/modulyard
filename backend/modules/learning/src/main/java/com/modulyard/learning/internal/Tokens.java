package com.modulyard.learning.internal;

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

    static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET = 24;
    /** Without I, L, O and U, so a code on paper is typed over without mistakes. */
    private static final String LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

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
            if (bytes.remaining() == 16 + SECRET) return new UUID(bytes.getLong(), bytes.getLong());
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

    /** 16 letters and digits, which is 80 random bits: too many to guess. */
    static String checkCode() {
        var code = new StringBuilder();
        for (int i = 0; i < 16; i++) code.append(LETTERS.charAt(RANDOM.nextInt(LETTERS.length())));
        return code.toString();
    }

    /** As it is printed: XXXX-XXXX-XXXX-XXXX. */
    static String grouped(String code) { return code.replaceAll("(.{4})(?=.)", "$1-"); }

    static String typed(String code) { return code.toUpperCase(java.util.Locale.ROOT).replaceAll("[\\s-]", "").replace('O', '0').replace('I', '1').replace('L', '1'); }
}
