package com.modulyard.hr.internal;

import com.modulyard.platform.Actor;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Encrypts salaries and private details, with a key of its own made from the app's secret key. */
@Component
class Vault {

    private static final int NONCE = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final JsonMapper json;

    Vault(@Value("${modulyard.secret-key}") String hexKey, JsonMapper json) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"));
        this.key = new SecretKeySpec(mac.doFinal("modulyard hr private details 1".getBytes()), "AES");
        this.json = json;
    }

    /** @param place names the row, so sealed text that is copied to another person or company does not open */
    byte[] seal(String place, UUID id, Map<String, String> values) {
        var nonce = new byte[NONCE];
        random.nextBytes(nonce);
        var sealed = run(Cipher.ENCRYPT_MODE, nonce, place, id, json.writeValueAsBytes(values), 0);
        return ByteBuffer.allocate(NONCE + sealed.length).put(nonce).put(sealed).array();
    }

    Map<String, String> open(String place, UUID id, byte[] stored) {
        return json.readValue(run(Cipher.DECRYPT_MODE, java.util.Arrays.copyOf(stored, NONCE), place, id, stored, NONCE), new TypeReference<>() {});
    }

    private byte[] run(int mode, byte[] nonce, String place, UUID id, byte[] text, int from) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD((Actor.current().requireCompany() + "|" + place + "|" + id).getBytes());
            return cipher.doFinal(text, from, text.length - from);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A private detail could not be read. Was MODULYARD_SECRET_KEY changed?", e);
        }
    }
}
