package com.modulyard;

import static com.modulyard.SalesDesk.INVOICE;
import static com.modulyard.SalesDesk.ORDER;
import static com.modulyard.SalesDesk.QUOTE;
import static com.modulyard.SalesDesk.RETURN;
import static com.modulyard.SalesDesk.work;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Whole stories that go through several modules, with stock, money and the history checked at the end. */
class TradeJourneysTest extends IntegrationTest {

    private static void same(JsonNode actual, Object expected) { same(Books.number(actual), expected); }
    private static void same(BigDecimal actual, Object expected) { assertThat(actual).isEqualByComparingTo(expected.toString()); }
    private static String bank(Books books) { return books.owner.post("/api/records/accounting.account/find", Map.of("filters", List.of(Map.of("field", "kind", "operator", "is", "value", "BANK")))).ok().body().get("rows").get(0).get("id").asString(); }

    @Test
    void aLeadBecomesADealAQuoteAnOrderAndMoney() {
        var owner = signUp("From lead to money");
        var books = new Books(owner);
        var crm = new CrmDesk(owner);
        var email = newEmail();
        var lead = crm.lead("name", "Ada Example", "email", email, "organisation", "Example Works");
        crm.convert(lead).ok();
        var deal = crm.find(CrmDesk.DEAL, "state", "OPEN").get(0).get("id").asString();
        var quotes = "/api/m/crm/deals/" + deal + "/quotes";
        assertThat(owner.get(quotes).ok().body().get("quotes")).isEmpty();
        crm.edit(CrmDesk.DEAL, deal, "value", 5000, "expectedOn", "2099-01-01").ok();

        // The first quote is declined, so the deal stays open. The second one wins it.
        var s = new SalesDesk(owner);
        var first = owner.post(quotes).ok().body().get("id").asString();
        assertThat(s.text(QUOTE, first, "contactId")).isEqualTo(crm.text(CrmDesk.DEAL, deal, "contactId"));
        same(s.number(QUOTE, first, "net"), 5000);
        s.act(QUOTE, first, "finish").ok();
        s.act(QUOTE, first, "decline").ok();
        assertThat(crm.text(CrmDesk.DEAL, deal, "state")).isEqualTo("OPEN");
        var second = owner.post(quotes).ok().body().get("id").asString();
        s.edit(QUOTE, second, Map.of(), Map.of(0, Map.of("price", 4500))).ok();
        s.act(QUOTE, second, "finish").ok();
        owner.put("/api/records/contacts.contact/" + s.text(QUOTE, second, "contactId"), Map.of("version", owner.get("/api/records/contacts.contact/" + s.text(QUOTE, second, "contactId")).ok().body().get("record").get("version").asInt(), "values", Map.of("email", email))).ok();
        s.act(QUOTE, second, "send").ok();
        new Browser().post("/api/open/" + emailedToken(email) + "/answers/accept", Map.of("name", "Ada")).ok();
        assertThat(crm.text(CrmDesk.DEAL, deal, "state")).isEqualTo("WON");
        same(crm.values(CrmDesk.DEAL, deal).get("value"), 4500);
        owner.post(quotes).is(409);

        var shown = owner.get(quotes).ok().body().get("quotes").valueStream().filter(q -> q.get("id").asString().equals(second)).findFirst().orElseThrow();
        var order = shown.get("order").asString();
        s.act(ORDER, order, "confirm").ok();
        var invoice = s.bill(order);
        var payment = Fill.add(owner, SalesDesk.RECEIPT, Map.of("contactId", s.text(ORDER, order, "contactId"), "accountId", bank(books), "amount", s.number(INVOICE, invoice, "total"), "lines", List.of(Map.of("documentId", invoice, "amount", s.number(INVOICE, invoice, "total")))));
        s.act(SalesDesk.RECEIPT, payment, "post").ok();
        assertThat(s.text(INVOICE, invoice, "state")).isEqualTo("PAID");
        books.check();

        // Somebody who may not see quotes learns nothing about them from the deal.
        owner.post("/api/roles", Map.of("name", "Only deals", "permissions", Map.of("crm.deal.view", "ALL", "crm.deal.edit", "ALL", "contacts.contact.view", "ALL"))).ok();
        var seller = addMember(owner, "Only deals");
        assertThat(seller.get(quotes).ok().body().get("here").asBoolean()).isFalse();
        seller.post(quotes).is(403);
    }

    @Test
    void aChangedQuoteShipsInPartsIsPaidAndPartlyComesBack() {
        var owner = signUp("Quote to credit");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var s = new SalesGoodsDesk(owner);
        var item = stock.item("Desk", 40);
        stock.receive(Stockroom.line(item, 20, "cost", 40));
        // Only goods change the stock account, and the app keeps the accounts it needs.
        var typed = books.add("accounting.entry", Map.of("description", "Stock by hand", "lines", List.of(Map.of("accountId", books.account("1300"), "debit", 50), Map.of("accountId", bank(books), "credit", 50))));
        assertThat(books.act("accounting.entry", typed, "post").is(422).body().get("detail").asString()).contains("follows the goods in Stock");
        assertThat(owner.post("/api/records/accounting.account/" + books.account("1300") + "/archive").is(409).body().get("detail").asString()).contains("The app posts to this account by itself");
        var quote = s.draft(QUOTE, Map.of(), List.of(Stockroom.line(item, 10, "price", 100)));
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "change").ok();
        s.edit(QUOTE, quote, Map.of(), Map.of(0, Map.of("price", 90))).ok();
        s.act(QUOTE, quote, "finish").ok();
        s.act(QUOTE, quote, "accept").ok();
        assertThat(owner.get("/api/records/" + QUOTE + "/" + quote + "/more").ok().body().get("versions").size()).isEqualTo(2);
        var order = s.only(ORDER, "DRAFT");
        s.act(ORDER, order, "confirm").ok();
        s.deliver(6);
        var first = s.bill(order);
        same(s.number(INVOICE, first, "total"), 540);
        s.deliver(4);
        var second = s.bill(order);
        same(s.number(INVOICE, second, "total"), 360);
        s.pay(bank(books), first, 540);
        s.pay(bank(books), second, 100);

        // Three come back: 270 of credit covers the 260 that is open, and 10 stay for the next order.
        var back = s.giveBack(order, 3, Map.of("outcome", "CREDIT"), "GOOD");
        same(s.number(RETURN, back, "credited"), 270);
        same(stock.stock(item).get("level").get("onHand"), 13);
        same(stock.value(), 520);
        same(s.line(order, "delivered"), 10);
        same(books.figure(books.report("trial_balance", "on=2099-12-31"), "Customers", 1).subtract(books.figure(books.report("trial_balance", "on=2099-12-31"), "Customers", 2)), -10);
        books.check();
    }

    @Test
    void anOrderForWorkStartsItsProjectAndTheProfitIsRight() {
        var owner = signUp("Order to project");
        var books = new Books(owner);
        var s = new SalesDesk(owner);
        var p = new ProjectsDesk(owner);
        var order = s.draft(ORDER, Map.of("depositPercent", 20), List.of(work("New website", 1000)));
        var path = "/api/sales/orders/" + order + "/project";
        owner.post(path, Map.of()).is(409);
        s.act(ORDER, order, "confirm").ok();
        Fill.add(owner, ProjectsDesk.RATE, Map.of("userId", p.me, "rate", 60, "costRate", 25, "startsOn", "2020-01-01"));
        var template = Fill.add(owner, "projects.template", Map.of("name", "Website", "billing", "FIXED", "lines", List.of(Map.of("name", "Design", "startDay", 0, "days", 5, "plannedHours", 10))));
        var project = owner.post(path, Map.of("name", "Website for them", "templateId", template)).ok().body().get("id").asString();
        owner.post(path, Map.of()).is(409);
        assertThat(owner.get(path).ok().body().get("project").get("name").asString()).isEqualTo("Website for them");
        assertThat(p.get(ProjectsDesk.PROJECT, project).get("contactId").asString()).isEqualTo(s.customer);
        assertThat(p.find(owner, ProjectsDesk.TASK, "projectId", project)).hasSize(1);
        p.bill(project).is(422);

        // A deposit is a debt until the work is billed, so only the invoice itself is income.
        s.act(ORDER, order, "deposit").ok();
        s.act(INVOICE, s.find(INVOICE, "state", "DRAFT").getFirst(), "post").ok();
        same(p.money(project).get("income"), 0);
        var invoice = s.bill(order);
        same(s.number(INVOICE, invoice, "total"), 800);
        p.approved(owner, project, null, 0, 10);
        var figures = p.money(project);
        same(figures.get("income"), 1000);
        same(figures.get("hoursCost"), 250);
        same(figures.get("profit"), 750);

        // A credit for the whole invoice takes the income away again.
        s.act(INVOICE, invoice, "credit").ok();
        s.act(INVOICE, s.only(INVOICE, "DRAFT"), "post").ok();
        same(p.money(project).get("income"), 0);
        books.check();

        // Somebody who may not see projects learns nothing about them from the order.
        owner.post("/api/roles", Map.of("name", "Only orders", "permissions", Map.of(ORDER + ".view", "ALL", ORDER + ".edit", "ALL", "contacts.contact.view", "ALL"))).ok();
        var seller = addMember(owner, "Only orders");
        assertThat(seller.get(path).ok().body().get("here").asBoolean()).isFalse();
        seller.post(path, Map.of()).is(403);
    }

    private BigDecimal balance(IntegrationTest.Browser owner, String role) {
        return everything().sql("SELECT coalesce(sum(coalesce(l.debit, 0) - coalesce(l.credit, 0)), 0) FROM accounting.entry_line l JOIN accounting.entry e ON e.id = l.parent_id AND e.state = 'POSTED' JOIN accounting.account a ON a.id = l.account_id WHERE a.role = ? AND a.company_id = ?::uuid")
                .param(role).param(owner.companyId()).query(BigDecimal.class).single();
    }

    @Test
    void anExpenseForAProjectIsACostADebtToThePersonAndGoesOnToTheClientOnce() {
        var owner = signUp("Expense to client");
        var books = new Books(owner);
        var p = new ProjectsDesk(owner);
        var hr = new HrDesk(owner);
        owner.post("/api/roles", Map.of("name", "Only own HR", "permissions", Map.of("hr.self.create", "ALL"))).ok();
        var staff = addMember(owner, "Only own HR");
        var ada = hr.person("Ada", staff);
        var project = p.project("Office move", Map.of("billing", "NONE", "costMarkup", 10));
        hr.tryMake("hr.claim_kind", "name", "Wrong", "accountId", books.account("1020")).is(422);
        var kind = hr.make("hr.claim_kind", "name", "Travel", "accountId", books.account("5100"));
        var today = java.time.LocalDate.now().minusDays(1).toString();
        // Nobody learns of a project, or puts a cost on it, that they may not see.
        staff.post("/api/hr/me/claims", Map.of("name", "Trip", "lines", List.of(Map.of("date", today, "kindId", kind, "description", "Van", "amount", "100", "projectId", project)))).is(422);
        staff.post("/api/hr/me/claims", Map.of("name", "Trip", "lines", List.of(Map.of("date", today, "kindId", kind, "description", "Van", "amount", "100")))).ok();
        var claim = hr.make(HrDesk.CLAIM, "name", "Trip", "employeeId", ada, "lines", List.of(
                Map.of("date", today, "kindId", kind, "description", "Van", "amount", "100", "projectId", project), Map.of("date", today, "kindId", kind, "description", "Lunch", "amount", "20")));
        hr.act(HrDesk.CLAIM, claim, "submit").ok();
        if (hr.text(HrDesk.CLAIM, claim, "state").equals("WAITING")) {
            same(p.money(project).get("otherCosts"), 0);
            HrDesk.decide(owner, HrDesk.CLAIM, claim, true).ok();
        }
        same(p.money(project).get("otherCosts"), 100);
        same(balance(owner, "STAFF_OWED"), -120);

        var path = "/api/projects/" + project + "/bill";
        var open = owner.get(path).ok().body().get("costs");
        assertThat(open).hasSize(1);
        same(open.get(0).get("price"), 110);
        Map<String, Object> ask = Map.of("costs", List.of(open.get(0).get("id").asString()), "onlyCosts", true);
        var invoice = owner.post(path, ask).ok().body().get("id").asString();
        owner.post(path, ask).is(409);
        assertThat(owner.get(path).ok().body().get("costs")).isEmpty();
        p.act(ProjectsDesk.INVOICE, invoice, "post").ok();
        same(p.money(project).get("profit"), 10);

        // Paid back from the bank, once.
        Map<String, Object> pay = Map.of("claims", List.of(claim), "on", java.time.LocalDate.now().toString(), "how", "BANK", "reference", "T1");
        owner.post("/api/hr/claims/repaid", pay).ok();
        owner.post("/api/hr/claims/repaid", pay).is(409);
        same(balance(owner, "STAFF_OWED"), 0);
        same(balance(owner, "BANK"), -120);
        books.check();

        // The credited cost can go on another invoice.
        p.act(ProjectsDesk.INVOICE, invoice, "credit").ok();
        var credit = p.find(owner, ProjectsDesk.INVOICE, "state", "DRAFT").get(0).get("id").asString();
        p.act(ProjectsDesk.INVOICE, credit, "post").ok();
        assertThat(owner.get(path).ok().body().get("costs")).hasSize(1);
    }

    @Test
    void aPlannedPriceIsTheSameInSalesTheStoreAndAtTheTillFromItsFirstDay() throws Exception {
        var owner = signUp("One price everywhere");
        var store = new WebsiteDesk(owner, port, json);
        var s = new SalesDesk(owner);
        var pos = new PosDesk(owner);
        var item = store.add("catalogue.item", Map.of("name", "Haircut at home", "kind", "SERVICE", "state", "ACTIVE", "unitId", store.unit(), "salesPrice", 80));
        store.product(item);
        var from = java.time.LocalDate.now().plusDays(10);
        store.add("catalogue.price_list", Map.of("name", "Spring", "everyone", true, "startsOn", from, "endsOn", from.plusDays(1), "rules", List.of(Map.of("itemId", item, "price", 65))));
        for (var day : Map.of(from.minusDays(1), 80, from, 65, from.plusDays(1), 65, from.plusDays(2), 80).entrySet()) try (var that = com.modulyard.platform.Today.pretend(day.getKey())) {
            var price = day.getValue();
            var quote = s.draft(QUOTE, Map.of(), List.of(Map.of("itemId", item, "quantity", 1)));
            same(s.number(QUOTE, quote, "net"), price);
            assertThat(store.shopper().see("/shop").is(200).plain()).contains("Haircut at home").contains("BDT " + price + ".00").matches(t -> price == 65 || !t.contains("65.00"));
            var till = owner.get("/api/pos/items?till=" + pos.till).ok().body();
            // The till knows the day of the next change, and gets its prices early for when the connection is gone.
            var changes = !day.getKey().isAfter(from.minusDays(1)) ? from.toString() : day.getKey().isAfter(from.plusDays(1)) ? null : from.plusDays(2).toString();
            assertThat(till.get("changes").isNull() ? null : till.get("changes").asString()).isEqualTo(changes);
            if (changes != null) assertThat(owner.get("/api/pos/items?till=" + pos.till + "&on=" + changes).ok().body().get("items").toString()).contains(price == 80 ? "65" : "80");
            var shown = till.get("items").valueStream().filter(i -> i.get("id").asString().equals(item)).findFirst().orElseThrow();
            same(shown.get("prices").valueStream().filter(b -> Books.number(b.get("from")).compareTo(BigDecimal.ONE) <= 0).reduce((a, b) -> b).orElseThrow().get("price"), price);
        }
    }

    @Test
    void joinedCustomersKeepTheirOldOrdersAndShareOneLimit() {
        var owner = signUp("Two sites one customer");
        new Books(owner);
        var account = Fill.add(owner, "contacts.contact", Map.of("name", "Central account", "kind", "ORGANISATION", "customer", true, "creditLimit", 100, "sharedCredit", true));
        var keep = new SalesDesk(owner, Map.of("parentId", account));
        var other = new SalesDesk(owner, Map.of("parentId", account));
        var old = other.order(Map.of(), work("Bought before", 60));
        var path = "/api/contacts/" + keep.customer;
        var review = owner.get(path + "/merge-review/" + other.customer).ok().body();
        owner.post(path + "/merge", Map.of("other", other.customer, "keepVersion", review.get("keep").get("version").asInt(), "otherVersion", review.get("other").get("version").asInt())).ok();
        assertThat(keep.text(ORDER, old, "contactId")).isEqualTo(keep.customer);
        assertThat(keep.find(ORDER, "contactId", keep.customer)).containsExactly(old);
        // What the other one bought still uses the limit that both share.
        var next = keep.draft(ORDER, Map.of(), List.of(work("Too much together", 60)));
        keep.act(ORDER, next, "confirm").ok();
        assertThat(keep.text(ORDER, next, "state")).isEqualTo("HELD");
        assertThat(keep.text(ORDER, next, "holdReason")).contains("shared limit");
    }

    @Test
    void comparedPricesBecomeGoodsABillAndACreditThatTieToTheBooks() {
        var owner = signUp("Request to credit");
        var books = new Books(owner);
        var stock = new Stockroom(owner);
        var a = new PurchasingDesk(owner);
        var b = new PurchasingDesk(owner);
        var item = stock.item("Lamp", 9);
        var ask = Fill.add(owner, "purchasing.quote_request", Map.of("lines", List.of(Map.of("itemId", item, "quantity", 20)), "suppliers", List.of(Map.of("contactId", a.supplier), Map.of("contactId", b.supplier))));
        a.act("purchasing.quote_request", ask, "send").ok();
        var ids = a.find("purchasing.supplier_quote", "quoteRequestId", ask).valueStream().collect(java.util.stream.Collectors.toMap(q -> q.get("values").get("contactId").asString(), q -> q.get("id").asString()));
        a.edit("purchasing.supplier_quote", ids.get(a.supplier), Map.of("days", 3), Map.of(0, Map.of("price", 10))).ok();
        a.edit("purchasing.supplier_quote", ids.get(b.supplier), Map.of("days", 3), Map.of(0, Map.of("price", 12))).ok();
        a.act("purchasing.supplier_quote", ids.get(a.supplier), "choose").ok();
        var order = a.find(PurchasingDesk.ORDER, "contactId", a.supplier).get(0).get("id").asString();
        if (a.text(PurchasingDesk.ORDER, order, "state").equals("DRAFT")) a.act(PurchasingDesk.ORDER, order, "place").ok();

        // Fifteen of twenty arrive, and the bill is one unit of money too high for each.
        var receipt = a.find("inventory.receipt", "state", "WAITING").get(0).get("id").asString();
        a.edit("inventory.receipt", receipt, Map.of(), Map.of(0, Map.of("received", 15))).ok();
        a.act("inventory.receipt", receipt, "receive").ok();
        a.act(PurchasingDesk.ORDER, order, "bill").ok();
        var bill = a.bill();
        a.edit(PurchasingDesk.BILL, bill, Map.of("reference", "S-1"), Map.of(0, Map.of("price", 11))).ok();
        a.act(PurchasingDesk.BILL, bill, "post").is(422);
        owner.post("/api/purchasing/match/" + bill + "/accept", Map.of("note", "Agreed by phone")).ok();
        a.act(PurchasingDesk.BILL, bill, "post").ok();

        a.act(PurchasingDesk.ORDER, order, "return").ok();
        var back = a.find("inventory.delivery", "state", "READY").valueStream().findFirst().or(() -> a.find("inventory.delivery", "state", "WAITING").valueStream().findFirst()).orElseThrow().get("id").asString();
        a.edit("inventory.delivery", back, Map.of("closeRest", true), Map.of(0, Map.of("picked", 5))).ok();
        a.act("inventory.delivery", back, "deliver").ok();
        var credit = a.bill();
        a.edit(PurchasingDesk.BILL, credit, Map.of("reference", "C-1"), Map.of()).ok();
        var posted = a.act(PurchasingDesk.BILL, credit, "post");
        if (posted.status() == 422) {
            owner.post("/api/purchasing/match/" + credit + "/accept", Map.of("note", "At the billed price")).ok();
            a.act(PurchasingDesk.BILL, credit, "post").ok();
        }
        same(stock.stock(item).get("level").get("onHand"), 10);
        // What stays in stock is worth what the books say, and what is owed is the bill less the credit.
        var trial = books.report("trial_balance", "on=2099-12-31");
        var owed = books.figure(trial, "Suppliers", 2).subtract(books.figure(trial, "Suppliers", 1));
        same(owed, Books.number(a.get(PurchasingDesk.BILL, bill).get("values").get("total")).subtract(Books.number(a.get(PurchasingDesk.BILL, credit).get("values").get("total"))));
        assertThat(stock.value()).isPositive();
        books.check();
    }
}
