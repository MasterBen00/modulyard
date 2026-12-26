package com.modulyard.helpdesk.internal;

import com.modulyard.platform.Actor;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The secret addresses of a ticket: one for the web, and a short one for email replies.
 * Both hold the ticket and a signature made with the app's key and the ticket's own link key, so nothing can be guessed and a new link key ends them.
 */
@Component
class Addresses {

    record Place(UUID company, UUID ticket) {}
    private record Row(UUID id, UUID mergedInto, UUID key, boolean chat) {}

    private static final int SHORT = 12;
    private static final int LETTERS = 45;
    private static final Pattern IN_MAIL = Pattern.compile("(?<![a-z0-9])[a-z2-7]{" + LETTERS + "}(?![a-z0-9])");
    private static final String BASE32 = "abcdefghijklmnopqrstuvwxyz234567";

    private final DSLContext db;
    private final SecretKeySpec key;
    private final String webUrl;

    Addresses(DSLContext db, @Value("${modulyard.secret-key}") String hexKey, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.webUrl = webUrl;
        // A key of our own, so a signature made here means nothing anywhere else.
        this.key = new SecretKeySpec(sign(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"), "help desk addresses".getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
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

    private byte[] signature(String use, UUID company, UUID ticket, UUID linkKey) {
        return sign(key, (use + " " + company + " " + ticket + " " + linkKey).getBytes(StandardCharsets.UTF_8));
    }

    private Row row(UUID ticket) {
        return db.resultQuery("SELECT id, merged_into_id, link_key, source = 'CHAT' FROM helpdesk.ticket WHERE id = ?::uuid AND archived_at IS NULL", ticket)
                .fetchOne(r -> new Row(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, Boolean.class)));
    }

    String webToken(UUID ticket) {
        var company = Actor.current().requireCompany();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(put(ByteBuffer.allocate(64), company, ticket).put(signature("web", company, ticket, row(ticket).key())).array());
    }

    String web(UUID ticket) { return webUrl + "/help/t/" + webToken(ticket); }
    String helpPage() { return webUrl + "/help/" + Actor.current().requireCompany(); }
    String article(UUID id) { return helpPage() + "/" + id; }

    private static ByteBuffer put(ByteBuffer to, UUID... ids) {
        for (var id : ids) to.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        return to;
    }

    /** What a web address says it is for. Nothing is proven until {@link #open}. */
    static Optional<Place> read(String token) {
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(token));
            return bytes.remaining() != 64 ? Optional.empty() : Optional.of(new Place(new UUID(bytes.getLong(), bytes.getLong()), new UUID(bytes.getLong(), bytes.getLong())));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** The ticket behind a web address, or where that ticket was merged into. */
    Optional<UUID> open(Place place, String token) {
        var row = row(place.ticket());
        if (row == null) return Optional.empty();
        // The address of a chat went to somebody whose email address nobody checked, so it never leads to another ticket.
        if (row.chat() && row.mergedInto() != null) return Optional.empty();
        var given = Arrays.copyOfRange(Base64.getUrlDecoder().decode(token), 32, 64);
        return MessageDigest.isEqual(given, signature("web", place.company(), place.ticket(), row.key())) ? follow(row) : Optional.empty();
    }

    private Optional<UUID> follow(Row row) {
        if (row.mergedInto() == null) return Optional.of(row.id());
        return Optional.ofNullable(row(row.mergedInto())).map(Row::id);
    }

    /** Lower-case letters and digits, as mail programs may change capitals. */
    String mailToken(UUID ticket) {
        var company = Actor.current().requireCompany();
        var number = new BigInteger(1, put(ByteBuffer.allocate(16 + SHORT), ticket).put(signature("mail", company, ticket, row(ticket).key()), 0, SHORT).array());
        var text = new char[LETTERS];
        for (int i = LETTERS - 1; i >= 0; i--, number = number.shiftRight(5)) text[i] = BASE32.charAt(number.intValue() & 31);
        return new String(text);
    }

    /** The ticket that an email answers, from any signed token in its addresses and headers. */
    Optional<UUID> find(String text) {
        var company = Actor.current().requireCompany();
        var tokens = IN_MAIL.matcher(text.toLowerCase(Locale.ROOT));
        for (int tries = 0; tokens.find() && tries < 50; tries++) {
            var number = BigInteger.ZERO;
            for (char c : tokens.group().toCharArray()) number = number.shiftLeft(5).or(BigInteger.valueOf(BASE32.indexOf(c)));
            var bytes = new byte[16 + SHORT];
            var all = number.toByteArray();
            for (int i = 1; i <= Math.min(bytes.length, all.length); i++) bytes[bytes.length - i] = all[all.length - i];
            var buffer = ByteBuffer.wrap(bytes);
            var ticket = new UUID(buffer.getLong(), buffer.getLong());
            var row = row(ticket);
            if (row != null && MessageDigest.isEqual(Arrays.copyOfRange(bytes, 16, bytes.length), Arrays.copyOf(signature("mail", company, ticket, row.key()), SHORT))) return follow(row);
        }
        return Optional.empty();
    }
}
