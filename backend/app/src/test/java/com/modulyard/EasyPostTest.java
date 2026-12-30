package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.Signatures;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EasyPostTest extends ConnectorKit {

    private static final String BOUGHT = """
            {"id":"shp_1","tracking_code":"EZ1","selected_rate":{"carrier":"USPS","service":"Priority","rate":"7.58","currency":"USD"},
             "postage_label":{"label_url":"https://files.example/labels/1.png"},"tracker":{"status":"out_for_delivery","public_url":"https://track.easypost.com/abc"}}""";

    @Override protected String connector() { return "easypost"; }
    @Override protected Map<String, String> settings() {
        return Map.of("apiKey", "EZTKmade-up-key", "webhookSecret", "made-up-secret", "fromName", "Shop", "fromStreet", "1 Main St", "fromTown", "Lehi", "fromRegion", "UT", "fromPostcode", "84043", "fromCountry", "US", "fromPhone", "5555555555");
    }
    @Override protected String operation() { return "rates"; }
    @Override protected Map<String, Object> data() {
        return Map.of("to", Map.of("name", "Ann", "street", "179 N Harbor Dr", "town", "Redondo Beach", "region", "CA", "postcode", "90277", "country", "US"), "weight", "1.5", "length", "20", "width", "10", "height", "5");
    }
    @Override protected String answer() {
        return "{\"id\":\"shp_1\",\"rates\":[{\"id\":\"rate_1\",\"carrier\":\"USPS\",\"service\":\"Priority\",\"rate\":\"7.58\",\"currency\":\"USD\",\"delivery_days\":2},{\"id\":\"rate_2\",\"carrier\":\"UPS\",\"service\":\"Ground\",\"rate\":\"9.10\",\"currency\":\"USD\",\"delivery_days\":null}],\"messages\":[{\"carrier\":\"DHL\",\"message\":\"Too far\"}]}";
    }

    @Test
    void pricesOfEveryCourierAreRead() throws Exception {
        var said = ask("rates", data(), "r");
        assertThat(said).containsEntry("shipment", "shp_1").containsEntry("notes", List.of("DHL: Too far"));
        assertThat((List<?>) said.get("rates")).hasSize(2).first().isEqualTo(Map.of("id", "rate_1", "courier", "USPS", "service", "Priority", "price", "7.58", "currency", "USD", "days", 2));
        assertThat(asked).singleElement().satisfies(a -> {
            assertThat(a.path()).isEqualTo("/v2/shipments");
            assertThat(a.headers()).containsEntry("authorization", "Basic " + Base64.getEncoder().encodeToString("EZTKmade-up-key:".getBytes(StandardCharsets.UTF_8)));
            // Ounces and inches, rounded up, so that the label is never too small for the parcel.
            assertThat(a.body()).contains("\"weight\":\"53.0\"", "\"length\":\"7.9\"", "\"zip\":\"90277\"", "\"company\":\"Shop\"");
        });
        assertThatThrownBy(() -> ask("rates", Map.of("weight", "0"), "r")).isInstanceOf(Connector.Refused.class).hasMessageContaining("weight");
    }

    @Test
    void aLabelIsBoughtOnce() throws Exception {
        answersAt("/v2/shipments/shp_1/buy", BOUGHT);
        answersAt("/labels/1.png", "picture");
        var book = Map.<String, Object>of("shipment", "shp_1", "rate", "rate_1");
        assertThat(ask("book", book, "b")).containsEntry("number", "EZ1").containsEntry("price", "7.58").containsEntry("link", "https://track.easypost.com/abc").containsEntry("label", Base64.getEncoder().encodeToString("picture".getBytes(StandardCharsets.UTF_8)));
        assertThat(asked).anyMatch(a -> a.path().endsWith("/buy") && a.body().equals("{\"rate\":{\"id\":\"rate_1\"}}"));
        // The key stays between us and the service, also when the label lies on another server.
        assertThat(asked).filteredOn(a -> a.path().startsWith("/labels")).singleElement().satisfies(a -> assertThat(a.headers()).doesNotContainKey("authorization"));
        asked.clear();
        answersAt("/v2/shipments/shp_1", BOUGHT);
        assertThat(ask("book", book, "b")).containsEntry("number", "EZ1");
        assertThat(asked).noneMatch(a -> a.method().equals("POST"));
        assertThat(ask("look", book, "l")).isEqualTo(Map.of("state", "ON_WAY", "text", "Out for delivery"));
        assertThatThrownBy(() -> ask("book", Map.of("shipment", "shp_1/../x", "rate", "r"), "b")).isInstanceOf(Connector.Refused.class);
    }

    @Test
    void aNoIsExplained() {
        answers(422, "{\"error\":{\"code\":\"ADDRESS.VERIFY.FAILURE\",\"message\":\"Address not found\",\"errors\":[{\"field\":\"street1\",\"message\":\"House number is missing\"}]}}");
        assertThatThrownBy(() -> ask("rates", data(), "x")).isInstanceOf(Connector.Refused.class).hasMessage("Address not found. House number is missing");
        assertThat(it().wrongKeys(Map.of("apiKey", "EZAKx"), false)).contains("production");
        assertThat(it().wrongSettings(Map.of("fromCountry", "England"))).containsKey("fromCountry");
    }

    @Test
    void onlySignedMessagesAreRead() {
        var body = "{\"id\":\"evt_1\",\"description\":\"tracker.updated\",\"result\":{\"shipment_id\":\"shp_1\",\"status\":\"delivered\"}}".getBytes(StandardCharsets.UTF_8);
        var good = "hmac-sha256-hex=" + HexFormat.of().formatHex(Signatures.hmacSha256("made-up-secret", body));
        var message = it().read(new Connector.Incoming(Map.of("x-hmac-signature", good), body, settings(), false));
        assertThat(message.id()).isEqualTo("evt_1");
        assertThat(message.data()).isEqualTo(Map.of("shipment", "shp_1", "state", "DONE", "text", "Delivered"));
        for (var bad : List.of("hmac-sha256-hex=00", "", good.substring(0, good.length() - 2) + "00"))
            assertThatThrownBy(() -> it().read(new Connector.Incoming(Map.of("x-hmac-signature", bad), body, settings(), false))).isInstanceOf(Connector.Refused.class);
        assertThatThrownBy(() -> it().read(new Connector.Incoming(Map.of("x-hmac-signature", good), body, Map.of("apiKey", "EZTKx"), false))).isInstanceOf(Connector.Refused.class);
    }
}
