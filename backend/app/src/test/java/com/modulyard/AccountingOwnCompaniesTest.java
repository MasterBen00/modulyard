package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Trade between two companies of the same owner. */
class AccountingOwnCompaniesTest extends IntegrationTest {

    private static final String INVOICE = "accounting.invoice", BILL = "accounting.bill";

    @Autowired JobWorker worker;

    private static JsonNode rows(Browser owner, String type) { return owner.post("/api/records/" + type + "/find", Map.of()).ok().body().get("rows"); }

    private static void choose(Browser owner, java.util.UUID company) { owner.post("/api/companies/choose", Map.of("companyId", company)).ok(); }

    @Test
    void anInvoiceBecomesABillInTheOtherCompany() {
        var owner = signUp("Owner");
        var first = owner.companyId();
        var books = new Books(owner);
        var name = owner.me().get("company").get("name").asString();
        owner.post("/api/companies", Map.of("companyName", "Second Ltd", "countryCode", "BD", "currencyCode", "BDT")).ok();
        var second = owner.companyId();
        var others = new Books(owner);
        choose(owner, first);

        var contact = books.add("contacts.contact", Map.of("name", "Second Ltd", "kind", "ORGANISATION", "customer", true));
        var path = "/api/accounting/own-companies/" + contact;
        assertThat(owner.put(path, Map.of("companyId", first)).status()).isEqualTo(422);
        var stranger = signUp("Stranger");
        assertThat(owner.put(path, Map.of("companyId", stranger.companyId())).status()).isEqualTo(403);
        owner.put(path, Map.of("companyId", second)).ok();
        assertThat(owner.get(path).ok().body().get("link").get("name").asString()).isEqualTo("Second Ltd");

        var line = Map.of("description", "Management", "quantity", 2, "price", 500, "taxGroupId", books.tax("VAT 15%"), "accountId", books.account("4000"));
        var invoice = books.post(INVOICE, Map.of("contactId", contact, "lines", List.of(line)));
        var number = books.get(INVOICE, invoice).get("number").asString();
        books.act(INVOICE, invoice, "credit").ok();
        worker.runWaiting();
        worker.runWaiting();

        choose(owner, second);
        assertThat(rows(owner, "contacts.contact").toString()).contains(name);
        var bills = rows(owner, BILL);
        assertThat(bills.size()).isEqualTo(1);
        var bill = bills.get(0);
        assertThat(bill.get("values").get("reference").asString()).isEqualTo(number);
        assertThat(bill.get("values").get("total").asDouble()).isEqualTo(1150);
        assertThat(bill.get("values").get("state").asString()).isEqualTo("DRAFT");

        var period = "?from=" + LocalDate.now().minusDays(1) + "&to=" + LocalDate.now();
        choose(owner, first);
        var pair = owner.get("/api/accounting/own-companies" + period).ok().body().get(0);
        assertThat(pair.get("ours").get("open").asDouble()).isEqualTo(1150);
        assertThat(pair.get("theirs").get("open").asDouble()).isZero();
        choose(owner, second);
        others.act(BILL, bill.get("id").asString(), "post").ok();
        pair = owner.get("/api/accounting/own-companies" + period).ok().body().get(0);
        assertThat(pair.get("ours").get("open").asDouble()).isEqualTo(-1150);
        assertThat(pair.get("theirs").get("open").asDouble()).isEqualTo(1150);
        assertThat(pair.get("ours").get("bought").asDouble()).isEqualTo(pair.get("theirs").get("sold").asDouble()).isEqualTo(1000);

        // The credit note follows and corrects the same bill.
        choose(owner, first);
        for (var row : rows(owner, INVOICE)) if (row.get("values").get("state").asString().equals("DRAFT")) books.act(INVOICE, row.get("id").asString(), "post").ok();
        worker.runWaiting();
        choose(owner, second);
        assertThat(rows(owner, BILL).size()).isEqualTo(2);
        for (var row : rows(owner, BILL)) if (row.get("values").get("kind").asString().equals("CREDIT")) assertThat(row.get("values").get("againstId").asString()).isEqualTo(bill.get("id").asString());

        // Taken away on one side, nothing goes across any more.
        var there = owner.get("/api/accounting/own-companies" + period).ok().body().get(0).get("contactId").asString();
        var none = new HashMap<String, Object>();
        none.put("companyId", null);
        owner.put("/api/accounting/own-companies/" + there, none).ok();
        choose(owner, first);
        books.post(INVOICE, Map.of("contactId", contact, "lines", List.of(line)));
        worker.runWaiting();
        assertThat(owner.get("/api/accounting/own-companies" + period).ok().body().get(0).get("why").asString()).contains("not named");
        choose(owner, second);
        assertThat(rows(owner, BILL).size()).isEqualTo(2);
    }
}
