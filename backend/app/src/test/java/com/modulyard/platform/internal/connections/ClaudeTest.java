package com.modulyard.platform.internal.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.connections.Connector;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What goes to Claude and what comes back, with a small server that plays Anthropic. */
class ClaudeTest {

    private final List<JsonNode> asked = new ArrayList<>();
    private final AtomicInteger code = new AtomicInteger(200);
    private final AtomicReference<String> answer = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", e -> {
            var body = e.getRequestBody().readAllBytes();
            if (body.length > 0) asked.add(JsonMapper.shared().readTree(body));
            var out = answer.get().getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().add("Content-Type", "application/json");
            e.sendResponseHeaders(code.get(), out.length);
            e.getResponseBody().write(out);
            e.close();
        });
        server.start();
    }

    @AfterEach
    void stop() { server.stop(0); }

    private Map<String, Object> call(String operation, Map<String, Object> data) throws Exception {
        return new Claude("http://localhost:" + server.getAddress().getPort()).call(new Connector.Call(operation, data, Map.of("apiKey", "test", "monthlyLimit", "5"), true, "r"));
    }

    @Test
    void whatWasSaidComesBackUnchanged() throws Exception {
        answer.set("""
                {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-opus-5-6", "stop_reason": "tool_use", "stop_sequence": null,
                 "content": [{"type": "thinking", "thinking": "", "signature": "abc=="}, {"type": "tool_use", "id": "toolu_1", "name": "find", "input": {"page": 0, "filters": [{"value": 1.5}]}}],
                 "usage": {"input_tokens": 1000, "output_tokens": 100, "cache_creation_input_tokens": 2000, "cache_read_input_tokens": 10000}}""");
        var tools = List.of(Map.<String, Object>of("name", "find", "description", "Finds", "properties", Map.of("page", Map.of("type", "integer")), "required", List.of("page")));
        var question = Map.<String, Object>of("role", "user", "content", List.of(Map.of("type", "text", "text", "Hello")));
        var first = call("talk", Map.of("system", "Help", "tools", tools, "turns", List.of(question)));
        assertThat(first.get("stop")).isEqualTo("tool_use");
        // 1,000 at 4 dollars a million, 2,000 at 5, 10,000 at 0.20 and 100 at 20
        assertThat((BigDecimal) first.get("cost")).isEqualByComparingTo("0.018");
        var sent = asked.getFirst();
        assertThat(sent.get("model").asString()).isEqualTo("claude-opus-5-6");
        assertThat(sent.get("fallbacks").asString()).isEqualTo("default");
        assertThat(sent.at("/tools/0/input_schema/required/0").asString()).isEqualTo("page");
        assertThat(sent.at("/tools/0/input_schema/properties/page/type").asString()).isEqualTo("integer");

        var result = Map.<String, Object>of("role", "user", "content", List.of(Map.of("type", "tool_result", "tool_use_id", "toolu_1", "content", "Nothing", "is_error", true)));
        call("talk", Map.of("system", "Help", "tools", tools, "turns", List.of(question, first.get("turn"), result)));
        var turns = asked.get(1).get("messages");
        assertThat(turns).hasSize(3);
        assertThat(turns.get(0)).isEqualTo(sent.get("messages").get(0));
        assertThat(turns.get(1).get("content")).isEqualTo(JsonMapper.shared().readTree(answer.get()).get("content"));
        assertThat(turns.get(2).at("/content/0/is_error").asBoolean()).isTrue();
        assertThat(asked.get(1).get("tools")).isEqualTo(sent.get("tools"));
    }

    @Test
    void aWrongKeyIsSaidPlainly() {
        code.set(401);
        answer.set("{\"type\": \"error\", \"error\": {\"type\": \"authentication_error\", \"message\": \"invalid x-api-key\"}}");
        assertThatThrownBy(() -> call(Connector.TEST, Map.of())).isInstanceOf(Connector.KeyRefused.class).hasMessageContaining("not accepted");
    }
}
