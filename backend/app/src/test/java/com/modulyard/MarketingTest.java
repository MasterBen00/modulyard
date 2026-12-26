package com.modulyard;

import static com.modulyard.MarketingDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.internal.jobs.JobWorker;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@Import(MarketingTest.Post.class)
class MarketingTest extends IntegrationTest {

    /** Keeps what would be sent, and can fail like a real mail server. */
    static class Mailbox extends JavaMailSenderImpl {
        record Mail(String to, String subject, String html, String text, Map<String, String> headers) {}
        interface Trouble { void now() throws Exception; }

        final List<Mail> sent = new CopyOnWriteArrayList<>();
        final Map<String, Trouble> troubles = new ConcurrentHashMap<>();

        @Override
        protected void doSend(MimeMessage[] messages, Object[] originals) {
            for (var m : messages) {
                try {
                    var id = m.getMessageID();
                    m.saveChanges();
                    if (id != null) m.setHeader("Message-ID", id);
                    var to = m.getAllRecipients()[0].toString();
                    var trouble = troubles.get(to);
                    if (trouble != null) trouble.now();
                    var headers = new java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
                    for (var all = m.getAllHeaders(); all.hasMoreElements(); ) { var h = all.nextElement(); headers.put(h.getName(), jakarta.mail.internet.MimeUtility.unfold(h.getValue())); }
                    var texts = new String[2];
                    read(m, texts);
                    sent.add(new Mail(to, m.getSubject(), texts[0], texts[1], headers));
                } catch (Exception e) {
                    throw new MailSendException("Failed", e, Map.of(m, e));
                }
            }
        }

        private static void read(Part part, String[] texts) throws Exception {
            if (part.getContent() instanceof Multipart parts) for (int i = 0; i < parts.getCount(); i++) read(parts.getBodyPart(i), texts);
            else if (part.isMimeType("text/html")) texts[0] = (String) part.getContent();
            else if (part.isMimeType("text/plain")) texts[1] = (String) part.getContent();
        }

        List<Mail> to(String email) { return sent.stream().filter(m -> m.to().equals(email)).toList(); }
        Mail one(String email) {
            assertThat(to(email)).hasSize(1);
            return to(email).getFirst();
        }
    }

    @TestConfiguration
    static class Post {
        @Bean @Primary Mailbox marketingTestMailbox() { return new Mailbox(); }
    }

    private static final String READER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Firefox/140.0";

    @Autowired JobWorker worker;
    @Autowired Mailbox mailbox;
    private final HttpClient plain = HttpClient.newHttpClient();

    private MarketingDesk desk(String company) { return new MarketingDesk(signUp(company)).start(); }
    private static void sql(String text, Object... values) { everything().sql(text).params(values).update(); }
    private static long count(String text, Object... values) { return everything().sql(text).params(values).query(Long.class).single(); }

    /** Makes waiting work of a campaign due now, as if time had passed. */
    private void later(String campaign) {
        sql("UPDATE platform.job SET run_at = now() WHERE kind = 'marketing.send' AND status = 'waiting' AND payload->>'campaign' = ?", campaign);
        worker.runWaiting();
    }

    /** Like a browser or program that never signed in and has no cookies. */
    private HttpResponse<String> outside(String method, String url, String agent, String body) {
        try {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + url.replace("http://web.test", ""))).method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
            if (agent != null) request.header("User-Agent", agent);
            if (body != null) request.header("Content-Type", "application/x-www-form-urlencoded");
            return plain.send(request.build(), BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(url, e);
        }
    }

    private HttpResponse<String> press(String url) { return outside("GET", url, READER, null); }

    private static String leaveToken(Mailbox.Mail mail) { return mail.text().replaceAll("(?s).*/open/marketing/leave/(\\S+).*", "$1"); }
    private static String oneClick(Mailbox.Mail mail) { return mail.headers().get("List-Unsubscribe").replaceAll("[<>]", ""); }
    private static List<String> links(Mailbox.Mail mail) { return java.util.regex.Pattern.compile("href=\"(http://web.test/api/open/marketing/go/[^\"]+)\"").matcher(mail.html()).results().map(r -> r.group(1)).toList(); }
    /** So the clicks after this do not look like those of a scanner. */
    private static void anHourAgo(String campaign) { sql("UPDATE marketing.message SET sent_at = sent_at - interval '1 hour' WHERE campaign_id = ?::uuid", campaign); }

    // Nobody gets mail without a recorded permission, and everybody's reason is kept.

    @Test
    void onlyPeopleWhoSaidYesGetItAndEveryReasonIsKept() {
        var d = desk("Reasons");
        String yes = newEmail(), no = newEmail(), left = newEmail(), pending = newEmail(), bounced = newEmail(), topicOff = newEmail();
        d.people(yes, left, bounced, topicOff);
        d.contact("Never asked", no);
        d.contact("Has not confirmed", pending);
        Fill.add(d.owner, "contacts.contact", Map.of("name", "No address", "kind", "PERSON"));
        d.act(CONSENT, consent(left), "leave").ok();
        d.owner.put(API + "consents/" + consent(topicOff) + "/topics", Map.of("off", List.of(d.topic))).ok();
        d.owner.post(API + "results", List.of(Map.of("id", "b1", "email", bounced, "kind", "BOUNCE"))).ok();
        d.owner.post(OPEN + "form/" + d.code(FORM, d.form(Map.of())), Map.of("name", "P", "email", pending, "agreed", true)).ok();
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);

        assertThat(mailbox.to(yes)).hasSize(1);
        for (var other : List.of(no, left, bounced, topicOff)) assertThat(mailbox.to(other)).isEmpty();
        assertThat(mailbox.one(pending).subject()).contains("confirm");
        var reasons = Map.of(yes, "INCLUDED", no, "NO_PERMISSION", left, "LEFT", pending, "NOT_CONFIRMED", bounced, "BOUNCED", topicOff, "TOPIC");
        reasons.forEach((email, reason) -> {
            var person = d.person(campaign, email);
            assertThat(person.get("reason").asString()).isEqualTo(reason);
            assertThat(person.get("detail").asString()).isNotBlank();
        });
        assertThat(d.person(campaign, yes).get("detail").asString()).contains("Customers", "all contacts", "said yes on", "in writing");
        assertThat(count("SELECT count(*) FROM marketing.selection WHERE campaign_id = ?::uuid AND reason = 'NO_ADDRESS'", campaign)).isEqualTo(1);
        assertThat(d.state(campaign)).isEqualTo("SENT");
        // It stays as it was when the audience was worked out, whatever changes later.
        d.permit(no);
        assertThat(d.person(campaign, no).get("reason").asString()).isEqualTo("NO_PERMISSION");
        assertThat(mailbox.to(no)).isEmpty();
    }

    private static String consent(String email) { return everything().sql("SELECT id::text FROM marketing.consent WHERE email = ?").param(email).query(String.class).single(); }

    @Test
    void aPermissionNeedsProofAndCannotBeChangedOrForced() {
        var d = desk("Proof");
        var email = newEmail();
        assertThat(d.owner.post("/api/records/" + CONSENT, Map.of("email", email)).is(422).body().get("fields").propertyNames()).contains("how", "wording", "source");
        d.owner.post("/api/records/" + CONSENT, Map.of("email", email, "how", "FORM", "wording", "Yes", "source", "Form")).is(422);
        var id = d.permit(email.toUpperCase());
        assertThat(d.values(CONSENT, id).get("email").asString()).isEqualTo(email);
        d.owner.post("/api/records/" + CONSENT, Map.of("email", email, "how", "WRITTEN", "wording", "Yes", "source", "Again")).is(422);
        d.owner.put("/api/records/" + CONSENT + "/" + id, Map.of("version", 1, "values", Map.of("wording", "Everything"))).is(422);
        d.act(CONSENT, id, "leave").ok();
        // Once they left, nobody here can write down a new yes for them.
        d.owner.post("/api/records/" + CONSENT, Map.of("email", email, "how", "WRITTEN", "wording", "Yes", "source", "Again")).is(422);
        var events = d.owner.get(API + "consents/" + id).ok().body().get("events");
        assertThat(events.valueStream().map(e -> e.get("what").asString())).containsExactly("LEFT", "GAVE");
        assertThat(events.get(1).get("wording").asString()).isEqualTo("Yes, send me offers.");
        assertThatThrownBy(() -> sql("SET ROLE modulyard_app; UPDATE marketing.consent_event SET wording = 'x'")).hasMessageContaining("permission denied");
    }

    // One person gets one copy.

    @Test
    void contactsThatShareAnAddressGetOneCopy() {
        var d = desk("Shared");
        var email = newEmail();
        d.people(email);
        d.contact("Second person", email);
        d.contact("Third person", email.toUpperCase());
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);
        assertThat(mailbox.to(email)).hasSize(1);
        assertThat(count("SELECT count(*) FROM marketing.selection WHERE campaign_id = ?::uuid AND reason = 'SAME_ADDRESS'", campaign)).isEqualTo(2);
        assertThatThrownBy(() -> sql("INSERT INTO marketing.message (company_id, campaign_id, contact_id, consent_id, email, letter, state, place) SELECT company_id, campaign_id, contact_id, consent_id, email, letter, 'WAITING', 9 FROM marketing.message WHERE campaign_id = ?::uuid", campaign))
                .hasMessageContaining("duplicate key");
    }

    @Test
    void severalWorkersAndDoubleJobsStillSendOneCopyEach() throws Exception {
        var d = desk("Workers");
        var emails = new ArrayList<String>();
        for (int i = 0; i < 12; i++) emails.add(newEmail());
        d.people(emails.toArray(String[]::new));
        d.settings(Map.of("perHour", 20000));
        var campaign = d.campaign(Map.of());
        d.start(campaign).ok();
        // The same job four times, as after a crash, taken by six workers at once.
        for (int i = 0; i < 3; i++) sql("INSERT INTO platform.job (company_id, user_id, kind, payload, run_at) SELECT company_id, user_id, kind, payload, run_at FROM platform.job WHERE kind = 'marketing.send' AND payload->>'campaign' = ? ORDER BY id LIMIT 1", campaign);
        try (var pool = Executors.newFixedThreadPool(6)) {
            for (var done : pool.invokeAll(java.util.Collections.nCopies(6, (Callable<Void>) () -> { worker.runWaiting(); return null; }))) done.get();
        }
        later(campaign);
        assertThat(emails).allSatisfy(email -> assertThat(mailbox.to(email)).hasSize(1));
        assertThat(d.state(campaign)).isEqualTo("SENT");
    }

    @Test
    void aWorkerThatStopsHalfwayNeverCausesASecondCopy() {
        var d = desk("Halfway");
        String first = newEmail(), second = newEmail();
        d.people(first, second);
        var campaign = d.campaign(Map.of());
        // The mail leaves, and then everything breaks before that could be saved.
        for (var email : List.of(first, second)) mailbox.troubles.put(email, () -> {
            mailbox.troubles.remove(email);
            mailbox.sent.add(new Mailbox.Mail(email, "cut off", "", "", Map.of()));
            throw new Error("The computer stopped");
        });
        d.start(campaign).ok();
        assertThatThrownBy(worker::runWaiting).isInstanceOf(Error.class);
        assertThat(count("SELECT count(*) FROM marketing.message WHERE campaign_id = ?::uuid AND state = 'SENDING'", campaign)).isEqualTo(1);
        mailbox.troubles.clear();
        // The job runs again after ten minutes, like the queue does after a crash.
        sql("UPDATE marketing.message SET claimed_at = claimed_at - interval '10 minutes' WHERE campaign_id = ?::uuid AND state = 'SENDING'", campaign);
        sql("UPDATE platform.job SET run_at = now() WHERE kind = 'marketing.send' AND status = 'running' AND payload->>'campaign' = ?", campaign);
        worker.runWaiting();
        assertThat(mailbox.to(first)).hasSize(1);
        assertThat(mailbox.to(second)).hasSize(1);
        assertThat(d.state(campaign)).isEqualTo("SENT");
        assertThat(d.view(campaign).get("all").get("unsure").asInt()).isEqualTo(1);
        assertThat(d.owner.get(API + "campaigns/" + campaign + "/people?show=NOT_SENT").ok().body().get("rows").get(0).get("note").asString()).contains("not sent again");
    }

    // Leaving works without signing in, in one click, and before the next mail.

    @Test
    void leavingWithOneClickNeedsNoSignInAndAlsoStopsMailThatIsWaiting() {
        var d = desk("Leaving");
        var email = newEmail();
        d.people(email);
        d.send(d.campaign(Map.of()), worker);
        var mail = mailbox.one(email);
        assertThat(mail.headers().get("List-Unsubscribe-Post")).isEqualTo("List-Unsubscribe=One-Click");
        assertThat(oneClick(mail)).startsWith("http://web.test/api/open/marketing/one-click/");

        // The next campaign is already in the queue, but nothing of it has left.
        d.settings(Map.of("quietFrom", "00:00", "quietTo", "23:59"));
        var next = d.campaign(Map.of("name", "Next"));
        d.send(next, worker);
        assertThat(d.view(next).get("all").get("waiting").asInt()).isEqualTo(1);

        // A scanner that opens every link changes nothing.
        assertThat(press(oneClick(mail)).statusCode()).isEqualTo(302);
        assertThat(press(oneClick(mail)).headers().firstValue("Location").orElseThrow()).contains("/open/marketing/leave/");
        new Browser().get(OPEN + "leave/" + leaveToken(mail)).ok();
        assertThat(d.values(CONSENT, consent(email)).get("state").asString()).isEqualTo("ALLOWED");

        // What Gmail and others send: no cookies, no cross-site token.
        assertThat(outside("POST", oneClick(mail), "Google-Mail", "List-Unsubscribe=One-Click").statusCode()).isEqualTo(200);
        assertThat(d.values(CONSENT, consent(email)).get("state").asString()).isEqualTo("LEFT");
        var noQuiet = new java.util.HashMap<String, Object>();
        noQuiet.put("quietFrom", null);
        noQuiet.put("quietTo", null);
        d.settings(noQuiet);
        later(next);
        assertThat(mailbox.to(email)).hasSize(1);
        assertThat(d.person(next, email).get("note").asString()).isEqualTo("Left before this one was sent.");
        assertThat(d.person(next, email).get("included").asBoolean()).isTrue();
        // A changed address is refused.
        assertThat(outside("POST", oneClick(mail) + "A", null, "x").statusCode()).isEqualTo(404);
        assertThat(outside("POST", "/api/open/marketing/leave/" + leaveToken(mail), READER, null).statusCode()).isEqualTo(403);
    }

    @Test
    void somebodyWhoLeavesWhileMailIsBeingSentGetsNoneAfterwards() throws Exception {
        var d = desk("At once");
        String slow = newEmail(), leaver = newEmail();
        d.people(leaver);
        d.send(d.campaign(Map.of()), worker);
        var token = leaveToken(mailbox.one(leaver));
        d.people(slow);
        var campaign = d.campaign(Map.of("name", "Second"));
        CountDownLatch sending = new CountDownLatch(1), left = new CountDownLatch(1);
        mailbox.troubles.put(slow, () -> { sending.countDown(); left.await(20, TimeUnit.SECONDS); });
        d.start(campaign).ok();
        // Whoever comes first, the slow one or the leaver, the leaver has answered before their mail could go.
        try (var pool = Executors.newSingleThreadExecutor()) {
            sql("UPDATE marketing.settings SET per_hour = 20000 WHERE company_id = ?::uuid", d.owner.companyId());
            var run = pool.submit(worker::runWaiting);
            sending.await(20, TimeUnit.SECONDS);
            int before = mailbox.to(leaver).size();
            new Browser().post(OPEN + "leave/" + token).ok();
            left.countDown();
            run.get();
            later(campaign);
            assertThat(mailbox.to(leaver)).hasSize(before);
        } finally {
            mailbox.troubles.clear();
        }
        assertThat(mailbox.to(slow)).hasSize(1);
    }

    @Test
    void thePreferencePageChoosesTopicsAndLetsThePersonComeBack() {
        var d = desk("Preferences");
        var email = newEmail();
        d.people(email);
        d.send(d.campaign(Map.of()), worker);
        var page = OPEN + "leave/" + leaveToken(mailbox.one(email));
        var visitor = new Browser();
        var shown = visitor.get(page).ok().body();
        assertThat(shown.toString()).doesNotContain(email);
        assertThat(shown.get("topics").get(0).get("on").asBoolean()).isTrue();
        visitor.post(page + "/topics", Map.of("off", List.of(d.topic))).ok();
        var campaign = d.campaign(Map.of("name", "Second"));
        d.send(campaign, worker);
        assertThat(d.person(campaign, email).get("reason").asString()).isEqualTo("TOPIC");
        // Our own people cannot switch it on again for them.
        d.owner.put(API + "consents/" + consent(email) + "/topics", Map.of("off", List.of())).is(422);
        visitor.post(page + "/topics", Map.of("off", List.of())).ok();
        assertThat(visitor.post(page).ok().body().get("left").asBoolean()).isTrue();
        assertThat(visitor.post(page + "/back").ok().body().get("left").asBoolean()).isFalse();
        assertThat(d.values(CONSENT, consent(email)).get("how").asString()).isEqualTo("PAGE");
        // Leaving still works when the company no longer uses the module.
        sql("UPDATE platform.company SET modules_off = '{marketing}' WHERE id = ?::uuid", d.owner.companyId());
        assertThat(visitor.post(page).ok().body().get("left").asBoolean()).isTrue();
    }

    // Starting

    @Test
    void aCampaignCannotStartUnfinished() {
        var d = new MarketingDesk(signUp("Unfinished"));
        d.topic = Fill.add(d.owner, "marketing.topic", Map.of("name", "Offers"));
        var email = newEmail();
        d.people(email);
        var campaign = d.campaign(Map.of());
        assertThat(d.start(campaign).is(422).body().toString()).contains("postal address");
        d.settings(Map.of("postalAddress", ADDRESS));
        d.design(campaign, "A", "", text("Hello {first_name}, see [this](javascript:alert(1)) and [that](example.com)"), button("Go", "ftp://example.com"), Map.of("type", "IMAGE", "src", "http://example.com/a.png"));
        var check = d.owner.get(API + "campaigns/" + campaign + "/check").ok().body();
        assertThat(check.get("ready").asBoolean()).isFalse();
        assertThat(check.toString()).contains("no subject", "{first_name|there}", "\\\"example.com\\\" is not a complete link", "ftp://example.com", "must start with https://");
        d.start(campaign).is(422);
        d.design(campaign, "A", "Fine", text("Hello"));
        assertThat(d.owner.get(API + "campaigns/" + campaign + "/check").ok().body().get("people").get("INCLUDED").asInt()).isEqualTo(1);
        // The address is checked again at the moment it starts.
        var tomorrow = LocalDateTime.now(ZoneId.of("Asia/Dhaka")).plusDays(1).withNano(0);
        d.owner.post(API + "campaigns/" + campaign + "/schedule", Map.of("sendAt", tomorrow.minusDays(2).toString())).is(422);
        d.owner.post(API + "campaigns/" + campaign + "/schedule", Map.of("sendAt", tomorrow.toString())).ok();
        assertThat(everything().sql("SELECT to_char(send_at AT TIME ZONE 'Asia/Dhaka', 'YYYY-MM-DD HH24:MI:SS') FROM marketing.campaign WHERE id = ?::uuid").param(campaign).query(String.class).single())
                .isEqualTo(tomorrow.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("SCHEDULED");
        assertThat(mailbox.to(email)).isEmpty();
        sql("UPDATE marketing.settings SET postal_address = NULL WHERE company_id = ?::uuid", d.owner.companyId());
        sql("UPDATE marketing.campaign SET send_at = now() WHERE id = ?::uuid", campaign);
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("DRAFT");
        assertThat(d.view(campaign).get("stopReason").asString()).contains("postal address");
        assertThat(mailbox.to(email)).isEmpty();
    }

    @Test
    void sendingAndSettingsNeedTheirOwnPermission() {
        var d = desk("Rights");
        d.people(newEmail());
        var campaign = d.campaign(Map.of());
        var staff = addMember(d.owner, "Staff");
        staff.get(API + "campaigns/" + campaign).ok();
        staff.post(API + "campaigns/" + campaign + "/schedule", Map.of()).is(403);
        staff.put(API + "designs/campaign/" + campaign + "?letter=A", Map.of("subject", "Mine", "preview", "", "blocks", List.of())).is(403);
        staff.get(API + "settings").is(403);
        staff.post(API + "results", List.of()).is(403);
        staff.post("/api/records/" + CONSENT, Map.of("email", newEmail(), "how", "WRITTEN", "wording", "Yes", "source", "Me")).is(403);
        var other = desk("Other company");
        other.owner.get(API + "campaigns/" + campaign).is(404);
        other.owner.put(API + "designs/campaign/" + campaign + "?letter=A", Map.of("subject", "Mine", "preview", "", "blocks", List.of())).is(404);
        other.owner.get(API + "campaigns/" + campaign + "/people").is(404);
    }

    // Speed, pause and stop

    @Test
    void nobodyGetsMoreMailInAWeekThanTheCompanyAllows() {
        var d = desk("Weekly limit");
        String[] emails = {newEmail(), newEmail()};
        d.people(emails);
        d.settings(Map.of("perPerson", 1, "perHour", 20000));
        var first = d.campaign(Map.of());
        d.send(first, worker);
        later(first);
        assertThat(d.view(first).get("all").get("sent").asInt()).isEqualTo(2);
        sql("UPDATE marketing.message SET claimed_at = claimed_at - interval '8 days' WHERE campaign_id = ?::uuid AND email = '" + emails[0] + "'", first);
        var second = d.campaign(Map.of());
        d.send(second, worker);
        later(second);
        assertThat(d.view(second).get("all").get("sent").asInt()).isEqualTo(1);
        assertThat(d.view(second).get("all").get("notSent").asInt()).isEqualTo(1);
    }

    @Test
    void theSpeedLimitPauseAndStopHold() {
        var d = desk("Speed");
        String[] emails = {newEmail(), newEmail(), newEmail(), newEmail()};
        d.people(emails);
        // 60 an hour is one a minute.
        d.settings(Map.of("perHour", 60));
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);
        later(campaign);
        assertThat(d.view(campaign).get("all").get("sent").asInt()).isEqualTo(1);
        d.act(CAMPAIGN, campaign, "pause").ok();
        sql("UPDATE marketing.message SET claimed_at = claimed_at - interval '2 minutes' WHERE campaign_id = ?::uuid", campaign);
        later(campaign);
        assertThat(d.view(campaign).get("all").get("sent").asInt()).isEqualTo(1);
        d.act(CAMPAIGN, campaign, "resume").ok();
        later(campaign);
        assertThat(d.view(campaign).get("all").get("sent").asInt()).isEqualTo(2);
        d.act(CAMPAIGN, campaign, "stop").ok();
        sql("UPDATE marketing.message SET claimed_at = claimed_at - interval '2 minutes' WHERE campaign_id = ?::uuid", campaign);
        later(campaign);
        var all = d.view(campaign).get("all");
        assertThat(all.get("sent").asInt()).isEqualTo(2);
        assertThat(all.get("notSent").asInt()).isEqualTo(2);
        d.act(CAMPAIGN, campaign, "resume").is(409);
        // A finished campaign and its mail cannot be changed, only its cost and note.
        d.owner.put(API + "designs/campaign/" + campaign + "?letter=A", Map.of("subject", "New", "preview", "", "blocks", List.of())).is(409);
        d.owner.put(API + "campaigns/" + campaign + "/cost", Map.of("cost", 120, "note", "Paid")).ok();
        assertThat(d.view(campaign).get("cost").asString()).isEqualTo("120");
        var copy = d.owner.post(API + "campaigns/" + campaign + "/copy").ok().body().get("id").asString();
        assertThat(d.state(copy)).isEqualTo("DRAFT");
        assertThat(d.owner.get(API + "designs/campaign/" + copy).ok().body().get("content").get("subject").asString()).startsWith("Hello");
    }

    @Test
    void troubleWithTheMailServerIsHandledByWhatItMeans() {
        var d = desk("Trouble");
        String refused = newEmail(), busy = newEmail(), unclear = newEmail(), fine = newEmail();
        d.people(refused, busy, unclear, fine);
        mailbox.troubles.put(refused, () -> { throw new org.eclipse.angus.mail.smtp.SMTPAddressFailedException(new jakarta.mail.internet.InternetAddress(refused), "RCPT TO", 550, "550 5.1.1 unknown"); });
        mailbox.troubles.put(busy, () -> { throw new org.eclipse.angus.mail.smtp.SMTPAddressFailedException(new jakarta.mail.internet.InternetAddress(busy), "RCPT TO", 451, "451 later"); });
        mailbox.troubles.put(unclear, () -> { throw new jakarta.mail.MessagingException("Read timed out"); });
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);
        assertThat(mailbox.to(fine)).hasSize(1);
        assertThat(d.person(campaign, refused).get("state").asString()).isEqualTo("FAILED");
        assertThat(d.values(CONSENT, consent(refused)).get("blocked").asString()).isEqualTo("BOUNCE");
        assertThat(d.person(campaign, unclear).get("state").asString()).isEqualTo("UNSURE");
        assertThat(d.person(campaign, busy).get("state").asString()).isEqualTo("WAITING");
        mailbox.troubles.clear();
        sql("UPDATE marketing.message SET not_before = now() WHERE campaign_id = ?::uuid AND not_before IS NOT NULL", campaign);
        later(campaign);
        assertThat(mailbox.to(busy)).hasSize(1);
        assertThat(mailbox.to(unclear)).isEmpty();
        assertThat(d.state(campaign)).isEqualTo("SENT");

        // Nothing at all can be sent: it tries again, and then pauses and tells the owner.
        var next = newEmail();
        d.people(next);
        for (var email : List.of(next, busy, unclear, fine)) mailbox.troubles.put(email, () -> { throw new jakarta.mail.AuthenticationFailedException("no"); });
        var second = d.campaign(Map.of("name", "Second"));
        d.send(second, worker);
        for (int i = 0; i < 5; i++) {
            sql("UPDATE marketing.message SET not_before = now() WHERE campaign_id = ?::uuid AND not_before IS NOT NULL", second);
            later(second);
        }
        assertThat(d.state(second)).isEqualTo("PAUSED");
        assertThat(d.view(second).get("stopReason").asString()).contains("mail server");
        mailbox.troubles.clear();
        d.act(CAMPAIGN, second, "resume").ok();
        later(second);
        assertThat(mailbox.to(next)).hasSize(1);
    }

    // Bounces, complaints and answers

    private HttpResponse<String> report(String key, String mail) {
        try {
            return plain.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + API + "incoming")).header("Authorization", "Bearer " + key).header("Content-Type", "message/rfc822").POST(BodyPublishers.ofString(mail.replace("\n", "\r\n"))).build(), BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private String key(MarketingDesk d) {
        var role = d.owner.post("/api/roles", Map.of("name", "Mail results " + System.nanoTime(), "permissions", Map.of("marketing.result.receive", "ALL"))).ok().body().get("id").asString();
        return d.owner.post("/api/api-keys", Map.of("name", "Mail provider", "roleId", role)).ok().body().get("key").asString();
    }

    private static String bounce(String messageId, String status, String action) {
        return """
                From: MAILER-DAEMON@mx.example.test
                Message-ID: <%d@mx.example.test>
                Subject: Undelivered Mail Returned to Sender
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="edge"

                --edge
                Content-Type: text/plain

                It could not be delivered.

                --edge
                Content-Type: message/delivery-status

                Reporting-MTA: dns; mx.example.test

                Final-Recipient: rfc822; somebody-else@example.test
                Action: %s
                Status: %s
                Diagnostic-Code: smtp; 550 No such user

                --edge
                Content-Type: text/rfc822-headers

                Message-ID: %s
                Subject: Hello

                --edge--
                """.formatted(System.nanoTime(), action, status, messageId);
    }

    @Test
    void deliveryReportsAndComplaintsBlockTheAddress() {
        var d = desk("Reports");
        String gone = newEmail(), spam = newEmail(), answers = newEmail(), full = newEmail();
        d.people(gone, spam, answers, full);
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);
        var key = key(d);
        java.util.function.Function<String, String> id = email -> mailbox.one(email).headers().get("Message-ID");

        // Anybody can write a mail that looks like a report. Without our signature it counts for nothing.
        assertThat(report(key, bounce("<" + java.util.UUID.randomUUID() + "." + "0".repeat(32) + "@modulyard.test>", "5.1.1", "failed")).body()).contains("ignored");
        assertThat(report(key, bounce(id.apply(gone), "4.4.1", "delayed")).body()).contains("ignored");
        var real = bounce(id.apply(gone), "5.1.1", "failed");
        assertThat(report(key, real).body()).contains("taken");
        assertThat(report(key, real).body()).contains("known");
        assertThat(d.values(CONSENT, consent(gone)).get("blocked").asString()).isEqualTo("BOUNCE");
        assertThat(d.person(campaign, gone).get("bounced").asBoolean()).isTrue();

        assertThat(report(key, """
                From: feedback@mail.example.test
                Message-ID: <%d@mail.example.test>
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=feedback-report; boundary="edge"

                --edge
                Content-Type: text/plain

                Somebody pressed the spam button.

                --edge
                Content-Type: message/feedback-report

                Feedback-Type: abuse
                User-Agent: Example/1.0
                Version: 1

                --edge
                Content-Type: message/rfc822

                From: us@example.test
                Message-ID: %s
                Subject: Hello

                Text
                --edge--
                """.formatted(System.nanoTime(), id.apply(spam))).body()).contains("taken");
        assertThat(d.values(CONSENT, consent(spam)).get("blocked").asString()).isEqualTo("COMPLAINT");
        d.act(CONSENT, consent(spam), "unblock").is(409);

        var reply = "From: %s\nMessage-ID: <%d@example.test>\nIn-Reply-To: %s\n%sSubject: Re: Hello\n\nThank you\n";
        assertThat(report(key, reply.formatted(answers, 1, id.apply(answers), "Auto-Submitted: auto-replied\n")).body()).contains("ignored");
        assertThat(d.person(campaign, answers).get("replied").asBoolean()).isFalse();
        assertThat(report(key, reply.formatted(answers, 2, id.apply(answers), "")).body()).contains("taken");
        assertThat(d.person(campaign, answers).get("replied").asBoolean()).isTrue();

        // A full mailbox may be empty tomorrow, so it takes three of those.
        for (int i = 1; i <= 3; i++) {
            assertThat(d.values(CONSENT, consent(full)).get("blocked").isNull()).isTrue();
            assertThat(report(key, bounce(id.apply(full), "5.2.2", "failed")).body()).contains("taken");
        }
        assertThat(d.values(CONSENT, consent(full)).get("blocked").asString()).isEqualTo("BOUNCE");

        var next = d.campaign(Map.of("name", "Next"));
        d.send(next, worker);
        assertThat(mailbox.to(gone)).hasSize(1);
        assertThat(mailbox.to(spam)).hasSize(1);
        assertThat(mailbox.to(full)).hasSize(1);
        assertThat(mailbox.to(answers)).hasSize(2);
        // Only a key with this right may hand in results, and it can do nothing else.
        assertThat(outside("POST", API + "incoming", null, "x").statusCode()).isIn(401, 403);
    }

    @Test
    void tooManyBouncesPauseTheCampaign() {
        var d = desk("Bouncing");
        var emails = new String[6];
        for (int i = 0; i < 6; i++) emails[i] = newEmail();
        d.people(emails);
        // Five a minute, so one of the six has to wait.
        d.settings(Map.of("perHour", 300));
        var campaign = d.campaign(Map.of());
        d.send(campaign, worker);
        assertThat(d.view(campaign).get("all").get("sent").asInt()).isEqualTo(5);
        for (var email : emails) if (!mailbox.to(email).isEmpty()) d.owner.post(API + "results", List.of(Map.of("id", "x" + email, "messageId", mailbox.one(email).headers().get("Message-ID"), "kind", "BOUNCE"))).ok();
        assertThat(d.state(campaign)).isEqualTo("PAUSED");
        assertThat(d.view(campaign).get("stopReason").asString()).contains("5 of 5 mails came back");
    }

    // Links

    @Test
    void linksGoOnlyToTheStoredAddressAndCountPeople() {
        var d = desk("Links");
        String one = newEmail(), two = newEmail();
        d.people(one, two);
        var campaign = d.campaign(Map.of("tagLinks", true));
        d.design(campaign, "A", "Three links", button("A", "https://shop.example.com/a?x=1#top"), button("B", "https://shop.example.com/b"), text("[C](https://shop.example.com/c) and [mail](mailto:us@example.com)"));
        d.send(campaign, worker);
        var first = links(mailbox.one(one));
        assertThat(first).hasSize(3);
        assertThat(mailbox.one(one).html()).contains("href=\"mailto:us@example.com\"").doesNotContain("shop.example.com");

        // Seconds after sending, by a program, or only asking whether the page is there: not a person.
        assertThat(press(first.get(0)).headers().firstValue("Location")).contains("https://shop.example.com/a?x=1&utm_source=email&utm_medium=email&utm_campaign=spring#top");
        anHourAgo(campaign);
        outside("GET", first.get(0), "SafeLinks scanner", null);
        outside("HEAD", first.get(0), READER, null);
        assertThat(d.view(campaign).get("all").get("clicked").asInt()).isZero();
        press(first.get(0));
        press(first.get(0));
        var view = d.view(campaign);
        assertThat(view.get("all").get("clicked").asInt()).isEqualTo(1);
        assertThat(view.get("links").get(0).get("people").asInt()).isEqualTo(1);
        assertThat(view.get("links").get(0).get("programs").asInt()).isEqualTo(4);
        // All links at the same moment is a scanner that pretends to be a browser.
        for (var link : links(mailbox.one(two))) press(link);
        assertThat(d.view(campaign).get("all").get("clicked").asInt()).isEqualTo(1);

        // No open redirect: the target is never taken from the request.
        assertThat(press(first.get(0) + "?url=https://evil.example.com").headers().firstValue("Location").orElseThrow()).startsWith("https://shop.example.com/a");
        assertThat(press(first.get(0).substring(0, first.get(0).length() - 3) + "AAA").statusCode()).isEqualTo(404);
        // A signed word for one purpose is no good for another.
        assertThat(press("/api/open/marketing/go/" + leaveToken(mailbox.one(one))).statusCode()).isEqualTo(404);

        var link = Fill.add(d.owner, LINK, Map.of("name", "Poster", "url", "https://shop.example.com/p", "source", "Poster"));
        var address = d.owner.get(API + "links/" + link).ok().body().get("address").asString();
        for (int i = 0; i < 3; i++) assertThat(press(address).headers().firstValue("Location")).contains("https://shop.example.com/p");
        outside("GET", address, "Googlebot/2.1", null);
        var seen = d.owner.get(API + "links/" + link).ok().body();
        assertThat(List.of(seen.get("people").asInt(), seen.get("presses").asInt(), seen.get("programs").asInt())).containsExactly(1, 3, 1);
        for (var bad : List.of("javascript:alert(1)", "//evil.example.com", "http://user:pw@example.com", "data:text/html,x")) d.owner.post("/api/records/" + LINK, Map.of("name", "Bad", "url", bad)).is(422);
    }

    // Test of two versions

    @Test
    void clicksChooseTheWinnerAndOpensNeverDo() {
        var d = desk("Versions");
        var emails = new String[8];
        for (int i = 0; i < 8; i++) emails[i] = newEmail();
        d.people(emails);
        var campaign = d.campaign(Map.of("test", true, "testShare", 50, "testHours", 2, "testBy", "CLICKS"));
        d.send(campaign, worker);
        assertThat(d.state(campaign)).isEqualTo("CHOOSING");
        var tested = java.util.Arrays.stream(emails).filter(e -> !mailbox.to(e).isEmpty()).toList();
        assertThat(tested).hasSize(4);
        var b = tested.stream().map(mailbox::one).filter(m -> m.subject().equals("Other words")).toList();
        var a = tested.stream().map(mailbox::one).filter(m -> m.subject().startsWith("Hello")).toList();
        assertThat(b).hasSize(2);
        anHourAgo(campaign);
        // Everybody opens A, and one person presses the link in B.
        for (var mail : a) press(mail.html().replaceAll("(?s).*src=\"(http://web.test/api/open/marketing/open/[^\"]+)\".*", "$1"));
        press(links(b.getFirst()).getFirst());
        assertThat(d.view(campaign).get("versions").get(0).get("opened").asInt()).isEqualTo(2);
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("CHOOSING");
        sql("UPDATE marketing.campaign SET choose_at = now() WHERE id = ?::uuid", campaign);
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("SENT");
        assertThat(d.view(campaign).get("winner").asString()).isEqualTo("B");
        for (var email : emails) assertThat(mailbox.to(email)).hasSize(1);
        assertThat(java.util.Arrays.stream(emails).filter(e -> !tested.contains(e)).map(e -> mailbox.one(e).subject())).containsOnly("Other words");
    }

    @Test
    void withoutADifferenceAPersonChooses() {
        var d = desk("Tie");
        String[] emails = {newEmail(), newEmail(), newEmail(), newEmail()};
        d.people(emails);
        var campaign = d.campaign(Map.of("test", true, "testShare", 50, "testBy", "CLICKS"));
        d.send(campaign, worker);
        sql("UPDATE marketing.campaign SET choose_at = now() WHERE id = ?::uuid", campaign);
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("CHOOSING");
        assertThat(count("SELECT count(*) FROM platform.notification WHERE record_id = ?::uuid AND text LIKE '%no clear winner%'", campaign)).isEqualTo(1);
        d.owner.post(API + "campaigns/" + campaign + "/winner", Map.of("letter", "A")).ok();
        d.owner.post(API + "campaigns/" + campaign + "/winner", Map.of("letter", "B")).is(409);
        later(campaign);
        assertThat(d.state(campaign)).isEqualTo("SENT");
        for (var email : emails) assertThat(mailbox.to(email)).hasSize(1);
    }

    // The mail itself

    @Test
    void everythingTypedIsEscaped() {
        var d = desk("Escape <b>& Co");
        var email = newEmail();
        d.contact("<script>alert(1)</script> [x](https://evil.example.com) {company}", email);
        d.permit(email);
        var campaign = d.campaign(Map.of());
        d.design(campaign, "A", "Hi {name}", Map.of("type", "HEADING", "text", "<img src=x onerror=alert(1)>"), text("{name} **bold** <a href=\"x\">no</a> [ok](https://shop.example.com/?a=1&b=2) [bad](https://a.example.com/\"onclick)"),
                Map.of("type", "COLUMNS", "left", List.of(text("Left")), "right", List.of(button("\"><script>", "https://shop.example.com/z"))), Map.of("type", "DIVIDER"), Map.of("type", "SPACE", "size", "LARGE"));
        assertThat(d.start(campaign).is(422).body().toString()).contains("not a complete link");
        d.design(campaign, "A", "Hi {name}", Map.of("type", "HEADING", "text", "<img src=x onerror=alert(1)>"), text("{name} **bold** <a href=\"x\">no</a> [ok](https://shop.example.com/?a=1&b=2)"),
                Map.of("type", "COLUMNS", "left", List.of(text("Left")), "right", List.of(button("\"><script>", "https://shop.example.com/z"))));
        d.send(campaign, worker);
        var mail = mailbox.one(email);
        assertThat(mail.html()).contains("&lt;script&gt;alert(1)", "<strong>bold</strong>", "&lt;img src=x", "&lt;a href=&quot;x&quot;&gt;", "[x](https://evil.example.com) {company}", "12 Example Road<br>Dhaka", "Escape &lt;b&gt;&amp; Co")
                .doesNotContain("<script", "<img src=x", "href=\"https://evil");
        assertThat(mail.text()).contains("bold", "12 Example Road\nDhaka", "/open/marketing/leave/").doesNotContain("**");
        assertThat(mail.subject()).doesNotContain("\n");
        // The preview follows the same rules, and unknown blocks are refused.
        d.owner.post(API + "designs/preview", Map.of("content", Map.of("subject", "x", "preview", "", "blocks", List.of(Map.of("type", "HTML", "text", "<b>"))), "dark", false)).is(422);
        var dark = d.owner.post(API + "designs/preview", Map.of("content", Map.of("subject", "x", "preview", "", "blocks", List.of(text("Hi"))), "dark", true)).ok().body().get("html").asString();
        assertThat(dark).contains(".card{background:#1b1e25").doesNotContain("prefers-color-scheme");
    }

    @Test
    void aTestGoesOnlyToPeopleWhoWorkHere() {
        var d = desk("Test mail");
        var campaign = d.campaign(Map.of());
        d.owner.post(API + "campaigns/" + campaign + "/test", Map.of("letter", "A")).ok();
        assertThat(mailbox.one(d.owner.email).subject()).isEqualTo("[Test] Hello friend");
        d.owner.post(API + "campaigns/" + campaign + "/test", Map.of("letter", "A", "people", List.of(signUp("Stranger").me().get("userId").asString()))).is(422);
    }

    @Test
    void onlyRealPicturesCanBeUsed() {
        var d = desk("Pictures");
        var dot = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7");
        var id = d.owner.upload(API + "pictures", "dot.html", dot).ok().body().get("id").asString();
        var seen = press("/api/open/marketing/picture/" + d.owner.companyId() + "/" + id);
        assertThat(seen.headers().firstValue("Content-Type")).contains("image/gif");
        d.owner.upload(API + "pictures", "x.png", "<svg onload=alert(1)></svg>".getBytes(StandardCharsets.UTF_8)).is(422);
        assertThat(press("/api/open/marketing/picture/" + signUp("Nosy").companyId() + "/" + id).statusCode()).isEqualTo(404);
    }

    // Forms

    @Test
    void aFormAsksByEmailBeforeAnyPermissionExists() {
        var d = desk("Forms");
        var email = newEmail();
        var form = d.form(Map.of());
        var address = OPEN + "form/" + d.code(FORM, form);
        var visitor = new Browser();
        assertThat(visitor.get(address).ok().body().get("wording").asString()).isEqualTo("Yes, email me offers.");
        visitor.post(address, Map.of("name", "", "email", "nope", "agreed", true)).is(422);
        visitor.post(address, Map.of("name", "Program", "email", newEmail(), "website", "https://spam.example.com")).ok();
        assertThat(count("SELECT count(*) FROM marketing.entry WHERE form_id = ?::uuid", form)).isZero();
        visitor.post(address, Map.of("name", "Rima Das", "email", email, "message", "Hello", "agreed", true, "phone", "not asked for")).ok();
        assertThat(d.values(CONSENT, consent(email)).get("state").asString()).isEqualTo("PENDING");
        assertThat(count("SELECT count(*) FROM contacts.contact WHERE email = ? AND name = 'Rima Das'", email)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM marketing.entry WHERE email = ? AND phone IS NULL AND state = 'NEW'", email)).isEqualTo(1);

        var token = emailedToken(email).replaceAll(".*/", "");
        // A mail scanner that opens the link says nothing for the person.
        assertThat(visitor.get(OPEN + "confirm/" + token).ok().body().get("done").asBoolean()).isFalse();
        assertThat(d.values(CONSENT, consent(email)).get("state").asString()).isEqualTo("PENDING");
        assertThat(visitor.post(OPEN + "confirm/" + token).ok().body().get("done").asBoolean()).isTrue();
        var values = d.values(CONSENT, consent(email));
        assertThat(List.of(values.get("state").asString(), values.get("how").asString(), values.get("wording").asString(), values.get("source").asString())).containsExactly("ALLOWED", "FORM", "Yes, email me offers.", "Form: Newsletter");

        // A second answer finds the same contact and changes nothing in it.
        visitor.post(address, Map.of("name", "Somebody Else", "email", email.toUpperCase(), "agreed", false)).ok();
        assertThat(count("SELECT count(*) FROM contacts.contact WHERE lower(email) = ?", email)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM contacts.contact WHERE email = ? AND name = 'Rima Das'", email)).isEqualTo(1);
        // The confirmation of before does not bring back somebody who left since.
        d.act(CONSENT, consent(email), "leave").ok();
        visitor.post(OPEN + "confirm/" + token).is(404);
        assertThat(d.values(CONSENT, consent(email)).get("state").asString()).isEqualTo("LEFT");
        // A closed form is gone, and so is one of a company that switched the module off.
        assertThat(d.owner.put("/api/records/" + FORM + "/" + form, Map.of("version", 1, "values", Map.of("open", false))).status()).isEqualTo(200);
        visitor.get(address).is(404);
        visitor.get(OPEN + "form/nonsense").is(404);
    }

    @Test
    void aFormCannotFloodTheCompanyOrSomebodysMailbox() {
        var d = desk("Flood");
        var victim = newEmail();
        for (int i = 0; i < 5; i++) new Browser().post(OPEN + "form/" + d.code(FORM, d.form(Map.of("name", "Form " + i))), Map.of("name", "X", "email", victim, "agreed", true)).ok();
        assertThat(count("SELECT count(*) FROM platform.job WHERE kind = 'email' AND payload->>'to' = ?", victim)).isEqualTo(3);
        var address = OPEN + "form/" + d.code(FORM, d.form(Map.of()));
        var visitor = new Browser();
        for (int i = 0; i < 10; i++) visitor.post(address, Map.of("name", "X", "email", newEmail())).ok();
        visitor.post(address, Map.of("name", "X", "email", newEmail())).is(429);
    }

    @Test
    void anAnswerIsLinkedToTheMailThatBroughtIt() {
        var d = desk("Source");
        var email = newEmail();
        d.people(email);
        var form = d.form(Map.of());
        var campaign = d.campaign(Map.of());
        d.design(campaign, "A", "Come", button("Sign up", d.owner.get(API + "forms/" + form).ok().body().get("address").asString()));
        d.send(campaign, worker);
        anHourAgo(campaign);
        var target = press(links(mailbox.one(email)).getFirst()).headers().firstValue("Location").orElseThrow();
        assertThat(target).startsWith("http://web.test/open/marketing/form/").contains("?from=");
        new Browser().post(OPEN + "form/" + d.code(FORM, form), Map.of("name", "Rima", "email", email, "from", target.replaceAll(".*from=", ""))).ok();
        new Browser().post(OPEN + "form/" + d.code(FORM, form), Map.of("name", "Rima", "email", newEmail(), "from", "made-up")).ok();
        assertThat(count("SELECT count(*) FROM marketing.entry WHERE campaign_id = ?::uuid AND source = 'Email campaign'", campaign)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM marketing.entry WHERE form_id = ?::uuid AND source = 'Website' AND campaign_id IS NULL", form)).isEqualTo(1);
        assertThat(d.view(campaign).get("answers").asInt()).isEqualTo(1);
    }

    // Audiences

    @Test
    void aFixedAudienceStaysAndALiveOneFollows() {
        var d = desk("Audience");
        String early = newEmail(), late = newEmail();
        d.people(early);
        var filter = Map.<String, Object>of("field", "customer", "operator", "is", "value", true);
        var live = d.audience(filter);
        var fixed = Fill.add(d.owner, AUDIENCE, Map.of("name", "Fair", "kind", "FIXED"));
        d.owner.put(API + "audiences/" + fixed + "/filters", Map.of("filters", List.of(filter))).ok();
        assertThat(d.owner.post(API + "audiences/" + fixed + "/fix").ok().body().get("people").asInt()).isEqualTo(1);
        d.people(late);
        assertThat(d.owner.get(API + "audiences/" + live).ok().body().get("counts").get("INCLUDED").asInt()).isEqualTo(2);
        assertThat(d.owner.get(API + "audiences/" + live).ok().body().get("words").asString()).isEqualTo("Customer is Yes");
        assertThat(d.owner.get(API + "audiences/" + fixed).ok().body().get("counts").get("INCLUDED").asInt()).isEqualTo(1);
        d.owner.put(API + "audiences/" + live + "/filters", Map.of("filters", List.of(Map.of("field", "nothing", "operator", "is", "value", 1)))).is(422);
        d.owner.post(API + "audiences/" + live + "/fix").is(409);
        var contact = d.contact("Asks why", newEmail());
        d.send(d.campaign(Map.of("audienceId", live)), worker);
        assertThat(d.owner.get(API + "contacts/" + contact).ok().body().get("campaigns").get(0).get("detail").asString()).contains("No permission is recorded");
    }

    @Test
    void lostWorkStartsAgainNextMorning() {
        var d = desk("Morning");
        var email = newEmail();
        d.people(email);
        var campaign = d.campaign(Map.of());
        d.start(campaign).ok();
        sql("DELETE FROM platform.job WHERE kind = 'marketing.send' AND payload->>'campaign' = ?", campaign);
        sql("UPDATE marketing.campaign SET worked_at = now() - interval '2 days', send_at = now() - interval '2 days' WHERE id = ?::uuid", campaign);
        d.owner.daily();
        worker.runWaiting();
        assertThat(mailbox.to(email)).hasSize(1);
        assertThat(d.state(campaign)).isEqualTo("SENT");
    }

    @Test
    void aPostNeedsTheYesOfAnotherPerson() {
        var owner = signUp("Posts");
        var boss = addMember(owner, "Manager");
        var type = "/api/records/marketing.post";
        owner.post(type, Map.of("name", "Long", "text", "a".repeat(281), "places", List.of(Map.of("network", "X")))).is(422);
        var today = everything().sql("SELECT (now() AT TIME ZONE time_zone)::date::text FROM platform.company WHERE id = ?::uuid").param(owner.companyId()).query(String.class).single();
        var id = Fill.add(owner, "marketing.post", Map.of("name", "Spring", "text", "a".repeat(281), "postOn", today, "postTime", "09:30", "places", List.of(Map.of("network", "FACEBOOK"), Map.of("network", "X", "text", "Short"))));
        // Without the setting nobody has to be asked.
        owner.post(type + "/" + id + "/actions/ask").is(409);
        everything().sql("INSERT INTO marketing.settings (company_id, approval) VALUES (?::uuid, true) ON CONFLICT (company_id) DO UPDATE SET approval = true").param(owner.companyId()).update();
        owner.post(type + "/" + id + "/actions/posted").is(409);
        owner.post(type + "/" + id + "/actions/ask").ok();
        owner.post(type + "/" + id + "/actions/approve").is(409);
        var version = owner.get(type + "/" + id).ok().body().get("record").get("version").asInt();
        owner.put(type + "/" + id, Map.of("version", version, "values", Map.of("text", "Something else"))).is(422);
        boss.post(type + "/" + id + "/actions/approve").ok();
        owner.daily();
        assertThat(everything().sql("SELECT text FROM platform.notification WHERE record_id = ?::uuid ORDER BY id").param(id).query(String.class).list()).anyMatch(t -> t.contains("was approved")).anyMatch(t -> t.startsWith("Post today at 09:30: Spring"));
        owner.post(type + "/" + id + "/actions/posted").ok();
    }
}
