package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.LawDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Daily;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

class LawTest extends IntegrationTest {
    @Autowired List<Daily> mornings;
    @Autowired TransactionTemplate transaction;

    @Test void confidentialMatterStaysOutOfListsReportsFilesAndOtherCompanies() {
        var owner = signUp("Private Files");
        var g = new LawDesk(owner);
        var hidden = g.open("Confidential quarry lease", g.client, "confidential", true, "field", "Quarry law");
        var file = g.file(hidden, "private.txt");
        var other = addMember(owner, "Owner");
        other.get(path(hidden)).is(404);
        other.get("/api/records/" + MATTER + "/" + hidden).is(404);
        other.get(path(hidden) + "/files/" + file).is(404);
        assertThat(other.post("/api/records/" + MATTER + "/find", Map.of()).ok().body().get("rows")).isEmpty();
        assertThat(other.get("/api/reports/law.fields").ok().body().toString()).doesNotContain("Quarry law");
        assertThat(other.post("/api/search", with("text", "Confidential quarry lease")).ok().body()).isEmpty();
        var picture = java.util.Base64.getDecoder().decode(Fill.PNG);
        var genericFile = id(owner.upload("/api/files/of/" + MATTER + "/" + hidden, "court.png", picture));
        var pictures = "/api/files/pictures/" + MATTER;
        assertThat(owner.post(pictures, with("ids", List.of(hidden))).ok().body().get(hidden).asString()).isEqualTo(genericFile);
        assertThat(other.post(pictures, with("ids", List.of(hidden))).ok().body().size()).isZero();
        g.ask("Open office inquiry", g.client("Other client", newEmail()));
        owner.post("/api/connections/lists-out", with("title", "Matter list", "recordType", MATTER, "fields", List.of("name"), "format", "json", "place", "address")).ok();
        var address = owner.get("/api/connections/lists-out").ok().body().get(0).get("address").asString();
        var sharedList = new Browser().get(java.net.URI.create(address).getPath()).ok().body().get("data");
        assertThat(sharedList).hasSize(1);
        assertThat(sharedList.get(0).get("name").asString()).isEqualTo("Open office inquiry");
        signUp("Another Office").get(path(hidden)).is(404);
        owner.put(path(hidden) + "/team", with("lawyerId", g.details(hidden).get("personId").asString(), "people", List.of(other.me().get("userId").asString()), "confidential", true)).ok();
        other.get(path(hidden)).ok();
    }

    @Test void matchingFormerNamesEmailAndPhoneRequiresClearanceWithoutNamingASecretMatter() {
        var owner = signUp("Conflicts");
        var g = new LawDesk(owner);
        var hidden = g.open("Private dispute", g.client, "confidential", true);
        owner.post(path(hidden) + "/parties", with("role", "WITNESS", "name", "Anisa Faruk", "formerNames", List.of("Anisa Rehman"), "email", "anisa@example.net", "phone", "+880 1712 555 001")).ok();
        var next = g.ask("A new inquiry", g.client("Different Company", newEmail()));
        owner.post(path(next) + "/parties", with("role", "OTHER_SIDE", "name", "Anisa Rahman", "email", "ANISA@example.net", "phone", "+8801712555001")).ok();
        var lawyer = addMember(owner, "Owner");
        var check = lawyer.get(path(next) + "/conflicts").ok().body();
        assertThat(check.get("confidential").asInt()).isEqualTo(1);
        assertThat(check.get("hits")).isEmpty();
        assertThat(check.toString()).doesNotContain(hidden, "Private dispute");
        lawyer.post(path(next) + "/state", with("state", "OPEN")).is(422);
        lawyer.post(path(next) + "/conflicts", with("reason", "Same witness in a separate, cleared matter")).ok();
        lawyer.post(path(next) + "/state", with("state", "OPEN")).ok();
    }

    @Test void workingDeadlineCrossesMonthAndNeedsAnotherPerson() {
        var owner = signUp("Court Dates");
        var g = new LawDesk(owner);
        var m = g.open("Serve papers", g.client);
        g.settings(List.of(LocalDate.of(2027, 2, 1)));
        var date = id(owner.post(path(m) + "/dates", with("kind", "DEADLINE", "ruleId", g.rule(), "startsOn", "2027-01-29")));
        var before = g.details(m).get("dates").get(0);
        assertThat(before.get("dueOn").asString()).isEqualTo("2027-02-03");
        assertThat(before.get("warningOn").asString()).isEqualTo("2027-01-31");
        owner.post(path(m) + "/dates/" + date + "/done", with("reason", "Filed")).is(409);
        owner.post(path(m) + "/dates/" + date + "/confirm", Map.of()).is(403);
        addMember(owner, "Owner").post(path(m) + "/dates/" + date + "/confirm", Map.of()).ok();
        owner.post(path(m) + "/dates/" + date + "/done", with("reason", "Filed on the court portal")).ok();
        var after = g.details(m).get("dates").get(0);
        assertThat(after.get("state").asString()).isEqualTo("DONE");
        assertThat(after.get("reason").asString()).isEqualTo("Filed on the court portal");
        owner.post(path(m) + "/dates/" + date + "/withdraw", with("reason", "Wrong date")).is(409);
    }

    @Test void oneTimerAcrossMattersAndRetriesDontWriteTimeTwice() throws Exception {
        var owner = signUp("Time Sheets");
        var g = new LawDesk(owner);
        var a = g.open("First", g.client);
        var b = g.open("Second", g.client("Linen Mill", newEmail()));
        var answers = together(() -> owner.post(path(a) + "/timer"), () -> owner.post(path(b) + "/timer"));
        assertThat(answers.stream().map(Answer::status).sorted().toList()).containsExactly(200, 409);
        var active = answers.getFirst().status() == 200 ? a : b;
        var key = key();
        var form = with("key", key, "name", "Call with client");
        assertThat(id(owner.post(path(active) + "/timer/stop", form))).isEqualTo(key);
        assertThat(id(owner.post(path(active) + "/timer/stop", form))).isEqualTo(key);
        var entries = g.details(active).get("work");
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).get("chargedMinutes").asInt()).isEqualTo(6);
        assertThat(n(entries.get(0).get("amount"))).isEqualByComparingTo("120");
    }

    @Test void adjustmentAndParallelIssueProduceOneInvoiceAndBillTimeOnce() throws Exception {
        var owner = signUp("Fees");
        var g = new LawDesk(owner);
        var m = g.open("Review the lease", g.client);
        var time = key();
        g.time(m, 13, time).ok();
        g.time(m, 13, time).ok();
        var bill = g.bill(m, "-60");
        var url = path(m) + "/bills/" + bill + "/issue";
        var answers = together(() -> owner.post(url), () -> owner.post(url));
        var invoice = id(answers.getFirst());
        assertThat(id(answers.getLast())).isEqualTo(invoice);
        var values = owner.get("/api/records/accounting.invoice/" + invoice).ok().body().get("record").get("values");
        assertThat(n(values.get("total"))).isEqualByComparingTo("300");
        assertThat(values.get("lines")).hasSize(2);
        assertThat(g.details(m).get("work")).hasSize(1);
        owner.post(path(m) + "/bills", with("key", key())).is(409);
    }

    @Test void competingTrustPaymentsCannotOverdrawAndCorrectionsAreCounterEntries() throws Exception {
        var owner = signUp("Client Bank");
        var g = new LawDesk(owner);
        var m = g.open("Remit settlement", g.client);
        g.trust(m, "RECEIPT", "1000");
        var first = g.trust(m, "PAYMENT", "700");
        var second = g.trust(m, "PAYMENT", "700");
        owner.post(path(m) + "/trust/" + first, with("approve", true)).is(403);
        var approver = addMember(owner, "Owner");
        var answers = together(() -> approver.post(path(m) + "/trust/" + first, with("approve", true)),
                () -> approver.post(path(m) + "/trust/" + second, with("approve", true)));
        assertThat(answers.stream().map(Answer::status).sorted().toList()).containsExactly(200, 422);
        assertThat(n(g.details(m).get("trustBalance"))).isEqualByComparingTo("300");
        var paid = answers.getFirst().status() == 200 ? first : second;
        var correction = g.trust(m, "CORRECTION", null, "reversesId", paid);
        approver.post(path(m) + "/trust/" + correction, with("approve", true)).ok();
        assertThat(n(g.details(m).get("trustBalance"))).isEqualByComparingTo("1000");
        assertThat(everything().sql("SELECT count(*) FROM law.trust WHERE matter_id = ?::uuid AND posted_on IS NOT NULL").param(m).query(Integer.class).single()).isEqualTo(3);
    }

    @Test void trustOnlyPaysTheUnpaidPartOfItsOwnBill() {
        var owner = signUp("Retainers");
        var g = new LawDesk(owner);
        var m = g.open("Advice", g.client);
        g.time(m, 30, key()).ok();
        var bill = g.bill(m, "0");
        g.issue(m, bill);
        g.trust(m, "RECEIPT", "1000");
        owner.post(path(m) + "/trust", with("key", key(), "kind", "BILL", "amount", 601, "billId", bill, "reason", "Apply retainer")).is(422);
        var movement = g.trust(m, "BILL", "500", "billId", bill);
        addMember(owner, "Owner").post(path(m) + "/trust/" + movement, with("approve", true)).ok();
        var details = g.details(m);
        assertThat(n(details.get("trustBalance"))).isEqualByComparingTo("500");
        assertThat(n(details.get("bills").get(0).get("balance"))).isEqualByComparingTo("100");
    }

    @Test void publicPagesOnlyShowSharedItemsAndCanBeRevoked() {
        var owner = signUp("Client Page");
        var g = new LawDesk(owner);
        var m = g.open("Private advice", g.client, "confidential", true);
        var guest = new Browser();
        var file = g.file(m, "private.txt");
        var shared = g.file(m, "client-copy.txt");
        owner.put(path(m) + "/files/" + shared, with("shared", true)).ok();
        var portal = g.route(owner.post(path(m) + "/portal/send"), "client");
        var page = guest.get(portal).ok().body();
        assertThat(page.get("documents")).hasSize(1);
        assertThat(page.toString()).contains("client-copy.txt").doesNotContain(file, "Private research", "Private advice");
        guest.get(portal + "/files/" + file).is(404);
        var download = guest.download("GET", portal + "/files/" + shared, null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(new String(download.body(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("A private note");
        guest.upload(portal + "/files", "client-note.txt", "Reply from the client".getBytes(java.nio.charset.StandardCharsets.UTF_8)).ok();
        assertThat(g.details(m).get("documents")).hasSize(3);
        var next = g.route(owner.post(path(m) + "/portal/rotate"), "client");
        guest.get(portal).is(404);
        guest.get(next).ok();
    }

    @Test void engagementSignatureIsValidatedAndOnlyAcceptedOnce() throws Exception {
        var owner = signUp("Letters");
        var g = new LawDesk(owner);
        var m = g.open("Draft an agreement", g.client);
        var letter = id(owner.post(path(m) + "/letters", with("templateId", g.template(), "engagement", true)));
        var page = g.route(owner.post(path(m) + "/letters/" + letter + "/send"), "engagement");
        assertThat(new Browser().get(page).ok().body().get("text").asString()).contains("Dear Kite Studio", "Draft an agreement");
        new Browser().post(page, with("name", "Kim Roy", "signature", "Kim Roy", "agreed", false)).is(422);
        var signature = with("name", "Kim Roy", "signature", "Kim P. Roy", "agreed", true);
        var answers = together(() -> new Browser().post(page, signature), () -> new Browser().post(page, signature));
        assertThat(answers.stream().map(Answer::status).sorted().toList()).containsExactly(204, 409);
        var accepted = g.details(m).get("documents").get(0);
        assertThat(accepted.get("acceptedBy").asString()).isEqualTo("Kim Roy");
        assertThat(accepted.get("signature").asString()).isEqualTo("Kim P. Roy");
        assertThat(accepted.get("acceptedAt").isNull()).isFalse();
    }

    @Test void assistantCannotMoveMoneyAndRetentionReminderRunsOnce() {
        var owner = signUp("File Retention");
        var g = new LawDesk(owner);
        var m = g.open("Archive the papers", g.client);
        owner.post("/api/roles", with("name", "Law Assistant", "permissions", Map.of("law.matter.view", "ALL", "law.matter.work", "ALL"))).ok();
        var assistant = addMember(owner, "Law Assistant");
        assistant.get(path(m)).ok();
        assistant.post(path(m) + "/trust", with("key", key(), "kind", "RECEIPT", "amount", 300, "reason", "Client money")).is(403);
        owner.post(path(m) + "/state", with("state", "CLOSED", "keptUntil", day(-1))).is(422);
        owner.post(path(m) + "/state", with("state", "CLOSED", "keptUntil", day(1))).ok();
        try (var ignored = Actor.enter(Actor.system(owner.companyId()))) {
            for (int i = 0; i < 2; i++) transaction.executeWithoutResult(s -> mornings.stream().filter(j -> j.getClass().getPackageName().contains("law")).forEach(j -> j.run(day(1))));
        }
        assertThat(everything().sql("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid").param(m).query(Integer.class).single()).isEqualTo(1);
    }

    @Test void bankComparisonShowsTheMonthEndDifferenceWithoutMovingMoney() throws Exception {
        var owner = signUp("Monthly Client Accounts");
        var g = new LawDesk(owner);
        var m = g.open("Hold money for settlement", g.client);
        var past = day(0).withDayOfMonth(1).minusDays(1);
        try (var ignored = com.modulyard.platform.Today.pretend(past)) {
            g.trust(m, "RECEIPT", "820.50");
        }
        var comparison = owner.post("/api/law/reconciliation", with("monthEnd", past, "statement", "815.25", "note", "Bank fee to query")).ok().body();
        assertThat(n(comparison.get("bankDifference"))).isEqualByComparingTo("-5.25");
        assertThat(n(comparison.get("matterDifference"))).isEqualByComparingTo("0");
        assertThat(n(comparison.get("liabilityDifference"))).isEqualByComparingTo("0");
        assertThat(n(g.details(m).get("trustBalance"))).isEqualByComparingTo("820.50");
        assertThat(owner.get("/api/law/reconciliation").ok().body()).hasSize(1);
    }

    private static BigDecimal n(JsonNode node) { return new BigDecimal(node.asString()); }

    private static List<Answer> together(Callable<Answer> one, Callable<Answer> two) throws Exception {
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return one.call(); });
            var b = pool.submit(() -> { start.await(); return two.call(); });
            return List.of(a.get(), b.get());
        }
    }
}
