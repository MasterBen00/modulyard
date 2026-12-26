package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CompanyDataTest extends IntegrationTest {

    @Autowired List<Fill> fills;

    @Test
    void anOwnerGetsAllDataOfTheirOwnCompanyAndNoSecrets() throws Exception {
        var owner = signUp("All data");
        for (var fill : fills) fill.fill(owner);
        Fill.add(owner, "contacts.contact", Map.of("name", "=1+1, \"quoted\"", "kind", "PERSON", "customer", true));
        var other = signUp("Other data");
        Fill.add(other, "contacts.contact", Map.of("name", "Notmine", "kind", "PERSON", "customer", true));
        addMember(owner, "Manager").get("/api/company/data").is(403);

        var files = new HashMap<String, String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(owner.download("GET", "/api/company/data", null).body()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) files.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertThat(files.get("contacts/contact.csv")).contains("\"'=1+1, \"\"quoted\"\"\"");
        assertThat(files).containsKey("Read me.txt").hasSizeGreaterThan(10);
        for (var file : files.entrySet()) {
            assertThat(file.getValue()).as(file.getKey()).doesNotContain("Notmine");
            if (file.getKey().endsWith(".csv")) assertThat(file.getValue().lines().findFirst().orElseThrow()).as(file.getKey()).doesNotContainPattern("hash|secret|token|sealed|password|(^|,)company_id");
        }
    }
}
