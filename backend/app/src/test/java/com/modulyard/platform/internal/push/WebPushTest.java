package com.modulyard.platform.internal.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class WebPushTest {

    private static byte[] bytes(String text) { return Base64.getUrlDecoder().decode(text); }

    /** The example in section 5 of RFC 8291. */
    @Test
    void aMessageIsLockedAsTheStandardSays() throws Exception {
        var target = new WebPush.Target("https://push.example.net/push/1", "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4", "BTBZMqHH6r4Tts7J_aSIgg");
        var sealed = WebPush.seal("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.UTF_8), target, WebPush.privateKey(new BigInteger(1, bytes("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"))),
                WebPush.publicKey(bytes("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8")), bytes("DGv6ra1nlYgDCS1FRnbzlw"));
        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(sealed)).isEqualTo("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
                + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN");
        assertThat(WebPush.readable(target)).isTrue();
        assertThat(WebPush.readable(new WebPush.Target("http://push.example.net/1", target.publicKey(), target.auth()))).isFalse();
        // One letter changed, so it is no point on the curve.
        assertThat(WebPush.readable(new WebPush.Target(target.endpoint(), target.publicKey().replace("Aiw4", "Aiw8"), target.auth()))).isFalse();
    }

    @Test
    void devicesHaveNamesPeopleKnow() {
        assertThat(PushDevices.name("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/143.0 Mobile Safari/537.36")).isEqualTo("Chrome on Android");
        assertThat(PushDevices.name("Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) Version/19.0 Safari/604.1")).isEqualTo("Safari on iPhone");
        assertThat(PushDevices.name("")).isEqualTo("Browser on this device");
    }
}
