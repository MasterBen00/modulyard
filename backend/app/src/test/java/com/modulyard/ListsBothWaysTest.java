package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Lists with lines, lists whose items disappear, and lists that go out. */
class ListsBothWaysTest extends IntegrationTest {

    private static final String DEPARTMENT = "organisation.department";
    @Autowired JobWorker worker;
    @TempDir Path folder;
    private final AtomicReference<String> content = new AtomicReference<>("");
    private HttpServer server;

    @BeforeEach
    void open() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/list", e -> {
            var body = content.get().getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200, body.length == 0 ? -1 : body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        server.start();
    }

    @AfterEach
    void close() { server.stop(0); }

    private String connect(Browser owner, Map<String, String> more) {
        var settings = new HashMap<>(Map.of("address", "http://127.0.0.1:" + server.getAddress().getPort() + "/list", "number", "Code"));
        settings.putAll(more);
        return owner.post("/api/connections", Map.of("connector", "web-list", "settings", settings)).ok().body().get("id").asString();
    }

    private static Map<String, Object> rule(String field, String from) { return Map.of("field", field, "from", from); }

    private static String sync(Browser owner, String connection, Map<String, Object> setup) {
        return "/api/connections/syncs/" + owner.post("/api/connections/" + connection + "/syncs", setup).ok().body().get("id").asString();
    }

    private JsonNode run(Browser owner, String sync) {
        owner.post(sync + "/run").ok();
        worker.runWaiting();
        return owner.get(sync).ok().body().get("runs").get(0);
    }

    private static List<String> names(Browser who, String type) {
        return who.post("/api/records/" + type + "/find", Map.of("size", 100)).ok().body().get("rows").valueStream().map(r -> r.get("values").get("name").asString()).toList();
    }

    @Test
    void rowsWithTheSameNumberBecomeLinesOfOneOrder() {
        var owner = signUp("Order lines");
        var desk = new SalesDesk(owner, Map.of("name", "Big Buyer"));
        content.set("Code,Buyer,What,Many,Price\nA1,Big Buyer,Red paint,2,10\n,,Brush,5,3.50\nA2,Big Buyer,Ladder,1,80\n");
        var id = connect(owner, Map.of("together", "yes"));
        assertThat(owner.get("/api/connections/" + id + "/lists/rows").ok().body().findValuesAsString("name")).contains("Buyer", "rows[].What", "rows[].Many").doesNotContain("rows[]");
        var setup = new HashMap<String, Object>(Map.of("feed", "rows", "recordType", SalesDesk.ORDER, "mapping", List.of(rule("contactId", "Buyer"), rule("reference", "Code"),
                rule("lines.description", "What"), rule("lines.price", "rows[].Price"))));
        // A plain value is the same for every line, so at least one has to come from the list inside.
        setup.put("mapping", List.of(rule("contactId", "Buyer"), rule("lines.description", "What")));
        owner.post("/api/connections/" + id + "/preview", setup).is(422);
        setup.put("mapping", List.of(rule("contactId", "Buyer"), rule("reference", "rows[].What")));
        owner.post("/api/connections/" + id + "/preview", setup).is(422);
        setup.put("mapping", List.of(rule("contactId", "Buyer"), rule("reference", "Code"), rule("lines.description", "rows[].What"), rule("lines.quantity", "rows[].Many"), rule("lines.price", "rows[].Price")));
        var tried = owner.post("/api/connections/" + id + "/preview", setup).ok().body();
        assertThat(tried.get(0).get("problem").isNull()).as(tried.toString()).isTrue();
        assertThat(tried.get(0).get("values").toString()).contains("2 lines");

        var sync = sync(owner, id, setup);
        assertThat(run(owner, sync).get("added").asInt()).isEqualTo(2);
        var order = desk.find(SalesDesk.ORDER, "reference", "A1").getFirst();
        var lines = desk.get(SalesDesk.ORDER, order).get("lines");
        assertThat(lines.findValuesAsString("description")).containsExactly("Red paint", "Brush");
        assertThat(Books.number(lines.get(1).get("quantity"))).isEqualByComparingTo("5");
        assertThat(run(owner, sync).get("same").asInt()).isEqualTo(2);

        // One line changes there and one is new. The first keeps its place and its id.
        content.set("Code,Buyer,What,Many,Price\nA1,Big Buyer,Red paint,4,10\n,,Brush,5,3.50\n,,Tape,1,2\nA2,Big Buyer,Ladder,1,80\n");
        var second = run(owner, sync);
        assertThat(List.of(second.get("changed").asInt(), second.get("same").asInt())).containsExactly(1, 1);
        var now = desk.get(SalesDesk.ORDER, order).get("lines");
        assertThat(now.findValuesAsString("description")).containsExactly("Red paint", "Brush", "Tape");
        assertThat(now.get(0).get("id")).isEqualTo(lines.get(0).get("id"));
        assertThat(Books.number(now.get(0).get("quantity"))).isEqualByComparingTo("4");

        // Changed here too: ours stays, and the page of the list says so.
        desk.edit(SalesDesk.ORDER, order, Map.of(), Map.of(1, Map.of("price", 4))).ok();
        content.set("Code,Buyer,What,Many,Price\nA1,Big Buyer,Red paint,9,10\nA2,Big Buyer,Ladder,1,80\n");
        run(owner, sync);
        var item = owner.get(sync).ok().body().get("items").get(0);
        assertThat(item.get("kept").toString()).contains("lines");
        assertThat(desk.get(SalesDesk.ORDER, order).get("lines")).hasSize(3);
        owner.post(sync + "/items/" + item.get("id").asString() + "/theirs").ok();
        assertThat(desk.get(SalesDesk.ORDER, order).get("lines")).hasSize(1);
    }

    @Test
    void whatIsNoLongerInTheListIsArchivedAndComesBack() {
        var owner = signUp("Gone");
        content.set("Code,Title\n1,North\n2,South\n3,West\n");
        var setup = new HashMap<String, Object>(Map.of("feed", "rows", "recordType", DEPARTMENT, "mapping", List.of(rule("name", "Title")), "gone", "destroy"));
        var id = connect(owner, Map.of());
        owner.post("/api/connections/" + id + "/syncs", setup).is(422);
        setup.put("gone", "archive");
        var sync = sync(owner, id, setup);
        run(owner, sync);
        content.set("Code,Title\n1,North\n3,West\n");
        assertThat(run(owner, sync).get("gone").asInt()).isEqualTo(1);
        assertThat(names(owner, DEPARTMENT)).contains("North", "West").doesNotContain("South");
        assertThat(run(owner, sync).get("gone").asInt()).isZero();

        // An empty file never clears everything.
        content.set("Code,Title\n");
        var broken = run(owner, sync);
        assertThat(broken.get("status").asString()).isEqualTo("failed");
        assertThat(broken.get("error").asString()).contains("nothing was archived");
        assertThat(names(owner, DEPARTMENT)).contains("North", "West");

        content.set("Code,Title\n1,North\n2,South\n3,West\n");
        assertThat(run(owner, sync).get("changed").asInt()).isEqualTo(1);
        assertThat(names(owner, DEPARTMENT)).contains("South");

        // Without it, records stay.
        setup.put("gone", "keep");
        setup.put("version", owner.get(sync).ok().body().get("sync").get("version").asInt());
        owner.put(sync, setup).ok();
        content.set("Code,Title\n1,North\n");
        run(owner, sync);
        assertThat(names(owner, DEPARTMENT)).contains("South", "West");
    }

    @Test
    void aListGoesOutAtASecretAddress() {
        var owner = signUp("Lists out");
        var desk = new SalesDesk(owner, Map.of("name", "=Big Buyer"));
        var order = desk.draft(SalesDesk.ORDER, Map.of("reference", "R-1"), List.of(SalesDesk.work("Paint", 10, "quantity", 2)));
        desk.draft(SalesDesk.ORDER, Map.of("reference", "R-2"), List.of(SalesDesk.work("Brush", 3)));
        var setup = new HashMap<String, Object>(Map.of("title", "Orders", "recordType", SalesDesk.ORDER, "fields", List.of("reference", "contactId", "lines"), "format", "json", "place", "address",
                "query", Map.of("filters", List.of(Map.of("field", "reference", "operator", "is", "value", "R-1")))));
        addMember(owner, "Staff").post("/api/connections/lists-out", setup).is(403);
        owner.post("/api/connections/lists-out", setup).ok();
        var address = path(owner, 0);
        var out = new Browser().get(address).ok().body().get("data");
        assertThat(out).hasSize(1);
        assertThat(out.get(0).get("id").asString()).isEqualTo(order);
        assertThat(out.get(0).get("contactId").get("name").asString()).isEqualTo("=Big Buyer");
        assertThat(out.get(0).get("lines").get(0).get("description").asString()).isEqualTo("Paint");
        assertThat(owner.get("/api/connections/lists-out").ok().body().get(0).get("lastRows").asInt()).isEqualTo(1);

        setup.put("format", "csv");
        owner.post("/api/connections/lists-out", setup).is(422);
        setup.put("fields", List.of("reference", "contactId"));
        owner.post("/api/connections/lists-out", setup).ok();
        var csv = new String(new Browser().download("GET", path(owner, 1), null).body(), StandardCharsets.UTF_8);
        assertThat(csv).contains("Id,Customer's order number,Customer").contains(order).contains("'=Big Buyer").doesNotContain("R-2");

        // A new address stops the old one, and a stopped list has none.
        var id = owner.get("/api/connections/lists-out").ok().body().get(0).get("id").asString();
        owner.post("/api/connections/lists-out/" + id + "/address").ok();
        new Browser().get(address).is(404);
        var second = path(owner, 0);
        new Browser().get(second).ok();
        signUp("Somebody else").delete("/api/connections/lists-out/" + id).is(404);
        owner.delete("/api/connections/lists-out/" + id).ok();
        new Browser().get(second).is(404);
        new Browser().get("/api/open/lists/abc").is(404);
    }

    private static String path(Browser owner, int n) {
        var address = owner.get("/api/connections/lists-out").ok().body().get(n).get("address").asString();
        return address.substring(address.indexOf("/api/"));
    }

    @Test
    void aListIsPutOnTheFileServerInTime() throws Exception {
        var owner = signUp("Files out");
        Fill.add(owner, DEPARTMENT, Map.of("name", "North"));
        var setup = Map.of("title", "Departments", "recordType", DEPARTMENT, "fields", List.of("name"), "format", "csv", "place", "files", "fileName", "departments.csv", "everyMinutes", 60);
        owner.post("/api/connections/lists-out", setup).is(422);
        try (var box = new SftpBox(folder)) {
            owner.post("/api/connections", Map.of("connector", "sftp", "live", true, "settings", box.settings())).ok();
            var id = owner.post("/api/connections/lists-out", setup).ok().body().get("id").asString();
            worker.runWaiting();
            assertThat(Files.readString(folder.resolve("out/departments.csv"))).contains("North");
            Fill.add(owner, DEPARTMENT, Map.of("name", "South"));
            owner.post("/api/connections/lists-out/" + id + "/now").ok();
            worker.runWaiting();
            assertThat(Files.readString(folder.resolve("out/departments.csv"))).contains("South");
        }
    }
}
