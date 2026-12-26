package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The page of the client in the module "projects.project". */
class ProjectClientTest extends IntegrationTest {

    private static final String TASK = "projects.task";

    @Test
    void theClientSeesOnlyWhatWasChosenAndCanApproveIt() {
        var p = new ProjectsDesk(signUp("Client page"));
        var project = p.project("New shop", Map.of());
        var secret = p.task(project, "Talk about the price", Map.of("description", "They pay late"));
        var shown = p.task(project, "Front page", Map.of("clientSees", true, "clientText", "The first look", "description", "Internal words"));
        p.act(TASK, shown, "ask_client").is(409);
        var url = p.owner.post("/api/projects/" + project + "/client", Map.of("email", false)).ok().body().get("url").asString();
        var path = "/api/open/projects/" + url.substring(url.lastIndexOf('/') + 1);
        // Asking again keeps the address the client has.
        assertThat(p.owner.post("/api/projects/" + project + "/client", Map.of("email", false)).ok().body().get("url").asString()).isEqualTo(url);

        var open = p.owner.upload("/api/files/of/" + TASK + "/" + shown, "look.txt", "A look".getBytes(StandardCharsets.UTF_8)).ok().body().get("id").asString();
        var kept = p.owner.upload("/api/files/of/" + TASK + "/" + shown, "costs.txt", "Costs".getBytes(StandardCharsets.UTF_8)).ok().body().get("id").asString();
        var other = p.owner.upload("/api/files/of/" + TASK + "/" + secret, "other.txt", "Other".getBytes(StandardCharsets.UTF_8)).ok().body().get("id").asString();
        p.owner.put("/api/projects/tasks/" + shown + "/client-files", Map.of("ids", List.of(open, other))).ok();

        var guest = new Browser();
        var page = guest.get(path).ok().body();
        assertThat(page.get("tasks")).hasSize(1);
        assertThat(page.toString()).contains("The first look", "look.txt").doesNotContain("Internal words", "costs.txt", "other.txt", "They pay late");
        assertThat(new String(guest.download("GET", path + "/files/" + open, null).body(), StandardCharsets.UTF_8)).isEqualTo("A look");
        guest.get(path + "/files/" + kept).is(404);
        guest.get(path + "/files/" + other).is(404);

        guest.post(path + "/tasks/" + shown, Map.of("name", "Ann", "yes", true)).is(409);
        p.act(TASK, shown, "ask_client").ok();
        guest.post(path + "/tasks/" + secret, Map.of("name", "Ann", "yes", true)).is(404);
        guest.post(path + "/tasks/" + shown, Map.of("name", "Ann", "yes", false)).is(422);
        guest.post(path + "/tasks/" + shown, Map.of("name", "Ann", "yes", false, "note", "Make it blue")).ok();
        assertThat(p.get(TASK, shown).get("clientAnswer").asString()).isEqualTo("CHANGES");
        p.act(TASK, shown, "ask_client").ok();
        assertThat(p.get(TASK, shown).get("clientNote").isNull()).isTrue();
        guest.post(path + "/tasks/" + shown, Map.of("name", "Ann", "yes", true)).ok();
        guest.post(path + "/tasks/" + shown, Map.of("name", "Ben", "yes", false, "note", "No")).is(409);
        assertThat(p.get(TASK, shown).get("clientAnswer").asString()).isEqualTo("YES");

        // Taken away, or closed: nothing is left to see.
        ProjectsDesk.change(p.owner, TASK, shown, Map.of("clientSees", false)).ok();
        assertThat(guest.get(path).ok().body().get("tasks")).isEmpty();
        guest.get(path + "/files/" + open).is(404);
        p.owner.delete("/api/projects/" + project + "/client").ok();
        guest.get(path).is(404);
    }

    @Test
    void onlyPeopleWhoChangeTheProjectOpenItsPage() {
        var p = new ProjectsDesk(signUp("Client rights"));
        var project = p.project("Shop", Map.of());
        var staff = addMember(p.owner, "Staff");
        staff.post("/api/projects/" + project + "/client", Map.of("email", false)).is(403);
        staff.get("/api/projects/" + project + "/client").is(403);
        // This client has no email address.
        p.owner.post("/api/projects/" + project + "/client", Map.of("email", true)).is(409);
    }
}
