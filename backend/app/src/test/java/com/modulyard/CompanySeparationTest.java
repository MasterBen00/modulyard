package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.Actor;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class CompanySeparationTest extends IntegrationTest {

    /** Accounts belong to people, not companies. Adding a table here needs a good reason. */
    private static final Set<String> SHARED = Set.of("platform.app_user", "platform.user_session", "platform.recovery_code", "platform.passkey", "platform.passkey_question",
            "platform.one_time_token", "platform.plan", "platform.heartbeat", "platform.flyway_schema_history");

    @Autowired com.modulyard.platform.internal.jobs.JobWorker worker;
    @Autowired com.modulyard.platform.Numbers numbers;
    @Autowired com.modulyard.platform.Approvals approvals;
    @Autowired com.modulyard.platform.Versions versions;
    @Autowired com.modulyard.platform.OpenLinks openLinks;
    @Autowired DSLContext db;
    @Autowired TransactionTemplate transaction;
    @Autowired List<Fill> fills;

    record Table(String name, boolean protectedByDatabase, boolean hasCompany) {}

    private static boolean shared(Table table) {
        return SHARED.contains(table.name()) || table.name().endsWith(".flyway_schema_history");
    }

    private java.util.List<Table> tables() {
        return everything().sql("""
                SELECT n.nspname || '.' || c.relname AS name,
                       c.relrowsecurity AND EXISTS (SELECT 1 FROM pg_policy p WHERE p.polrelid = c.oid) AS protected_by_database,
                       EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.oid AND a.attname = 'company_id') AS has_company
                  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE c.relkind IN ('r', 'p') AND n.nspname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1
                """).query(Table.class).list();
    }

    @Test
    void everyTableIsProtected() {
        assertThat(tables()).hasSizeGreaterThan(10).filteredOn(t -> !shared(t))
                .allSatisfy(t -> assertThat(t.protectedByDatabase()).as(t.name()).isTrue());
    }

    @Test
    void anotherCompanysRowsCannotBeReadChangedOrAddedInAnyTable() {
        var owner = signUp("First");
        fillEveryTable(owner);
        var first = owner.companyId();
        var second = signUp("Second").companyId();
        var empty = new java.util.ArrayList<String>();
        for (var table : tables()) {
            if (shared(table)) continue;
            var column = table.hasCompany() ? "company_id" : "id";
            var find = "SELECT count(*)::int FROM " + table.name() + " WHERE " + column + " = '" + first + "'";
            if (everything().sql(find).query(Integer.class).single() == 0) empty.add(table.name());
            assertThat(as(new Actor(null, second, null, true, Map.of()), find)).as(table.name()).isZero();
            assertThat(as(null, find)).as(table.name() + " with no company").isZero();
            assertThat(as(Actor.system(first), find)).as(table.name() + " own rows")
                    .isEqualTo(everything().sql(find).query(Integer.class).single());
        }
        assertThat(empty).as("tables with nothing to leak, so nothing was proved. Fill them in the module's Fill class").isEmpty();

        assertThatThrownBy(() -> change(second, "INSERT INTO platform.branch (company_id, name) VALUES ('" + first + "', 'Sneaky')"))
                .hasMessageContaining("row-level security");
        assertThat(change(second, "UPDATE platform.company SET name = 'Taken' WHERE id = '" + first + "'")).isZero();
        assertThat(change(second, "DELETE FROM platform.membership WHERE company_id = '" + first + "'")).isZero();
    }

    @Test
    void theAppCannotBypassTheRulesOrRewriteHistory() {
        var company = signUp("Careful").companyId();
        assertThat(as(null, "SELECT (rolsuper OR rolbypassrls)::int FROM pg_roles WHERE rolname = current_user")).isZero();
        assertThatThrownBy(() -> change(company, "ALTER TABLE platform.company DISABLE ROW LEVEL SECURITY")).hasMessageContaining("must be owner");
        assertThatThrownBy(() -> change(company, "UPDATE platform.record_history SET action = 'x'")).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> change(company, "DELETE FROM platform.record_history")).hasMessageContaining("permission denied");
    }

    private static String print(String table, String column, java.util.UUID company) {
        return everything().sql("SELECT coalesce(md5(string_agg(t::text, '|' ORDER BY t::text)), '') FROM " + table + " t WHERE " + column + " = ?").param(company).query(String.class).single();
    }

    private Map<String, String> prints(java.util.UUID company) {
        var found = new java.util.LinkedHashMap<String, String>();
        // These note the copying itself.
        for (var t : tables()) if (!shared(t) && !java.util.Set.of("platform.job", "platform.record_history", "platform.user_session").contains(t.name())) found.put(t.name(), print(t.name(), t.hasCompany() ? "company_id" : "id", company));
        return found;
    }

    private static int rows(String table, java.util.UUID company) { return everything().sql("SELECT count(*)::int FROM " + table + " WHERE company_id = ?").param(company).query(Integer.class).single(); }

    /** What-if mode: a copy holds the same, stands alone, reaches nobody outside, and goes away completely. */
    @Test
    void aCopyToTryThingsInStandsAlone() {
        var owner = signUp("Real");
        fillEveryTable(owner);
        var other = addMember(owner, "Owner");
        var real = owner.companyId();
        var before = prints(real);
        addMember(owner, "Staff").get("/api/trials").is(403);
        // Work of the real company that waits for another try would change it at a moment of its own.
        everything().sql("UPDATE platform.job SET run_at = now() + interval '1 day' WHERE company_id = ? AND status = 'waiting'").param(real).update();
        before = prints(real);

        var copy = java.util.UUID.fromString(owner.post("/api/trials", Map.of("name", "Higher prices")).ok().body().get("id").asString());
        assertThat(prints(real)).isEqualTo(before);
        var copied = new java.util.HashMap<String, Boolean>();
        everything().sql("SELECT replace(tab::regclass::text, '\"', '') AS name, copied FROM platform.company_tables()").query((r, n) -> copied.put(r.getString(1), r.getBoolean(2))).list();
        assertThat(copied.values().stream().filter(c -> c).count()).isGreaterThan(20);
        for (var table : tables()) {
            if (shared(table) || !table.hasCompany() || table.name().equals("platform.record_history")) continue;
            // What belongs to something left out, such as a time held for a visitor, stays behind.
            boolean partly = everything().sql("SELECT EXISTS (SELECT 1 FROM pg_constraint k JOIN platform.company_tables() x ON x.tab = k.confrelid AND NOT x.copied WHERE k.contype = 'f' AND k.confdeltype = 'c' AND k.conrelid = ?::regclass)").param(table.name()).query(Boolean.class).single();
            if (copied.get(table.name()) && partly) assertThat(rows(table.name(), copy)).as(table.name()).isLessThanOrEqualTo(rows(table.name(), real));
            else assertThat(rows(table.name(), copy)).as(table.name()).isEqualTo(copied.get(table.name()) ? rows(table.name(), real) : 0);
            // Nothing in the copy may point back.
            assertThat(everything().sql("SELECT count(*)::int FROM " + table.name() + " t WHERE company_id = ? AND t::text LIKE ?").params(copy, "%" + real + "%").query(Integer.class).single()).as(table.name()).isZero();
        }
        assertThat(everything().sql("SELECT count(*)::int FROM pg_trigger WHERE tgenabled = 'D'").query(Integer.class).single()).isZero();
        worker.runWaiting();

        var today = java.time.LocalDate.now();
        for (var line : owner.get("/api/trials/" + copy + "/compare?from=" + today.minusYears(1) + "&to=" + today).ok().body())
            if (!line.get("module").asString().equals("payroll")) assertThat(line.get("copy")).as(line.get("key").asString()).isEqualTo(line.get("real"));

        // Only the owner who made it gets in.
        other.post("/api/companies/choose", Map.of("companyId", copy)).is(404);
        other.get("/api/trials/" + copy + "/compare?from=" + today + "&to=" + today).is(404);
        owner.post("/api/companies/choose", Map.of("companyId", copy)).ok();
        assertThat(owner.me().get("trialOf").get("id").asString()).isEqualTo(real.toString());
        owner.post("/api/trials", Map.of("name", "Copy of a copy")).is(409);
        owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).is(409);
        Fill.add(owner, "organisation.branch", Map.of("name", "Only a thought"));
        var guest = newEmail();
        owner.post("/api/invitations", Map.of("email", guest, "roleId", owner.roleId("Staff"))).ok();
        worker.runWaiting();
        // A real email would wait here, because the tests have no mail server.
        assertThat(everything().sql("SELECT string_agg(DISTINCT status, ',') FROM platform.job WHERE company_id = ? AND kind = 'email'").param(copy).query(String.class).single()).isEqualTo("done");
        owner.post("/api/companies/choose", Map.of("companyId", real)).ok();
        assertThat(prints(real)).isEqualTo(before);

        other.delete("/api/trials/" + copy).is(404);
        owner.delete("/api/trials/" + real).is(404);
        owner.post("/api/companies/choose", Map.of("companyId", copy)).ok();
        owner.post("/api/companies/choose", Map.of("companyId", real)).ok();
        owner.delete("/api/trials/" + copy).ok();
        worker.runWaiting();
        for (var table : tables()) if (!shared(table) && table.hasCompany()) assertThat(rows(table.name(), copy)).as(table.name()).isZero();
        assertThat(prints(real)).isEqualTo(before);
        assertThat(everything().sql("SELECT count(*)::int FROM pg_trigger WHERE tgenabled = 'D'").query(Integer.class).single()).isZero();
    }

    /** Uses the app like a person would, so each table holds something. Each module fills its own tables with a {@link Fill}. */
    private void fillEveryTable(Browser owner) {
        owner.post("/api/company/sign-in/directory").ok();
        everything().sql("INSERT INTO platform.sso_person (company_id, user_id, subject) VALUES (?, ?::uuid, 'one')").param(owner.companyId()).param(owner.me().get("userId").asString()).update();
        everything().sql("INSERT INTO platform.sso_try VALUES (uuid_send(uuidv7()), ?, 'n', 'v', '/', now() + interval '1 hour')").param(owner.companyId()).update();
        var branch = "/api/records/organisation.branch/" + owner.post("/api/records/organisation.branch", Map.of("name", "Main")).ok().body().get("id").asString();
        var department = java.util.UUID.fromString(owner.post("/api/records/organisation.department", Map.of("name", "Sales")).ok().body().get("id").asString());
        Fill.add(owner, "organisation.approval_rule", Map.of("name", "All", "appliesTo", "organisation.department", "approverId", owner.me().get("userId").asString()));
        owner.put("/api/number-series/TEST", Map.of("prefix", "T", "digits", 5, "yearly", true, "byBranch", false)).ok();
        owner.post("/api/automations", Map.of("name", "Welcome", "type", "organisation.department", "startsWhen", "SAVED", "conditions", java.util.List.of(), "action", "TASK", "settings", Map.of("title", "Welcome"), "once", true, "active", true)).ok();
        Fill.add(owner, "organisation.department", Map.of("name", "Watched"));
        Fill.add(owner, "organisation.keep_rule", Map.of("what", "platform.notification", "months", 12));
        for (var fill : fills) fill.fill(owner);
        var staff = addMember(owner, "Staff").me().get("userId").asString();
        owner.put("/api/my-stand-in", Map.of("personId", staff, "from", "2026-01-01", "until", "2026-01-31")).ok();
        owner.post("/api/invitations", Map.of("email", newEmail(), "roleId", owner.roleId("Staff"))).ok();
        owner.post("/api/custom-fields", Map.of("recordType", "organisation.branch", "title", "Area", "kind", "TEXT")).ok();
        owner.put("/api/form-layouts/organisation.branch", List.of(Map.of("field", "name", "wide", true))).ok();
        owner.post("/api/own-types", Map.of("title", "Vehicle", "pluralTitle", "Vehicles", "icon", "car", "everyone", true)).ok();
        owner.post("/api/records/own.vehicle", Map.of("name", "Van")).ok();
        owner.post(branch + "/comments", Map.of("text", "Hello", "mentions", java.util.List.of(staff))).ok();
        owner.post(branch + "/tasks", Map.of("title", "Count")).ok();
        owner.post("/api/views/organisation.branch", Map.of("name", "Mine", "settings", Map.of())).ok();
        owner.upload("/api/files/of/organisation.branch/" + branch.substring(branch.lastIndexOf('/') + 1), "a.txt", "text".getBytes()).ok();
        owner.upload("/api/imports/organisation.branch", "a.csv", "Name\nSecond".getBytes()).ok();
        owner.post("/api/push", PushTest.device("https://push.example.net/fill")).ok();
        owner.post("/api/connections", Map.of("connector", "fake-calendar", "settings", Map.of("account", "a", "key", "k"))).ok();
        Practice.calendar(owner);
        // Somebody's own AI assistant, allowed but not used yet.
        var back = "https://assistant.example/back";
        var client = new Browser().post("/api/open/assistants/register", Map.of("client_name", "Assistant", "redirect_uris", java.util.List.of(back))).is(201).body().get("client_id").asString();
        owner.post("/api/assistants/allow", Map.of("client_id", client, "redirect_uri", back, "response_type", "code", "code_challenge", "a".repeat(43), "code_challenge_method", "S256")).ok();
        everything().sql("INSERT INTO platform.own_calendar_busy (company_id, calendar_id, starts_at, ends_at) SELECT company_id, id, now(), now() + interval '1 hour' FROM platform.own_calendar WHERE company_id = ?").param(owner.companyId()).update();
        owner.post("/api/connections/lists-out", Map.of("title", "Teams", "recordType", "organisation.department", "fields", java.util.List.of("name"), "format", "json", "place", "address")).ok();
        owner.post("/api/api-keys", Map.of("name", "Shop", "roleId", owner.roleId("Staff"))).ok();
        var connection = owner.post("/api/connections", Map.of("connector", "fake-sms", "settings", Map.of("account", "a", "key", "k"))).ok().body().get("id").asString();
        owner.post("/api/connections/" + connection + "/test").ok();
        var market = owner.post("/api/connections", Map.of("connector", "fake-marketplace", "settings", Map.of("account", "a", "key", "k"))).ok().body().get("id").asString();
        var state = owner.post("/api/connections/" + market + "/sign-in").ok().body().get("url").asString().replaceAll(".*state=([^&]+).*", "$1");
        owner.post("/api/connections/signed-in", Map.of("state", state, "code", "practice")).ok();
        owner.post("/api/connections/" + market + "/sign-in").ok();
        var sync = owner.post("/api/connections/" + market + "/syncs", Map.of("feed", "customers", "recordType", "organisation.department", "mapping", java.util.List.of(Map.of("field", "name", "from", "name")))).ok().body().get("id").asString();
        owner.post("/api/connections/syncs/" + sync + "/run").ok();
        ConnectionsTest.send(port, owner.get("/api/connections").ok().body().get("connections").findValuesAsString("incoming").getFirst(), "k", "{\"id\":\"1\",\"operation\":\"x\"}", 0);
        owner.post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "5"))).ok();
        Practice.ask(owner, null, "use suggest_change {\"kind\": \"CREATE\", \"type\": \"organisation.department\", \"title\": \"Add\", \"values\": {\"name\": \"New\"}}");
        worker.runWaiting();
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            transaction.executeWithoutResult(s -> {
                numbers.next("INV", java.time.LocalDate.now());
                var mailbox = db.fetchSingle("INSERT INTO platform.mailbox (company_id, receiver, address, host, port, username, sealed, uid_validity, last_uid) VALUES (platform.current_company(), 'example', 'a@example.com', 'mail.example.com', 993, 'a', '\\x00', 1, 0) RETURNING id").get(0);
                db.execute("INSERT INTO platform.mailbox_mail (company_id, mailbox_id, uid) VALUES (platform.current_company(), ?::uuid, 1)", mailbox);
                approvals.ask("organisation.department", department, "Sales", new com.modulyard.platform.Approvals.Facts(null, null, null, null));
                versions.keep("organisation.department", department);
                openLinks.make("organisation.department", department, java.time.Duration.ofDays(1));
            });
        }
        // Work that waited would tidy this away.
        everything().sql("INSERT INTO platform.own_calendar_sent (company_id, calendar_id, source, outside_id, said, ends_at) SELECT company_id, id, 'x', 'x', 'x', now() + interval '1 hour' FROM platform.own_calendar WHERE company_id = ?").param(owner.companyId()).update();
    }

    private int as(Actor actor, String sql) {
        if (actor == null) return transaction.execute(s -> db.fetchSingle(sql).get(0, Integer.class));
        try (var ignored = Actor.enter(actor)) {
            return transaction.execute(s -> db.fetchSingle(sql).get(0, Integer.class));
        }
    }

    private int change(java.util.UUID company, String sql) {
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> db.execute(sql));
        }
    }

    /** Every writer holds this kind of lock until it is done. A copy must neither wait for writers nor make them wait. */
    @Test
    void aCopyDoesNotMakeOtherCompaniesWait() throws Exception {
        var owner = signUp("Busy app");
        var tables = everything().sql("SELECT DISTINCT tgrelid::regclass::text FROM pg_trigger WHERE NOT tgisinternal AND tgrelid IN (SELECT tab FROM platform.company_tables())").query(String.class).list();
        assertThat(tables).isNotEmpty();
        assertThat(everything().sql("SELECT count(*) FROM pg_trigger WHERE NOT tgisinternal AND tgrelid IN (SELECT tab FROM platform.company_tables()) AND pg_get_triggerdef(oid) NOT LIKE '%copying()%'").query(Integer.class).single()).isZero();
        try (var writer = java.sql.DriverManager.getConnection(databaseUrl(), "postgres", "test-only"); var statement = writer.createStatement()) {
            writer.setAutoCommit(false);
            for (var table : tables) statement.execute("LOCK TABLE " + table + " IN ROW EXCLUSIVE MODE");
            var copy = owner.post("/api/trials", Map.of("name", "While others work")).ok().body().get("id").asString();
            owner.delete("/api/trials/" + copy).ok();
            // The setting alone opens nothing: only the function of the owner may skip the rules.
            statement.execute("SELECT set_config('modulyard.copying', 'on', true)");
            try (var answer = statement.executeQuery("SELECT platform.copying()")) {
                answer.next();
                assertThat(answer.getBoolean(1)).isFalse();
            }
            writer.rollback();
        }
    }
}
