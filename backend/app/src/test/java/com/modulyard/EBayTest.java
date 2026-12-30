package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EBayTest extends ConnectorKit {

    private static final String ORDERS = "/sell/fulfillment/v1/order", ORDER = """
            {"orderId":"12-34","creationDate":"2026-12-01T10:00:00.000Z","orderFulfillmentStatus":"NOT_STARTED","orderPaymentStatus":"PAID","buyer":{"username":"ann"},"buyerCheckoutNotes":"Ring twice","ebayCollectAndRemitTax":true,
             "cancelStatus":{"cancelState":"NONE_REQUESTED"},"pricingSummary":{"deliveryCost":{"value":"5.00","currency":"USD"},"deliveryDiscount":{"value":"-1.00","currency":"USD"},"total":{"value":"22.00","currency":"USD"}},
             "fulfillmentStartInstructions":[{"shippingStep":{"shipTo":{"fullName":"Ann Bell","contactAddress":{"addressLine1":"1 Main St","city":"Lehi","stateOrProvince":"UT","postalCode":"84043","countryCode":"US"},"primaryPhone":{"phoneNumber":"555"}}}}],
             "lineItems":[{"lineItemId":"L1","sku":"CUP","title":"Cup","quantity":2,"lineItemCost":{"value":"20.00","currency":"USD"},"discountedLineItemCost":{"value":"18.00","currency":"USD"}}]}""";

    @Override protected String connector() { return "ebay"; }
    @Override protected Map<String, String> settings() { return Map.of("clientId", "Shop-PRD-1", "clientSecret", "made-up-secret", "ruName", "Shop-Shop-PRD-abc", Connector.ACCESS, "made-up-access"); }
    @Override protected String operation() { return "orders"; }
    @Override protected Map<String, Object> data() { return Map.of("since", "2026-12-01T00:00:00Z"); }
    @Override protected String answer() { return "{\"orders\":[],\"total\":0}"; }

    @Override
    @Test
    void itSaysWhatItIsAndHidesItsKey() {
        assertThat(it().signIn()).isNotNull();
        assertThat(it().settings().stream().filter(Connector.Setting::secret).map(Connector.Setting::key)).containsExactly("clientSecret");
        assertThat(it().wrongKeys(settings(), true)).isNull();
        assertThat(it().wrongKeys(settings(), false)).contains("production");
    }

    /** eBay takes no reference. What was told already is looked up first, so it is told once. */
    @Override
    @Test
    void theWorkCarriesOurReference() throws Exception {
        var data = Map.<String, Object>of("order", "12-34", "courier", "Royal Mail", "number", "AB 12-3", "lines", List.of(Map.of("line", "L1", "quantity", 2)));
        answersAt(ORDERS + "/12-34", ORDER);
        answersAt(ORDERS + "/12-34/shipping_fulfillment", "");
        assertThat(ask("sent", data, "r")).containsEntry("status", "told");
        assertThat(asked.getLast().body()).contains("\"trackingNumber\":\"AB123\"", "\"shippingCarrierCode\":\"RoyalMail\"", "\"lineItemId\":\"L1\"");
        asked.clear();
        answersAt(ORDERS + "/12-34", ORDER.replace("NOT_STARTED", "FULFILLED"));
        ask("sent", data, "r");
        assertThat(asked).noneMatch(a -> a.method().equals("POST"));
    }

    @Test
    void ordersAreReadAtThePriceThatWasPaid() throws Exception {
        answers(200, "{\"orders\":[" + ORDER + "],\"total\":1}");
        var order = (Map<?, ?>) ((List<?>) ask("orders", data(), "r").get("orders")).getFirst();
        assertThat(order.get("postage")).isEqualTo("4.00");
        assertThat(order.get("address")).isEqualTo("Ann Bell, 1 Main St, 84043, Lehi, UT, US, 555");
        assertThat(order.get("lines")).isEqualTo(List.of(Map.of("line", "L1", "code", "CUP", "title", "Cup", "quantity", 2, "amount", "18.00")));
        assertThat(order.get("taxDone")).isEqualTo(true);
        assertThat(order.get("paid")).isEqualTo(true);
        assertThat(order.get("sent")).isEqualTo(false);
        assertThat(asked.getFirst().path()).contains("lastmodifieddate");
    }

    @Test
    void stockIsSetForTheItemAndItsOffers() throws Exception {
        answers(200, "{\"total\":1,\"inventoryItems\":[{\"sku\":\"CUP\",\"product\":{\"title\":\"Cup\"},\"availability\":{\"shipToLocationAvailability\":{\"quantity\":7}}}]}");
        assertThat(ask("stock", Map.of(), "r").get("items")).isEqualTo(List.of(Map.of("code", "CUP", "title", "Cup", "quantity", 7)));
        answersAt("/sell/inventory/v1/offer?sku=CUP", "{\"offers\":[{\"offerId\":\"1\",\"status\":\"PUBLISHED\"},{\"offerId\":\"2\",\"status\":\"UNPUBLISHED\"}]}");
        answersAt("/sell/inventory/v1/bulk_update_price_quantity", "{\"responses\":[{\"statusCode\":200,\"sku\":\"CUP\"}]}");
        ask("level", Map.of("code", "CUP", "quantity", 4), "r");
        assertThat(asked.getLast().body()).contains("\"offerId\":\"1\"", "\"availableQuantity\":4", "\"quantity\":4").doesNotContain("\"offerId\":\"2\"");
        answersAt("/sell/inventory/v1/bulk_update_price_quantity", "{\"responses\":[{\"statusCode\":400,\"errors\":[{\"message\":\"Too many changes today\"}]}]}");
        assertThatThrownBy(() -> ask("level", Map.of("code", "CUP", "quantity", 4), "r")).isInstanceOf(Connector.Refused.class).hasMessage("Too many changes today");
    }

    @Test
    void signingInUsesTheNameOfTheAddress() throws Exception {
        var here = new HashMap<>(settings());
        here.put(Connector.STAND_IN, address());
        var back = URI.create("https://app.example/back");
        assertThat(it().signIn().start(here, true, "s1", "c", back).toString()).startsWith("https://auth.ebay.com/oauth2/authorize?").contains("redirect_uri=Shop-Shop-PRD-abc", "state=s1", "sell.inventory").doesNotContain("app.example");
        assertThat(it().signIn().start(here, false, "s1", "c", back)).hasHost("auth.sandbox.ebay.com");
        answersAt("/identity/v1/oauth2/token", "{\"access_token\":\"a\",\"refresh_token\":\"b\",\"expires_in\":7200}");
        var tokens = it().signIn().finish(here, true, "code", "v", back);
        assertThat(tokens.access()).isEqualTo("a");
        assertThat(tokens.renewal()).isEqualTo("b");
        assertThat(asked.getLast().headers()).containsEntry("authorization", "Basic " + Base64.getEncoder().encodeToString("Shop-PRD-1:made-up-secret".getBytes(StandardCharsets.UTF_8)));
        assertThat(it().signIn().renew(here, true, "b").access()).isEqualTo("a");
    }
}
