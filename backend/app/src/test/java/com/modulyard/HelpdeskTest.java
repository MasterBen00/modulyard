package com.modulyard;

import static com.modulyard.HelpdeskDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class HelpdeskTest extends IntegrationTest {

    private static final String OPEN = "/api/open/helpdesk/";
    @Autowired JobWorker worker;

    private HelpdeskDesk desk(String company) { return new HelpdeskDesk(signUp(company)).start(); }

    /** Emails waiting to go to this address, newest first. */
    private List<JsonNode> mails(String to) {
        return everything().sql("SELECT payload::text FROM platform.job WHERE kind = 'email' AND payload->>'to' = ? ORDER BY id DESC").param(to).query(String.class).list().stream().map(json::readTree).toList();
    }

    private static List<String> texts(JsonNode messages) { return messages.valueStream().map(m -> m.get("text").asString()).toList(); }
    private static void sql(String text, Object... values) { everything().sql(text).params(values).update(); }
    private static JsonNode clock(HelpdeskDesk d, String ticket, String kind) {
        JsonNode found = null;
        for (var clock : d.view(ticket).get("clocks")) if (clock.get("kind").asString().equals(kind)) found = clock;
        return found;
    }
    private static OffsetDateTime moment(JsonNode value) { return OffsetDateTime.parse(value.asString()); }

    @Test
    void aDoubleClickDoesItOnce() throws Exception {
        var d = desk("Double click");
        var ticket = d.ticket("Lamp", newEmail());
        var press = "/api/records/" + TICKET + "/" + ticket + "/actions/solve";
        try (var pool = Executors.newFixedThreadPool(1); var slow = java.sql.DriverManager.getConnection(databaseUrl(), "postgres", "test-only")) {
            // The first press waits for somebody who holds the ticket.
            slow.setAutoCommit(false);
            slow.createStatement().execute("SELECT 1 FROM helpdesk.ticket WHERE id = '" + ticket + "' FOR UPDATE");
            var first = pool.submit(() -> d.owner.post(press));
            for (int i = 0; everything().sql("SELECT count(*)::int FROM pg_locks WHERE NOT granted").query(Integer.class).single() == 0; i++) {
                assertThat(i).as("the first press waits").isLessThan(200);
                Thread.sleep(50);
            }
            assertThat(d.owner.post(press).is(409).body().toString()).contains("This is being done already.");
            slow.rollback();
            first.get().ok();
        }
        // Afterwards the same button works again, or says why not.
        assertThat(d.owner.post(press).body().toString()).doesNotContain("being done already");
    }

    // A private note is never sent to a customer.

    @Test
    void aPrivateNoteNeverReachesTheCustomer() {
        var d = desk("Notes");
        var email = newEmail();
        var ticket = d.ticket("Lamp", email);
        d.owner.post("/api/m/helpdesk/tickets/" + ticket + "/note", Map.of("text", "SECRET: this customer pays late")).ok();
        d.owner.post("/api/records/" + TICKET + "/" + ticket + "/comments", Map.of("text", "SECRET comment", "mentions", List.of())).ok();
        d.reply(ticket, "We will send a new lamp.", "WAITING").ok();
        assertThat(texts(d.view(ticket).get("messages"))).contains("SECRET: this customer pays late");

        var customer = new Browser().get(OPEN + "t/" + d.token(ticket)).ok().body();
        assertThat(texts(customer.get("messages"))).containsExactly("Lamp please", "We will send a new lamp.");
        assertThat(customer.toString()).doesNotContain("SECRET");
        assertThat(mails(email)).isNotEmpty().allSatisfy(m -> assertThat(m.toString()).doesNotContain("SECRET"));

        // It stays private when it moves to another ticket.
        var note = d.view(ticket).get("messages").valueStream().filter(m -> m.get("kind").asString().equals("NOTE")).findFirst().orElseThrow().get("id").asString();
        var split = d.owner.post("/api/m/helpdesk/tickets/" + ticket + "/split", Map.of("messages", List.of(note), "subject", "Something else")).ok().body().get("id").asString();
        assertThat(new Browser().get(OPEN + "t/" + d.token(split)).ok().body().toString()).doesNotContain("SECRET");
        // The database refuses it too.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sql("UPDATE helpdesk.message SET sent_to = 'a@example.test' WHERE id = ?::uuid", note)).hasMessageContaining("only_replies_are_sent");
    }

    // A customer sees only their own or their organisation's tickets.

    @Test
    void aCustomerOpensOnlyTheirOwnTicket() {
        var d = desk("Own");
        var mine = d.ticket("Mine", newEmail());
        var theirs = d.ticket("Theirs", newEmail());
        var token = d.token(mine);
        var visitor = new Browser();
        assertThat(visitor.get(OPEN + "t/" + token).ok().body().get("subject").asString()).isEqualTo("Mine");
        // The address of one ticket with the id of another in it, a changed signature, and rubbish.
        var bytes = java.util.Base64.getUrlDecoder().decode(token);
        var id = java.util.UUID.fromString(theirs);
        java.nio.ByteBuffer.wrap(bytes).putLong(16, id.getMostSignificantBits()).putLong(24, id.getLeastSignificantBits());
        visitor.get(OPEN + "t/" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)).is(404);
        visitor.get(OPEN + "t/" + (token.startsWith("A") ? "B" : "A") + token.substring(1)).is(404);
        visitor.get(OPEN + "t/hello").is(404);
        visitor.get("/api/m/helpdesk/tickets/" + mine).is(401);
        // Another company cannot use it either.
        new HelpdeskDesk(signUp("Elsewhere")).owner.get("/api/m/helpdesk/tickets/" + mine).is(404);
    }

    @Test
    void aNewCustomerOfATicketDoesNotSeeTheOldOnesMessages() {
        var d = desk("Hand over");
        var ticket = d.ticket("Private question", newEmail());
        var old = d.token(ticket);
        d.change(TICKET, ticket, Map.of("requesterEmail", newEmail())).ok();
        var visitor = new Browser();
        visitor.get(OPEN + "t/" + old).is(404);
        assertThat(visitor.get(OPEN + "t/" + d.token(ticket)).ok().body().get("messages").size()).isZero();
        assertThat(d.view(ticket).get("messages").size()).isEqualTo(1);
    }

    @Test
    void onlyTicketsOfTheSameCustomerCanBeMerged() {
        var d = desk("Merge who");
        var shop = Fill.add(d.owner, "contacts.contact", Map.of("name", "Shop", "kind", "ORGANISATION"));
        String a = newEmail(), b = newEmail();
        for (var email : List.of(a, b)) Fill.add(d.owner, "contacts.contact", Map.of("name", "Person " + email, "kind", "PERSON", "organisationId", shop, "email", email));
        var one = d.ticket("One", a);
        var two = d.ticket("Two", b);
        var stranger = d.ticket("Stranger", newEmail());
        d.owner.post("/api/m/helpdesk/tickets/" + stranger + "/merge", Map.of("into", one)).is(422);
        var oldAddress = d.token(two);
        d.owner.post("/api/m/helpdesk/tickets/" + two + "/merge", Map.of("into", one)).ok();
        assertThat(d.state(two)).isEqualTo("MERGED");
        // The address people already have goes on to the ticket that is left.
        assertThat(texts(new Browser().get(OPEN + "t/" + oldAddress).ok().body().get("messages"))).containsExactlyInAnyOrder("One please", "Two please");
        d.reply(two, "Hello", "WAITING").is(409);
        // Once the ticket belongs to somebody else, that way in closes too.
        d.change(TICKET, one, Map.of("requesterEmail", newEmail())).ok();
        new Browser().get(OPEN + "t/" + oldAddress).is(404);
    }

    @Test
    void theWebFormNeverGivesTheAddressAway() {
        var d = desk("Form");
        var form = OPEN + d.owner.companyId() + "/tickets";
        var email = newEmail();
        var visitor = new Browser();
        var answer = visitor.post(form, Map.of("name", "<b>Rima</b>", "email", email, "subject", "Help\nBcc: x@example.test", "text", "<script>alert(1)</script>")).ok();
        assertThat(answer.body().isNull()).isTrue();
        var ticket = find(d, "Help Bcc: x@example.test");
        assertThat(d.values(ticket).get("source").asString()).isEqualTo("FORM");
        // It is kept as plain text, and pages show it as text.
        assertThat(texts(d.view(ticket).get("messages"))).contains("<script>alert(1)</script>");
        assertThat(mails(email)).hasSize(1).first().satisfies(m -> assertThat(m.get("subject").asString()).doesNotContain("\n"));
        assertThat(visitor.get(link(mails(email).getFirst())).ok().body().get("subject").asString()).isEqualTo("Help Bcc: x@example.test");
        // Programs fill in the hidden field. They are told it worked, and nothing is saved.
        visitor.post(form, Map.of("name", "Bot", "email", newEmail(), "subject", "Buy now", "text", "x", "website", "http://spam.test")).ok();
        assertThat(count(d, "Buy now")).isZero();
        visitor.post(form, Map.of("name", "", "email", "x", "subject", "", "text", "")).is(422);
        var settings = d.settings();
        settings.put("formOpen", false);
        d.save(settings);
        visitor.post(form, Map.of("name", "A", "email", newEmail(), "subject", "Late", "text", "x")).is(404);
        visitor.get(OPEN + d.owner.companyId()).is(404);
    }

    private static String link(JsonNode mail) { return OPEN + "t/" + mail.get("text").asString().replaceAll("(?s).*/help/t/(\\S+).*", "$1"); }
    private static JsonNode search(HelpdeskDesk d, String subject) { return d.owner.post("/api/records/" + TICKET + "/find", Map.of("filters", List.of(Map.of("field", "subject", "operator", "is", "value", subject)))).ok().body(); }
    private static int count(HelpdeskDesk d, String subject) { return search(d, subject).get("total").asInt(); }
    private static String find(HelpdeskDesk d, String subject) { return search(d, subject).get("rows").get(0).get("id").asString(); }

    // Email

    @Test
    void anAnswerByEmailJoinsItsTicketByTheSignedTokenOnly() {
        var d = desk("Mail");
        var email = newEmail();
        var first = d.mail("Rima <" + email + ">", ADDRESS, "Broken chair", "One leg is loose.", Map.of("Message-ID", "<first@example.test>")).ok().body();
        assertThat(first.get("result").asString()).isEqualTo("new");
        var ticket = first.get("ticket").asString();
        var number = d.values(ticket).get("number").asString();
        d.reply(ticket, "Which chair?", "WAITING").ok();
        assertThat(d.state(ticket)).isEqualTo("WAITING");

        var sent = mails(email).getFirst().get("headers");
        assertThat(sent.get("In-Reply-To").asString()).isEqualTo("<first@example.test>");
        assertThat(sent.has("Auto-Submitted")).isFalse();
        var replyTo = sent.get("Reply-To").asString();
        assertThat(replyTo.substring(0, replyTo.indexOf('@'))).hasSizeLessThanOrEqualTo(64);

        var quoted = "The red one.\r\n\r\nOn Monday the help desk wrote:\r\n> Please write your answer above this line.\r\n> Which chair?";
        var answer = d.mail(email, replyTo.toUpperCase(), "Re: Broken chair", quoted, Map.of("Message-ID", "<second@example.test>")).ok().body();
        assertThat(answer.get("result").asString()).isEqualTo("answer");
        assertThat(answer.get("ticket").asString()).isEqualTo(ticket);
        assertThat(texts(d.view(ticket).get("messages"))).contains("The red one.");
        assertThat(d.state(ticket)).isEqualTo("OPEN");
        // The same mail handed in again changes nothing.
        assertThat(d.mail(email, replyTo, "Re: Broken chair", quoted, Map.of("message-id", "<second@example.test>")).ok().body().get("result").asString()).isEqualTo("known");
        // Some mail programs answer to the plain address, but still name the mail they answer.
        assertThat(d.mail(email, ADDRESS, "Re: Broken chair", "Also the blue one.", Map.of("References", "<x@y> " + sent.get("Message-ID").asString())).ok().body().get("ticket").asString()).isEqualTo(ticket);
        // The number alone, or a changed token, proves nothing.
        assertThat(d.mail(newEmail(), ADDRESS, "Re: Broken chair [" + number + "]", "Tell me everything", Map.of()).ok().body().get("result").asString()).isEqualTo("new");
        var changed = replyTo.replaceAll("\\+(.)", replyTo.contains("+a") ? "+b" : "+a");
        assertThat(d.mail(newEmail(), changed, "Hello", "Let me in", Map.of()).ok().body().get("result").asString()).isEqualTo("new");
        // A token of one company means nothing in another.
        assertThat(desk("Mail two").mail(email, replyTo, "Re: Broken chair", "Hi", Map.of()).ok().body().get("result").asString()).isEqualTo("new");
        d.mail("nobody", ADDRESS, "x", "x", Map.of()).is(422);
    }

    @Test
    void anApiKeyCanHandInARawEmail() throws Exception {
        var d = desk("Raw");
        d.owner.post("/api/roles", Map.of("name", "Mail service", "permissions", Map.of("helpdesk.email.receive", "ALL"))).ok();
        var key = d.owner.post("/api/api-keys", Map.of("name", "Mail", "roleId", d.owner.roleId("Mail service"))).ok().body().get("key").asString();
        var raw = """
                From: =?UTF-8?Q?Ren=C3=A9?= <rene@example.test>
                To: help@desk.example.test
                Subject: =?UTF-8?Q?Caf=C3=A9_chairs?=
                Message-ID: <raw@example.test>
                MIME-Version: 1.0
                Content-Type: multipart/mixed; boundary=x

                --x
                Content-Type: text/html; charset=UTF-8

                <style>p{color:red}</style><p>Two chairs &amp; a table</p><p>are <b>broken</b></p><script>alert(1)</script>
                --x
                Content-Type: image/png; name="photo.png"
                Content-Disposition: attachment; filename="photo.png"
                Content-Transfer-Encoding: base64

                aGVsbG8=
                --x
                Content-Type: text/plain; name="list.txt"
                Content-Disposition: attachment; filename="list.txt"

                Two chairs
                --x--
                """.replace("\n", "\r\n");
        var http = HttpClient.newHttpClient();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/m/helpdesk/email")).header("Authorization", "Bearer " + key).header("Content-Type", "message/rfc822");
        var answer = http.send(request.POST(HttpRequest.BodyPublishers.ofString(raw)).build(), BodyHandlers.ofString());
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(200);
        var ticket = json.readTree(answer.body()).get("ticket").asString();
        assertThat(d.values(ticket).get("subject").asString()).isEqualTo("Café chairs");
        assertThat(d.values(ticket).get("requesterName").asString()).isEqualTo("René");
        assertThat(d.values(ticket).get("source").asString()).isEqualTo("EMAIL");
        var texts = texts(d.view(ticket).get("messages"));
        assertThat(texts).contains("Two chairs & a table\nare broken").anyMatch(t -> t.contains("photo.png") && !t.contains("list.txt"));
        // The picture was no picture, so only the list is kept.
        assertThat(d.owner.get("/api/files/of/helpdesk.ticket/" + ticket).ok().body().findValuesAsString("name")).containsExactly("list.txt");
        // The key does nothing else.
        var other = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/m/helpdesk/tickets/" + ticket)).header("Authorization", "Bearer " + key).build();
        assertThat(http.send(other, BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        addMember(d.owner, "Staff").post("/api/m/helpdesk/email", Map.of("from", "a@example.test")).is(403);
    }

    // An automatic reply cannot start an endless loop.

    @Test
    void anAutomaticMailGetsNoAutomaticAnswer() {
        var d = desk("Robots");
        for (var headers : List.of(Map.of("Auto-Submitted", "auto-replied"), Map.of("auto-submitted", "auto-generated"), Map.of("Precedence", "bulk"), Map.of("Return-Path", "<>"), Map.of("List-Id", "<news>"))) {
            var email = newEmail();
            assertThat(d.mail(email, ADDRESS, "Away", "I am on holiday", headers).ok().body().get("result").asString()).isEqualTo("new");
            assertThat(mails(email)).as(headers.toString()).isEmpty();
        }
        var person = newEmail();
        d.mail(person, ADDRESS, "Question", "Hello", Map.of("Auto-Submitted", "no")).ok();
        assertThat(mails(person)).hasSize(1).first().satisfies(m -> assertThat(m.get("headers").get("Auto-Submitted").asString()).isEqualTo("auto-replied"));
        // Our own mail coming back is not a request.
        assertThat(d.mail(ADDRESS, ADDRESS, "Re: x", "x", Map.of()).ok().body().get("result").asString()).isEqualTo("ignored");

        // An "I am away" to our answer is shown, but it does not count as the customer's answer.
        var ticket = d.ticket("Sofa", person);
        d.reply(ticket, "Which colour?", "WAITING").ok();
        d.mail(person, mails(person).getFirst().get("headers").get("Reply-To").asString(), "Away", "I am on holiday", Map.of("Auto-Submitted", "auto-replied")).ok();
        assertThat(d.state(ticket)).isEqualTo("WAITING");
        assertThat(texts(d.view(ticket).get("messages"))).contains("I am on holiday");
    }

    /** A program that hides what it is and answers everything with a new mail. */
    @Test
    void aProgramThatAnswersEverythingStopsGettingAnswers() throws Exception {
        var d = desk("Loop");
        var email = newEmail();
        try (var together = Executors.newFixedThreadPool(4)) {
            var all = new ArrayList<Callable<Answer>>();
            for (int i = 0; i < 12; i++) all.add(() -> d.mail(email, ADDRESS, "Thank you for your mail", "We got it", Map.of()));
            for (var done : together.invokeAll(all)) done.get().ok();
        }
        assertThat(count(d, "Thank you for your mail")).isEqualTo(12);
        assertThat(mails(email)).hasSize(3);
        // The question after solving is automatic too, and shares the same limit.
        d.act(find(d, "Thank you for your mail"), "solve").ok();
        assertThat(mails(email)).hasSize(3);
        // People still get what people write.
        d.reply(find(d, "Thank you for your mail"), "Hello, is anybody there?", "OPEN").ok();
        assertThat(mails(email)).hasSize(4);
    }

    // Changing a target does not rewrite past results.

    @Test
    void changingATargetDoesNotRewriteThePast() {
        var d = desk("Past");
        var late = d.ticket("Late", newEmail());
        // Five hours ago, with four hours to answer.
        sql("UPDATE helpdesk.target_clock SET started_at = started_at - interval '5 hours', due_at = due_at - interval '5 hours' WHERE ticket_id = ?::uuid", late);
        d.reply(late, "Sorry for the wait", "OPEN").ok();
        var before = clock(d, late, "FIRST_REPLY");
        assertThat(before.get("met").asBoolean()).isFalse();
        assertThat(before.get("usedMinutes").asInt()).isBetween(299, 301);
        var running = d.ticket("Running", newEmail());
        var due = d.values(running).get("dueAt");
        var report = d.owner.get("/api/reports/helpdesk.targets?from=2000-01-01&to=2099-01-01").ok().body().get("result").toString();

        var target = d.owner.post("/api/records/helpdesk.service_target/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        d.change("helpdesk.service_target", target, Map.of("name", "Relaxed", "goals", List.of(Map.of("priority", "NORMAL", "firstReplyHours", 100, "solutionHours", 200)))).ok();
        var hours = d.owner.post("/api/records/helpdesk.working_hours/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        d.change("helpdesk.working_hours", hours, Map.of("days", List.of(Map.of("day", "MONDAY", "opens", "09:00", "closes", "10:00")))).ok();

        assertThat(clock(d, late, "FIRST_REPLY")).isEqualTo(before);
        assertThat(d.owner.get("/api/reports/helpdesk.targets?from=2000-01-01&to=2099-01-01").ok().body().get("result").toString()).isEqualTo(report);
        // A promise that was already given also stays, even when the ticket is edited or waits for a while.
        assertThat(d.values(running).get("dueAt")).isEqualTo(due);
        d.change(TICKET, running, Map.of("tags", List.of("chair"))).ok();
        assertThat(d.values(running).get("dueAt")).isEqualTo(due);
        d.act(running, "wait").ok();
        d.act(running, "reopen").ok();
        assertThat(clock(d, running, "FIRST_REPLY").get("plan").asString()).isEqualTo("Standard");
        assertThat(Duration.between(moment(due), moment(d.values(running).get("dueAt")))).isLessThan(Duration.ofMinutes(1));
        // New tickets get the new promise.
        assertThat(clock(d, d.ticket("Next", newEmail()), "FIRST_REPLY").get("targetMinutes").asInt()).isEqualTo(6000);
    }

    @Test
    void theClockStopsWhileWaitingForTheCustomerAndSaysSo() {
        var d = desk("Pause");
        var email = newEmail();
        var ticket = d.ticket("Table", email);
        assertThat(clock(d, ticket, "FIRST_REPLY").get("targetMinutes").asInt()).isEqualTo(240);
        d.reply(ticket, "Which one?", "WAITING").ok();
        assertThat(clock(d, ticket, "FIRST_REPLY").get("met").asBoolean()).isTrue();
        assertThat(d.values(ticket).get("dueAt").isNull()).isTrue();
        assertThat(clock(d, ticket, "SOLUTION").get("paused").asBoolean()).isTrue();
        // They took three hours.
        var due = moment(clock(d, ticket, "SOLUTION").get("dueAt"));
        sql("UPDATE helpdesk.target_pause SET from_at = from_at - interval '3 hours' WHERE ticket_id = ?::uuid", ticket);
        sql("UPDATE helpdesk.target_clock SET started_at = started_at - interval '4 hours' WHERE ticket_id = ?::uuid AND kind = 'SOLUTION'", ticket);
        new Browser().post(OPEN + "t/" + d.token(ticket) + "/reply", Map.of("text", "The round one")).ok();
        var after = clock(d, ticket, "SOLUTION");
        // One hour was used before the wait, so nine of the ten are left.
        assertThat(after.get("usedMinutes").asInt()).isEqualTo(60);
        assertThat(moment(after.get("dueAt"))).isBetween(due.minusHours(1).minusMinutes(1), due.minusHours(1).plusMinutes(1));
        assertThat(after.get("parts").valueStream().map(p -> p.get("reason").asString(""))).contains("Waiting for the customer");
        // Another priority is another promise, counted from the same start.
        d.change(TICKET, ticket, Map.of("priority", "URGENT")).ok();
        assertThat(clock(d, ticket, "SOLUTION").get("targetMinutes").asInt()).isEqualTo(120);
        assertThat(clock(d, ticket, "SOLUTION").get("leftMinutes").asInt()).isBetween(58, 60);
    }

    @Test
    void peopleAreWarnedBeforeATargetIsMissed() {
        var d = desk("Warn");
        var helper = addMember(d.owner, "Staff");
        var queue = d.queue("TURN", d.owner.post("/api/records/helpdesk.service_target/find", Map.of()).ok().body().get("rows").get(0).get("id").asString(), List.of(Map.of("memberId", userId(helper))));
        var ticket = Fill.add(d.owner, TICKET, Map.of("subject", "Slow", "queueId", queue, "requesterEmail", newEmail()));
        worker.runWaiting();
        assertThat(alerts(helper)).noneMatch(t -> t.contains("is due"));
        sql("UPDATE helpdesk.target_clock SET warn_at = now() WHERE ticket_id = ?::uuid AND kind = 'FIRST_REPLY'", ticket);
        look(ticket);
        assertThat(alerts(helper)).filteredOn(t -> t.startsWith("The first reply for HD-") && t.contains("is due")).hasSize(1);
        assertThat(alerts(d.owner)).noneMatch(t -> t.contains("is due"));
        assertThat(d.values(ticket).get("escalated").asBoolean()).isFalse();
        sql("UPDATE helpdesk.target_clock SET escalate_at = now() WHERE ticket_id = ?::uuid AND kind = 'FIRST_REPLY'", ticket);
        look(ticket);
        look(ticket);
        assertThat(alerts(d.owner)).filteredOn(t -> t.startsWith("Needs help now.")).hasSize(1);
        assertThat(d.values(ticket).get("escalated").asBoolean()).isTrue();
        d.reply(ticket, "Here we are", "WAITING").ok();
        assertThat(d.values(ticket).get("escalated").asBoolean()).isFalse();
        // Nobody is warned while the customer has to answer.
        sql("UPDATE helpdesk.target_clock SET warn_at = now(), escalate_at = now() WHERE ticket_id = ?::uuid AND kind = 'SOLUTION'", ticket);
        look(ticket);
        assertThat(alerts(helper)).noneMatch(t -> t.contains("The solution"));
    }

    private void look(String ticket) {
        sql("UPDATE platform.job SET run_at = now() WHERE kind = 'helpdesk.warning' AND status = 'waiting' AND payload->>'clock' IN (SELECT id::text FROM helpdesk.target_clock WHERE ticket_id = ?::uuid)", ticket);
        // Jobs that ran already are gone, so the look is asked for again.
        sql("INSERT INTO platform.job (company_id, kind, payload) SELECT company_id, 'helpdesk.warning', jsonb_build_object('company', company_id, 'clock', id) FROM helpdesk.target_clock WHERE ticket_id = ?::uuid", ticket);
        worker.runWaiting();
    }

    private static List<String> alerts(Browser person) { return texts(person.get("/api/notifications").ok().body().get("latest")); }

    @Test
    void aReopenedTicketKeepsItsFirstResultAndGetsANewClock() {
        var d = desk("Again");
        var ticket = d.ticket("Door", newEmail());
        d.reply(ticket, "Fixed", "SOLVED").ok();
        assertThat(clock(d, ticket, "SOLUTION").get("met").asBoolean()).isTrue();
        new Browser().post(OPEN + "t/" + d.token(ticket) + "/reply", Map.of("text", "Still broken")).ok();
        assertThat(d.values(ticket).get("reopened").asInt()).isEqualTo(1);
        assertThat(d.values(ticket).get("solvedAt").isNull()).isTrue();
        assertThat(d.view(ticket).get("clocks").valueStream().filter(c -> c.get("kind").asString().equals("SOLUTION")).toList()).hasSize(2);
        assertThat(clock(d, ticket, "SOLUTION").get("stoppedAt").isNull()).isTrue();
        assertThat(d.owner.get("/api/reports/helpdesk.reopened?from=2000-01-01&to=2099-01-01").ok().body().toString()).contains("Door");
        d.owner.post("/api/records/" + TICKET + "/" + ticket + "/archive").is(409);
    }

    // Assignment

    @Test
    void twentyTicketsAtOnceAreSharedEquallyByTurn() throws Exception {
        var d = desk("Turns");
        var people = new ArrayList<Map<String, Object>>();
        var ids = new ArrayList<String>();
        for (int i = 0; i < 4; i++) ids.add(userId(addMember(d.owner, "Staff")));
        for (var id : ids) people.add(Map.of("memberId", id));
        var away = userId(addMember(d.owner, "Staff"));
        people.add(Map.of("memberId", away, "away", true));
        var queue = d.queue("TURN", null, people);
        try (var together = Executors.newFixedThreadPool(8)) {
            var all = new ArrayList<Callable<Answer>>();
            for (int i = 0; i < 20; i++) all.add(() -> d.owner.post("/api/records/" + TICKET, Map.of("subject", "At once", "queueId", queue)));
            for (var done : together.invokeAll(all)) done.get().ok();
        }
        var shares = new HashMap<String, Integer>();
        for (var row : search(d, "At once").get("rows")) shares.merge(row.get("values").get("assigneeId").asString(), 1, Integer::sum);
        assertThat(shares).containsOnlyKeys(ids).allSatisfy((person, n) -> assertThat(n).isEqualTo(5));
    }

    @Test
    void theLeastBusyOrTheMostSkilledPersonGetsTheTicket() {
        var d = desk("Skills");
        String a = userId(addMember(d.owner, "Staff")), b = userId(addMember(d.owner, "Staff"));
        var busy = d.queue("WORKLOAD", null, List.of(Map.of("memberId", a), Map.of("memberId", b)));
        Fill.add(d.owner, TICKET, Map.of("subject", "x", "assigneeId", a, "queueId", busy));
        Fill.add(d.owner, TICKET, Map.of("subject", "x", "assigneeId", a, "queueId", busy));
        for (int i = 0; i < 2; i++) assertThat(d.values(Fill.add(d.owner, TICKET, Map.of("subject", "x", "queueId", busy))).get("assigneeId").asString()).isEqualTo(b);
        var skill = d.queue("SKILL", null, List.of(Map.of("memberId", a, "skills", List.of("Printer", "complaint")), Map.of("memberId", b, "skills", List.of("network"))));
        assertThat(d.values(Fill.add(d.owner, TICKET, Map.of("subject", "x", "queueId", skill, "tags", List.of("printer")))).get("assigneeId").asString()).isEqualTo(a);
        assertThat(d.values(Fill.add(d.owner, TICKET, Map.of("subject", "x", "queueId", skill, "tags", List.of("Network")))).get("assigneeId").asString()).isEqualTo(b);
        assertThat(d.values(Fill.add(d.owner, TICKET, Map.of("subject", "x", "queueId", skill, "kind", "COMPLAINT"))).get("assigneeId").asString()).isEqualTo(a);
        // The owner, who decides who may see a ticket, is always the person it is assigned to.
        var ticket = Fill.add(d.owner, TICKET, Map.of("subject", "x", "queueId", busy, "assigneeId", a));
        assertThat(d.values(ticket).get("ownerId").asString()).isEqualTo(a);
        d.act(ticket, "take").ok();
        assertThat(d.values(ticket).get("ownerId").asString()).isEqualTo(userId(d.owner));
    }

    // Merge, split, link, and two people at once

    @Test
    void twoMergesInOppositeDirectionsDoNotLoseTheConversation() throws Exception {
        var d = desk("Both ways");
        var email = newEmail();
        for (int round = 0; round < 5; round++) {
            String a = d.ticket("A", email), b = d.ticket("B", email);
            try (var together = Executors.newFixedThreadPool(2)) {
                var done = together.invokeAll(List.<Callable<Answer>>of(() -> d.owner.post("/api/m/helpdesk/tickets/" + a + "/merge", Map.of("into", b)), () -> d.owner.post("/api/m/helpdesk/tickets/" + b + "/merge", Map.of("into", a))));
                assertThat(List.of(done.get(0).get().status(), done.get(1).get().status())).containsExactlyInAnyOrder(200, 409);
            }
            var left = d.state(a).equals("MERGED") ? b : a;
            assertThat(texts(d.view(left).get("messages"))).contains("A please", "B please");
            assertThat(d.view(left.equals(a) ? b : a).get("messages").size()).isZero();
        }
    }

    @Test
    void twoAnswersAtOnceAreNoticed() throws Exception {
        var d = desk("Together");
        var helper = addMember(d.owner, "Staff");
        var ticket = d.ticket("Lift", newEmail());
        var last = d.view(ticket).get("messages").get(0).get("id").asString();
        var path = "/api/m/helpdesk/tickets/" + ticket;
        assertThat(helper.post(path + "/here", Map.of("writing", true)).ok().body().size()).isZero();
        var here = d.owner.post(path + "/here", Map.of("writing", false)).ok().body();
        assertThat(here.get(0).get("name").asString()).isEqualTo("Staff person");
        assertThat(here.get(0).get("writing").asBoolean()).isTrue();
        var body = Map.of("text", "Coming", "then", "WAITING", "after", last);
        try (var together = Executors.newFixedThreadPool(2)) {
            var done = together.invokeAll(List.<Callable<Answer>>of(() -> d.owner.post(path + "/reply", body), () -> helper.post(path + "/reply", body)));
            assertThat(List.of(done.get(0).get().status(), done.get(1).get().status())).containsExactlyInAnyOrder(200, 409);
        }
        helper.post(path + "/reply", Map.of("text", "I know", "then", "WAITING", "after", last, "anyway", true)).ok();
    }

    @Test
    void ticketsCanBeSplitAndLinked() {
        var d = desk("Split");
        var email = newEmail();
        var ticket = d.ticket("Two things", email);
        new Browser().post(OPEN + "t/" + d.token(ticket) + "/reply", Map.of("text", "And the lamp")).ok();
        var messages = d.view(ticket).get("messages");
        var path = "/api/m/helpdesk/tickets/" + ticket;
        var all = messages.valueStream().map(m -> m.get("id").asString()).toList();
        d.owner.post(path + "/split", Map.of("messages", all, "subject", "Lamp")).is(422);
        var lamp = d.owner.post(path + "/split", Map.of("messages", List.of(all.get(1)), "subject", "Lamp")).ok().body().get("id").asString();
        assertThat(texts(new Browser().get(OPEN + "t/" + d.token(lamp)).ok().body().get("messages"))).containsExactly("And the lamp");
        assertThat(d.values(lamp).get("requesterEmail").asString()).isEqualTo(email);
        assertThat(texts(d.view(ticket).get("messages"))).doesNotContain("And the lamp");
        d.owner.post(path + "/split", Map.of("messages", List.of(all.get(1)), "subject", "Lamp")).is(409);
        d.owner.post(path + "/link", Map.of("other", lamp, "on", true)).ok();
        assertThat(d.view(lamp).get("links").get(0).get("subject").asString()).isEqualTo("Two things");
        d.owner.post("/api/m/helpdesk/tickets/" + lamp + "/link", Map.of("other", ticket, "on", false)).ok();
        assertThat(d.view(ticket).get("links").size()).isZero();
    }

    // The rest

    @Test
    void staffAnswerButDoNotMergeOrChangeSettings() {
        var d = desk("Rights");
        var helper = addMember(d.owner, "Staff");
        var ticket = d.ticket("Window", newEmail());
        var path = "/api/m/helpdesk/tickets/" + ticket;
        helper.get(path).ok();
        helper.post(path + "/note", Map.of("text", "Hm")).ok();
        helper.post(path + "/reply", Map.of("text", "Hello")).ok();
        // Whoever answers first takes the ticket.
        assertThat(d.values(ticket).get("assigneeId").asString()).isEqualTo(userId(helper));
        helper.post(path + "/merge", Map.of("into", ticket)).is(403);
        helper.post(path + "/split", Map.of("messages", List.of(), "subject", "x")).is(403);
        helper.post(path + "/link", Map.of("other", ticket, "on", true)).is(403);
        helper.get("/api/m/helpdesk/settings").is(403);
        helper.post("/api/m/helpdesk/start").is(403);
        // Reports compare people, so a role has to allow them.
        helper.get("/api/reports/helpdesk.volume").is(403);
        d.owner.post("/api/roles", Map.of("name", "Viewer", "permissions", Map.of("helpdesk.ticket.view", "OWN"))).ok();
        var viewer = addMember(d.owner, "Viewer");
        viewer.get(path).is(404);
        viewer.get("/api/reports/helpdesk.volume").is(403);
        viewer.post(path + "/reply", Map.of("text", "Hello")).is(403);
        viewer.post(path + "/here", Map.of("writing", true)).is(404);
    }

    @Test
    void savedRepliesAreFilledInOnce() {
        var d = desk("Saved");
        Fill.add(d.owner, "helpdesk.saved_reply", Map.of("name", "Hi", "text", "Hello {first name}, about {number}. {company}"));
        d.owner.post("/api/records/helpdesk.saved_reply", Map.of("name", "Bad", "text", "Hello {nickname}")).is(422);
        var ticket = Fill.add(d.owner, TICKET, Map.of("subject", "x", "requesterName", "{company} $1", "requesterEmail", newEmail()));
        var text = d.owner.get("/api/m/helpdesk/tickets/" + ticket + "/handy").ok().body().get("replies").get(0).get("text").asString();
        assertThat(text).startsWith("Hello {company}, about HD-").endsWith("Saved");
    }

    @Test
    void theSurveyIsAskedOnceAndAnsweredOnce() {
        var d = desk("Survey");
        var email = newEmail();
        var ticket = d.ticket("Shelf", email);
        d.act(ticket, "solve").ok();
        assertThat(mails(email)).hasSize(1);
        d.act(ticket, "reopen").ok();
        d.act(ticket, "solve").ok();
        assertThat(mails(email)).hasSize(1);
        var page = OPEN + "t/" + d.token(ticket);
        var visitor = new Browser();
        assertThat(visitor.get(page).ok().body().get("survey").get("score").isNull()).isTrue();
        visitor.post(page + "/survey", Map.of("score", 9)).is(422);
        visitor.post(page + "/survey", Map.of("score", 5, "comment", "Great")).ok();
        visitor.post(page + "/survey", Map.of("score", 1)).is(409);
        assertThat(d.owner.get("/api/reports/helpdesk.satisfaction?from=2000-01-01&to=2099-01-01").ok().body().toString()).contains("\"All\"", "100");
        // Asking something new from that page starts a ticket of its own.
        var next = visitor.post(page + "/new", Map.of("subject", "Another shelf", "text", "Please")).ok().body().get("token").asString();
        assertThat(texts(visitor.get(OPEN + "t/" + next).ok().body().get("messages"))).contains("Please").doesNotContain("Shelf please");
        assertThat(d.values(find(d, "Another shelf")).get("source").asString()).isEqualTo("PORTAL");
    }

    @Test
    void visitorsFindPublicArticlesOnly() {
        var d = desk("Articles");
        var shown = Fill.add(d.owner, "helpdesk.article", Map.of("title", "Returning goods", "state", "PUBLIC", "body", "Send them back within ten days."));
        var draft = Fill.add(d.owner, "helpdesk.article", Map.of("title", "Returns, secret limits", "body", "Up to 500."));
        var visitor = new Browser();
        var base = OPEN + d.owner.companyId() + "/articles";
        visitor.get(base).is(404);
        var settings = d.settings();
        settings.put("articlesOpen", true);
        d.save(settings);
        assertThat(visitor.get(base + "?search=return").ok().body().size()).isEqualTo(1);
        assertThat(visitor.get(base + "?search=%22%27%3A%26").ok().body().size()).isZero();
        visitor.get(base + "/" + draft).is(404);
        visitor.get(base + "/" + shown).ok();
        visitor.post(base + "/" + shown + "/feedback", Map.of("helpful", false, "comment", "Too short")).ok();
        assertThat(d.owner.get("/api/records/helpdesk.article/" + shown).ok().body().get("record").get("values").get("notHelpful").asInt()).isEqualTo(1);
        everything().sql("UPDATE platform.company SET modules_off = ARRAY['helpdesk'] WHERE id = ?::uuid").param(d.owner.companyId()).update();
        visitor.get(base).is(404);
    }

    @Test
    void customersAreRecognisedByTheirEmail() {
        var d = desk("Contacts");
        var email = newEmail();
        var contact = Fill.add(d.owner, "contacts.contact", Map.of("name", "Rima", "kind", "PERSON", "channels", List.of(Map.of("kind", "EMAIL", "value", email.toUpperCase()))));
        var known = d.mail(email, ADDRESS, "Known", "Hello", Map.of()).ok().body().get("ticket").asString();
        assertThat(d.values(known).get("contactId").asString()).isEqualTo(contact);
        var unknown = d.mail("New Person <" + newEmail() + ">", ADDRESS, "Unknown", "Hello", Map.of()).ok().body().get("ticket").asString();
        assertThat(d.values(unknown).get("contactId").isNull()).isTrue();
        d.act(unknown, "contact").ok();
        assertThat(d.owner.get("/api/records/" + TICKET + "/" + unknown).ok().body().get("record").get("labels").get("contactId").asString()).contains("example.test");
        // Everything about a customer, from any module, comes from the core.
        assertThat(d.owner.get("/api/records/contacts.contact/" + contact + "/linked").ok().body().toString()).contains("Known");
    }

    @Test
    void workingHoursAndTargetsAreChecked() {
        var d = desk("Hours");
        var type = "/api/records/helpdesk.working_hours";
        d.owner.post(type, Map.of("name", "x", "days", List.of())).is(422);
        d.owner.post(type, Map.of("name", "x", "timeZone", "Moon/Base", "days", List.of(Map.of("day", "MONDAY", "opens", "09:00", "closes", "17:00")))).is(422);
        d.owner.post(type, Map.of("name", "x", "days", List.of(Map.of("day", "MONDAY", "opens", "17:00", "closes", "09:00")))).is(422);
        d.owner.post(type, Map.of("name", "x", "days", List.of(Map.of("day", "MONDAY", "opens", "9:00", "closes", "12:00"), Map.of("day", "MONDAY", "opens", "11:00", "closes", "17:00")))).is(422);
        var fresh = signUp("Fresh");
        fresh.post("/api/m/helpdesk/start").ok();
        fresh.post("/api/m/helpdesk/start").is(409);
        assertThat(new HelpdeskDesk(fresh).values(new HelpdeskDesk(fresh).ticket("First", newEmail())).get("dueAt").isNull()).isFalse();
        for (var report : List.of("volume", "speed", "targets", "satisfaction")) for (var by : List.of("QUEUE", "PERSON", "PRIORITY", "TYPE", "MONTH")) fresh.get("/api/reports/helpdesk." + report + "?from=2000-01-01&to=2099-01-01&by=" + by).ok();
    }

    @Test
    void aSupportPlanCountsTicketsAndPromisesAQuickerAnswer() {
        var owner = signUp("Support plans");
        var d = new HelpdeskDesk(owner).start();
        var hours = owner.post("/api/records/helpdesk.working_hours/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        var fast = Fill.add(owner, "helpdesk.service_target", Map.of("name", "Fast", "workingHoursId", hours, "goals", List.of(Map.of("priority", "NORMAL", "firstReplyHours", 1))));
        var plan = Fill.add(owner, "helpdesk.support_plan", Map.of("name", "Gold", "tickets", 1, "serviceTargetId", fast));
        var firm = Fill.add(owner, "contacts.contact", Map.of("name", "Firm", "kind", "ORGANISATION", "customer", true));
        var rima = Fill.add(owner, "contacts.contact", Map.of("name", "Rima", "kind", "PERSON", "organisationId", firm));
        var before = Fill.add(owner, TICKET, Map.of("subject", "Before", "contactId", rima));
        assertThat(d.view(before).get("plan").isNull()).isTrue();
        assertThat(d.view(before).get("clocks").get(0).get("plan").asString()).isEqualTo("Standard");
        var today = com.modulyard.platform.Today.in(java.time.ZoneId.of("Asia/Dhaka"));
        Fill.add(owner, "helpdesk.support_contract", Map.of("contactId", firm, "planId", plan, "startsOn", today.minusDays(1).toString(), "endsOn", today.plusDays(10).toString()));
        owner.post("/api/records/helpdesk.support_contract", Map.of("contactId", firm, "planId", plan, "startsOn", today.plusDays(10).toString())).is(422);

        // Her employer has the plan, so it covers her. This is the second ticket of the month.
        var ticket = Fill.add(owner, TICKET, Map.of("subject", "After", "contactId", rima));
        var view = d.view(ticket);
        assertThat(view.get("plan").get("plan").asString()).isEqualTo("Gold");
        assertThat(view.get("plan").get("used").asInt()).isEqualTo(2);
        assertThat(view.get("clocks").size()).isEqualTo(1);
        assertThat(view.get("clocks").get(0).get("plan").asString()).isEqualTo("Fast");
        assertThat(view.get("clocks").get(0).get("targetMinutes").asInt()).isEqualTo(60);
        // The plan says nothing about urgent tickets, so the queue does.
        var urgent = Fill.add(owner, TICKET, Map.of("subject", "Now", "contactId", rima, "priority", "URGENT"));
        assertThat(d.view(urgent).get("clocks").get(0).get("plan").asString()).isEqualTo("Standard");
        assertThat(d.view(d.ticket("Else", "other@example.test")).get("plan").isNull()).isTrue();
        var row = owner.get("/api/reports/helpdesk.plan_use").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(3).asInt()).isEqualTo(3);
        assertThat(row.get(4).asInt()).isEqualTo(2);
    }

    @Test
    void oneProblemTellsAndSolvesAllItsTickets() {
        var d = new HelpdeskDesk(signUp("Problems")).start();
        var one = d.ticket("No mail", "one" + System.nanoTime() + "@example.test");
        var two = d.ticket("Mail is slow", "two" + System.nanoTime() + "@example.test");
        var done = d.ticket("Mail again", "three" + System.nanoTime() + "@example.test");
        d.reply(done, "Fine now", "SOLVED").ok();
        d.owner.post("/api/records/helpdesk.problem", Map.of("name", "Twice", "tickets", List.of(Map.of("ticketId", one), Map.of("ticketId", one)))).is(422);
        var problem = Fill.add(d.owner, "helpdesk.problem", Map.of("name", "Mail server", "tickets", List.of(Map.of("ticketId", one), Map.of("ticketId", two), Map.of("ticketId", done))));
        var act = "/api/records/helpdesk.problem/" + problem + "/actions/";
        d.owner.post(act + "tell").is(409);
        d.change("helpdesk.problem", problem, Map.of("cause", "Disk full", "news", "We know, and work on it.")).ok();
        d.owner.post(act + "tell").ok();
        assertThat(d.view(one).toString()).contains("We know, and work on it.");
        assertThat(d.view(done).toString()).doesNotContain("We know, and work on it.");
        assertThat(d.state(one)).isEqualTo("NEW");
        d.change("helpdesk.problem", problem, Map.of("news", "It works again.")).ok();
        d.owner.post(act + "solve").ok();
        assertThat(d.state(one)).isEqualTo("SOLVED");
        assertThat(d.state(two)).isEqualTo("SOLVED");
        d.owner.post(act + "solve").is(409);
    }

    @Test
    void blockedAndFloodingSendersMakeNoNewTickets() {
        var d = new HelpdeskDesk(signUp("Flood")).start();
        Fill.add(d.owner, "helpdesk.blocked_sender", Map.of("address", "@Spam.test"));
        d.owner.post("/api/records/helpdesk.blocked_sender", Map.of("address", "nothing")).is(422);
        assertThat(d.mail("offer@spam.test", HelpdeskDesk.ADDRESS, "Buy", "Now", Map.of()).ok().body().get("result").asString()).isEqualTo("ignored");
        for (int i = 0; i < 10; i++) assertThat(d.mail("robot@example.test", HelpdeskDesk.ADDRESS, "Disk " + i, "Full", Map.of()).ok().body().get("result").asString()).isEqualTo("new");
        assertThat(d.mail("robot@example.test", HelpdeskDesk.ADDRESS, "Disk 11", "Full", Map.of()).ok().body().get("result").asString()).isEqualTo("answer");
        assertThat(d.mail("person@example.test", HelpdeskDesk.ADDRESS, "Hello", "Help", Map.of()).ok().body().get("result").asString()).isEqualTo("new");
    }

    @Test
    void answersAreCheckedBySomebodyElse() {
        var owner = signUp("Quality");
        var d = new HelpdeskDesk(owner).start();
        var staff = addMember(owner, "Staff");
        var ticket = d.ticket("Help", "q" + System.nanoTime() + "@example.test");
        owner.post("/api/records/helpdesk.quality", Map.of("ticketId", ticket, "correct", 4, "clear", 4, "friendly", 4)).is(422);
        staff.post("/api/records/helpdesk.ticket/" + ticket + "/actions/take").ok();
        owner.post("/api/records/helpdesk.quality", Map.of("ticketId", ticket, "correct", 6, "clear", 4, "friendly", 4)).is(422);
        Fill.add(owner, "helpdesk.quality", Map.of("ticketId", ticket, "correct", 5, "clear", 4, "friendly", 3));
        var row = owner.get("/api/reports/helpdesk.quality").ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(0).asString()).contains("Staff");
        assertThat(Books.number(row.get(5))).isEqualByComparingTo("4");
        assertThat(staff.get("/api/reports/helpdesk.quality").status()).isIn(403, 404);
    }

    @Test
    void colleaguesAskTheirOwnTeamAndSeeOnlyTheirOwnRequests() {
        var d = desk("Staff desk");
        var queue = d.queue("HAND", null, List.of());
        var staff = addMember(d.owner, "Staff");
        var other = addMember(d.owner, "Staff");
        var ask = "/api/m/helpdesk/staff";
        assertThat(staff.get(ask).ok().body().get("queues").size()).isZero();
        staff.post(ask, Map.of("queueId", queue, "subject", "Mouse", "text", "It broke")).is(422);
        d.change(QUEUE, queue, Map.of("forStaff", true)).ok();
        Fill.add(d.owner, "helpdesk.article", Map.of("title", "Office wifi", "state", "STAFF", "body", "Look at the card"));
        var token = staff.post(ask, Map.of("queueId", queue, "subject", "Mouse", "text", "It broke")).ok().body().get("token").asString();
        var mine = staff.get(ask).ok().body().get("requests");
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.get(0).get("subject").asString()).isEqualTo("Mouse");
        assertThat(other.get(ask).ok().body().get("requests").size()).isZero();
        assertThat(staff.get(ask + "/articles?search=wifi").ok().body().size()).isEqualTo(1);
        assertThat(new Browser().get(OPEN + "t/" + token).ok().body().get("subject").asString()).isEqualTo("Mouse");
        new Browser().get(ask).is(401);

        // The public page knows neither the queue nor the article.
        var settings = d.settings();
        settings.put("articlesOpen", true);
        d.save(settings);
        assertThat(new Browser().get(OPEN + d.owner.companyId() + "/articles?search=wifi").ok().body().size()).isZero();

        // Given to somebody else, it is not this person's any more.
        var id = everything().sql("SELECT id::text FROM helpdesk.ticket WHERE company_id = ? AND source = 'STAFF'").param(d.owner.companyId()).query(String.class).single();
        d.change(TICKET, id, Map.of("requesterEmail", newEmail())).ok();
        assertThat(staff.get(ask).ok().body().get("requests").size()).isZero();
    }

    @Test
    void aTicketStartsATaskAndItsAgentHearsWhenThatIsDone() {
        var d = new HelpdeskDesk(signUp("Follow-ups"));
        d.start();
        d.owner.post("/api/roles", Map.of("name", "Agents only", "permissions", Map.of("helpdesk.ticket.view", "ALL", "helpdesk.ticket.edit", "ALL", "helpdesk.message.create", "ALL"))).ok();
        var agent = addMember(d.owner, "Agents only");
        var ticket = d.ticket("The door squeaks", "door@example.test");
        d.change(HelpdeskDesk.TICKET, ticket, Map.of("assigneeId", HelpdeskDesk.userId(agent))).ok();
        var path = "/api/m/helpdesk/tickets/" + ticket + "/follow-ups";
        d.owner.post(path, Map.of("type", "projects.task")).is(422);
        // The help desk's own right is not enough to add to a project.
        var project = Fill.add(d.owner, "projects.project", Map.of("name", "Repairs"));
        agent.post(path, Map.of("type", "projects.task", "projectId", project)).is(403);
        assertThat(agent.get(path).ok().body().get("mayMake")).isEmpty();
        d.owner.post(path, Map.of("type", "contacts.contact")).is(404);
        var task = d.owner.post(path, Map.of("type", "projects.task", "projectId", project)).ok().body().get("id").asString();
        assertThat(d.owner.get("/api/records/projects.task/" + task).ok().body().get("record").get("values").get("name").asString()).isEqualTo("The door squeaks");
        assertThat(d.owner.get(path).ok().body().get("made").get(0).get("end").isNull()).isTrue();
        // The agent may not see the project, so only learns that there is something.
        var seen = agent.get(path).ok().body();
        assertThat(seen.get("made")).isEmpty();
        assertThat(seen.get("hidden").asInt()).isEqualTo(1);

        for (var state : List.of("DOING", "DONE")) d.change("projects.task", task, Map.of("state", state)).ok();
        d.change("projects.task", task, Map.of("name", "Oil the door")).ok();
        var told = "SELECT count(*)::int FROM platform.notification WHERE user_id = ?::uuid AND text LIKE '%The task that this ticket started is finished.%'";
        assertThat(everything().sql(told).param(HelpdeskDesk.userId(agent)).query(Integer.class).single()).isEqualTo(1);
        assertThat(d.owner.get(path).ok().body().get("made").get(0).get("end").asString()).isEqualTo("finished");
        // The customer never reads about our inner work.
        assertThat(d.view(ticket).toString()).contains("started is finished");
        assertThat(new Browser().get(OPEN + "t/" + d.token(ticket)).ok().body().toString()).doesNotContain("started is finished");
        // Another company finds nothing.
        signUp("Follow-up stranger").get(path).is(404);
    }

    @Test
    void aRepairKnowsItsWarrantyAndWhatTheCustomerPays() {
        var owner = desk("Fixers").owner;
        var email = newEmail();
        var who = Fill.add(owner, "contacts.contact", Map.of("name", "Dora", "kind", "PERSON", "email", email));
        var today = java.time.LocalDate.now();
        var values = new HashMap<String, Object>(Map.of("product", "Lamp", "serial", "L-1", "contactId", who, "receivedOn", today, "boughtOn", today.minusMonths(12), "warrantyMonths", 12, "decision", "DATE", "problem", "No light"));
        values.put("lines", List.of(Map.of("kind", "PART", "text", "Socket", "quantity", 2, "price", 5), Map.of("kind", "WORK", "text", "Cleaning", "quantity", 1, "price", 7, "neverFree", true)));
        var id = Fill.add(owner, "helpdesk.repair", values);
        var path = "/api/records/helpdesk.repair/" + id;
        var record = owner.get(path).ok().body().get("record");
        // The twelve months ended yesterday.
        assertThat(record.get("values").get("warranty").asString()).isEqualTo("NO");
        assertThat(record.get("values").get("customerPays").asDouble()).isEqualTo(17);
        owner.put(path, Map.of("version", record.get("version").asInt(), "values", Map.of("decision", "YES"))).is(422);
        owner.put(path, Map.of("version", record.get("version").asInt(), "values", Map.of("decision", "YES", "decisionReason", "Only one day late"))).ok();
        assertThat(owner.get(path).ok().body().get("record").get("values").get("customerPays").asDouble()).isEqualTo(7);
        owner.post(path + "/actions/quote").ok();
        assertThat(mails(email).getFirst().toString()).contains("free with the warranty").contains("You pay");
        owner.post(path + "/actions/agree").ok();
        // A higher price needs a new yes.
        values.put("lines", List.of(Map.of("kind", "WORK", "text", "Cleaning", "quantity", 2, "price", 7, "neverFree", true)));
        owner.put(path, Map.of("version", owner.get(path).ok().body().get("record").get("version").asInt(), "values", Map.of("lines", values.get("lines")))).ok();
        owner.post(path + "/actions/ready").is(409);
        owner.post(path + "/actions/agree").ok();
        owner.post(path + "/actions/ready").ok();
        owner.post(path + "/actions/return").ok();
        assertThat(mails(email).getFirst().toString()).contains("is ready");
        var again = Fill.add(owner, "helpdesk.repair", Map.of("product", "lamp", "serial", "l-1", "contactId", who, "receivedOn", today, "decision", "DATE", "problem", "Again"));
        var row = owner.get("/api/reports/helpdesk.repairs?from=" + today.minusDays(1) + "&to=" + today.plusDays(1)).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(1).asInt()).isEqualTo(2);
        assertThat(row.get(3).asInt()).isEqualTo(1);
        assertThat(again).isNotNull();
    }
}
