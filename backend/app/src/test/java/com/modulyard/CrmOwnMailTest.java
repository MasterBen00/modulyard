package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class CrmOwnMailTest extends IntegrationTest {

    private static final String BOX = "/api/own-mailboxes/crm", MAIL = "/api/crm/own-mail";
    @Autowired private JobWorker worker;

    private static List<JsonNode> emails(Browser who, String lead) {
        return who.get("/api/m/crm/timeline/crm.lead/" + lead).ok().body().get("past").valueStream().filter(m -> m.get("kind").asString().equals("EMAIL")).toList();
    }

    @Test
    void onlyMailWithCustomersIsTakenAndItsWordsStayPrivate() throws Exception {
        var owner = signUp("Own mail");
        var c = new CrmDesk(owner);
        var seller = addMember(owner, "Manager");
        var ada = "ada" + System.nanoTime() + "@customer.example";
        var lead = c.lead("name", "Ada", "email", ada);
        var me = "seller" + System.nanoTime() + "@example.com";
        try (var box = new MailServer(me)) {
            box.folder("Sent");
            box.put(null, ada, me, "From before", "Old");
            assertThat(seller.get(BOX).ok().body().get("mailbox").isNull()).isTrue();
            seller.put(BOX, Map.of("address", me, "host", "127.0.0.1", "port", box.own().get("port"), "username", me, "password", "wrong")).is(422);
            assertThat(seller.put(BOX, box.own()).ok().body().get("mailbox").get("sent").asString()).isEqualTo("Sent");
            seller.put(MAIL, Map.of("share", "SUBJECT", "skip", List.of("@Doctor.example"))).ok();
            seller.put(MAIL, Map.of("share", "ALL", "skip", List.of("not one"))).is(422);

            box.put(null, ada, me, "Price of the boxes", "How much?\n\nOn Monday you wrote:\n> old words");
            box.put(null, "mum@home.example", me, "Dinner", "Sunday?");
            box.put(null, ada, me, "Marked", "Do not tell", "Sensitivity", "Private");
            box.put(null, owner.me().get("email").asString(), me, "Among us", "Hi");
            box.put("Sent", me, "mum@home.example, " + ada, "Re: Price of the boxes", "Ten each");
            seller.post(BOX + "/check").ok();
            worker.runWaiting();

            var mine = emails(seller, lead);
            assertThat(mine).extracting(m -> m.get("title").asString()).containsExactlyInAnyOrder("Price of the boxes", "Re: Price of the boxes");
            assertThat(mine).extracting(m -> m.get("text").asString()).containsExactlyInAnyOrder("How much?", "Ten each");
            // A colleague reads the subject, as the seller chose, and not a word more.
            var theirs = emails(owner, lead);
            assertThat(theirs).extracting(m -> m.get("title").asString()).contains("Price of the boxes");
            assertThat(theirs).allMatch(m -> m.get("text").isNull());
            var activity = mine.stream().filter(m -> m.get("text").asString().equals("How much?")).findFirst().orElseThrow().get("activity").asString();
            assertThat(owner.get(MAIL + "/" + activity).ok().body().get("text").isNull()).isTrue();
            owner.put(MAIL + "/" + activity, Map.of("share", "ALL")).is(404);
            assertThat(c.values("crm.activity", activity).toString()).doesNotContain("How much").doesNotContain("Price of");
            seller.put(MAIL + "/" + activity, Map.of("share", "ALL")).ok();
            assertThat(owner.get(MAIL + "/" + activity).ok().body().get("text").asString()).isEqualTo("How much?");
            seller.put(MAIL + "/" + activity, Map.of("share", "NOTHING")).ok();
            assertThat(owner.get(MAIL + "/" + activity).ok().body().get("subject").isNull()).isTrue();
            seller.delete(MAIL + "/" + activity).ok();
            assertThat(seller.get(MAIL + "/" + activity).ok().body().get("text").isNull()).isTrue();

            // Nothing about private mail is kept anywhere, and nobody else finds the mailbox.
            var company = owner.companyId();
            assertThat(everything().sql("SELECT count(*) FROM platform.mailbox_mail WHERE company_id = ? AND (sender IS NOT NULL OR subject IS NOT NULL)").param(company).query(Integer.class).single()).isZero();
            assertThat(everything().sql("SELECT count(*) FROM crm.own_email WHERE company_id = ?").param(company).query(Integer.class).single()).isEqualTo(2);
            assertThat(owner.get("/api/mailboxes").ok().body().get("mailboxes").size()).isZero();
            var id = everything().sql("SELECT id::text FROM platform.mailbox WHERE company_id = ?").param(company).query(String.class).single();
            owner.delete("/api/mailboxes/" + id).is(404);
            owner.get("/api/mailboxes/" + id + "/mails").is(404);

            // A skipped domain.
            c.lead("name", "Doctor", "email", "a@doctor.example");
            box.put(null, "a@doctor.example", me, "Results", "Secret");
            seller.post(BOX + "/check").ok();
            worker.runWaiting();
            assertThat(everything().sql("SELECT count(*) FROM crm.own_email WHERE company_id = ?").param(company).query(Integer.class).single()).isEqualTo(2);

            // Who leaves takes the mailbox along.
            everything().sql("UPDATE platform.membership SET active = false WHERE company_id = ? AND user_id <> ?::uuid").param(company).param(owner.me().get("userId").asString()).update();
            everything().sql("UPDATE platform.mailbox SET next_at = NULL WHERE company_id = ?").param(company).update();
            owner.daily();
            worker.runWaiting();
            assertThat(everything().sql("SELECT count(*) FROM platform.mailbox WHERE company_id = ?").param(company).query(Integer.class).single()).isZero();
        }
    }
}
