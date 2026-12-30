package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The practice service uses a tool when the question says "use", the tool and its input, and repeats what came back. */
class HelperTest extends IntegrationTest {

    static final String DEPARTMENT = "organisation.department";

    private static String connect(Browser owner, String limit) {
        return owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", limit))).ok().body().get("id").asString();
    }

    private static String last(JsonNode view) {
        assertThat(view.get("error").isNull()).as("%s", view.get("error")).isTrue();
        return view.get("said").get(view.get("said").size() - 1).get("text").asString();
    }

    private static String suggest(String kind, String type, String title, String rest) {
        return "use suggest_change {\"kind\": \"" + kind + "\", \"type\": \"" + type + "\", \"title\": \"" + title + "\", " + rest + "}";
    }

    @Test
    void itLooksThingsUpAsThePersonWhoAsks() {
        var owner = signUp("Helped");
        owner.post("/api/helper/ask", Map.of("text", "Hello")).is(422);
        assertThat(owner.get("/api/helper").ok().body().get("ready").asBoolean()).isFalse();
        owner.post("/api/connections", Map.of("connector", "claude", "settings", Map.of("apiKey", "k", "monthlyLimit", "a lot"))).is(422);
        connect(owner, "5");
        var sales = Fill.add(owner, DEPARTMENT, Map.of("name", "Sales"));
        Fill.add(owner, DEPARTMENT, Map.of("name", "Stores"));

        assertThat(last(Practice.ask(owner, null, "use search {\"text\": \"Sales\"}"))).contains(sales);
        assertThat(last(Practice.ask(owner, null, "use find {\"type\": \"" + DEPARTMENT + "\", \"filters\": [{\"field\": \"name\", \"operator\": \"contains\", \"value\": \"sto\"}]}"))).contains("\"total\":1", "Stores").doesNotContain("Sales");
        assertThat(last(Practice.ask(owner, null, "use add_up {\"type\": \"" + DEPARTMENT + "\", \"measures\": [{\"how\": \"COUNT\"}]}"))).contains("\"2\"");
        assertThat(last(Practice.ask(owner, null, "use read {\"type\": \"" + DEPARTMENT + "\", \"id\": \"" + sales + "\"}"))).contains("\"name\":\"Sales\"");
        assertThat(last(Practice.ask(owner, null, "use find {\"type\": \"" + DEPARTMENT + "\", \"filters\": [{\"field\": \"salary\", \"operator\": \"filled\"}]}"))).contains("no field called salary");
        assertThat(last(Practice.ask(owner, null, "use nothing {}"))).contains("no tool");

        // Somebody without the right cannot use it, and with it sees only what they may see.
        var member = addMember(owner, "Staff");
        member.get("/api/helper").is(403);
        var role = owner.post("/api/roles", Map.of("name", "Asker", "permissions", Map.of("platform.helper.use", "ALL"))).ok().body().get("id").asString();
        var asker = addMember(owner, "Asker");
        assertThat(role).isNotNull();
        assertThat(last(Practice.ask(asker, null, "use find {\"type\": \"" + DEPARTMENT + "\"}"))).contains("permission").doesNotContain("Sales");
        assertThat(last(Practice.ask(asker, null, "use search {\"text\": \"Sales\"}"))).doesNotContain(sales);

        // Conversations are private.
        var talk = owner.get("/api/helper").ok().body().get("talks").get(0).get("id").asString();
        asker.get("/api/helper/talks/" + talk).is(404);
        asker.delete("/api/helper/talks/" + talk).is(404);
        owner.delete("/api/helper/talks/" + talk).ok();
        owner.get("/api/helper/talks/" + talk).is(404);
    }

    @Test
    void nothingChangesBeforeThePersonAcceptsExactlyThat() {
        var owner = signUp("Careful helper");
        connect(owner, "5");
        var view = Practice.ask(owner, null, suggest("CREATE", DEPARTMENT, "Add Repairs", "\"values\": {\"name\": \"Repairs\"}"));
        var talk = view.get("id").asString();
        assertThat(names(owner)).isEmpty();
        var one = view.get("suggestions").get(0);
        assertThat(one.get("lines").get(0).get("after").asString()).isEqualTo("Repairs");
        assertThat(view.get("said").get(1).get("suggestions").get(0).asString()).isEqualTo(one.get("id").asString());

        // What cannot be saved is never shown. Trying it out leaves nothing behind.
        var wrong = Practice.ask(owner, talk, suggest("CREATE", DEPARTMENT, "Add nothing", "\"values\": {}") + "\n" + suggest("CREATE", DEPARTMENT, "Add", "\"values\": {\"name\": \"A\", \"colour\": \"red\"}"));
        assertThat(wrong.get("suggestions")).hasSize(1);
        assertThat(names(owner)).isEmpty();

        var done = owner.post("/api/helper/suggestions/" + one.get("id").asString() + "/accept").ok().body();
        assertThat(names(owner)).containsExactly("Repairs");
        owner.post("/api/helper/suggestions/" + one.get("id").asString() + "/accept").is(409);
        assertThat(names(owner)).containsExactly("Repairs");
        var id = done.get("id").asString();
        assertThat(owner.get("/api/records/" + DEPARTMENT + "/" + id + "/history").ok().body().toString()).contains("accepted a suggestion of the AI helper");

        // Somebody changed the record meanwhile, so what was shown is no longer true.
        var rename = Practice.ask(owner, talk, suggest("CHANGE", DEPARTMENT, "Rename", "\"id\": \"" + id + "\", \"values\": {\"name\": \"Workshop\"}")).get("suggestions").get(1);
        assertThat(rename.get("lines").get(0).get("before").asString()).isEqualTo("Repairs");
        owner.put("/api/records/" + DEPARTMENT + "/" + id, Map.of("version", owner.get("/api/records/" + DEPARTMENT + "/" + id).ok().body().get("record").get("version").asInt(), "values", Map.of("name", "Garage"))).ok();
        owner.post("/api/helper/suggestions/" + rename.get("id").asString() + "/accept").is(409);
        assertThat(names(owner)).containsExactly("Garage");
        owner.post("/api/helper/suggestions/" + rename.get("id").asString() + "/refuse").ok();
        assertThat(Practice.ask(owner, talk, "Thanks").get("suggestions").get(1).get("status").asString()).isEqualTo("REFUSED");

        // Nobody else can accept it, not even another owner.
        var open = Practice.ask(owner, talk, suggest("CHANGE", DEPARTMENT, "Rename", "\"id\": \"" + id + "\", \"values\": {\"name\": \"Workshop\"}")).get("suggestions").get(2).get("id").asString();
        addMember(owner, "Owner").post("/api/helper/suggestions/" + open + "/accept").is(404);
    }

    private static List<String> names(Browser owner) {
        return owner.post("/api/records/" + DEPARTMENT + "/find", Map.of("page", 0, "size", 50)).ok().body().get("rows").findValues("name").stream().map(JsonNode::asString).toList();
    }

    @Test
    void itBuildsAReportThatThePersonKeeps() {
        var owner = signUp("Report by question");
        connect(owner, "5");
        Fill.add(owner, DEPARTMENT, Map.of("name", "Secret name"));
        var use = "use build_report {\"name\": \"Departments each month\", \"definition\": {\"source\": \"" + DEPARTMENT + "\", \"columns\": [\"name\"], \"filters\": [{\"field\": \"name\", \"operator\": \"filled\"}]}}";
        var view = Practice.ask(owner, null, use);
        // It hears how the report looks, not what is in it.
        assertThat(last(view)).contains("\"rows\":1").doesNotContain("Secret name");
        var one = view.get("suggestions").get(0);
        assertThat(one.get("kind").asString()).isEqualTo("REPORT");
        assertThat(one.get("lines").toString()).contains("Departments", "Name filled");
        assertThat(owner.get("/api/saved-reports").ok().body()).isEmpty();
        var done = owner.post("/api/helper/suggestions/" + one.get("id").asString() + "/accept").ok().body();
        assertThat(owner.get("/api/saved-reports/" + done.get("id").asString() + "/made").ok().body().toString()).contains("Secret name");
        assertThat(owner.get("/api/saved-reports").ok().body().get(0).get("shared").asBoolean()).isFalse();

        var wrong = Practice.ask(owner, null, use.replace("[\"name\"]", "[\"salary\"]"));
        assertThat(wrong.get("suggestions")).isEmpty();
        assertThat(wrong.toString()).contains("gone: salary");
        wrong = Practice.ask(owner, null, "use build_report {\"name\": \"Wages\", \"definition\": {\"source\": \"payroll.payslip\", \"columns\": [\"number\"]}}");
        assertThat(wrong.get("suggestions")).isEmpty();
        assertThat(wrong.toString()).contains("private");
    }

    @Test
    void itStopsAtTheMonthlyLimit() {
        var owner = signUp("Thrifty");
        var connection = connect(owner, "0.03");
        Practice.ask(owner, null, "use search {\"text\": \"Anything\"}");
        assertThat(owner.get("/api/helper/cost").ok().body().get("spent").asString()).startsWith("0.02");
        Practice.ask(owner, null, "Hello");
        assertThat(owner.post("/api/helper/ask", Map.of("text", "Hello")).is(422).body().get("detail").asString()).contains("this month");
        owner.delete("/api/connections/" + connection).ok();
        assertThat(owner.get("/api/helper").ok().body().get("ready").asBoolean()).isFalse();
    }
}
