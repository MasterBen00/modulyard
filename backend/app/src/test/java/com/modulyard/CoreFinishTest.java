package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.connections.Connections;
import com.modulyard.platform.connections.Connector.Kind;
import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CoreFinishTest extends IntegrationTest {

    private static final String BRANCHES = "/api/records/organisation.branch";

    @Autowired JobWorker worker;
    @Autowired Connections connections;
    @Autowired TransactionTemplate transaction;

    private static Map<String, Object> settings(Browser owner, String field, Object value) {
        var settings = new java.util.HashMap<String, Object>();
        owner.me().get("company").properties().forEach(e -> settings.put(e.getKey(), e.getValue()));
        settings.put(field, value);
        return settings;
    }

    @Test
    void aNewCompanyStartsWithItsCountrysUsualSettings() {
        var owner = signUp("Local");
        var company = owner.me().get("company");
        assertThat(company.get("numberFormat").asString()).isEqualTo("south_asian");
        assertThat(company.get("financialYearMonth").asInt()).isEqualTo(7);
        assertThat(company.get("setupDone").asBoolean()).isFalse();
        owner.post("/api/companies", Map.of("companyName", "Far", "countryCode", "US", "currencyCode", "USD", "timeZone", "America/Chicago")).ok();
        assertThat(owner.me().get("company").get("timeZone").asString()).isEqualTo("America/Chicago");
        assertThat(owner.me().get("company").get("financialYearMonth").asInt()).isEqualTo(1);
        owner.post("/api/companies", Map.of("companyName", "Bad", "countryCode", "US", "currencyCode", "USD", "timeZone", "Mars/One")).is(422);
        owner.put("/api/company", settings(owner, "setupDone", true)).ok();
        assertThat(owner.me().get("company").get("setupDone").asBoolean()).isTrue();
        owner.put("/api/company", settings(owner, "modulesOff", List.of("platform"))).is(422);
    }

    @Test
    void aModuleThatIsOffIsClosedEvenToOwners() {
        var owner = new Actor(UUID.randomUUID(), UUID.randomUUID(), null, true, Map.of(), java.util.Set.of("sales"));
        assertThat(owner.can("sales.order.view")).isFalse();
        assertThat(owner.can("salesforce.order.view")).isTrue();
    }

    @Test
    void amountsAndDatesFollowTheCompany() {
        var company = new Company(null, "A", "BD", "BDT", ZoneId.of("Asia/Dhaka"), "south_asian", "dd/MM/yyyy", 7, "#000000", "", "", "classic");
        assertThat(company.money(new BigDecimal("12345678.5"))).isEqualTo("1,23,45,678.50");
        assertThat(company.money(new BigDecimal("-1234"), "JPY")).isEqualTo("-1,234");
        assertThat(company.money(new BigDecimal("999"))).isEqualTo("999.00");
        assertThat(company.number(new BigDecimal("1000.250"))).isEqualTo("1,000.25");
        assertThat(company.date(LocalDate.of(2026, 1, 31))).isEqualTo("31/01/2026");
    }

    @Test
    void branchScopeFollowsTheMembersBranch() {
        var owner = signUp("Branches");
        owner.post("/api/roles", Map.of("name", "Branch only", "permissions", Map.of("organisation.department.view", "BRANCH", "organisation.department.create", "ALL"))).ok();
        var main = owner.post(BRANCHES, Map.of("name", "Main")).ok().body().get("id").asString();
        var one = addMember(owner, "Branch only");
        var two = addMember(owner, "Branch only");
        one.post("/api/records/organisation.department", Map.of("name", "Made by one")).ok();
        assertThat(two.post("/api/records/organisation.department/find").ok().body().get("total").asInt()).isZero();
        for (var m : owner.get("/api/members").ok().body().get("members")) if (!m.get("email").asString().equals(owner.email)) {
            owner.put("/api/members/" + m.get("id").asString(), Map.of("active", true, "roleIds", m.get("roleIds"), "branchId", main)).ok();
        }
        assertThat(two.post("/api/records/organisation.department/find").ok().body().get("total").asInt()).isEqualTo(1);
        var member = owner.get("/api/members").ok().body().get("members").get(0).get("id").asString();
        owner.put("/api/members/" + member, Map.of("active", true, "roleIds", List.of(owner.roleId("Staff")), "branchId", UUID.randomUUID())).is(422);
        assertThat(owner.get("/api/members/" + member + "/access").ok().body().toString()).contains("Branch only");
    }

    @Test
    void emailsFollowPersonalChoicesAndConfirmedAddresses() {
        var owner = signUp("Mailer");
        var staff = addMember(owner, "Manager");
        var branch = BRANCHES + "/" + owner.post(BRANCHES, Map.of("name", "Main")).ok().body().get("id").asString();
        var mention = Map.of("text", "Look", "mentions", List.of(staff.me().get("userId").asString()));
        owner.post(branch + "/comments", mention).ok();
        assertThat(emailsTo(staff.email)).isEqualTo(2);
        staff.put("/api/notifications/emails", Map.of("about", List.of())).ok();
        owner.post(branch + "/comments", mention).ok();
        assertThat(emailsTo(staff.email)).isEqualTo(2);
        staff.post(branch + "/comments", Map.of("text", "Hi", "mentions", List.of(owner.me().get("userId").asString()))).ok();
        assertThat(emailsTo(owner.email)).as("the owner has not confirmed this address").isEqualTo(1);
    }

    private int emailsTo(String address) {
        return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ?").param(address).query(Integer.class).single();
    }

    @Test
    void dueTasksRemindOnce() {
        var owner = signUp("Reminder");
        var branch = BRANCHES + "/" + owner.post(BRANCHES, Map.of("name", "Main")).ok().body().get("id").asString();
        owner.post(branch + "/tasks", Map.of("title", "Pay rent", "dueOn", "2099-01-01")).ok();
        for (int i = 0; i < 2; i++) {
            everything().sql("UPDATE platform.job SET run_at = now(), status = 'waiting', payload = jsonb_build_object('taskId', (SELECT id FROM platform.record_task WHERE company_id = ?::uuid)) WHERE kind = 'task_reminder' AND company_id = ?::uuid")
                    .param(owner.companyId()).param(owner.companyId()).update();
            worker.runWaiting();
        }
        var latest = owner.get("/api/notifications").ok().body().get("latest");
        assertThat(latest).hasSize(1);
        assertThat(latest.get(0).get("text").asString()).isEqualTo("Due today: Pay rent");
    }

    @Test
    void recordsAreCountedByGroup() {
        var owner = signUp("Groups");
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Size", "kind", "CHOICE", "choices", List.of("Small", "Big"))).ok();
        for (var size : List.of("Big", "Small", "Big")) owner.post(BRANCHES, Map.of("name", UUID.randomUUID().toString(), "custom.size", size)).ok();
        var groups = owner.post(BRANCHES + "/groups", Map.of("query", Map.of(), "field", "custom.size")).ok().body();
        assertThat(groups.toString()).isEqualTo("[{\"value\":\"Small\",\"label\":null,\"count\":1},{\"value\":\"Big\",\"label\":null,\"count\":2}]");
        assertThat(owner.post(BRANCHES + "/groups", Map.of("query", Map.of(), "field", "ownerId")).ok().body().get(0).get("label").asString()).isEqualTo("Owner of Groups");
        owner.post(BRANCHES + "/groups", Map.of("query", Map.of(), "field", "name")).is(422);
    }

    @Test
    void logosMustBeRealPicturesAndPrintingNeedsAccess() {
        var owner = signUp("Printer");
        owner.upload("/api/company/logo", "logo.png", "<svg>".getBytes()).is(422);
        owner.upload("/api/company/logo", "logo.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0}).ok();
        assertThat(owner.me().get("company").get("hasLogo").asBoolean()).isTrue();
        addMember(owner, "Staff").upload("/api/company/logo", "logo.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0}).is(403);
        var id = owner.post(BRANCHES, Map.of("name", "Main")).ok().body().get("id").asString();
        // The PDF service is down in tests.
        owner.get(BRANCHES + "/" + id + "/print").is(503);
        signUp("Other printer").get(BRANCHES + "/" + id + "/print").is(404);
    }

    @Test
    void outsideWorkIsDoneOnceHidesPrivateDetailsAndRetriesOnlyWhenUseful() {
        var owner = signUp("Connected");
        owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "shop"))).is(422);
        var connection = "/api/connections/" + owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "shop", "key", "super-secret"))).ok().body().get("id").asString();
        owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "b", "key", "b"))).is(409);
        owner.post(connection + "/test").ok();
        assertThat(everything().sql("SELECT encode(settings, 'escape') FROM platform.connection").query(String.class).list()).noneMatch(s -> s.contains("super-secret"));
        assertThat(owner.get("/api/connections").ok().body().get("connections").toString()).contains("shop").doesNotContain("super-secret");

        var first = queue(owner, "+8801700000001", "invoice 1");
        assertThat(queue(owner, "+8801700000001", "invoice 1")).isEqualTo(first);
        queue(owner, "+8801700000000", "invoice 2");
        queue(owner, "+8801700000999", "invoice 3");
        worker.runWaiting();
        worker.runWaiting();
        var calls = owner.get("/api/connections/calls").ok().body();
        assertThat(calls.toString()).doesNotContain("+88017");
        assertThat(calls.findValuesAsString("reference")).containsSubsequence("invoice 3", "invoice 2", "invoice 1");
        assertThat(calls.valueStream().map(c -> c.get("status").asString())).containsExactly("failed", "refused", "done", "done");

        var jobs = owner.get("/api/jobs").ok().body();
        assertThat(jobs).hasSize(1);
        assertThat(jobs.get(0).get("status").asString()).isEqualTo("waiting");
        everything().sql("UPDATE platform.job SET status = 'failed' WHERE id = ?::uuid").param(jobs.get(0).get("id").asString()).update();
        addMember(owner, "Staff").get("/api/jobs").is(403);
        signUp("Stranger").post("/api/jobs/" + jobs.get(0).get("id").asString() + "/retry").is(404);
        owner.post("/api/jobs/" + jobs.get(0).get("id").asString() + "/retry").ok();
        worker.runWaiting();
        assertThat(owner.get("/api/connections/calls").ok().body().get(0).get("attempts").asInt()).isEqualTo(2);

        owner.delete(connection).ok();
        assertThatThrownBy(() -> queue(owner, "1", "x")).hasMessageContaining("Connect a service");
    }

    private UUID queue(Browser owner, String to, String reference) {
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            return connections.queue(Kind.SMS, "send", Map.of("to", to, "text", "Hello"), reference);
        }
    }

    @Test
    void theApiDescribesItselfAndLimitsEachKey() throws Exception {
        var owner = signUp("Api");
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Area", "kind", "DECIMAL")).ok();
        var key = owner.post("/api/api-keys", Map.of("name", "Shop", "roleId", owner.roleId("Staff"))).ok().body().get("key").asString();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/records/openapi.json")).header("Authorization", "Bearer " + key).build();
        var http = HttpClient.newHttpClient();
        assertThat(http.send(request, HttpResponse.BodyHandlers.ofString()).body()).contains("custom.area").contains("/api/records/organisation.branch/find");
        HttpResponse<String> last = null;
        for (int i = 0; i < 20; i++) last = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(last.statusCode()).isEqualTo(429);
        assertThat(last.headers().firstValue("Retry-After")).contains("60");
        owner.get("/api/records").ok();
    }

    @Test
    void ownFieldsCanCountForSomeRecordsAndBeWorkedOut() {
        var owner = signUp("Clever");
        var type = "organisation.branch";
        var add = "/api/custom-fields";
        owner.post(add, Map.of("recordType", type, "title", "Kind", "kind", "CHOICE", "choices", List.of("Shop", "Store room"))).ok();
        owner.post(add, Map.of("recordType", type, "title", "Tills", "kind", "WHOLE_NUMBER", "required", true, "only", Map.of("field", "custom.kind", "values", List.of("Shop")))).ok();
        owner.post(add, Map.of("recordType", type, "title", "Bad", "kind", "TEXT", "only", Map.of("field", "custom.kind", "values", List.of("Moon")))).is(422);
        owner.post(add, Map.of("recordType", type, "title", "Rent", "kind", "MONEY")).ok();
        owner.post(add, Map.of("recordType", type, "title", "Bad", "kind", "DECIMAL", "formula", "rent / nothing")).is(422);
        owner.post(add, Map.of("recordType", type, "title", "Bad", "kind", "TEXT", "formula", "rent * 2")).is(422);
        owner.post(add, Map.of("recordType", type, "title", "Rent per till", "kind", "MONEY", "formula", "round(rent / tills, 2)")).ok();
        var at = "/api/records/" + type;
        owner.post(at, Map.of("name", "One", "custom.kind", "Shop")).is(422);
        owner.post(at, Map.of("name", "Two", "custom.kind", "Store room")).ok();
        var id = owner.post(at, Map.of("name", "Three", "custom.kind", "Shop", "custom.tills", 3, "custom.rent", 100, "custom.rent_per_till", 5)).ok().body().get("id").asString();
        var record = owner.get(at + "/" + id).ok().body().get("record");
        assertThat(new java.math.BigDecimal(record.get("values").get("custom.rent_per_till").asString())).isEqualByComparingTo("33.33");
        owner.put(at + "/" + id, Map.of("version", record.get("version").asInt(), "values", Map.of("custom.tills", 0))).ok();
        assertThat(owner.get(at + "/" + id).ok().body().get("record").get("values").get("custom.rent_per_till").isNull()).isTrue();
    }
}
