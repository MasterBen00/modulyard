package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Friends who are invited, up to the paid invoice. */
class ReferralsTest extends IntegrationTest {

    @Test
    void aFriendCountsAfterPayingAndTricksDoNot() {
        var owner = signUp("Referrals");
        var books = new Books(owner);
        var d = new MarketingDesk(owner).start();
        String mine = newEmail(), friend = newEmail(), old = newEmail();
        var ana = d.contact("Ana Lee", mine);
        d.contact("Old Customer", old);
        var programme = Fill.add(owner, "marketing.referral_programme", Map.of("name", "Friends", "forFriend", "10 off", "forCustomer", "A gift", "least", 50, "open", true));
        var id = Fill.add(owner, "marketing.referral_code", Map.of("programmeId", programme, "contactId", ana, "open", true));
        assertThat(owner.post("/api/records/marketing.referral_code", Map.of("programmeId", programme, "contactId", ana, "open", true)).status()).isEqualTo(422);
        var page = "/api/open/marketing/invite/" + d.code("marketing.referral_code", id);
        var visitor = new Browser();
        assertThat(visitor.get(page).ok().body().get("from").asString()).isEqualTo("Ana");
        visitor.post(page, Map.of("name", "", "email", "x")).is(422);
        for (var email : new String[] {friend, friend, old, mine.replace("@", "+2@")}) visitor.post(page, Map.of("name", "Friend", "email", email)).ok();
        assertThat(state(owner, friend)).isEqualTo("JOINED");
        assertThat(state(owner, old)).isEqualTo("REFUSED");
        assertThat(state(owner, mine.replace("@", "+2@"))).as("the own address with an ending").isEqualTo("REFUSED");

        var contact = everything().sql("SELECT contact_id::text FROM marketing.referral WHERE company_id = ? AND email = ?").params(owner.companyId(), friend).query(String.class).single();
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka")).toString();
        var invoice = books.post("accounting.invoice", Map.of("contactId", contact, "date", today, "lines", java.util.List.of(Map.of("description", "Work", "quantity", 1, "price", 60, "accountId", books.account("4000")))));
        owner.daily();
        assertThat(state(owner, friend)).as("not paid yet").isEqualTo("JOINED");
        var total = books.get("accounting.invoice", invoice).get("total").asString();
        books.post("accounting.receipt", Map.of("contactId", contact, "date", today, "accountId", books.account("1020"), "amount", total, "lines", java.util.List.of(Map.of("documentId", invoice, "amount", total))));
        owner.daily();
        assertThat(state(owner, friend)).isEqualTo("BOUGHT");
        var referral = everything().sql("SELECT id::text FROM marketing.referral WHERE company_id = ? AND email = ?").params(owner.companyId(), friend).query(String.class).single();
        d.act("marketing.referral", referral, "reward").ok();
        assertThat(owner.get("/api/reports/marketing.referrals").ok().body().get("result").get("rows").get(0).get("values").toString()).contains("Ana Lee");
    }

    private static String state(Browser owner, String email) { return everything().sql("SELECT state FROM marketing.referral WHERE company_id = ? AND email = ?").params(owner.companyId(), email).query(String.class).single(); }
}
