package com.modulyard;

import static com.modulyard.Fill.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The online store shows medicines, and sells only those that may be sold there. */
class PharmacyStoreTest extends IntegrationTest {

    @Test
    void theStoreRefusesWhatNeedsAWord() throws Exception {
        var owner = signUp("Medicine store");
        var d = new WebsiteDesk(owner, port, json);
        d.site.put("api", true);
        d.save();
        var substance = Fill.add(owner, "pharmacy.substance", with("name", "Ibuprofen"));
        var items = new String[3];
        String[] supply = {"FREE", "PHARMACIST", "PRESCRIPTION"};
        for (int i = 0; i < 3; i++) {
            items[i] = Fill.add(owner, "catalogue.item", with("name", "Pill " + supply[i], "kind", "GOODS", "state", "ACTIVE", "unitId", d.unit(), "salesPrice", 2));
            d.product(items[i], "address", "pill-" + i, "withoutStock", true);
            Fill.add(owner, "pharmacy.medicine", with("itemId", items[i], "supply", supply[i], "most", i == 0 ? 3 : null, "lines", List.of(with("substanceId", substance, "amount", "10 mg"))));
        }
        var basket = put(d, "POST", "/basket", null, null).get("token").asString();
        assertThat(problem(put(d, "PUT", "/basket/lines", with("item", items[0], "quantity", 3), basket))).isNull();
        assertThat(problem(put(d, "PUT", "/basket/lines", with("item", items[0], "quantity", 4), basket))).contains("At most 3");
        put(d, "PUT", "/basket/lines", with("item", items[0], "quantity", 0), basket);
        for (int i = 1; i < 3; i++) {
            var now = put(d, "PUT", "/basket/lines", with("item", items[i], "quantity", 1), basket);
            assertThat(now.toString()).contains(i == 1 ? "word with the pharmacist" : "needs a prescription");
        }
    }
    private static String problem(JsonNode basket) { var p = basket.get("lines").get(0).get("problem"); return p.isNull() ? null : p.asString(); }
    private JsonNode put(WebsiteDesk d, String method, String path, Map<String, Object> body, String basket) throws Exception {
        var ask = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/s/" + d.site.get("address") + "/api" + path)).method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(json.writeValueAsString(body)));
        if (body != null) ask.header("Content-Type", "application/json");
        if (basket != null) ask.header("Basket", basket);
        try (var http = HttpClient.newHttpClient()) {
            return json.readTree(http.send(ask.build(), BodyHandlers.ofString()).body());
        }
    }
}
