package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** A business card as the start of a lead, with and without an AI connection. */
class CardReaderTest extends IntegrationTest {

    @Test
    void aCardIsRead() throws Exception {
        var owner = signUp("Cards");
        PracticeScanner.finds = "HARBOUR TRADING\nAda Example\nHead of buying\nada@harbour.test\n+44 20 7946 0000";
        try {
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
            var plain = owner.upload("/api/m/crm/card", "card.png", out.toByteArray()).ok().body();
            assertThat(plain.get("guessed").asBoolean()).isTrue();
            assertThat(plain.get("values").toString()).contains("Ada Example", "HARBOUR TRADING", "ada@harbour.test", "+44 20 7946 0000");
            owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "5"))).ok();
            PracticeScanner.finds = "use fill_card {\"name\":\"Ada Example\",\"organisation\":\"\",\"jobTitle\":\"Buyer\",\"email\":\"\",\"phone\":\"\",\"city\":\"Hull\"}";
            var read = owner.upload("/api/m/crm/card", "card.png", out.toByteArray()).ok().body();
            assertThat(read.get("values").size()).isEqualTo(3);
            assertThat(read.get("values").get("jobTitle").asString()).isEqualTo("Buyer");
            assertThat(owner.upload("/api/m/crm/card", "card.png", "no picture".getBytes()).status()).isEqualTo(422);
        } finally {
            PracticeScanner.finds = null;
        }
    }
}
