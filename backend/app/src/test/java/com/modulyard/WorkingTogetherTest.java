package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class WorkingTogetherTest extends IntegrationTest {

    private static final String BRANCHES = "/api/records/organisation.branch";
    private static final byte[] PDF = "%PDF-1.7 test".getBytes(StandardCharsets.UTF_8);

    @Autowired JobWorker worker;
    @Autowired Numbers numbers;
    @Autowired TransactionTemplate transaction;

    private static String branch(Browser browser, String name) {
        return browser.post(BRANCHES, Map.of("name", name)).ok().body().get("id").asString();
    }

    @Test
    void aMentionTellsThePersonOnce() {
        var owner = signUp("Chatty");
        var staff = addMember(owner, "Manager");
        var id = branch(owner, "Main");
        owner.post(BRANCHES + "/" + id + "/comments", Map.of("text", "Please check", "mentions", List.of(staff.me().get("userId").asString()))).ok();
        assertThat(staff.get("/api/notifications").ok().body().get("unread").asInt()).isEqualTo(1);
        assertThat(owner.get("/api/notifications").ok().body().get("unread").asInt()).isZero();
        staff.post(BRANCHES + "/" + id + "/comments", Map.of("text", "Done")).ok();
        assertThat(owner.get("/api/notifications").ok().body().get("latest").get(0).get("text").asString()).contains("commented on something you follow");
        staff.post("/api/notifications/read").ok();
        assertThat(staff.get("/api/notifications").ok().body().get("unread").asInt()).isZero();
        var comment = owner.get(BRANCHES + "/" + id + "/comments").ok().body().get(1).get("id").asString();
        staff.delete("/api/comments/" + comment).is(404);
        owner.delete("/api/comments/" + comment).ok();
    }

    @Test
    void tasksReachThePersonTheyAreGivenTo() {
        var owner = signUp("Busy");
        var staff = addMember(owner, "Manager");
        var id = branch(owner, "Main");
        owner.post(BRANCHES + "/" + id + "/tasks", Map.of("title", "Count the chairs", "assigneeId", staff.me().get("userId").asString(), "dueOn", "2099-01-01")).ok();
        owner.post(BRANCHES + "/" + id + "/tasks", Map.of("title", "X", "assigneeId", UUID.randomUUID())).is(422);
        var task = staff.get("/api/my-tasks").ok().body().get(0);
        assertThat(task.get("title").asString()).isEqualTo("Count the chairs");
        staff.put("/api/tasks/" + task.get("id").asString(), Map.of("done", true)).ok();
        assertThat(staff.get("/api/my-tasks").ok().body()).isEmpty();
    }

    @Test
    void filesFollowTheRecordsPermissions() {
        var owner = signUp("Filing");
        var files = "/api/files/of/organisation.branch/" + branch(owner, "Main");
        var id = owner.upload(files, "plan.pdf", PDF).ok().body().get("id").asString();
        owner.upload(files, "run.exe", PDF).is(422);
        owner.upload(files, "fake.png", PDF).is(422);
        var opened = owner.download("GET", "/api/files/" + id, null);
        assertThat(opened.body()).isEqualTo(PDF);
        assertThat(opened.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
        assertThat(opened.headers().firstValue("X-Content-Type-Options")).contains("nosniff");

        owner.post("/api/roles", Map.of("name", "Own only", "permissions", Map.of("organisation.branch.view", "OWN"))).ok();
        var limited = addMember(owner, "Own only");
        limited.get("/api/files/" + id).is(404);
        limited.upload(files, "plan.pdf", PDF).is(403);
        signUp("Elsewhere").get("/api/files/" + id).is(404);

        owner.delete("/api/files/" + id).ok();
        owner.get("/api/files/" + id).is(404);
    }

    @Test
    void anImportAddsGoodRowsExplainsBadOnesAndCanBeUndone() {
        var owner = signUp("Importer");
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Area", "kind", "DECIMAL")).ok();
        var csv = "\uFEFFName,AREA,Ignored\nUttara,120,x\nBad,lots,x\n,5,x\n\"Gulshan, 2\",80.5,x\n";
        var uploaded = owner.upload("/api/imports/organisation.branch", "branches.csv", csv.getBytes(StandardCharsets.UTF_8)).ok().body();
        assertThat(uploaded.get("suggested").toString()).isEqualTo("{\"0\":\"name\",\"1\":\"custom.area\"}");
        var run = "/api/imports/run/" + uploaded.get("id").asString();
        owner.post(run + "/start", Map.of("mapping", uploaded.get("suggested"))).ok();
        owner.post(run + "/start", Map.of("mapping", uploaded.get("suggested"))).is(409);
        worker.runWaiting();

        var status = owner.get(run).ok().body();
        assertThat(status.get("status").asString()).isEqualTo("done");
        assertThat(status.get("added").asInt()).isEqualTo(2);
        assertThat(new String(owner.download("GET", run + "/problems.csv", null).body(), StandardCharsets.UTF_8))
                .contains("Bad,lots,x,Area: Enter a number.").contains(",5,x,Name: Fill this in.");
        signUp("Nosy").get(run).is(404);

        assertThat(owner.post(run + "/undo").ok().body().get("kept").asInt()).isZero();
        assertThat(owner.post(BRANCHES + "/find", Map.of()).ok().body().get("total").asInt()).isZero();
        owner.post(run + "/undo").is(409);
    }

    /** The database goes away in the middle, as it does when a server restarts. */
    @Test
    void aLargeImportThatIsCutOffGoesOnWhereItStopped() throws Exception {
        var owner = signUp("Large import");
        int rows = 5000;
        var csv = new StringBuilder("Name,Kind,Email\n");
        for (int i = 0; i < rows; i++) csv.append(i % 1000 == 7 ? "" : "Contact " + i).append(",Person,imported").append(i).append("@example.test\n");
        var uploaded = owner.upload("/api/imports/contacts.contact", "contacts.csv", csv.toString().getBytes(StandardCharsets.UTF_8)).ok().body();
        var run = "/api/imports/run/" + uploaded.get("id").asString();
        owner.post(run + "/start", Map.of("mapping", uploaded.get("suggested"))).ok();
        var next = "SELECT next_row FROM platform.import_run WHERE id = ?::uuid";
        var id = uploaded.get("id").asString();
        for (int cut = 1; cut <= 3; cut++) {
            int until = cut * 1000;
            var working = Thread.ofPlatform().start(worker::runWaiting);
            while (working.isAlive() && everything().sql(next).param(id).query(Integer.class).single() < until) Thread.sleep(5);
            everything().sql("SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity WHERE pid <> pg_backend_pid() AND datname = current_database() AND usename <> current_user AND backend_type = 'client backend'").query(Integer.class).single();
            working.join();
            assertThat(everything().sql(next).param(id).query(Integer.class).single()).isBetween(until, rows - 1);
            everything().sql("UPDATE platform.job SET run_at = now() WHERE company_id = ?::uuid AND status = 'waiting'").param(owner.companyId().toString()).update();
        }
        worker.runWaiting();
        var status = owner.get(run).ok().body();
        assertThat(status.get("status").asString()).isEqualTo("done");
        assertThat(status.get("added").asInt()).as(status.toString().substring(0, Math.min(600, status.toString().length()))).isEqualTo(rows - 5);
        // Nobody twice, and nobody forgotten.
        var kept = everything().sql("SELECT count(*)::int || ' ' || count(DISTINCT email)::int FROM contacts.contact WHERE company_id = ?::uuid AND email LIKE 'imported%'").param(owner.companyId().toString()).query(String.class).single();
        assertThat(kept).isEqualTo((rows - 5) + " " + (rows - 5));
    }

    @Test
    void exportsOpenAgainAsImportsAndCannotRunFormulas() {
        var owner = signUp("Exporter");
        branch(owner, "=HYPERLINK(\"bad\")");
        branch(owner, "ঢাকা");
        var csv = new String(owner.download("POST", BRANCHES + "/export", Map.of("fields", List.of("name"))).body(), StandardCharsets.UTF_8);
        assertThat(csv).contains("'=HYPERLINK").contains("ঢাকা");
        var excel = owner.download("POST", BRANCHES + "/export", Map.of("excel", true)).body();
        var uploaded = owner.upload("/api/imports/organisation.branch", "again.xlsx", excel).ok().body();
        assertThat(uploaded.get("rowCount").asInt()).isEqualTo(2);
        assertThat(uploaded.get("firstRows").toString()).contains("ঢাকা");
        addMember(owner, "Staff").post(BRANCHES + "/export", Map.of()).is(403);
    }

    @Test
    void numbersHaveNoGapsOrRepeatsWhenManyPeopleSaveTogether() throws Exception {
        var company = signUp("Numbers").companyId();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = pool.invokeAll(java.util.stream.IntStream.range(0, 40).<java.util.concurrent.Callable<String>>mapToObj(i -> () -> {
                try (var ignored = Actor.enter(Actor.system(company))) {
                    return transaction.execute(s -> {
                        var number = numbers.next("INV", LocalDate.of(2026, 7, 1));
                        // Every fourth save fails, and its number must be used again.
                        if (i % 4 == 0) s.setRollbackOnly();
                        return i % 4 == 0 ? null : number;
                    });
                }
            }).toList());
            var numbers = new java.util.TreeSet<String>();
            for (var r : results) if (r.get() != null) numbers.add(r.get());
            assertThat(numbers).hasSize(30);
            assertThat(numbers.first()).isEqualTo("INV-2026-0001");
            assertThat(numbers.last()).isEqualTo("INV-2026-0030");
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            assertThat(transaction.<String>execute(s -> numbers.next("INV", LocalDate.of(2027, 6, 30)))).isEqualTo("INV-2026-0031");
            assertThat(transaction.<String>execute(s -> numbers.next("INV", LocalDate.of(2027, 7, 1)))).isEqualTo("INV-2027-0001");
        }
    }

    @Test
    void aKeyReachesOnlyItsRoleAndStopsWithItsCreator() throws Exception {
        var owner = signUp("Robots");
        branch(owner, "Main");
        owner.post("/api/api-keys", Map.of("name", "All", "roleId", owner.roleId("Owner"))).is(422);
        var key = owner.post("/api/api-keys", Map.of("name", "Shop", "roleId", owner.roleId("Staff"), "days", 30)).ok().body().get("key").asString();
        assertThat(callWithKey(key, "GET", "/api/auth/me")).isEqualTo(401);
        assertThat(callWithKey(key, "POST", BRANCHES + "/find")).isEqualTo(200);
        assertThat(callWithKey(key, "POST", BRANCHES + "/export")).isEqualTo(403);
        assertThat(callWithKey(key + "x", "POST", BRANCHES + "/find")).isEqualTo(401);
        assertThat(callWithKey("anything", "POST", BRANCHES + "/find")).isEqualTo(401);
        var id = owner.get("/api/api-keys").ok().body().get(0).get("id").asString();
        owner.delete("/api/api-keys/" + id).ok();
        assertThat(callWithKey(key, "POST", BRANCHES + "/find")).isEqualTo(401);
    }

    private int callWithKey(String key, String method, String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json").method(method, method.equals("GET") ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString("{}")).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void searchAndSavedViewsShowOnlyWhatIsAllowed() {
        var owner = signUp("Finder");
        branch(owner, "Lighthouse");
        assertThat(owner.post("/api/search", Map.of("text", "light")).ok().body().get(0).get("name").asString()).isEqualTo("Lighthouse");
        assertThat(signUp("Other finder").post("/api/search", Map.of("text", "light")).ok().body()).isEmpty();
        owner.post("/api/views/organisation.branch", Map.of("name", "Private", "settings", Map.of("sort", "name"))).ok();
        owner.post("/api/views/organisation.branch", Map.of("name", "Team", "shared", true, "settings", Map.of())).ok();
        var manager = addMember(owner, "Manager");
        assertThat(manager.get("/api/views/organisation.branch").ok().body()).hasSize(1);
    }
}
