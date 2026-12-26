package com.modulyard.payroll.internal;

import com.modulyard.platform.Actor;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Encrypts payslips, as HR does with wages: a copy of the database or a query by hand shows nobody's pay. The key is made from the app's secret key. */
@Component
class Safe {

    private static final int NONCE = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final JsonMapper json;

    Safe(@Value("${modulyard.secret-key}") String hexKey, JsonMapper json) throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"));
        this.key = new SecretKeySpec(mac.doFinal("modulyard payroll payslips 1".getBytes()), "AES");
        this.json = json;
    }

    /** Bound to its company, run and person, so a payslip that is copied to another row does not open. */
    byte[] seal(UUID run, UUID employee, Slip slip) {
        var nonce = new byte[NONCE];
        random.nextBytes(nonce);
        var sealed = run(Cipher.ENCRYPT_MODE, nonce, run, employee, json.writeValueAsBytes(slip), 0);
        return ByteBuffer.allocate(NONCE + sealed.length).put(nonce).put(sealed).array();
    }

    Slip open(UUID run, UUID employee, byte[] stored) {
        return json.readValue(run(Cipher.DECRYPT_MODE, java.util.Arrays.copyOf(stored, NONCE), run, employee, stored, NONCE), Slip.class);
    }

    private byte[] run(int mode, byte[] nonce, UUID run, UUID employee, byte[] text, int from) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD((Actor.current().requireCompany() + "|" + run + "|" + employee).getBytes());
            return cipher.doFinal(text, from, text.length - from);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A payslip could not be read. Was MODULYARD_SECRET_KEY changed?", e);
        }
    }
}
