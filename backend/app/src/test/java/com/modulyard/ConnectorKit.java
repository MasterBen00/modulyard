package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.modulyard.platform.connections.Connector;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The rules that every connector must keep, checked against a stand-in on this computer. Extend it, say which connector and
 * what to ask, and add tests of your own. The connector takes its address from {@link Connector#STAND_IN} when it is given.
 */
abstract class ConnectorKit extends IntegrationTest {

    /** What came to the stand-in. */
    protected record Asked(String method, String path, Map<String, String> headers, String body) {}

    @Autowired private List<Connector> connectors;
    protected final List<Asked> asked = Collections.synchronizedList(new ArrayList<>());
    private HttpServer standIn;
    private volatile int code = 200;
    private volatile String says = "";
    private final Map<String, String> pages = Collections.synchronizedMap(new java.util.LinkedHashMap<>());

    protected abstract String connector();
    /** Everything it needs, with made-up keys. */
    protected abstract Map<String, String> settings();
    protected abstract String operation();
    protected abstract Map<String, Object> data();
    /** What the service says when all is well. */
    protected abstract String answer();

    @BeforeEach
    void start() throws Exception {
        standIn = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        standIn.createContext("/", e -> {
            var headers = new HashMap<String, String>();
            e.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(java.util.Locale.ROOT), values.getFirst()));
            asked.add(new Asked(e.getRequestMethod(), e.getRequestURI().toString(), headers, new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            var here = pages.entrySet().stream().filter(p -> code == 200 && e.getRequestURI().toString().startsWith(p.getKey())).map(Map.Entry::getValue).findFirst().orElse(says);
            var body = here.getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
            if (body.length > 0) e.getResponseBody().write(body);
            e.close();
        });
        standIn.start();
        answers(200, answer());
    }

    @AfterEach
    void stop() { standIn.stop(0); }

    protected final void answers(int code, String body) {
        this.code = code;
        this.says = body;
    }

    /** What only addresses that start with this say, while all is well. */
    protected final void answersAt(String path, String body) { pages.put(path, body); }

    /** Where the stand-in is, for a sign-in. */
    protected final String address() { return "http://127.0.0.1:" + standIn.getAddress().getPort(); }

    protected final Connector it() { return connectors.stream().filter(c -> c.key().equals(connector())).findFirst().orElseThrow(() -> new AssertionError("No connector has the key " + connector())); }

    protected final Map<String, Object> ask(String operation, Map<String, Object> data, String reference) throws Exception {
        var settings = new HashMap<>(settings());
        settings.put(Connector.STAND_IN, address());
        return it().call(new Connector.Call(operation, data, settings, false, reference));
    }

    private Throwable problem(int code) {
        answers(code, "{\"error\":\"" + String.join(" ", settings().values()) + "\"}");
        return catchThrowable(() -> ask(operation(), data(), "again-1"));
    }

    @Test
    void itSaysWhatItIsAndHidesItsKey() {
        var it = it();
        assertThat(connectors.stream().filter(c -> c.key().equals(it.key()))).hasSize(1);
        assertThat(it.key()).matches("[a-z][a-z0-9-]*");
        assertThat(it.title()).isNotBlank();
        assertThat(it.settings().stream().map(Connector.Setting::key)).doesNotHaveDuplicates().doesNotContain(Connector.STAND_IN, Connector.ACCESS).containsAll(settings().keySet());
        assertThat(it.signIn() != null || it.settings().stream().anyMatch(Connector.Setting::secret)).as("a key that is marked as secret, or a sign-in").isTrue();
        assertThat(it.wrongSettings(settings())).isEmpty();
        assertThat(it.wrongKeys(settings(), false)).isNull();
    }

    @Test
    void theTestOnlyLooks() throws Exception {
        ask(Connector.TEST, Map.of(), "look-1");
        assertThat(asked).isNotEmpty().allMatch(a -> a.method().equals("GET") || a.method().equals("HEAD"));
    }

    @Test
    void theWorkCarriesOurReference() throws Exception {
        assertThat(ask(operation(), data(), "our-reference-1")).isNotNull();
        assertThat(asked).as("the reference, so that a repeated call is done once").anyMatch(a -> (a.path() + a.headers() + a.body()).contains("our-reference-1"));
        assertThat(asked).as("secrets do not belong in an address, which many logs keep").noneMatch(a -> secrets().anyMatch(a.path()::contains));
    }

    @Test
    void problemsAreToldApart() {
        assertThat(problem(401)).as("a key that is not accepted").isInstanceOf(Connector.KeyRefused.class);
        assertThat(problem(400)).as("a clear no").isInstanceOf(Connector.Refused.class).isNotInstanceOf(Connector.KeyRefused.class);
        for (int code : new int[] {429, 500, 503}) assertThat(problem(code)).as("trying again can help after " + code).isNotNull().isNotInstanceOf(Connector.Refused.class);
        for (int code : new int[] {400, 401, 500}) {
            var message = String.valueOf(problem(code).getMessage());
            assertThat(secrets().noneMatch(message::contains)).as("a secret in the message: " + message).isTrue();
        }
        assertThat(catchThrowable(() -> ask("something it never heard of", Map.of(), "odd-1"))).isInstanceOf(Connector.Refused.class);
    }

    private java.util.stream.Stream<String> secrets() { return it().settings().stream().filter(Connector.Setting::secret).map(s -> settings().get(s.key())).filter(java.util.Objects::nonNull); }
}
