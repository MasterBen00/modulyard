package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Invoices, bills, payments and bank accounts in another currency. */
class AccountingCurrencyTest extends IntegrationTest {

    private static final String INVOICE = "accounting.invoice", BILL = "accounting.bill", RECEIPT = "accounting.receipt", PAYMENT = "accounting.supplier_payment";

    private final class Desk extends Books {
        final LocalDate today = LocalDate.now();
        final String customer, supplier;

        Desk() {
            super(signUp("Owner"));
            customer = contact("Harbour Imports");
            supplier = contact("Lakeside Mills");
        }

        String contact(String name) { return add("contacts.contact", Map.of("name", name, "kind", "ORGANISATION", "customer", true, "supplier", true, "currencyCode", "USD")); }
        String rate(int daysAgo, String rate) { return add("accounting.exchange_rate", Map.of("currency", "usd", "date", today.minusDays(daysAgo).toString(), "rate", rate)); }
        Map<String, Object> line(String price, String account) { return new HashMap<>(Map.of("description", "Cloth", "quantity", "1", "foreignPrice", price, "accountId", account(account))); }

        Map<String, Object> document(boolean sales, int daysAgo, String price) {
            return new HashMap<>(Map.of("contactId", sales ? customer : supplier, "date", today.minusDays(daysAgo).toString(), "currency", "USD", "reference", "R" + System.nanoTime(), "lines", List.of(line(price, sales ? "4000" : "6900"))));
        }

        Map<String, Object> pay(String contact, String document, String amount, String account) {
            return new HashMap<>(Map.of("contactId", contact, "date", today.toString(), "accountId", account, "currency", "USD", "foreignAmount", amount, "lines", List.of(Map.of("documentId", document, "amount", amount))));
        }

        /** What is in the books on an account; above zero is a debit. */
        BigDecimal balance(String account) { return balance(account, today); }
        BigDecimal balance(String account, LocalDate on) {
            for (var r : report("trial_balance", "on=" + on).get("rows")) if (r.get("values").toString().contains(account)) {
                var v = r.get("values");
                return number(v.get(v.size() - 2)).subtract(number(v.get(v.size() - 1)));
            }
            return BigDecimal.ZERO;
        }

        void value(String type, String id, String field, String expected) { assertThat(number(get(type, id).get(field))).as(field).isEqualByComparingTo(expected); }
    }

    @Test
    void anInvoicePaidAtAnotherRateGivesAGainOrLoss() {
        var desk = new Desk();
        var missing = desk.owner.post("/api/records/" + INVOICE, desk.document(true, 5, "100"));
        assertThat(missing.is(422).body().get("fields").get("rate").asString()).contains("1 USD");
        desk.rate(10, "120");
        desk.rate(0, "125");

        var invoice = desk.post(INVOICE, desk.document(true, 5, "100"));
        desk.value(INVOICE, invoice, "total", "12000");
        desk.value(INVOICE, invoice, "foreignTotal", "100");
        desk.value(INVOICE, invoice, "foreignBalance", "100");

        // A payment in our own money is for something else.
        var own = Map.of("contactId", desk.customer, "date", desk.today.toString(), "accountId", desk.account("1020"), "lines", List.of(Map.of("documentId", invoice)));
        assertThat(desk.owner.post("/api/records/" + RECEIPT, own).is(422).body().get("fields").get("lines.0.documentId").asString()).contains("USD");

        var part = desk.post(RECEIPT, desk.pay(desk.customer, invoice, "40", desk.account("1020")));
        desk.value(RECEIPT, part, "amount", "5000");
        desk.value(INVOICE, invoice, "foreignBalance", "60");
        desk.value(INVOICE, invoice, "balance", "7200");
        assertThat(desk.balance("Exchange gains")).isEqualByComparingTo("-200");
        assertThat(desk.balance("1100")).isEqualByComparingTo("7200");

        // The bank gave less for the rest: what it made of it leads.
        var rest = desk.pay(desk.customer, invoice, "60", desk.account("1020"));
        rest.put("amount", "7000");
        desk.post(RECEIPT, rest);
        assertThat(desk.get(INVOICE, invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(desk.balance("Exchange gains")).isEqualByComparingTo("0");
        assertThat(desk.balance("1100")).isEqualByComparingTo("0");

        // Taking the first payment back opens its part again, and the gain goes too.
        desk.act(RECEIPT, part, "reverse").ok();
        desk.value(INVOICE, invoice, "foreignBalance", "40");
        desk.value(INVOICE, invoice, "balance", "4800");
        assertThat(desk.balance("Exchange gains")).isEqualByComparingTo("200");
        assertThat(desk.balance("1100")).isEqualByComparingTo("4800");
        desk.check();
    }

    @Test
    void pricesTurnIntoTheOtherCurrencyAndCreditNotesFollow() {
        var desk = new Desk();
        desk.rate(10, "120");
        // Made in our own money, such as from an order, and then switched.
        var draft = desk.add(INVOICE, Map.of("contactId", desk.customer, "lines", List.of(Map.of("description", "Cloth", "quantity", "3", "price", "1000", "taxGroupId", desk.tax("VAT 15%"), "accountId", desk.account("4000")))));
        desk.act(INVOICE, draft, "currency").ok();
        var line = desk.get(INVOICE, draft).get("lines").get(0);
        assertThat(Books.number(line.get("foreignPrice"))).isEqualByComparingTo("8.33");
        assertThat(Books.number(line.get("price"))).isEqualByComparingTo("999.6");
        desk.value(INVOICE, draft, "foreignNet", "24.99");
        desk.value(INVOICE, draft, "foreignTax", "3.75");
        desk.value(INVOICE, draft, "foreignTotal", "28.74");
        desk.value(INVOICE, draft, "total", "3448.8");
        assertThat(desk.act(INVOICE, draft, "currency").status()).isEqualTo(409);
        desk.act(INVOICE, draft, "post").ok();
        desk.act(INVOICE, draft, "credit").ok();
        var credit = desk.owner.post("/api/records/" + INVOICE + "/find", Map.of("filters", List.of(Map.of("field", "againstId", "operator", "is", "value", draft)))).ok().body().get("rows").get(0).get("id").asString();
        assertThat(desk.get(INVOICE, credit).get("currency").asString()).isEqualTo("USD");
        desk.act(INVOICE, credit, "post").ok();
        desk.value(INVOICE, draft, "foreignBalance", "0");
        assertThat(desk.get(INVOICE, draft).get("state").asString()).isEqualTo("PAID");
        assertThat(desk.balance("1100")).isEqualByComparingTo("0");
        desk.check();
    }

    @Test
    void aBankAccountInDollarsAndTheValueAtTheEndOfAMonth() {
        var desk = new Desk();
        desk.rate(40, "100");
        desk.rate(10, "110");
        var dollars = desk.add("accounting.account", Map.of("code", "1035", "name", "Dollar account", "kind", "BANK", "currency", "USD"));
        assertThat(desk.owner.post("/api/records/accounting.account", Map.of("code", "6001", "name", "Cost", "kind", "EXPENSE", "currency", "USD")).status()).isEqualTo(422);

        // 50 dollars bought for 5,000. Without the dollars the books could not know what is in the account.
        desk.post("accounting.transfer", Map.of("date", desk.today.minusDays(30).toString(), "fromId", desk.account("1020"), "toId", dollars, "amount", "5000"));
        var entry = desk.add("accounting.entry", Map.of("date", desk.today.toString(), "lines", List.of(Map.of("accountId", dollars, "debit", "10"), Map.of("accountId", desk.account("4000"), "credit", "10"))));
        assertThat(desk.act("accounting.entry", entry, "post").status()).isEqualTo(422);

        var bill = desk.post(BILL, desk.document(false, 20, "30"));
        desk.value(BILL, bill, "total", "3000");

        // At 110 the 50 dollars are worth 500 more, and the 30 we owe cost 300 more.
        var on = desk.today.minusDays(5);
        var standing = desk.owner.get("/api/accounting/currencies?on=" + on).ok().body();
        assertThat(standing.size()).isEqualTo(2);
        for (int i = 0; i < 2; i++) {
            desk.owner.post("/api/accounting/currencies", Map.of("date", on.toString())).ok();
            assertThat(desk.balance("Exchange gains", on)).isEqualByComparingTo("-200");
            assertThat(desk.balance("1035", on)).isEqualByComparingTo("5500");
            // What is still owed goes back the next day.
            assertThat(desk.balance("Exchange gains")).isEqualByComparingTo("-500");
        }

        var paid = desk.post(PAYMENT, desk.pay(desk.supplier, bill, "30", dollars));
        desk.value(PAYMENT, paid, "amount", "3300");
        assertThat(desk.balance("Exchange gains")).isEqualByComparingTo("-200");
        assertThat(desk.balance("2000")).isEqualByComparingTo("0");
        assertThat(desk.balance("1035")).isEqualByComparingTo("2200");
        var bank = desk.owner.get("/api/accounting/bank/" + dollars).ok().body();
        assertThat(bank.get("currency").asString()).isEqualTo("USD");
        assertThat(Books.number(bank.get("books"))).isEqualByComparingTo("20");
        desk.check();
    }

    @Test
    void aStatementInDollarsIsMatchedInDollars() {
        var desk = new Desk();
        desk.rate(10, "120");
        var dollars = desk.add("accounting.account", Map.of("code", "1035", "name", "Dollar account", "kind", "BANK", "currency", "USD"));
        var invoice = desk.post(INVOICE, desk.document(true, 5, "100"));
        var file = "Date,Description,Amount\n" + desk.today + ",Harbour Imports,100\n" + desk.today + ",Bank charge,-2\n";
        desk.owner.upload("/api/accounting/bank/" + dollars + "/import", "bank.csv", file.getBytes()).ok();
        for (var line : desk.owner.get("/api/accounting/bank/" + dollars).ok().body().get("lines")) {
            var path = "/api/accounting/bank/lines/" + line.get("id").asString();
            if (line.get("description").asString().equals("Bank charge")) desk.owner.post(path + "/record", Map.of("accountId", desk.account("6900"), "description", "Charge")).ok();
            else {
                assertThat(line.get("suggestions").get(0).get("id").asString()).isEqualTo(invoice);
                desk.owner.post(path + "/match", Map.of("type", INVOICE, "id", invoice)).ok();
            }
        }
        assertThat(desk.get(INVOICE, invoice).get("state").asString()).isEqualTo("PAID");
        assertThat(desk.balance("1035")).isEqualByComparingTo("11760");
        assertThat(Books.number(desk.owner.get("/api/accounting/bank/" + dollars).ok().body().get("statement"))).isEqualByComparingTo("98");
        assertThat(desk.report("foreign_open", "").get("rows").size()).isZero();
        desk.check();
    }
}
