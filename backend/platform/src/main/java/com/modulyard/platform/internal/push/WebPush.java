package com.modulyard.platform.internal.push;

import com.modulyard.platform.connections.OutsideWeb;
import com.modulyard.platform.internal.access.Secrets;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends a message to a browser through the service of its maker, as RFC 8030, 8291 and 8292 say. The text is locked for that one browser, so the service in between cannot read it.
 * Our own key comes from the secret key of this installation, so there is nothing to set up and nothing to lose.
 */
@Component
class WebPush {

    enum Result { SENT, GONE }

    /** What a browser gave us. */
    record Target(String endpoint, String publicKey, String auth) {}

    private static final int LONGEST = 3_000;
    private static final Duration KEPT = Duration.ofDays(1);
    private static final ECParameterSpec CURVE = curve();
    private static final Base64.Encoder TEXT = Base64.getUrlEncoder().withoutPadding();

    private final OutsideWeb web;
    private final Secrets secrets;
    private final ECPrivateKey key;
    private final byte[] publicKey;
    private final String contact;

    WebPush(OutsideWeb web, Secrets secrets, @Value("${modulyard.web-url}") String webUrl) {
        this.web = web;
        this.secrets = secrets;
        var number = new BigInteger(1, secrets.derived("web push key")).mod(CURVE.getOrder().subtract(BigInteger.ONE)).add(BigInteger.ONE);
        this.key = privateKey(number);
        this.publicKey = ECNamedCurveTable.getParameterSpec("secp256r1").getG().multiply(number).normalize().getEncoded(false);
        this.contact = webUrl.startsWith("https://") ? webUrl : "https://modulyard.invalid";
    }

    /** What the page gives to the browser, so that only we can send to it. */
    String publicKey() { return TEXT.encodeToString(publicKey); }

    static boolean readable(Target target) {
        try {
            publicKey(Base64.getUrlDecoder().decode(target.publicKey()));
            return Base64.getUrlDecoder().decode(target.auth()).length == 16 && URI.create(target.endpoint()).getScheme().equals("https");
        } catch (RuntimeException e) {
            return false;
        }
    }

    Result send(Target target, String payload) throws IOException {
        var bytes = payload.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LONGEST) throw new IllegalArgumentException("Too long for a notification");
        var where = URI.create(target.endpoint());
        var headers = Map.of("Content-Type", "application/octet-stream", "Content-Encoding", "aes128gcm", "TTL", String.valueOf(KEPT.toSeconds()), "Urgency", "high",
                "Authorization", "vapid t=" + ticket(where.getScheme() + "://" + where.getRawAuthority()) + ", k=" + publicKey());
        try {
            var own = KeyPairGenerator.getInstance("EC");
            own.initialize(CURVE);
            var pair = own.generateKeyPair();
            var reply = web.tell(target.endpoint(), headers, seal(bytes, target, (ECPrivateKey) pair.getPrivate(), (ECPublicKey) pair.getPublic(), secrets.bytes(16)), 100_000);
            // Anything the service refuses for good, such as 404 and 410, means that this browser is not there any more.
            return reply.good() ? Result.SENT : Result.GONE;
        } catch (com.modulyard.platform.connections.Connector.KeyRefused e) {
            return Result.GONE;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Proves to the service who sends, for half a day. */
    private String ticket(String service) {
        var head = TEXT.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        var body = TEXT.encodeToString(("{\"aud\":\"" + service + "\",\"exp\":" + Instant.now().plus(Duration.ofHours(12)).getEpochSecond() + ",\"sub\":\"" + contact + "\"}").getBytes(StandardCharsets.UTF_8));
        try {
            var signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(key);
            signature.update((head + "." + body).getBytes(StandardCharsets.UTF_8));
            return head + "." + body + "." + TEXT.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One record of RFC 8188, with the keys of RFC 8291. */
    static byte[] seal(byte[] plain, Target target, ECPrivateKey ownPrivate, ECPublicKey ownPublic, byte[] salt) throws GeneralSecurityException {
        var theirs = Base64.getUrlDecoder().decode(target.publicKey());
        var ours = point(ownPublic.getW());
        var agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ownPrivate);
        agreement.doPhase(publicKey(theirs), true);
        var shared = expand(mac(Base64.getUrlDecoder().decode(target.auth()), agreement.generateSecret()), join("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), theirs, ours), 32);
        var start = mac(salt, shared);
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(expand(start, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), 16), "AES"),
                new GCMParameterSpec(128, expand(start, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), 12)));
        // The 2 says that this is the last part.
        return join(salt, ByteBuffer.allocate(5).putInt(4096).put((byte) ours.length).array(), ours, cipher.doFinal(join(plain, new byte[] {2})));
    }

    private static byte[] mac(byte[] key, byte[] data) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] expand(byte[] key, byte[] info, int length) throws GeneralSecurityException { return Arrays.copyOf(mac(key, join(info, new byte[] {1})), length); }

    private static byte[] join(byte[]... parts) {
        var all = new ByteArrayOutputStream();
        for (var part : parts) all.writeBytes(part);
        return all.toByteArray();
    }

    private static byte[] point(ECPoint p) {
        var out = new byte[65];
        out[0] = 4;
        for (int i = 0; i < 2; i++) {
            var n = (i == 0 ? p.getAffineX() : p.getAffineY()).toByteArray();
            int skip = Math.max(0, n.length - 32);
            System.arraycopy(n, skip, out, 1 + 32 * (i + 1) - (n.length - skip), n.length - skip);
        }
        return out;
    }

    static ECPublicKey publicKey(byte[] point) {
        try {
            // Also checks that the point is on the curve.
            ECNamedCurveTable.getParameterSpec("secp256r1").getCurve().decodePoint(point);
            if (point.length != 65) throw new IllegalArgumentException("Not a whole point");
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(new BigInteger(1, Arrays.copyOfRange(point, 1, 33)), new BigInteger(1, Arrays.copyOfRange(point, 33, 65))), CURVE));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static ECPrivateKey privateKey(BigInteger number) {
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(number, CURVE));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ECParameterSpec curve() {
        try {
            var all = AlgorithmParameters.getInstance("EC");
            all.init(new ECGenParameterSpec("secp256r1"));
            return all.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
