package com.modulyard;

import static com.modulyard.CrmDesk.*;
import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CrmTest extends IntegrationTest {

    private static final LocalDate TODAY = LocalDate.now();

    @Autowired JobWorker worker;

    private static void same(JsonNode actual, Object expected) { assertThat(CrmDesk.number(actual)).isEqualByComparingTo(expected.toString()); }

    private int emailsTo(String address) {
        return everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ?").param(address).query(Integer.class).single();
    }

    private static String lastEmailTo(String address) {
        return everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(address).query(String.class).single();
    }

    private static int alerts(Browser who, String text) {
        return everything().sql("SELECT count(*) FROM platform.notification n JOIN platform.app_user u ON u.id = n.user_id WHERE u.email = ? AND n.text LIKE ?").params(who.email, "%" + text + "%").query(Integer.class).single();
    }

    // Converting

    @Test
    void convertingMakesTheContactAndDealWithoutRetyping() {
        var c = new CrmDesk(signUp("Convert"));
        var source = c.id("crm.source", "Referral");
        var lead = c.lead("name", "Ada Example", "organisation", "Example Works", "jobTitle", "Buyer", "email", "ada@works.test", "phone", "+000 1000 3001", "city", "Feni", "value", 500, "sourceId", source, "note", "Wants two");
        add(c.owner, "crm.activity", Map.of("name", "First call", "kind", "CALL", "done", true, "leadId", lead));
        var made = c.convert(lead).ok().body();
        var organisation = c.values(CONTACT, made.get("contactId").asString());
        assertThat(organisation.get("name").asString()).isEqualTo("Example Works");
        assertThat(organisation.get("customer").asBoolean()).isTrue();
        var deal = c.values(DEAL, made.get("dealId").asString());
        assertThat(deal.get("name").asString()).isEqualTo("Example Works");
        assertThat(deal.get("sourceId").asString()).isEqualTo(source);
        assertThat(deal.get("note").asString()).isEqualTo("Wants two");
        same(deal.get("value"), 500);
        var person = c.values(CONTACT, deal.get("personId").asString());
        assertThat(person.get("name").asString()).isEqualTo("Ada Example");
        assertThat(person.get("email").asString()).isEqualTo("ada@works.test");
        assertThat(person.get("organisationId").asString()).isEqualTo(made.get("contactId").asString());
        assertThat(c.owner.get("/api/m/crm/timeline/crm.deal/" + made.get("dealId").asString()).ok().body().toString()).contains("First call");
        assertThat(c.text(LEAD, lead, "state")).isEqualTo("CONVERTED");
        c.edit(LEAD, lead, "name", "Other").is(422);
    }

    @Test
    void convertingALeadTwiceDoesNotMakeTwoCustomers() throws Exception {
        var c = new CrmDesk(signUp("Twice"));
        var company = c.owner.companyId();
        var lead = c.lead("name", "Ada Example", "organisation", "Example Works", "email", "ada@works.test");
        var colleague = addMember(c.owner, "Manager");
        try (var people = Executors.newFixedThreadPool(6)) {
            var work = new ArrayList<Callable<Answer>>();
            for (int i = 0; i < 6; i++) {
                var who = i % 2 == 0 ? c.owner : colleague;
                work.add(() -> who.post("/api/m/crm/leads/" + lead + "/convert"));
            }
            var answers = new HashSet<String>();
            for (var done : people.invokeAll(work)) answers.add(done.get().ok().body().toString());
            assertThat(answers).hasSize(1);
        }
        c.convert(lead).ok();
        assertThat(c.count("SELECT count(*) FROM contacts.contact WHERE company_id = ?", company)).isEqualTo(2);
        assertThat(c.count("SELECT count(*) FROM crm.deal WHERE company_id = ?", company)).isEqualTo(1);
        assertThat(c.count("SELECT count(*) FROM crm.stage_visit WHERE company_id = ?", company)).isEqualTo(1);
    }

    @Test
    void twoLeadsOfOnePersonConvertedAtOnceShareOneContact() throws Exception {
        var c = new CrmDesk(signUp("Same person"));
        var first = c.lead("name", "Ada Example", "email", "ada@works.test");
        var second = c.lead("name", "Ada E", "email", "ADA@works.test");
        try (var people = Executors.newFixedThreadPool(2)) {
            var done = people.invokeAll(List.<Callable<Answer>>of(() -> c.convert(first), () -> c.convert(second)));
            var one = done.get(0).get().ok().body();
            var two = done.get(1).get().ok().body();
            assertThat(one.get("contactId")).isEqualTo(two.get("contactId"));
            assertThat(one.get("dealId")).isNotEqualTo(two.get("dealId"));
        }
        assertThat(c.count("SELECT count(*) FROM contacts.contact WHERE company_id = ?", c.owner.companyId())).isEqualTo(1);
    }

    @Test
    void aChosenContactIsUsedAndADealIsOptional() {
        var c = new CrmDesk(signUp("Chosen"));
        var contact = c.customer("Known Example", "known@example.test");
        var lead = c.lead("name", "K. Example");
        var made = c.owner.post("/api/m/crm/leads/" + lead + "/convert", Map.of("contactId", contact, "makeDeal", false)).ok().body();
        assertThat(made.get("contactId").asString()).isEqualTo(contact);
        assertThat(made.get("dealId").isNull()).isTrue();
        assertThat(c.owner.post("/api/m/crm/leads/" + c.lead("name", "Bad") + "/convert", Map.of("contactId", java.util.UUID.randomUUID())).status()).isIn(404, 422);
    }

    @Test
    void aLeadIsClosedWithAReasonAndOpenedAgain() {
        var c = new CrmDesk(signUp("Close lead"));
        var lead = c.lead("name", "Ada");
        c.edit(LEAD, lead, "state", "CONVERTED").is(422);
        c.edit(LEAD, lead, "state", "LOST").is(422);
        c.edit(LEAD, lead, "state", "WORKING").ok();
        c.owner.post("/api/m/crm/leads/" + lead + "/close").is(422);
        c.owner.post("/api/m/crm/leads/" + lead + "/close", Map.of("reasonId", c.id("crm.reason", "Best price"))).is(422);
        c.owner.post("/api/m/crm/leads/" + lead + "/close", Map.of("reasonId", c.id("crm.reason", "No answer"))).ok();
        c.convert(lead).is(409);
        c.act(LEAD, lead, "reopen").ok();
        assertThat(c.text(LEAD, lead, "state")).isEqualTo("WORKING");
        c.convert(lead).ok();
    }

    @Test
    void aFileOfLeadsIsImportedAndSharedOut() {
        var c = new CrmDesk(signUp("Import"));
        var staff = addMember(c.owner, "Staff").me().get("userId").asString();
        add(c.owner, "crm.assign_rule", Map.of("name", "All", "how", "TURN", "people", List.of(Map.of("personId", staff))));
        var uploaded = c.owner.upload("/api/imports/crm.lead", "leads.csv", "Name,Email,Source\nAda,ada@example.test,Event\nBad,not an address,Event\n".getBytes()).ok().body();
        var run = "/api/imports/run/" + uploaded.get("id").asString();
        c.owner.post(run + "/start", Map.of("mapping", uploaded.get("suggested"))).ok();
        worker.runWaiting();
        assertThat(c.owner.get(run).ok().body().get("added").asInt()).isEqualTo(1);
        var lead = c.find(LEAD, "name", "Ada").get(0).get("id").asString();
        assertThat(c.text(LEAD, lead, "sourceId")).isEqualTo(c.id("crm.source", "Event"));
        assertThat(c.text(LEAD, lead, "ownerId")).isEqualTo(staff);
    }

    @Test
    void leadsAndContactsThatLookTheSameAreShown() {
        var c = new CrmDesk(signUp("Duplicates"));
        c.customer("Ada Example", "ada@works.test");
        c.lead("name", "Somebody", "phone", "00 1000-3001 555");
        c.lead("name", "Nobody Like That");
        var lead = c.lead("name", "A. Different", "email", "Ada@works.test", "phone", "(00) 1000 3001 555");
        var found = c.owner.get("/api/m/crm/leads/" + lead + "/duplicates").ok().body();
        assertThat(found.size()).isEqualTo(2);
        assertThat(found.get(0).get("why").asString()).isEqualTo("Same email");
        assertThat(found.get(1).get("why").asString()).isEqualTo("Same phone");
        // Staff see every lead and contact; someone limited to their own must not find others this way.
        c.owner.post("/api/roles", Map.of("name", "Own only", "permissions", Map.of("crm.lead.view", "OWN", "crm.lead.create", "ALL", "contacts.contact.view", "OWN"))).ok();
        var limited = addMember(c.owner, "Own only");
        var theirs = add(limited, LEAD, Map.of("name", "Mine", "email", "ada@works.test"));
        assertThat(limited.get("/api/m/crm/leads/" + theirs + "/duplicates").ok().body().size()).isZero();
        limited.get("/api/m/crm/leads/" + lead + "/duplicates").is(404);
    }

    // Assignment

    @Test
    void leadsAreSharedOutByAreaInterestTurnAndWorkload() throws Exception {
        var c = new CrmDesk(signUp("Assign"));
        var ann = addMember(c.owner, "Staff");
        var bob = addMember(c.owner, "Staff");
        var cat = addMember(c.owner, "Staff");
        String a = ann.me().get("userId").asString(), b = bob.me().get("userId").asString(), d = cat.me().get("userId").asString(), me = c.owner.me().get("userId").asString();
        var south = add(c.owner, "crm.area", Map.of("name", "South", "places", List.of("Feni", "Cumilla")));
        var paper = add(c.owner, "crm.interest", Map.of("name", "Paper"));
        add(c.owner, "crm.assign_rule", Map.of("name", "South", "position", 1, "areaId", south, "how", "TURN", "people", List.of(Map.of("personId", d))));
        add(c.owner, "crm.assign_rule", Map.of("name", "Paper", "position", 2, "interestId", paper, "how", "WORKLOAD", "people", List.of(Map.of("personId", b), Map.of("personId", d))));
        assertThat(c.get(LEAD, c.lead("name", "No rule")).get("values").get("ownerId").asString()).isEqualTo(me);
        var turn = add(c.owner, "crm.assign_rule", Map.of("name", "Others", "position", 3, "how", "TURN", "people", List.of(Map.of("personId", a), Map.of("personId", b))));
        var inSouth = c.lead("name", "In the south", "city", "feni");
        assertThat(c.text(LEAD, inSouth, "ownerId")).isEqualTo(d);
        assertThat(c.text(LEAD, inSouth, "areaId")).isEqualTo(south);
        assertThat(alerts(cat, "In the south")).isEqualTo(1);
        // Cat has one open lead now, so Bob is less busy.
        assertThat(c.text(LEAD, c.lead("name", "Paper", "interestId", paper), "ownerId")).isEqualTo(b);
        assertThat(c.text(LEAD, c.lead("name", "Mine", "mine", true), "ownerId")).isEqualTo(me);
        assertThat(c.text(LEAD, c.lead("name", "Given", "ownerId", d), "ownerId")).isEqualTo(d);
        try (var people = Executors.newFixedThreadPool(4)) {
            var work = new ArrayList<Callable<String>>();
            for (int i = 0; i < 8; i++) {
                int n = i;
                work.add(() -> c.lead("name", "Turn " + n));
            }
            var owners = new HashMap<String, Integer>();
            for (var done : people.invokeAll(work)) owners.merge(c.text(LEAD, done.get(), "ownerId"), 1, Integer::sum);
            assertThat(owners).isEqualTo(Map.of(a, 4, b, 4));
        }
        // Someone who left gets nothing more.
        everything().sql("UPDATE platform.membership SET active = false WHERE user_id = ?::uuid").param(a).update();
        for (int i = 0; i < 2; i++) assertThat(c.text(LEAD, c.lead("name", "After " + i), "ownerId")).isEqualTo(b);
        c.edit("crm.assign_rule", turn, "people", List.of()).is(422);
    }

    // Deals

    @Test
    void aDealNeedsItsInformationBeforeItMovesForward() {
        var c = new CrmDesk(signUp("Needs"));
        var deal = c.deal("Desks");
        same(c.values(DEAL, deal).get("chance"), 10);
        c.move(deal, "Talking").ok();
        var refused = c.move(deal, "Offer sent").is(422).body().get("fields");
        assertThat(refused.has("value") && refused.has("expectedOn")).isTrue();
        // A stage further on asks for what the ones before it ask for.
        assertThat(c.move(deal, "Agreeing").is(422).body().get("fields").size()).isEqualTo(3);
        c.edit(DEAL, deal, "stageId", c.stage("Offer sent"), "value", 900, "expectedOn", TODAY.plusDays(9).toString()).ok();
        same(c.values(DEAL, deal).get("chance"), 60);
        c.edit(DEAL, deal, "value", null).is(422);
        c.edit(DEAL, deal, "chance", 65).ok();
        same(c.values(DEAL, deal).get("chance"), 65);
        c.edit(DEAL, deal, "chance", 101).is(422);
        c.edit(DEAL, deal, "value", -1).is(422);
        c.move(deal, "New").ok();
        c.edit(DEAL, deal, "value", null).ok();
        c.close(deal, true, null).is(422);
        c.close(deal, false, null).is(422);
        c.edit(DEAL, deal, "value", 900, "nextStep", "Sign").ok();
        c.close(deal, true, "Too expensive").is(422);
        c.close(deal, true, "Best fit").ok();
        c.close(deal, true, "Best fit").is(409);
        c.edit(DEAL, deal, "value", 1).is(422);
        assertThat(c.values(CONTACT, c.text(DEAL, deal, "contactId")).get("customer").asBoolean()).isTrue();
        // A new deal further on is asked the same.
        c.owner.post("/api/records/crm.deal", Map.of("name", "Late", "contactId", c.text(DEAL, deal, "contactId"), "stageId", c.stage("Offer sent"))).is(422);
    }

    @Test
    void stageHistoryKeepsTheTimeSpentInEachStage() {
        var c = new CrmDesk(signUp("History"));
        var deal = c.deal("Desks");
        var sql = everything();
        // Pretends the last change happened days ago.
        java.util.function.IntConsumer days = n -> sql.sql("UPDATE crm.stage_visit SET entered_at = entered_at - make_interval(days => ?), left_at = left_at - make_interval(days => ?) WHERE deal_id = ?::uuid").params(n, n, deal).update();
        days.accept(3);
        c.move(deal, "Talking").ok();
        days.accept(5);
        c.move(deal, "New").ok();
        c.edit(DEAL, deal, "nextStep", "Call").ok();
        days.accept(2);
        c.close(deal, false, "No budget").ok();
        days.accept(10);
        c.act(DEAL, deal, "reopen").ok();
        var visits = c.visits(deal);
        assertThat(visits.size()).isEqualTo(4);
        String[] stages = {"New", "Talking", "New", "New"};
        long[] spent = {3, 5, 2, 0};
        for (int i = 0; i < 4; i++) {
            assertThat(visits.get(i).get("stage").asString()).isEqualTo(stages[i]);
            assertThat(visits.get(i).get("seconds").asLong()).isBetween(spent[i] * 86400, spent[i] * 86400 + 120);
            assertThat(visits.get(i).get("leftAt").isNull()).isEqualTo(i == 3);
        }
        assertThat(c.text(DEAL, deal, "state")).isEqualTo("OPEN");
        // Moves made at the same moment leave one open visit and no overlap.
        try (var people = Executors.newFixedThreadPool(4)) {
            int version = c.get(DEAL, deal).get("version").asInt();
            var work = new ArrayList<Callable<Integer>>();
            for (var stage : List.of(c.stage("Talking"), c.stage("Talking"), c.stage("Talking"), c.stage("Talking"))) work.add(() -> c.owner.put("/api/records/crm.deal/" + deal, Map.of("version", version, "values", Map.of("stageId", stage))).status());
            var answers = new ArrayList<Integer>();
            for (var done : people.invokeAll(work)) answers.add(done.get());
            assertThat(answers).containsExactlyInAnyOrder(200, 409, 409, 409);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        assertThat(sql.sql("SELECT count(*) FROM crm.stage_visit WHERE deal_id = ?::uuid AND left_at IS NULL").param(deal).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void severalPipelinesWithTheirOwnStagesOnABoard() {
        var c = new CrmDesk(signUp("Boards"));
        var other = add(c.owner, "crm.pipeline", Map.of("name", "Yearly"));
        var ask = add(c.owner, STAGE, Map.of("pipelineId", other, "label", "Ask", "chance", 50));
        var sign = add(c.owner, STAGE, Map.of("pipelineId", other, "label", "Sign", "chance", 90, "needsCompetitors", true));
        var deal = c.deal("Desks", "value", 1000);
        c.edit(DEAL, deal, "stageId", sign).is(422);
        c.edit(DEAL, deal, "stageId", sign, "competitors", List.of("Rival Example")).ok();
        assertThat(c.text(DEAL, deal, "pipelineId")).isEqualTo(other);
        var board = c.owner.get("/api/m/crm/board?pipeline=" + other).ok().body();
        assertThat(board.get("pipelines").size()).isEqualTo(2);
        var column = board.get("columns").get(1);
        assertThat(column.get("count").asInt()).isEqualTo(1);
        same(column.get("weighted"), 900);
        assertThat(column.get("deals").get(0).get("alerts").toString()).contains("No next step");
        c.owner.put("/api/m/crm/pipelines/" + other + "/order", Map.of("stages", List.of(sign, ask))).ok();
        assertThat(c.owner.get("/api/m/crm/board?pipeline=" + other).ok().body().get("columns").get(0).get("label").asString()).isEqualTo("Sign");
        c.owner.put("/api/m/crm/pipelines/" + other + "/order", Map.of("stages", List.of(sign))).is(409);
        c.edit("crm.pipeline", other, "name", "Contracts").ok();
        assertThat(c.text(STAGE, ask, "name")).isEqualTo("Contracts / Ask");
        c.edit(STAGE, ask, "pipelineId", c.text(STAGE, c.stage("New"), "pipelineId")).is(422);
        c.owner.post("/api/records/crm.stage/" + sign + "/archive").is(409);
        c.owner.post("/api/records/crm.pipeline/" + other + "/archive").is(409);
        c.owner.post("/api/records/crm.stage/" + ask + "/archive").ok();
        c.edit(DEAL, deal, "stageId", ask).is(422);
    }

    // Reports

    @Test
    void forecastTotalsEqualTheDealsListedUnderThem() {
        var c = new CrmDesk(signUp("Forecast"));
        var staff = addMember(c.owner, "Staff");
        var next = TODAY.withDayOfMonth(1).plusMonths(1);
        var values = List.of("100.05", "33.33", "250.15", "0.07", "999.99");
        for (int i = 0; i < values.size(); i++) {
            var deal = c.deal("Deal " + i, "value", values.get(i), "chance", 33);
            if (i < 4) c.edit(DEAL, deal, "expectedOn", (i == 0 ? TODAY.minusDays(1) : next.plusMonths(i / 2)).toString()).ok();
            if (i == 1) c.edit(DEAL, deal, "ownerId", staff.me().get("userId").asString()).ok();
        }
        c.deal("Without a value");
        var closed = c.deal("Closed", "value", 5000, "expectedOn", next.toString(), "nextStep", "Sign");
        c.close(closed, true, null).ok();
        c.owner.post("/api/records/crm.deal/" + c.deal("Archived", "value", 7000) + "/archive").ok();
        for (var question : List.of("", "ahead=1", "ahead=3", "stage=" + c.stage("New"), "stage=" + c.stage("Talking"), "owner=" + staff.me().get("userId").asString())) checkForecast(c.report("forecast", question));
        var forecast = checkForecast(c.report("forecast", ""));
        assertThat(forecast[0]).isEqualByComparingTo("1383.59");
        // The pipeline report counts the same deals.
        var pipeline = c.report("pipeline", "").get("rows");
        var total = pipeline.get(pipeline.size() - 1).get("values");
        same(total.get(1), 6);
        same(total.get(2), forecast[0]);
        same(total.get(3), forecast[1]);
        BigDecimal board = BigDecimal.ZERO;
        for (var column : c.owner.get("/api/m/crm/board").ok().body().get("columns")) board = board.add(CrmDesk.number(column.get("weighted")));
        assertThat(board).isEqualByComparingTo(forecast[1]);
    }

    /** Adds up the deals above every total. Returns the last total: value, and weighted. */
    private static BigDecimal[] checkForecast(JsonNode report) {
        BigDecimal value = BigDecimal.ZERO, weighted = BigDecimal.ZERO, allValue = BigDecimal.ZERO, allWeighted = BigDecimal.ZERO;
        JsonNode last = null;
        for (var row : report.get("rows")) {
            var v = row.get("values");
            var first = v.get(0).asString();
            if (first.startsWith("Total, ")) {
                same(v.get(5), value);
                same(v.get(7), weighted);
                value = weighted = BigDecimal.ZERO;
            } else if (first.equals("Total")) {
                last = v;
            } else if (row.hasNonNull("link")) {
                value = value.add(CrmDesk.number(v.get(5)));
                weighted = weighted.add(CrmDesk.number(v.get(7)));
                allValue = allValue.add(CrmDesk.number(v.get(5)));
                allWeighted = allWeighted.add(CrmDesk.number(v.get(7)));
            }
        }
        same(last.get(5), allValue);
        same(last.get(7), allWeighted);
        return new BigDecimal[] {allValue, allWeighted};
    }

    @Test
    void theOtherReportsCountWhatHappened() {
        var c = new CrmDesk(signUp("Reports"));
        var web = c.id("crm.source", "Website");
        var first = c.lead("name", "One", "sourceId", web);
        c.lead("name", "Two", "sourceId", web);
        c.lead("name", "Three");
        var deal = c.convert(first).ok().body().get("dealId").asString();
        c.edit(DEAL, deal, "value", 80, "expectedOn", TODAY.toString(), "nextStep", "Sign", "stageId", c.stage("Offer sent")).ok();
        c.close(deal, true, "Best price").ok();
        var lost = c.deal("Lost one", "value", 30);
        c.close(lost, false, "Too expensive").ok();
        add(c.owner, "crm.activity", Map.of("name", "Call", "kind", "CALL", "done", true, "dealId", lost));
        add(c.owner, "crm.activity", Map.of("name", "Later", "kind", "CALL", "dealId", lost, "date", TODAY.plusDays(1).toString()));
        var sources = c.report("sources", "").get("rows");
        for (var row : sources) if (row.get("values").get(0).asString().equals("Website")) {
            same(row.get("values").get(1), 2);
            same(row.get("values").get(2), 1);
            same(row.get("values").get(3), 50);
            same(row.get("values").get(5), 1);
            same(row.get("values").get(7), 80);
        }
        same(sources.get(sources.size() - 1).get("values").get(1), 3);
        same(sources.get(sources.size() - 1).get("values").get(4), 2);
        var conversion = c.report("conversion", "").toString();
        assertThat(conversion).contains("Leads added").contains("33.3").contains("Closed, and won");
        for (var row : c.report("conversion", "").get("rows")) {
            var v = row.get("values");
            if (v.get(0).asString().equals("New")) {
                same(v.get(1), 2);
                same(v.get(2), 1);
            }
            if (v.get(0).asString().equals("Closed, and won")) same(v.get(3), 50);
        }
        assertThat(c.report("reasons", "").toString()).contains("Won: Best price").contains("Lost: Too expensive");
        var activity = c.report("activity", "").get("rows");
        same(activity.get(activity.size() - 1).get("values").get(5), 1);
        var open = c.deal("Quiet");
        assertThat(c.report("attention", "").toString()).contains("Quiet").contains("No next step").contains(open).doesNotContain("Lost one");
    }

    // Alerts and the timeline

    @Test
    void ownersHearOnceAWeekAboutDealsThatStandStill() {
        var c = new CrmDesk(signUp("Alerts"));
        var quiet = c.deal("Quiet deal");
        c.deal("Good deal", "nextStep", "Call", "nextStepOn", TODAY.plusDays(2).toString());
        var planned = c.deal("Planned deal");
        add(c.owner, "crm.activity", Map.of("name", "Visit", "kind", "MEETING", "dealId", planned, "date", TODAY.plusDays(2).toString()));
        c.owner.daily();
        c.owner.daily();
        assertThat(alerts(c.owner, "Quiet deal: No next step")).isEqualTo(1);
        assertThat(alerts(c.owner, "Good deal:") + alerts(c.owner, "Planned deal:")).isZero();
        everything().sql("UPDATE crm.deal_alert SET told_on = told_on - 7 WHERE deal_id = ?::uuid").param(quiet).update();
        c.owner.daily();
        assertThat(alerts(c.owner, "Quiet deal: No next step")).isEqualTo(2);
        c.edit(DEAL, quiet, "nextStep", "Call").ok();
        everything().sql("UPDATE crm.stage_visit SET entered_at = entered_at - interval '20 days' WHERE deal_id = ?::uuid").param(quiet).update();
        everything().sql("UPDATE crm.deal SET created_at = created_at - interval '20 days' WHERE id = ?::uuid").param(quiet).update();
        c.owner.daily();
        assertThat(alerts(c.owner, "Quiet deal: Nothing happened for 2_ days")).isEqualTo(1);
        add(c.owner, "crm.activity", Map.of("name", "Rang", "kind", "CALL", "done", true, "dealId", quiet));
        c.owner.daily();
        assertThat(c.count("SELECT count(*) FROM crm.deal_alert WHERE company_id = ?", c.owner.companyId())).isZero();
    }

    @Test
    void oneTimelineShowsEverything() {
        var c = new CrmDesk(signUp("Timeline"));
        var lead = c.lead("name", "Ada", "email", "ada@example.test");
        c.owner.post("/api/records/crm.lead/" + lead + "/comments", Map.of("text", "Sounds keen", "mentions", List.of())).ok();
        var deal = c.convert(lead).ok().body().get("dealId").asString();
        c.move(deal, "Talking").ok();
        c.owner.post("/api/records/crm.deal/" + deal + "/tasks", Map.of("title", "Send samples")).ok();
        var meeting = add(c.owner, "crm.activity", Map.of("name", "Visit", "kind", "MEETING", "dealId", deal, "date", TODAY.plusDays(3).toString(), "time", "9:30", "minutes", 45));
        assertThat(c.text("crm.activity", meeting, "time")).isEqualTo("09:30");
        c.owner.post("/api/records/crm.activity", Map.of("name", "Bad", "kind", "CALL")).is(422);
        c.owner.post("/api/records/crm.activity", Map.of("name", "Bad", "kind", "CALL", "dealId", deal, "time", "25:00")).is(422);
        c.owner.post("/api/records/crm.activity", Map.of("name", "Bad", "kind", "CALL", "dealId", deal, "done", true, "date", TODAY.plusDays(3).toString())).is(422);
        var timeline = c.owner.get("/api/m/crm/timeline/crm.deal/" + deal).ok().body();
        assertThat(timeline.get("planned").toString()).contains("Visit").contains("Send samples");
        assertThat(timeline.get("past").toString()).contains("Sounds keen").contains("Talking").contains("STAGE");
        c.act("crm.activity", meeting, "done").ok();
        assertThat(c.text("crm.activity", meeting, "date")).isEqualTo(TODAY.toString());
        c.owner.get("/api/m/crm/timeline/contacts.contact/" + deal).is(404);
    }

    // Emails

    @Test
    void aPersonWhoOptsOutReceivesNoMoreEmails() {
        var c = new CrmDesk(signUp("Emails"));
        var to = "ada" + System.nanoTime() + "@example.test";
        var lead = c.lead("name", "Ada Example", "email", to, "value", 1234);
        c.owner.post("/api/records/crm.email_template", Map.of("name", "Bad", "subject", "Hi", "text", "Dear {nickname}")).is(422);
        var template = add(c.owner, "crm.email_template", Map.of("name", "Hello", "subject", "Hello {first_name}", "text", "About {value} from {company}"));
        var filled = c.owner.post("/api/m/crm/emails/fill", Map.of("type", LEAD, "id", lead, "templateId", template)).ok().body();
        assertThat(filled.get("subject").asString()).isEqualTo("Hello Ada");
        assertThat(filled.get("text").asString()).contains("BDT").contains("1,234").contains("Emails");
        var email = Map.of("type", LEAD, "id", lead, "subject", "Hello Ada", "text", "Good day");
        c.owner.post("/api/m/crm/emails", email).ok();
        assertThat(emailsTo(to)).isEqualTo(1);
        assertThat(c.owner.get("/api/m/crm/timeline/crm.lead/" + lead).ok().body().get("past").toString()).contains("Good day");
        var code = lastEmailTo(to).replaceAll("(?s).*/open/crm/stop/(\\S+).*", "$1");
        var outside = new Browser();
        // Only looking at the page changes nothing: mail programs open links by themselves.
        assertThat(outside.get("/api/open/crm/stop/" + code).ok().body().get("stopped").asBoolean()).isFalse();
        c.owner.post("/api/m/crm/emails", email).ok();
        assertThat(outside.post("/api/open/crm/stop/" + code).ok().body().get("stopped").asBoolean()).isTrue();
        outside.post("/api/open/crm/stop/" + code).ok();
        c.owner.post("/api/m/crm/emails", email).is(422);
        // It is about the person, so another lead, a deal and other capitals make no difference.
        var again = c.lead("name", "Ada again", "email", to.toUpperCase());
        c.owner.post("/api/m/crm/emails", Map.of("type", LEAD, "id", again, "subject", "Hello", "text", "Hello")).is(422);
        var deal = c.convert(lead).ok().body().get("dealId").asString();
        c.owner.post("/api/m/crm/emails", Map.of("type", DEAL, "id", deal, "subject", "Hello", "text", "Hello")).is(422);
        assertThat(emailsTo(to)).isEqualTo(2);
        outside.get("/api/open/crm/stop/" + code.substring(0, code.length() - 2) + "zz").is(404);
        outside.get("/api/open/crm/stop/nothing").is(404);
    }

    // From outside

    private String form(CrmDesk c) {
        return c.text("crm.web_form", add(c.owner, "crm.web_form", Map.of("name", "Site", "title", "Write to us", "sourceId", c.id("crm.source", "Website"))), "code");
    }

    @Test
    void aWebFormMakesOneLeadAndCatchesSpam() {
        var c = new CrmDesk(signUp("Form"));
        var code = form(c);
        var outside = new Browser();
        assertThat(outside.get("/api/open/crm/form/" + code).ok().body().get("company").asString()).isEqualTo("Form");
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Ada", "email", "ada@example.test", "website", "http://spam.example")).ok();
        assertThat(c.find(LEAD, "name", "Ada").size()).isZero();
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Ada")).is(422);
        outside.post("/api/open/crm/form/" + code, Map.of("email", "ada@example.test")).is(422);
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Ada", "email", "ada at home")).is(422);
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Ada", "email", "ada@example.test", "message", "Do you sell desks?")).ok();
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Ada", "email", "ADA@example.test", "message", "Hello again")).ok();
        var leads = c.find(LEAD, "email", "ada@example.test");
        assertThat(leads.size()).isEqualTo(1);
        var id = leads.get(0).get("id").asString();
        assertThat(c.text(LEAD, id, "sourceId")).isEqualTo(c.id("crm.source", "Website"));
        assertThat(c.owner.get("/api/m/crm/timeline/crm.lead/" + id).ok().body().toString()).contains("desks?").contains("Hello again");
        for (int i = 0; i < 8; i++) outside.post("/api/open/crm/form/" + code, Map.of("name", "P" + i, "phone", "0000 100 " + i)).ok();
        outside.post("/api/open/crm/form/" + code, Map.of("name", "Too many", "phone", "0000")).is(429);
        assertThat(c.find(LEAD, "name", "Too many").size()).isZero();
        c.owner.post("/api/records/crm.web_form/" + c.id("crm.web_form", "Site") + "/archive").ok();
        outside.get("/api/open/crm/form/" + code).is(404);
    }

    @Test
    void aFormStopsWhenTheModuleIsOff() {
        var c = new CrmDesk(signUp("Off"));
        var code = form(c);
        everything().sql("UPDATE platform.company SET modules_off = '{crm}' WHERE id = ?").param(c.owner.companyId()).update();
        new Browser().get("/api/open/crm/form/" + code).is(404);
    }

    @Test
    void emailsBecomeLeadsOnceThroughTheApi() throws Exception {
        var c = new CrmDesk(signUp("Inbound"));
        var key = c.owner.post("/api/api-keys", Map.of("name", "Mail", "roleId", c.owner.roleId("Staff"))).ok().body().get("key").asString();
        var http = HttpClient.newHttpClient();
        java.util.function.BiFunction<String, Map<String, Object>, HttpResponse<String>> send = (with, body) -> {
            try {
                return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/m/crm/inbound-email")).header("Content-Type", "application/json").header("Authorization", "Bearer " + with)
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        };
        Map<String, Object> email = Map.of("messageId", "<1@example.test>", "from", "\"Ada Example\" <ada@example.test>", "subject", "Prices", "text", "What does a desk cost?");
        assertThat(send.apply("mk_wrong", email).statusCode()).isEqualTo(401);
        var first = send.apply(key, email);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        var id = json.readTree(first.body()).get("id").asString();
        assertThat(json.readTree(first.body()).get("added").asBoolean()).isTrue();
        assertThat(json.readTree(send.apply(key, email).body()).get("id").asString()).isEqualTo(id);
        assertThat(c.text(LEAD, id, "name")).isEqualTo("Ada Example");
        assertThat(c.text(LEAD, id, "sourceId")).isEqualTo(c.id("crm.source", "Email"));
        assertThat(json.readTree(send.apply(key, Map.of("messageId", "<2@example.test>", "from", "ada@example.test", "text", "And two?")).body()).get("id").asString()).isEqualTo(id);
        assertThat(c.count("SELECT count(*) FROM crm.activity WHERE company_id = ?", c.owner.companyId())).isEqualTo(2);
        var deal = c.convert(id).ok().body().get("dealId").asString();
        var third = json.readTree(send.apply(key, Map.of("messageId", "<3@example.test>", "from", "ada@example.test", "text", "I will take it")).body());
        assertThat(third.get("type").asString() + third.get("id").asString()).isEqualTo(DEAL + deal);
        assertThat(send.apply(key, Map.of("from", "ada@example.test")).statusCode()).isEqualTo(422);
        assertThat(send.apply(key, Map.of("messageId", "x", "from", "nobody")).statusCode()).isEqualTo(422);
    }

    @Test
    void aCalendarAddressShowsOnlyMyOwnAndEndsWithMyAccess() {
        var c = new CrmDesk(signUp("Calendar"));
        var staff = addMember(c.owner, "Staff");
        var deal = c.deal("Desks", "nextStep", "Send, then call", "nextStepOn", TODAY.plusDays(4).toString());
        add(c.owner, "crm.activity", Map.of("name", "Visit; bring samples", "kind", "MEETING", "dealId", deal, "date", TODAY.plusDays(1).toString(), "time", "14:30", "minutes", 45, "place", "Main street, 5"));
        add(staff, "crm.activity", Map.of("name", "Staff call", "kind", "CALL", "contactId", c.customer("Other", "other@example.test"), "date", TODAY.plusDays(1).toString()));
        var old = path(c.owner.post("/api/crm/calendar").ok());
        var mine = path(c.owner.post("/api/crm/calendar").ok());
        var outside = new Browser();
        assertThat(outside.download("GET", old, null).statusCode()).isEqualTo(404);
        var file = outside.download("GET", mine, null);
        assertThat(file.headers().firstValue("Content-Type").orElse("")).startsWith("text/calendar");
        var text = new String(file.body(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(text).startsWith("BEGIN:VCALENDAR\r\n").contains("SUMMARY:Visit\\; bring samples").contains("DTSTART:" + TODAY.plusDays(1).toString().replace("-", "") + "T083000Z").contains("DURATION:PT45M")
                .contains("LOCATION:Main street\\, 5").contains("SUMMARY:Send\\, then call\\, Desks").doesNotContain("Staff call");
        assertThat(text.lines().allMatch(l -> l.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 75)).isTrue();
        var theirs = path(staff.post("/api/crm/calendar").ok());
        assertThat(new String(outside.download("GET", theirs, null).body())).contains("Call: Staff call").doesNotContain("bring samples");
        everything().sql("UPDATE platform.membership SET active = false WHERE user_id = (SELECT id FROM platform.app_user WHERE email = ?)").param(staff.email).update();
        assertThat(outside.download("GET", theirs, null).statusCode()).isEqualTo(404);
        c.owner.delete("/api/crm/calendar").ok();
        assertThat(outside.download("GET", mine, null).statusCode()).isEqualTo(404);
    }

    private static String path(Answer answer) { return URI.create(answer.body().get("address").asString()).getPath(); }

    // Permissions

    @Test
    void everyStepNeedsItsPermission() {
        var c = new CrmDesk(signUp("Permissions"));
        var lead = c.lead("name", "Ada", "email", "ada@example.test");
        var deal = c.deal("Desks", "value", 5, "nextStep", "Sign", "expectedOn", TODAY.toString());
        var reason = c.id("crm.reason", "No budget");
        c.owner.post("/api/roles", Map.of("name", "Nothing", "permissions", Map.of("contacts.contact.view", "ALL"))).ok();
        var nobody = addMember(c.owner, "Nothing");
        for (var path : List.of("board", "leads/" + lead + "/duplicates", "deals/" + deal + "/stages", "timeline/crm.deal/" + deal)) nobody.get("/api/m/crm/" + path).is(403);
        nobody.post("/api/m/crm/leads/" + lead + "/convert").is(403);
        nobody.post("/api/m/crm/inbound-email", Map.of("messageId", "a", "from", "a@example.test")).is(403);
        nobody.get("/api/crm/calendar").is(403);
        nobody.post("/api/crm/calendar").is(403);
        // Staff see all, add, and change their own.
        var staff = addMember(c.owner, "Staff");
        staff.get("/api/m/crm/board").ok();
        staff.post("/api/m/crm/leads/" + lead + "/convert").is(403);
        staff.post("/api/m/crm/leads/" + lead + "/close", Map.of("reasonId", reason)).is(403);
        staff.post("/api/m/crm/deals/" + deal + "/close", Map.of("won", false, "reasonId", reason)).is(403);
        c.edit(staff, DEAL, deal, "stageId", c.stage("Talking")).is(404);
        staff.post("/api/m/crm/emails", Map.of("type", LEAD, "id", lead, "subject", "Hi", "text", "Hi")).is(403);
        staff.post("/api/m/crm/emails/fill", Map.of("type", LEAD, "id", lead)).is(403);
        nobody.post("/api/m/crm/start").is(403);
        staff.put("/api/m/crm/pipelines/" + c.id("crm.pipeline", "Sales") + "/order", Map.of("stages", List.of())).is(403);
        for (var report : List.of("pipeline", "forecast", "conversion", "sources", "activity", "reasons", "attention")) nobody.get("/api/reports/crm." + report).is(403);
        var own = add(staff, LEAD, Map.of("name", "Their own"));
        staff.post("/api/m/crm/leads/" + own + "/convert").ok();
        c.close(deal, false, "No budget").ok();
        assertThat(staff.post("/api/records/crm.deal/" + deal + "/actions/reopen").status()).isEqualTo(403);
        // Someone who sees only their own deals finds only those on the board.
        c.owner.post("/api/roles", Map.of("name", "Own deals", "permissions", Map.of("crm.deal.view", "OWN"))).ok();
        var limited = addMember(c.owner, "Own deals");
        assertThat(limited.get("/api/m/crm/board").ok().body().get("columns").get(0).get("count").asInt()).isZero();
        assertThat(staff.get("/api/m/crm/board").ok().body().get("columns").get(0).get("count").asInt()).isEqualTo(1);
    }

    @Test
    void theFirstDealSetsUpTheFirstPipelineOnce() throws Exception {
        var owner = signUp("Fresh");
        var staff = addMember(owner, "Staff");
        var contact = add(owner, CONTACT, Map.of("name", "Buyer", "kind", "PERSON"));
        try (var people = Executors.newFixedThreadPool(3)) {
            var work = new ArrayList<Callable<String>>();
            for (int i = 0; i < 3; i++) work.add(() -> add(staff, DEAL, Map.of("name", "First", "contactId", contact)));
            for (var done : people.invokeAll(work)) done.get();
        }
        assertThat(owner.get("/api/m/crm/board").ok().body().get("pipelines").size()).isEqualTo(1);
        owner.post("/api/m/crm/start").ok();
        assertThat(owner.get("/api/m/crm/board").ok().body().get("columns").size()).isEqualTo(4);
    }

    @Test
    void theBestLeadsHaveTheMostPointsAndSayWhy() {
        var owner = signUp("Scores");
        var rules = "crm.score_rule";
        var lead = add(owner, LEAD, Map.of("name", "Rina", "email", "rina@example.test", "value", 500));
        assertThat(owner.get("/api/records/crm.lead/" + lead).ok().body().get("record").get("values").get("score").isNull()).isTrue();
        var mail = add(owner, rules, Map.of("name", "Email known", "what", "EMAIL", "points", 10));
        add(owner, rules, Map.of("name", "Large", "what", "VALUE", "number", 400, "points", 20));
        add(owner, rules, Map.of("name", "Talked lately", "what", "ACTIVE", "number", 7, "points", 15));
        add(owner, rules, Map.of("name", "Phone known", "what", "PHONE", "points", 5));
        add(owner, rules, Map.of("name", "Gone quiet", "what", "SILENT", "number", 14, "points", -30));
        owner.post("/api/records/" + rules, Map.of("name", "Which source", "what", "SOURCE", "points", 5)).is(422);
        owner.post("/api/records/" + rules, Map.of("name", "Half days", "what", "SILENT", "number", 1.5, "points", 5)).is(422);
        assertThat(score(owner, lead)).isEqualTo(30);
        add(owner, "crm.activity", Map.of("name", "Call", "kind", "CALL", "leadId", lead, "done", true));
        assertThat(score(owner, lead)).isEqualTo(45);
        assertThat(owner.get("/api/m/crm/leads/" + lead + "/score").ok().body().valueStream().map(r -> r.get("text").asString())).containsExactly("Large", "Talked lately", "Email known");

        everything().sql("UPDATE crm.activity SET date = date - 20 WHERE company_id = ?").param(owner.companyId()).update();
        everything().sql("UPDATE crm.lead SET created_at = created_at - interval '30 days' WHERE company_id = ?").param(owner.companyId()).update();
        owner.daily();
        assertThat(score(owner, lead)).isZero();
        owner.post("/api/records/" + rules + "/" + mail + "/archive").ok();
        assertThat(score(owner, lead)).isEqualTo(-10);
    }

    private static int score(Browser owner, String lead) { return owner.get("/api/records/crm.lead/" + lead).ok().body().get("record").get("values").get("score").asInt(); }

    @Test
    void aStageTellsSellersWhatToDo() {
        var owner = signUp("Guide");
        owner.post("/api/m/crm/start").ok();
        var stage = owner.post("/api/records/crm.stage/find", Map.of()).ok().body().get("rows").valueStream().filter(r -> r.get("values").get("position").asInt() == 1).findFirst().orElseThrow();
        owner.put("/api/records/crm.stage/" + stage.get("id").asString(), Map.of("version", stage.get("version").asInt(), "values", Map.of("guide", "Ask who decides."))).ok();
        var deal = add(owner, DEAL, Map.of("name", "Shop", "stageId", stage.get("id").asString(), "contactId", add(owner, CONTACT, Map.of("name", "Buyer", "kind", "PERSON"))));
        assertThat(owner.get("/api/m/crm/deals/" + deal + "/stages").ok().body().get("guide").asString()).isEqualTo("Ask who decides.");
    }

    @Test
    void aSellerPromisesAndAManagerAgrees() {
        var owner = signUp("Targets");
        var c = new CrmDesk(owner);
        var seller = addMember(owner, "Staff");
        var me = seller.me().get("userId").asString();
        var type = "crm.target";
        Map<String, Object> values = Map.of("personId", me, "startsOn", TODAY.minusDays(10).toString(), "endsOn", TODAY.plusDays(10).toString(), "target", 1000);
        assertThat(seller.post("/api/records/" + type, values).status()).isIn(403, 422);
        var id = add(owner, type, values);
        owner.post("/api/records/" + type, values).is(422);
        java.util.function.BiFunction<Browser, Map<String, Object>, Answer> edit = (who, change) -> who.put("/api/records/" + type + "/" + id, Map.of("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", change));
        edit.apply(owner, Map.of("promised", 900)).is(422);
        edit.apply(seller, Map.of("target", 1)).is(422);
        var act = "/api/records/" + type + "/" + id + "/actions/";
        seller.post(act + "promise").is(409);
        edit.apply(seller, Map.of("promised", 900)).ok();
        seller.post(act + "promise").ok();
        assertThat(seller.post(act + "agree").status()).isIn(403, 409);
        owner.post(act + "agree").ok();
        edit.apply(seller, Map.of("promised", 1)).is(422);
        var deal = c.convert(c.lead("name", "Bo", "email", "bo" + System.nanoTime() + "@example.test")).ok().body().get("dealId").asString();
        everything().sql("UPDATE crm.deal SET owner_id = ?::uuid, value = 400, state = 'WON', closed_on = ?::date WHERE id = ?::uuid").params(me, TODAY.toString(), deal).update();
        var row = owner.get("/api/reports/crm.targets").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(Books.number(row.get(3))).isEqualByComparingTo("400");
        assertThat(Books.number(row.get(4))).isEqualByComparingTo("40");
        assertThat(row.get(7).asString()).isEqualTo("Yes");
        assertThat(Books.number(row.get(8))).isEqualByComparingTo("-500");
    }

    @Test
    void aPartnerGetsAPartOfWhatTheyBringAndAPlanShowsWhoDecides() {
        var c = new CrmDesk(signUp("Partners"));
        var buyer = c.customer("Big buyer", "big@example.test");
        var boss = c.customer("The boss", "boss@example.test");
        var partner = add(c.owner, "crm.partner", Map.of("contactId", c.customer("Finder", "finder@example.test"), "percent", 10));
        var deal = c.deal("Large order", "contactId", buyer, "value", 2000, "partnerId", partner, "expectedOn", TODAY, "nextStep", "Call");
        same(c.values("crm.deal", deal).get("partnerPercent"), 10);
        // What was agreed for a deal stays when the partner's part changes.
        c.edit("crm.partner", partner, "percent", 20).ok();
        c.owner.post("/api/m/crm/deals/" + deal + "/close", Map.of("won", true, "reasonId", c.find("crm.reason", "kind", "WON").get(0).get("id").asString())).ok();
        add(c.owner, "crm.account_plan", Map.of("name", "This year", "contactId", buyer, "startsOn", TODAY.minusDays(2), "endsOn", TODAY.plusDays(300), "goal", 5000, "people", List.of(Map.of("contactId", boss, "role", "DECIDES", "view", "FOR"))));
        var partners = c.owner.get("/api/reports/crm.partners?from=" + TODAY.minusDays(2) + "&to=" + TODAY.plusDays(2)).ok().body().get("result").get("rows");
        same(partners.get(partners.size() - 1).get("values").get(5), 200);
        var plan = c.owner.get("/api/reports/crm.plans").ok().body().get("result").get("rows").get(0).get("values");
        same(plan.get(4), 2000);
        assertThat(plan.get(8).asString()).isEqualTo("The boss");
    }

    @Test
    void aSharedDealCountsForEachSeller() {
        var c = new CrmDesk(signUp("Sharing"));
        var staff = addMember(c.owner, "Staff");
        String me = c.owner.me().get("userId").asString(), other = staff.me().get("userId").asString();
        for (var person : List.of(me, other)) add(c.owner, "crm.target", Map.of("personId", person, "startsOn", TODAY.minusDays(3), "endsOn", TODAY.plusDays(30), "target", 1000));
        c.owner.post("/api/records/crm.deal", Map.of("name", "Too much", "contactId", c.customer("A", "a@example.test"), "shares", List.of(Map.of("personId", other, "percent", 101)))).is(422);
        c.owner.post("/api/records/crm.deal", Map.of("name", "Owner twice", "contactId", c.customer("B", "b@example.test"), "shares", List.of(Map.of("personId", me, "percent", 10)))).is(422);
        var deal = c.deal("Together", "value", 1000, "expectedOn", TODAY, "nextStep", "Call", "shares", List.of(Map.of("personId", other, "percent", 30)));
        c.owner.post("/api/m/crm/deals/" + deal + "/close", Map.of("won", true, "reasonId", c.find("crm.reason", "kind", "WON").get(0).get("id").asString())).ok();
        var won = new java.util.ArrayList<BigDecimal>();
        for (var row : c.owner.get("/api/reports/crm.targets").ok().body().get("result").get("rows")) won.add(CrmDesk.number(row.get("values").get(3)).stripTrailingZeros());
        assertThat(won.stream().map(BigDecimal::toPlainString)).containsExactlyInAnyOrder("700", "300", "1000");
    }

    @Test
    void followUpEmailsGoOutUntilThePersonReplies() {
        var owner = signUp("Sequences");
        var c = new CrmDesk(owner);
        assertThat(owner.post("/api/records/crm.sequence", Map.of("name", "Bad", "steps", List.of(Map.of("afterDays", 0, "subject", "Hi {nobody}", "text", "Hi")))).status()).isEqualTo(422);
        var sequence = Fill.add(owner, "crm.sequence", Map.of("name", "Twice", "steps", List.of(Map.of("afterDays", 0, "subject", "Hello {first_name}", "text", "First"), Map.of("afterDays", 3, "subject", "Again", "text", "Second"))));
        var email = newEmail();
        var lead = c.lead("name", "Ada Example", "email", email);
        var wish = Map.of("type", "crm.lead", "id", lead, "sequenceId", sequence);
        owner.post("/api/m/crm/follow-ups", wish).ok();
        assertThat(owner.post("/api/m/crm/follow-ups", wish).status()).as("one at a time").isEqualTo(409);
        var path = "/api/m/crm/follow-ups/crm.lead/" + lead;
        var now = owner.get(path).ok().body().get(0);
        assertThat(now.get("sent").asInt()).isEqualTo(1);
        assertThat(now.get("nextOn").asString()).isEqualTo(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).plusDays(3).toString());
        assertThat(everything().sql("SELECT count(*) FROM crm.activity WHERE lead_id = ?::uuid AND name = 'Hello Ada' AND kind = 'EMAIL'").param(lead).query(Integer.class).single()).isEqualTo(1);
        var next = everything().sql("UPDATE crm.follow_up SET next_on = current_date - 1 WHERE lead_id = ?::uuid AND state = 'RUNNING'").param(lead);
        next.update();
        owner.daily();
        assertThat(owner.get(path).ok().body().get(0).get("state").asString()).isEqualTo("DONE");
        assertThat(everything().sql("SELECT count(*) FROM crm.activity WHERE lead_id = ?::uuid AND kind = 'EMAIL'").param(lead).query(Integer.class).single()).isEqualTo(2);

        // A reply ends it, and the next morning sends nothing.
        owner.post("/api/m/crm/follow-ups", wish).ok();
        owner.post("/api/m/crm/inbound-email", Map.of("messageId", "<" + email + ">", "from", email, "subject", "Re: Hello", "text", "Yes please")).ok();
        now = owner.get(path).ok().body().get(0);
        assertThat(now.get("state").asString()).isEqualTo("STOPPED");
        assertThat(now.get("reason").asString()).isEqualTo("They replied");

        // Closing the lead ends it too.
        owner.post("/api/m/crm/follow-ups", wish).ok();
        everything().sql("UPDATE crm.lead SET archived_at = now() WHERE id = ?::uuid").param(lead).update();
        everything().sql("UPDATE crm.follow_up SET next_on = current_date - 1 WHERE lead_id = ?::uuid AND state = 'RUNNING'").param(lead).update();
        owner.daily();
        assertThat(owner.get(path).ok().body().get(0).get("reason").asString()).isEqualTo("The lead was closed");
        assertThat(signUp("Others").get(path).status()).isEqualTo(404);
    }

    @Test
    void customersInCareHaveAHealthWithReasonsAndARenewalDeal() {
        var owner = signUp("Care");
        var c = new CrmDesk(owner);
        owner.post("/api/m/crm/start").ok();
        var customer = c.customer("Big buyer", newEmail());
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"));
        var renews = today.plusDays(30);
        var care = Fill.add(owner, "crm.care", Map.of("contactId", customer, "feeling", "UNSURE", "renewsOn", renews.toString(), "everyMonths", 12, "value", 500, "ownerId", owner.me().get("userId").asString()));
        assertThat(owner.post("/api/records/crm.care", Map.of("contactId", customer, "feeling", "GOOD")).status()).isEqualTo(422);
        assertThat(c.values("crm.care", care).get("score").asInt()).isEqualTo(85);

        everything().sql("UPDATE crm.care SET created_at = now() - interval '90 days' WHERE id = ?::uuid").param(care).update();
        owner.daily();
        assertThat(c.text("crm.care", care, "health")).isEqualTo("WATCH");
        var view = owner.get("/api/m/crm/care/" + care).ok().body();
        assertThat(view.get("score").asInt()).isEqualTo(65);
        assertThat(view.get("reasons").size()).isEqualTo(2);

        var deal = c.text("crm.care", care, "renewalId");
        assertThat(c.text("crm.deal", deal, "expectedOn")).isEqualTo(renews.toString());
        owner.daily();
        assertThat(everything().sql("SELECT count(*) FROM crm.deal WHERE contact_id = ?::uuid").param(customer).query(Integer.class).single()).as("one deal for each renewal").isEqualTo(1);
        c.close(deal, true, null).ok();
        assertThat(c.text("crm.care", care, "renewsOn")).isEqualTo(renews.plusMonths(12).toString());
        assertThat(c.values("crm.care", care).get("renewalId").isNull()).isTrue();
    }

    @Test
    void aVisitorPicksAFreeTimeAndCallsItOff() {
        var owner = signUp("Meet");
        var c = new CrmDesk(owner);
        owner.post("/api/m/crm/start").ok();
        var me = owner.me().get("userId").asString();
        owner.post("/api/records/crm.meeting_page", Map.of("name", "None", "title", "x", "days", "ALL", "minutes", 30, "fromTime", "17:00", "toTime", "09:00", "kind", "MEETING", "who", "ONE")).is(422);
        var page = Fill.add(owner, "crm.meeting_page", Map.of("name", "Demo", "title", "Product demo", "days", "ALL", "minutes", 60, "fromTime", "9:00", "toTime", "12:00", "ahead", 5, "kind", "MEETING", "who", "ALL", "people", java.util.List.of(Map.of("userId", me))));
        var road = "/api/open/crm/meet/" + c.text("crm.meeting_page", page, "code");
        var zone = java.time.ZoneId.of("Asia/Dhaka");
        var day = java.time.LocalDate.now(zone).plusDays(2);
        // 10:30 to 11:00 is taken, so 10:00 is not offered on that day.
        c.edit("crm.meeting_page", page, "notice", 0).ok();
        Fill.add(owner, "crm.activity", CrmDesk.with("name", "Other call", "kind", "CALL", "date", day.toString(), "time", "10:30", "minutes", 30, "contactId", c.customer("Busy one", newEmail()), "ownerId", me));
        var visitor = new Browser();
        java.util.function.Supplier<java.util.List<String>> free = () -> {
            var times = new java.util.ArrayList<String>();
            visitor.get(road).ok().body().get("free").forEach(t -> { var at = java.time.OffsetDateTime.parse(t.asString()).atZoneSameInstant(zone); if (at.toLocalDate().equals(day)) times.add(at.toLocalTime().toString()); });
            return times;
        };
        assertThat(free.get()).containsExactly("09:00", "11:00");
        var email = newEmail();
        var at = day.atTime(9, 0).atZone(zone).toOffsetDateTime().toString();
        visitor.post(road, Map.of("at", day.atTime(10, 0).atZone(zone).toOffsetDateTime().toString(), "name", "Vera", "email", email)).is(422);
        visitor.post(road, Map.of("at", at, "name", "Vera", "email", email, "message", "Show me")).ok();
        visitor.post(road, Map.of("at", at, "name", "Late", "email", newEmail())).is(422);
        assertThat(free.get()).containsExactly("11:00");
        var lead = c.find("crm.lead", "email", email).get(0).get("id").asString();
        assertThat(everything().sql("SELECT time FROM crm.activity WHERE lead_id = ?::uuid AND kind = 'MEETING' AND NOT done").param(lead).query(String.class).single()).isEqualTo("09:00");
        worker.runWaiting();
        var token = java.util.regex.Pattern.compile("/open/meeting/(\\S+)").matcher(lastEmailTo(email));
        assertThat(token.find()).isTrue();
        var mine = "/api/open/crm/meeting/" + token.group(1);
        assertThat(visitor.get(mine).ok().body().get("calledOff").asBoolean()).isFalse();
        visitor.post(mine + "/off").ok();
        visitor.post(mine + "/off").ok();
        assertThat(visitor.get(mine).ok().body().get("calledOff").asBoolean()).isTrue();
        assertThat(free.get()).containsExactly("09:00", "11:00");
    }
}
