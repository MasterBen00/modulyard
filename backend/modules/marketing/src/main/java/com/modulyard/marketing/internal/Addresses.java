package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Signed addresses for people outside the company. Each holds the company and one or two ids, and works for one use only. */
@Component
class Addresses {

    record Place(UUID company, UUID first, UUID second) {}

    static final String LEAVE = "leave", OPEN = "open", GO = "go", CONFIRM = "confirm", TICKET = "ticket", FROM_MAIL = "from mail", FROM_LINK = "from link";
    private static final int SIGNATURE = 16;
    private static final Pattern MESSAGE = Pattern.compile("([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\.([0-9a-f]{32})@");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final String webUrl;
    private final String mailDomain;

    Addresses(@Value("${modulyard.secret-key}") String hexKey, @Value("${modulyard.web-url}") String webUrl, @Value("${modulyard.mail-from}") String mailFrom) {
        this.webUrl = webUrl;
        this.mailDomain = mailFrom.replaceAll("(?s).*@([A-Za-z0-9.-]+).*", "$1");
        // A key of our own, so a signature made here means nothing anywhere else.
        this.key = new SecretKeySpec(sign(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"), "marketing addresses".getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
    }

    private static byte[] sign(SecretKeySpec key, byte[] content) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(content);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    byte[] secretOf(String text) { return Arrays.copyOf(sign(key, text.getBytes(StandardCharsets.UTF_8)), SIGNATURE); }

    String token(String use, UUID first, UUID second) {
        var bytes = ByteBuffer.allocate(second == null ? 32 + SIGNATURE : 48 + SIGNATURE);
        put(bytes, Actor.current().requireCompany());
        put(bytes, first);
        if (second != null) put(bytes, second);
        var signed = Arrays.copyOf(bytes.array(), bytes.position());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.put(secretOf(use + " " + HexFormat.of().formatHex(signed))).array());
    }

    Place read(String use, String token) { return find(use, token).orElseThrow(Problem::notFound); }

    Optional<Place> find(String use, String token) {
        byte[] all;
        try {
            all = Base64.getUrlDecoder().decode(token == null ? "" : token);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (all.length != 32 + SIGNATURE && all.length != 48 + SIGNATURE) return Optional.empty();
        var signed = Arrays.copyOf(all, all.length - SIGNATURE);
        if (!MessageDigest.isEqual(secretOf(use + " " + HexFormat.of().formatHex(signed)), Arrays.copyOfRange(all, signed.length, all.length))) return Optional.empty();
        var ids = ByteBuffer.wrap(signed);
        return Optional.of(new Place(id(ids), id(ids), ids.hasRemaining() ? id(ids) : null));
    }

    /** A long random code for the address of a form or link. The company comes first, so it can be looked up inside that company like anything else. */
    static String code() {
        var secret = new byte[12];
        RANDOM.nextBytes(secret);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(put(ByteBuffer.allocate(28), Actor.current().requireCompany()).put(secret).array());
    }

    static UUID companyOf(String code) {
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(code));
            if (bytes.remaining() == 28) return id(bytes);
        } catch (IllegalArgumentException e) { /* Not one of ours. */ }
        throw Problem.notFound();
    }

    private static ByteBuffer put(ByteBuffer to, UUID id) { return to.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()); }
    private static UUID id(ByteBuffer from) { return new UUID(from.getLong(), from.getLong()); }

    String api(String path) { return webUrl + "/api/open/marketing/" + path; }
    String leavePage(UUID message) { return webUrl + "/open/marketing/leave/" + token(LEAVE, message, null); }
    String confirmPage(UUID consent, UUID consentKey) { return webUrl + "/open/marketing/confirm/" + token(CONFIRM, consent, consentKey); }
    /** Short enough for a text, though it is signed like the others. */
    String textStop(UUID message) { return webUrl + "/open/marketing/text/" + token(TextCampaigns.STOP, message, null); }
    String form(String code) { return webUrl + "/open/marketing/form/" + code; }
    String survey(String code) { return webUrl + "/open/marketing/survey/" + code; }
    String event(String code) { return webUrl + "/open/marketing/event/" + code; }
    String ticket(UUID guest) { return webUrl + "/open/marketing/ticket/" + token(TICKET, guest, null); }
    boolean ourForm(String url) { return url.startsWith(webUrl + "/open/marketing/form/"); }

    /** Reports about a mail repeat this, so it is found again without trusting anything else in them. */
    String messageId(UUID message) { return "<" + message + "." + mailSignature(message) + "@" + mailDomain + ">"; }

    private String mailSignature(UUID message) { return HexFormat.of().formatHex(secretOf("mail " + Actor.current().requireCompany() + " " + message)); }

    /** The first of our messages of this company that a text names with a right signature. */
    Optional<UUID> messageIn(String text) {
        var found = MESSAGE.matcher(text);
        for (int tries = 0; tries < 50 && found.find(); tries++) {
            var id = UUID.fromString(found.group(1));
            if (MessageDigest.isEqual(mailSignature(id).getBytes(StandardCharsets.US_ASCII), found.group(2).getBytes(StandardCharsets.US_ASCII))) return Optional.of(id);
        }
        return Optional.empty();
    }
}
