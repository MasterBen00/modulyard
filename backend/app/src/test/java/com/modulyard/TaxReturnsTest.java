package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class TaxReturnsTest extends IntegrationTest {

    private static final String FORM = "accounting.tax_form", RETURN = "accounting.tax_return", PAPER = "accounting.withholding_certificate";

    private static double box(JsonNode values, String code) {
        return StreamSupport.stream(values.get("lines").spliterator(), false).filter(l -> l.get("code").asString().equals(code)).findFirst().orElseThrow().get("amount").asDouble();
    }

    private Map<String, Object> document(String contact, String date, double price, String tax, String reference) {
        return reference == null ? Map.of("contactId", contact, "date", date, "dueOn", date, "lines", List.of(Map.of("description", "Work", "price", price, "taxGroupId", tax)))
                : Map.of("contactId", contact, "date", date, "reference", reference, "lines", List.of(Map.of("description", "Paper", "price", price, "taxGroupId", tax)));
    }

    @Test
    void taxCanCountWhenTheMoneyComes() {
        var owner = signUp("Tax by payment");
        var books = new Books(owner);
        var customer = books.add("contacts.contact", Map.of("name", "Buyer", "kind", "ORGANISATION", "customer", true));
        var supplier = books.add("contacts.contact", Map.of("name", "Seller", "kind", "ORGANISATION", "supplier", true));
        var full = books.tax("VAT 15%");
        owner.put("/api/accounting/settings", Map.of("paymentDays", 30, "taxByPayment", true)).ok();
        assertThat(owner.get("/api/accounting/settings").ok().body().get("taxByPayment").asBoolean()).isTrue();
        var form = owner.post("/api/accounting/tax-forms/simple").ok().body().get("id").asString();
        var invoice = books.post("accounting.invoice", document(customer, "2026-01-10", 100, full, null));
        books.post("accounting.bill", document(supplier, "2026-01-12", 200, full, "a"));

        // A third is paid in January, so 15.00 / 3 of the tax counts. The unpaid bill does not.
        var bank = books.account("1020");
        var first = books.post("accounting.receipt", Map.of("contactId", customer, "date", "2026-01-20", "accountId", bank, "amount", 38.33, "lines", List.of(Map.of("documentId", invoice, "amount", 38.33))));
        var january = books.add(RETURN, Map.of("formId", form, "startsOn", "2026-01-01", "endsOn", "2026-01-31"));
        var at = books.get(RETURN, january);
        assertThat(at.get("basis").asString()).isEqualTo("PAYMENT");
        assertThat(List.of(box(at, "1"), box(at, "2"), box(at, "4"))).containsExactly(33.33, 5.0, 0.0);
        books.act(RETURN, january, "file").ok();
        assertThat(books.figure(books.report("trial_balance", "on=2026-01-31"), "Tax to pay after returns", 2)).isEqualByComparingTo("5");

        // That payment came back, and another one paid a half. The next return puts it right.
        books.act("accounting.receipt", first, "reverse").ok();
        books.post("accounting.receipt", Map.of("contactId", customer, "date", "2026-02-10", "accountId", bank, "amount", 57.5, "lines", List.of(Map.of("documentId", invoice, "amount", 57.5))));
        var february = books.add(RETURN, Map.of("formId", form, "startsOn", "2026-02-01", "endsOn", "2026-02-28"));
        at = books.get(RETURN, february);
        assertThat(List.of(box(at, "1"), box(at, "2"))).containsExactly(16.67, 2.5);
        books.act(RETURN, february, "file").ok();
        assertThat(books.report("tax_return_detail", "return=" + february).get("rows").get(0).get("values").get(6).asDouble()).isEqualTo(2.5);

        // The other half never comes. Its tax was never due, so only the price is a cost.
        books.act("accounting.invoice", invoice, "write_off").ok();
        var after = books.report("trial_balance", "on=2099-12-31");
        assertThat(books.figure(after, "Bad debts", 1)).isEqualByComparingTo("50");
        books.check();
    }

    @Test
    void aReturnCountsEachDocumentOnce() {
        var owner = signUp("Tax returns");
        var books = new Books(owner);
        var customer = books.add("contacts.contact", Map.of("name", "Buyer", "kind", "ORGANISATION", "customer", true));
        var supplier = books.add("contacts.contact", Map.of("name", "Seller", "kind", "ORGANISATION", "supplier", true));
        String full = books.tax("VAT 15%"), low = books.tax("VAT 5%");
        books.post("accounting.invoice", document(customer, "2025-12-31", 9999, full, null));
        books.post("accounting.invoice", document(customer, "2026-01-10", 1000.55, full, null));
        books.post("accounting.bill", document(supplier, "2026-01-12", 200, full, "a"));
        // This tax may not be claimed.
        books.post("accounting.bill", document(supplier, "2026-01-13", 100, low, "b"));

        assertThat(owner.get("/api/accounting/tax-forms").ok().body().size()).isEqualTo(2);
        var form = owner.post("/api/accounting/tax-forms/uk").ok().body().get("id").asString();
        owner.post("/api/records/" + FORM, Map.of("name", "Wrong", "lines", List.of(Map.of("code", "1", "title", "A", "figure", "SUM", "boxes", "1 + 2")))).is(422);
        owner.post("/api/records/" + FORM, Map.of("name", "Wrong", "lines", List.of(Map.of("code", "1", "title", "A", "figure", "SALES_TAX"), Map.of("code", "2", "title", "A", "figure", "SUM", "boxes", "1 * 2")))).is(422);

        var january = books.add(RETURN, Map.of("formId", form, "startsOn", "2026-01-01", "endsOn", "2026-01-31"));
        var at = books.get(RETURN, january);
        assertThat(List.of(box(at, "1"), box(at, "3"), box(at, "4"), box(at, "5"), box(at, "6"), box(at, "7"))).containsExactly(150.08, 150.08, 30.0, 120.08, 1000.0, 300.0);
        // Typed boxes keep their value, worked out ones do not.
        var version = owner.get("/api/records/" + RETURN + "/" + january).ok().body().get("record").get("version").asInt();
        var typed = StreamSupport.stream(at.get("lines").spliterator(), false).map(l -> Map.of("code", l.get("code").asString(), "title", "x", "amount", l.get("code").asString().equals("2") ? "10" : "7")).toList();
        owner.put("/api/records/" + RETURN + "/" + january, Map.of("version", version, "values", Map.of("lines", typed))).ok();
        at = books.get(RETURN, january);
        assertThat(List.of(box(at, "1"), box(at, "2"), box(at, "5"), box(at, "8"))).containsExactly(150.08, 10.0, 130.08, 7.0);

        books.post("accounting.invoice", document(customer, "2026-01-20", 100, full, null));
        books.act(RETURN, january, "file").is(409);
        books.act(RETURN, january, "again").ok();
        books.act(RETURN, january, "file").ok();
        at = books.get(RETURN, january);
        assertThat(at.get("state").asString()).isEqualTo("FILED");
        assertThat(books.figure(books.report("trial_balance", "on=2026-01-31"), "Tax to pay after returns", 2)).isEqualByComparingTo("135.08");
        assertThat(books.report("tax_return_detail", "return=" + january).get("rows").size()).isEqualTo(4);
        books.check();

        // Posted into January after that: it comes in the next one. December was before the first return, so it stays out.
        books.post("accounting.invoice", document(customer, "2026-01-25", 1000, full, null));
        owner.post("/api/records/" + RETURN, Map.of("formId", form, "startsOn", "2026-01-31", "endsOn", "2026-02-28")).is(422);
        var february = books.add(RETURN, Map.of("formId", form, "startsOn", "2026-02-01", "endsOn", "2026-02-28"));
        at = books.get(RETURN, february);
        assertThat(box(at, "1")).isEqualTo(150);
        assertThat(at.get("late").asInt()).isEqualTo(1);
        books.act(RETURN, february, "file").ok();
        books.act(RETURN, january, "back").is(409);
        books.act(RETURN, february, "back").ok();
        books.act(RETURN, january, "back").ok();
        assertThat(books.get(RETURN, january).get("entryId").isNull()).isTrue();
        books.check();
        var open = books.add(RETURN, Map.of("formId", form, "startsOn", "2099-01-01", "endsOn", "2099-01-31"));
        books.act(RETURN, open, "file").is(409);
        addMember(owner, "Staff").get("/api/records/" + RETURN + "/" + january).is(403);
    }

    @Test
    void withheldTaxIsOnOneCertificate() {
        var owner = signUp("Certificates");
        var books = new Books(owner);
        var bank = books.account("1020");
        var supplier = books.add("contacts.contact", Map.of("name", "Seller", "kind", "ORGANISATION", "supplier", true, "customer", true));
        var bill = books.post("accounting.bill", Map.of("contactId", supplier, "date", "2026-01-05", "reference", "1", "lines", List.of(Map.of("description", "Paper", "price", 1000))));
        books.post("accounting.supplier_payment", Map.of("contactId", supplier, "date", "2026-01-06", "accountId", bank, "amount", 950, "withheld", 50, "lines", List.of(Map.of("documentId", bill, "amount", 1000))));
        var values = Map.<String, Object>of("side", "GIVEN", "contactId", supplier, "startsOn", "2026-01-01", "endsOn", "2026-01-31");
        assertThat(books.report("withheld_without_certificate", "side=SUPPLIER&from=2026-01-01&to=2026-12-31").get("rows").size()).isEqualTo(2);
        String first = books.add(PAPER, values), second = books.add(PAPER, values);
        assertThat(books.get(PAPER, first).get("withheld").asDouble()).isEqualTo(50);
        assertThat(books.get(PAPER, first).get("whole").asDouble()).isEqualTo(1000);
        books.act(PAPER, first, "issue").ok();
        books.act(PAPER, second, "issue").is(409);
        owner.post("/api/records/" + PAPER, values).is(422);
        assertThat(books.report("withheld_without_certificate", "side=SUPPLIER&from=2026-01-01&to=2026-12-31").get("rows").size()).isEqualTo(1);
        books.act(PAPER, first, "back").ok();

        var invoice = books.post("accounting.invoice", Map.of("contactId", supplier, "date", "2026-01-05", "dueOn", "2026-01-05", "lines", List.of(Map.of("description", "Work", "price", 100))));
        books.post("accounting.receipt", Map.of("contactId", supplier, "date", "2026-01-06", "accountId", bank, "amount", 90, "withheld", 10, "lines", List.of(Map.of("documentId", invoice, "amount", 100))));
        var theirs = books.add(PAPER, Map.of("side", "RECEIVED", "contactId", supplier, "startsOn", "2026-01-01", "endsOn", "2026-01-31"));
        books.act(PAPER, theirs, "received").is(409);
        owner.put("/api/records/" + PAPER + "/" + theirs, Map.of("version", 1, "values", Map.of("reference", "C-9"))).ok();
        books.act(PAPER, theirs, "received").ok();
        assertThat(books.get(PAPER, theirs).get("withheld").asDouble()).isEqualTo(10);
    }
}
