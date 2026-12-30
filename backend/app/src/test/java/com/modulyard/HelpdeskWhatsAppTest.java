package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A customer who writes on WhatsApp is helped like everybody else. */
class HelpdeskWhatsAppTest extends IntegrationTest {

    @Autowired JobWorker worker;
    @Autowired JsonMapper json;
    @LocalServerPort int port;

    private void arrives(String address, String id, List<Map<String, Object>> messages, List<Map<String, Object>> failed) {
        assertThat(ConnectionsTest.send(port, address, "k", json.writeValueAsString(Map.of("id", id, "operation", "messages", "messages", messages, "failed", failed)), 0)).isEqualTo(200);
        worker.runWaiting();
        worker.runWaiting();
    }

    private static Map<String, Object> said(String id, String from, String text) { return Map.of("id", id, "from", from, "name", "Rima", "kind", "text", "text", text); }

    private static JsonNode view(Browser owner, String ticket) { return owner.get("/api/m/helpdesk/tickets/" + ticket).ok().body(); }

    @Test
    void aTalkOnWhatsAppBecomesOneTicket() {
        var owner = signUp("Phone help");
        owner.post("/api/connections", Map.of("connector", "fake-whatsapp", "settings", Map.of("account", "a", "key", "k"))).ok();
        var address = owner.get("/api/connections").ok().body().get("connections").get(0).get("incoming").asString();
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Rima Khan", "kind", "PERSON", "phone", "01712-345678"));

        arrives(address, "1", List.of(said("a", "+8801712345678", "Where is my order?")), List.of());
        arrives(address, "2", List.of(said("a", "+8801712345678", "Where is my order?"), Map.of("id", "b", "from", "+8801712345678", "name", "Rima", "kind", "document", "text", "The bill", "file", "77", "fileType", "application/pdf", "fileName", "bill.pdf")), List.of());
        var all = owner.post("/api/records/helpdesk.ticket/find", Map.of()).ok().body().get("rows");
        assertThat(all).hasSize(1);
        var ticket = all.get(0).get("id").asString();
        var values = owner.get("/api/records/helpdesk.ticket/" + ticket).ok().body().get("record").get("values");
        assertThat(values.get("source").asString()).isEqualTo("WHATSAPP");
        assertThat(values.get("requesterPhone").asString()).isEqualTo("+8801712345678");
        assertThat(values.toString()).contains(String.valueOf(customer));
        assertThat(view(owner, ticket).get("messages").findValuesAsString("text")).contains("Where is my order?", "(sent a document) The bill");
        assertThat(owner.get("/api/files/of/helpdesk.ticket/" + ticket).ok().body().findValuesAsString("name")).containsExactly("bill.pdf");

        assertThat(owner.post("/api/m/helpdesk/tickets/" + ticket + "/reply", Map.of("text", "It comes today", "then", "WAITING")).ok().body().get("sentTo").asString()).isEqualTo("+8801712345678");
        worker.runWaiting();
        var calls = owner.get("/api/connections/calls").ok().body();
        assertThat(calls.toString()).contains("\"operation\":\"send\"", "\"status\":\"done\"").doesNotContain("It comes today");
        var answer = everything().sql("SELECT id::text FROM helpdesk.message WHERE text = 'It comes today' AND ticket_id = ?::uuid").param(ticket).query(String.class).single();
        arrives(address, "3", List.of(), List.of(Map.of("reference", "helpdesk answer " + answer, "error", "The customer wrote more than 24 hours ago.")));
        assertThat(view(owner, ticket).get("messages").findValuesAsString("text")).anyMatch(t -> t.contains("did not reach the customer") && t.contains("24 hours"));

        // Another person is another ticket, and one of another company is never found by it.
        arrives(address, "4", List.of(said("c", "+8801812345678", "Hello")), List.of());
        assertThat(owner.post("/api/records/helpdesk.ticket/find", Map.of()).ok().body().get("rows")).hasSize(2);
        assertThat(signUp("Elsewhere").post("/api/records/helpdesk.ticket/find", Map.of()).ok().body().get("rows")).isEmpty();
    }
}
