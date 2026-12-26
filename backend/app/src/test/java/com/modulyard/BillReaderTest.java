package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** A supplier's bill read from a file, with nothing saved. */
class BillReaderTest extends IntegrationTest {

    private static final String AT = "/api/accounting/bill-reader";

    private static byte[] bill(String json) throws Exception { return LongPdf.of("use fill_bill " + json); }

    @Test
    void aBillIsReadAndMatched() throws Exception {
        var owner = signUp("Reader");
        assertThat(owner.get(AT).ok().body().get("ready").asBoolean()).isFalse();
        assertThat(owner.upload(AT, "a.pdf", bill("{}")).status()).isEqualTo(409);
        owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "5"))).ok();
        var supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Paper & Ink Ltd", "kind", "ORGANISATION", "supplier", true, "taxNumber", "GB 123"));

        var good = owner.upload(AT, "a.pdf", bill("{\"supplier\":\"PAPER+INK\",\"taxNumber\":\"gb-123\",\"number\":\"A-7\",\"date\":\"2026-03-02\",\"pricesIncludeTax\":false,\"total\":30,\"lines\":[{\"description\":\"Paper\",\"quantity\":4,\"price\":5,\"amount\":20},{\"description\":\"Ink\",\"quantity\":3,\"price\":4,\"amount\":10}]}")).ok().body();
        assertThat(good.get("supplier").get("id").asString()).isEqualTo(supplier);
        assertThat(good.get("reference").asString()).isEqualTo("A-7");
        assertThat(good.get("lines").get(0).get("quantity").asDouble()).isEqualTo(4);
        // Three times four is not ten, so the amount of the line counts.
        assertThat(good.get("lines").get(1).get("quantity").asDouble()).isEqualTo(1);
        assertThat(good.get("lines").get(1).get("price").asDouble()).isEqualTo(10);
        assertThat(good.get("off").isNull()).isTrue();

        var off = owner.upload(AT, "a.pdf", bill("{\"supplier\":\"Nobody\",\"number\":\"\",\"date\":\"soon\",\"pricesIncludeTax\":true,\"total\":30,\"lines\":[{\"description\":\"Paper\",\"amount\":20}]}")).ok().body();
        assertThat(off.get("supplier").isNull()).isTrue();
        assertThat(off.get("supplierName").asString()).isEqualTo("Nobody");
        assertThat(off.get("date").isNull()).isTrue();
        assertThat(off.get("off").asDouble()).isEqualTo(-10);
        assertThat(owner.post("/api/records/" + "accounting.bill" + "/find", Map.of()).ok().body().get("total").asInt()).isZero();
        assertThat(addMember(owner, "Staff").get(AT).status()).isEqualTo(403);
    }
}
