package com.modulyard;

import static com.modulyard.SalesDesk.QUOTE;
import static com.modulyard.SalesDesk.work;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A role that sees everything and changes only the own records reaches only those with buttons too, and is not offered the others. */
class OwnRecordsTest extends IntegrationTest {

    private static final String ORDER = "sales.order", ASK = "purchasing.request";

    @Test
    void buttonsReachOnlyWhatTheRoleCovers() {
        var owner = signUp("Own records");
        new Books(owner);
        var desk = new SalesDesk(owner);
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("contacts.contact.view", "ALL", "sales.quote.view", "ALL", "sales.quote.create", "ALL", "sales.quote.edit", "OWN",
                "sales.order.view", "ALL", "sales.order.create", "ALL", "sales.order.edit", "OWN"))).ok();
        var seller = addMember(owner, "Seller");
        var theirs = desk.draft(QUOTE, Map.of(), List.of(work("Shelf", 90)));
        var order = desk.draft(ORDER, Map.of(), List.of(work("Shelf", 90)));

        for (var path : List.of(QUOTE + "/" + theirs + "/actions/finish", QUOTE + "/" + theirs + "/actions/cancel")) {
            assertThat(seller.post("/api/records/" + path).is(403).body().toString()).as(path).contains("only with your own records");
        }
        for (var record : List.of(QUOTE + "/" + theirs, ORDER + "/" + order)) {
            var seen = seller.get("/api/records/" + record).ok().body();
            assertThat(seen.get("canEdit").asBoolean()).isFalse();
            assertThat(seen.get("canArchive").asBoolean()).isFalse();
            assertThat(seen.get("actions").size()).as(record).isZero();
            assertThat(owner.get("/api/records/" + record).ok().body().get("actions").size()).isPositive();
        }
        assertThat(desk.text(QUOTE, theirs, "state")).isEqualTo("DRAFT");

        var mine = Fill.add(seller, QUOTE, Map.of("contactId", desk.customer, "lines", List.of(work("Table", 40))));
        assertThat(seller.get("/api/records/" + QUOTE + "/" + mine).ok().body().get("canEdit").asBoolean()).isTrue();
        seller.post("/api/records/" + QUOTE + "/" + mine + "/actions/finish").ok();

        // To order the same again it is enough to see the order.
        desk.act(ORDER, order, "confirm").ok();
        seller.post("/api/records/" + ORDER + "/" + order + "/actions/again").ok();
    }

    @Test
    void ordinaryStaffLeaveTheRequestsOfOthersAlone() {
        var owner = signUp("Requests of others");
        var staff = addMember(owner, "Staff");
        var request = Fill.add(owner, ASK, Map.of("reason", "For the office", "lines", List.of(Map.of("description", "Paper", "quantity", 2))));
        staff.post("/api/records/" + ASK + "/" + request + "/actions/cancel").is(403);
        var own = Fill.add(staff, ASK, Map.of("reason", "For the office", "lines", List.of(Map.of("description", "Pens", "quantity", 5))));
        staff.post("/api/records/" + ASK + "/" + own + "/actions/cancel").ok();
    }

    @Test
    void anEmptyCustomerIsNamedAndNotJustMissing() {
        var owner = signUp("Empty forms");
        new Books(owner);
        for (var type : List.of(QUOTE, ORDER, "accounting.invoice", "accounting.bill", "purchasing.order")) {
            assertThat(owner.post("/api/records/" + type, Map.of()).is(422).body().get("fields").has("contactId")).as(type).isTrue();
        }
    }

    @Test
    void theDealOfAColleagueOffersNothingThatWouldBeRefused() {
        var owner = signUp("Deals of others");
        new Books(owner);
        var customer = Fill.add(owner, "contacts.contact", Map.of("name", "Oak Cafe", "kind", "ORGANISATION", "customer", true));
        owner.post("/api/roles", Map.of("name", "Seller", "permissions", Map.of("contacts.contact.view", "ALL", "sales.quote.view", "ALL", "sales.quote.create", "ALL",
                "crm.deal.view", "ALL", "crm.deal.create", "ALL", "crm.deal.edit", "OWN", "crm.activity.view", "ALL", "crm.activity.create", "ALL", "crm.activity.edit", "OWN"))).ok();
        var seller = addMember(owner, "Seller");
        for (var who : List.of(owner, seller)) {
            var deal = Fill.add(who, "crm.deal", Map.of("name", "New counter", "contactId", customer));
            Fill.add(who, "crm.activity", Map.of("kind", "CALL", "name", "Ask about the size", "dealId", deal, "date", "2027-01-15"));
            assertThat(seller.get("/api/m/crm/deals/" + deal + "/quotes").ok().body().get("mayMake").asBoolean()).isEqualTo(who == seller);
            assertThat(seller.get("/api/m/crm/timeline/crm.deal/" + deal).ok().body().get("planned").get(0).get("mayFinish").asBoolean()).isEqualTo(who == seller);
        }
    }
}
