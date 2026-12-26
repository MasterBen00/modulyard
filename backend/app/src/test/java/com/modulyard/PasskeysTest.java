package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Signing in with a key on the device. The practice key here does what a phone does. */
class PasskeysTest extends IntegrationTest {

    private static final String SITE = "http://web.test";

    private static String text(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    private static byte[] sha(byte[] b) throws Exception { return MessageDigest.getInstance("SHA-256").digest(b); }
    private static byte[] join(byte[]... parts) { var out = new ByteArrayOutputStream(); for (var p : parts) out.writeBytes(p); return out.toByteArray(); }

    private static final class Key {
        final byte[] id = new byte[32];
        final KeyPair pair;
        String user;
        int uses;

        Key() throws Exception {
            new java.security.SecureRandom().nextBytes(id);
            var g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            pair = g.generateKeyPair();
        }

        private static byte[] number(BigInteger n) {
            var b = n.toByteArray();
            var out = new byte[32];
            int from = Math.max(0, b.length - 32);
            System.arraycopy(b, from, out, 32 - (b.length - from), b.length - from);
            return out;
        }
        private byte[] said(String type, String challenge, String site) { return "{\"type\":\"%s\",\"challenge\":\"%s\",\"origin\":\"%s\",\"crossOrigin\":false}".formatted(type, challenge, site).getBytes(StandardCharsets.UTF_8); }
        /** @param flags 1 somebody touched it, 4 it knows who, 64 with the key */
        private byte[] head(int flags) throws Exception { return join(sha("web.test".getBytes()), new byte[] {(byte) flags}, ByteBuffer.allocate(4).putInt(uses).array()); }

        Map<String, Object> made(String challenge, String site, int flags) throws Exception {
            var point = ((ECPublicKey) pair.getPublic()).getW();
            var data = join(head(flags | 64), new byte[16], new byte[] {0, 32}, id, HexFormat.of().parseHex("a5010203262001215820"), number(point.getAffineX()), HexFormat.of().parseHex("225820"), number(point.getAffineY()));
            var object = join(new byte[] {(byte) 0xa3, 0x63}, "fmt".getBytes(), new byte[] {0x64}, "none".getBytes(), new byte[] {0x67}, "attStmt".getBytes(), new byte[] {(byte) 0xa0, 0x68}, "authData".getBytes(), new byte[] {0x58, (byte) data.length}, data);
            return Map.of("id", text(id), "rawId", text(id), "type", "public-key", "clientExtensionResults", Map.of(), "response", Map.of("clientDataJSON", text(said("webauthn.create", challenge, site)), "attestationObject", text(object)));
        }
        Map<String, Object> signed(String challenge, String site, int flags) throws Exception {
            uses++;
            var head = head(flags);
            var said = said("webauthn.get", challenge, site);
            var s = Signature.getInstance("SHA256withECDSA");
            s.initSign(pair.getPrivate());
            s.update(join(head, sha(said)));
            return Map.of("id", text(id), "rawId", text(id), "type", "public-key", "clientExtensionResults", Map.of(), "response", Map.of("clientDataJSON", text(said), "authenticatorData", text(head), "signature", text(s.sign()), "userHandle", user));
        }
    }

    private static Key add(Browser who) throws Exception {
        var key = new Key();
        var ask = who.post("/api/account/passkeys/start", Map.of("password", PASSWORD)).ok().body();
        key.user = ask.get("user").get("id").asString();
        who.post("/api/account/passkeys", Map.of("name", "My phone", "answer", key.made(ask.get("challenge").asString(), SITE, 5))).ok();
        return key;
    }
    private static String asked(Browser b) { return b.post("/api/auth/passkey/start").ok().body().get("challenge").asString(); }

    @Test
    void aPasskeySignsInWithoutPasswordAndWithoutCode() throws Exception {
        var owner = signUp("Key owner");
        owner.post("/api/account/passkeys/start", Map.of("password", "wrong password here")).is(422);
        var key = add(owner);
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' = 'A passkey was added to your account'").param(owner.me().get("email").asString()).query(Integer.class).single()).isEqualTo(1);

        var phone = new Browser();
        phone.post("/api/auth/passkey", Map.of("answer", key.signed(asked(phone), SITE, 5))).ok();
        assertThat(phone.me().get("userId")).isEqualTo(owner.me().get("userId"));
        var list = owner.get("/api/account/passkeys").ok().body();
        assertThat(list.get(0).get("lastUsedAt").isNull()).isFalse();

        signUp("Somebody else").delete("/api/account/passkeys/" + list.get(0).get("id").asString()).is(404);
        owner.delete("/api/account/passkeys/" + list.get(0).get("id").asString()).ok();
        var again = new Browser();
        again.post("/api/auth/passkey", Map.of("answer", key.signed(asked(again), SITE, 5))).is(401);
    }

    @Test
    void whatIsNotRightDoesNotCount() throws Exception {
        var owner = signUp("Careful owner");
        var key = add(owner);
        var b = new Browser();
        // Another website, nobody recognised, a question we never asked, and a wrong signature.
        b.post("/api/auth/passkey", Map.of("answer", key.signed(asked(b), "http://evil.test", 5))).is(401);
        b.post("/api/auth/passkey", Map.of("answer", key.signed(asked(b), SITE, 1))).is(401);
        b.post("/api/auth/passkey", Map.of("answer", key.signed(text(new byte[32]), SITE, 5))).is(422);
        var stranger = new Key();
        stranger.user = key.user;
        System.arraycopy(key.id, 0, stranger.id, 0, 32);
        stranger.uses = 50;
        b.post("/api/auth/passkey", Map.of("answer", stranger.signed(asked(b), SITE, 5))).is(401);
        b.post("/api/auth/passkey", Map.of("answer", Map.of("id", "x"))).is(401);

        // The same answer works once, and a copy that counts from before is refused.
        var answer = Map.of("answer", key.signed(asked(b), SITE, 5));
        b.post("/api/auth/passkey", answer).ok();
        new Browser().post("/api/auth/passkey", answer).is(422);
        key.uses = 0;
        var other = new Browser();
        other.post("/api/auth/passkey", Map.of("answer", key.signed(asked(other), SITE, 5))).is(401);

        // A question for signing in cannot be used to add a key, and one person's question not by another.
        var made = new Key();
        owner.post("/api/account/passkeys", Map.of("answer", made.made(asked(other), SITE, 5))).is(422);
        var hers = owner.post("/api/account/passkeys/start", Map.of("password", PASSWORD)).ok().body().get("challenge").asString();
        signUp("Second person").post("/api/account/passkeys", Map.of("answer", made.made(hers, SITE, 5))).is(422);
    }
}
