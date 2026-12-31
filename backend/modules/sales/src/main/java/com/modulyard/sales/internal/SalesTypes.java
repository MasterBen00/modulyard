package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Approvable;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SalesTypes {

    static final String REPORTS = "sales.reports.view";
    static final String MARGIN = "sales.margin.view";
    static final String SETTINGS = "sales.settings.manage";
    static final String CONFIRM = ORDER + ".confirm";
    static final String RELEASE = ORDER + ".release";
    static final String FINISH = RETURN + ".finish";

    private static final Field NUMBER = Field.text("number", "Number").asReadOnly().searchable();
    private static final Field DATE = Field.of("date", "Date", Kind.DATE).startingWith("TODAY");
    private static final Field NOTE = Field.of("note", "Note for ourselves", Kind.LONG_TEXT).hiddenInList();
    private static final Field CUSTOMER = Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired();
    private static final Field BILLING = Field.choice("billing", "Send invoices", "DELIVERY", "After delivery", "ORDER", "Right after the order", "MILESTONES", "At milestones").startingWith("DELIVERY").hiddenInList();
    private static final Field DEPOSIT = Field.of("depositPercent", "Deposit %", Kind.DECIMAL).hiddenInList();
    private static final Field APPROVED_TOTAL = Field.of("approvedTotal", "Approved up to", Kind.MONEY).asReadOnly().hiddenInList();
    private static final Field APPROVED_PERCENT = Field.of("approvedPercent", "Approved discount %", Kind.DECIMAL).asReadOnly().hiddenInList();
    private static final Field VERSION = Field.of("versionNumber", "Version", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList();
    private static final Field TERMS = Field.of("terms", "Terms", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData salesPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Quotes", "sales.quote"),
                com.modulyard.platform.PersonalData.Place.of("Orders", "sales.sales_order").busyWhen("t.state IN ('HELD', 'WAITING', 'CONFIRMED')", "A sales order is still open."),
                com.modulyard.platform.PersonalData.Place.of("Returns", "sales.customer_return"));
    }

    @Bean
    static ModuleTables salesTables() {
        return new ModuleTables("sales", List.of("contacts", "catalogue", "accounting"));
    }

    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    private static Optional<String> locked(Rec r) {
        return switch (r.text("state")) {
            case "DRAFT" -> Optional.empty();
            case "WAITING" -> Optional.of("This waits for approval. Open it to change it.");
            case "HELD" -> Optional.of("This is held. " + r.text("holdReason"));
            case "READY" -> Optional.of("This is ready to send. Start a change to edit it.");
            case "CONFIRMED" -> Optional.of("This is confirmed. Start a change to edit it.");
            case "ACCEPTED" -> Optional.of("The customer accepted this, so it stays exactly as it is.");
            case "CANCELLED" -> Optional.of("This was cancelled.");
            case "EXPIRED" -> Optional.of("This ended without an answer. Start a change to offer it again.");
            default -> Optional.of("This is finished, so it stays as it is.");
        };
    }

    private static void onlyDrafts(Rec r) {
        if (r.text("state").equals("CANCELLED") || r.text("state").equals("DRAFT") && r.text("number").equals("Draft")) return;
        throw Problem.conflict("Cancel this first.");
    }

    private static List<Field> lines(boolean order) {
        var fields = new ArrayList<>(List.of(Field.link("itemId", "Item", Catalogue.ITEM), Field.text("description", "Description"), Field.of("quantity", "Quantity", Kind.DECIMAL).startingWith("1"), Field.link("unitId", "Unit", Catalogue.UNIT),
                Field.of("price", "Price", Kind.MONEY), Field.of("discount", "Discount %", Kind.DECIMAL), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP), Field.text("section", "Section")));
        fields.add(Field.link("offerId", "Offer", OFFER).asReadOnly());
        if (!order) fields.addAll(List.of(Field.of("optional", "Optional", Kind.YES_NO), Field.of("chosen", "Customer wants this option", Kind.YES_NO)));
        fields.addAll(List.of(Field.of("taxPercent", "Tax %", Kind.DECIMAL).asReadOnly(), Field.of("tax", "Tax amount", Kind.MONEY).asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly()));
        if (order) fields.addAll(List.of(Field.of("delivered", "Delivered", Kind.DECIMAL).asReadOnly(), Field.of("returned", "Returned", Kind.DECIMAL).asReadOnly(), Field.of("billed", "Billed", Kind.DECIMAL).asReadOnly()));
        return fields;
    }

    private static List<Field> groups() {
        return List.of(Field.link("teamId", "Team", TEAM).hiddenInList(), Field.link("areaId", "Area", AREA).hiddenInList(), Field.link("branchId", "Branch", "organisation.branch").hiddenInList(), Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).hiddenInList());
    }

    private static List<Field> sums() {
        return List.of(Field.of("net", "Before tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("tax", "Tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("rounding", "Rounding", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("total", "Total", Kind.MONEY).asReadOnly());
    }

    @Bean
    RecordType salesOffer(Offers offers) {
        return new RecordType(OFFER, "Offer", "Offers", "sales.offer", "name", Field.text("name", "Name, as the customer sees it").asRequired().searchable(),
                Field.choice("kind", "Gives", "PERCENT", "A percent off", "FREE", "Free pieces").startingWith("PERCENT").asRequired(), Field.of("startsOn", "First day", Kind.DATE).startingWith("TODAY").asRequired(), Field.of("endsOn", "Last day", Kind.DATE),
                Field.of("percent", "Percent off", Kind.DECIMAL), Field.of("buy", "For every ... bought", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("free", "... free", Kind.WHOLE_NUMBER).hiddenInList(), Field.link("freeItemId", "Free item, when it is another one", Catalogue.ITEM).hiddenInList(),
                Field.link("itemId", "Only for this item", Catalogue.ITEM), Field.link("categoryId", "Or for this category", Catalogue.CATEGORY), Field.link("withItemId", "Only together with this item", Catalogue.ITEM).hiddenInList(),
                Field.of("minQuantity", "From this quantity on a line", Kind.DECIMAL).hiddenInList(), Field.of("leastTotal", "From this order amount", Kind.MONEY).hiddenInList(), Field.text("customerTag", "Only for customers with this tag").hiddenInList(), Field.text("code", "Only with this code"))
                .sortedBy("-startsOn").beforeSave(offers::check);
    }

    @Bean
    RecordType quote(Quotes quotes) {
        var fields = new ArrayList<>(List.of(NUMBER, CUSTOMER, Field.text("title", "What is it about?").searchable(),
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting for approval", "READY", "Waiting for an answer", "ACCEPTED", "Accepted", "DECLINED", "Declined", "EXPIRED", "Ended", "CANCELLED", "Cancelled").asReadOnly(),
                DATE, Field.of("validUntil", "Good until", Kind.DATE), BILLING, DEPOSIT, Field.of("offers", "Use offers", Kind.YES_NO).startingWith("true").hiddenInList(), Field.text("offerCode", "Offer code").hiddenInList()));
        fields.addAll(groups());
        fields.add(Field.lines("lines", "Lines", "sales.quote_line", lines(false).toArray(Field[]::new)));
        fields.addAll(sums());
        fields.addAll(List.of(VERSION, Field.text("answeredBy", "Answered by").asReadOnly().hiddenInList(), Field.of("answeredOn", "Answered on", Kind.DATE).asReadOnly().hiddenInList(), Field.text("lostReason", "Why not").asReadOnly().hiddenInList(), APPROVED_TOTAL, APPROVED_PERCENT, Field.of("pictures", "Show attached pictures to the customer", Kind.YES_NO).hiddenInList(), TERMS, NOTE));
        return new RecordType(QUOTE, "Quote", "Quotes", "sales.quote", "number", fields.toArray(Field[]::new)).sortedBy("-date").beforeSave(quotes::check).lockedWhen(SalesTypes::locked).beforeArchive(SalesTypes::onlyDrafts)
                .printed(r -> "Quote", r -> r.lines("lines").stream().anyMatch(SalesRules::leftOut) ? "Optional lines are not in the total until you choose them." : null, "state", "billing", "teamId", "areaId", "branchId", "taxIncluded", "approvedTotal", "approvedPercent", "lostReason", "pictures", "note", "offers", "offerCode", "contractId", "lines.offerId", "lines.itemId", "lines.chosen")
                .printPictures(r -> r.yes("pictures"))
                .action(new Action("finish", "Finish quote", QUOTE + ".create", false, in("DRAFT"), quotes::finish))
                .action(new Action("send", "Email to customer", QUOTE + ".create", true, quotes::open, quotes::send))
                .action(new Action("accept", "Customer accepted", CONFIRM, true, in("READY"), quotes::acceptHere))
                .action(new Action("change", "Change quote", QUOTE + ".create", false, in("READY", "WAITING", "EXPIRED", "DECLINED"), quotes::change))
                .action(new Action("decline", "Customer declined", QUOTE + ".create", true, in("READY"), r -> quotes.decline(r, null, null)))
                .action(new Action("cancel", "Cancel quote", QUOTE + ".create", true, in("DRAFT", "WAITING", "READY"), quotes::cancel));
    }

    @Bean
    RecordType salesOrder(ObjectProvider<ExportPapers> papers, Orders orders, Returns returns, ObjectProvider<Goods> goods) {
        var fields = new ArrayList<>(List.of(NUMBER, CUSTOMER,
                Field.choice("state", "State", "DRAFT", "Draft", "HELD", "Held", "WAITING", "Waiting for approval", "CONFIRMED", "Confirmed", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), Field.text("holdReason", "Held because").asReadOnly().hiddenInList(),
                DATE, Field.of("promisedOn", "Promised for", Kind.DATE), Field.of("address", "Deliver to", Kind.LONG_TEXT).hiddenInList()));
        if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "From warehouse", goods.getObject().placeType()).hiddenInList());
        fields.addAll(List.of(Field.of("urgent", "Urgent", Kind.YES_NO).hiddenInList(), Field.text("reference", "Customer's order number").hiddenInList().searchable(), Field.link("quoteId", "From quote", QUOTE).asReadOnly().hiddenInList(), Field.link("contractId", "From contract", CONTRACT).asReadOnly().hiddenInList(), BILLING, DEPOSIT, Field.of("offers", "Use offers", Kind.YES_NO).startingWith("true").hiddenInList(), Field.text("offerCode", "Offer code").hiddenInList()));
        fields.addAll(groups());
        fields.add(Field.lines("lines", "Lines", "sales.sales_order_line", lines(true).toArray(Field[]::new)));
        fields.add(Field.lines("milestones", "Milestones", "sales.milestone", Field.text("name", "Milestone").asRequired(), Field.of("percent", "Percent", Kind.DECIMAL).asRequired(), Field.link("invoiceId", "Invoice", Accounting.INVOICE).asReadOnly()));
        fields.addAll(sums());
        fields.addAll(List.of(VERSION, APPROVED_TOTAL, APPROVED_PERCENT, Field.of("creditOk", "Allowed on credit up to", Kind.MONEY).asReadOnly().hiddenInList(), TERMS, NOTE));
        return new RecordType(ORDER, "Sales order", "Sales orders", "sales.sales_order", "number", fields.toArray(Field[]::new)).sortedBy("-date").beforeSave(orders::check).lockedWhen(SalesTypes::locked).beforeArchive(SalesTypes::onlyDrafts)
                .printed(r -> "Order confirmation", r -> null, "state", "holdReason", "billing", "teamId", "areaId", "branchId", "urgent", "taxIncluded", "approvedTotal", "approvedPercent", "creditOk", "note", "offers", "offerCode", "lines.offerId", "lines.itemId", "lines.delivered", "lines.returned", "lines.billed", "milestones.invoiceId")
                .action(new Action("confirm", "Confirm order", CONFIRM, false, in("DRAFT"), orders::confirm))
                .action(new Action("release", "Allow on credit", RELEASE, true, in("HELD"), orders::release))
                .action(new Action("deposit", "Ask for the deposit", Accounting.INVOICE + ".create", false, orders::depositOpen, orders::deposit))
                .action(new Action("bill", "Start an invoice", Accounting.INVOICE + ".create", false, in("CONFIRMED", "DONE"), orders::bill))
                .action(new Action("return", "Start a return", RETURN + ".create", false, in("CONFIRMED", "DONE"), returns::start))
                .action(new Action("send", "Email to customer", CONFIRM, true, in("CONFIRMED"), orders::send))
                .action(new Action("export", "Start export papers", EXPORT_INVOICE + ".create", false, in("CONFIRMED", "DONE"), r -> papers.getObject().start(r)))
                .action(new Action("again", "Order again", ORDER + ".create", false, in("CONFIRMED", "DONE", "CANCELLED"), orders::again).asNew())
                .action(new Action("change", "Change order", CONFIRM, false, in("HELD", "WAITING", "CONFIRMED"), orders::startChange))
                .action(new Action("close", "Deliver nothing more", CONFIRM, true, in("CONFIRMED"), orders::close))
                .action(new Action("cancel", "Cancel order", CONFIRM, true, in("DRAFT", "HELD", "WAITING", "CONFIRMED"), orders::cancel));
    }

    @Bean
    RecordType customerReturn(Returns returns) {
        return new RecordType(RETURN, "Return", "Returns", "sales.customer_return", "number", NUMBER, Field.link("orderId", "Order", ORDER).asReadOnly(), Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(),
                Field.choice("state", "State", "WAITING", "Expected", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), DATE, Field.choice("outcome", "The customer gets", "CREDIT", "Credit for later", "REFUND", "Their money back", "EXCHANGE", "The same again").startingWith("CREDIT"),
                Field.link("accountId", "Pay the refund from", Accounting.ACCOUNT).choosingFrom("kind=BANK").hiddenInList(),
                Field.lines("lines", "What came back", "sales.customer_return_line", Field.text("orderLineId", "Order line").asReadOnly(), Field.text("description", "Description").asReadOnly(), Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired(),
                        Field.choice("reason", "Why", "BROKEN", "Does not work", "WRONG", "Wrong item", "LATE", "Too late", "NOT_NEEDED", "Not needed", "OTHER", "Other"), Field.choice("condition", "Condition", "GOOD", "Can be sold again", "DAMAGED", "Damaged")),
                Field.of("credited", "Credited", Kind.MONEY).asReadOnly(), Field.of("refunded", "Paid back", Kind.MONEY).asReadOnly(), Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList())
                .createdBySystem().sortedBy("-date").beforeSave(returns::check).lockedWhen(r -> r.text("state").equals("WAITING") ? Optional.empty() : locked(r))
                .beforeArchive(r -> { throw Problem.conflict("This belongs to an order. Cancel it instead."); }).printed(r -> "Return", r -> null, "state", "accountId", "lines.orderLineId")
                .action(new Action("finish", "Received and checked", FINISH, true, in("WAITING"), returns::finish))
                .action(new Action("cancel", "Cancel return", FINISH, true, in("WAITING"), returns::cancel));
    }

    @Bean
    RecordType salesTeam() {
        return RecordType.forSetUp(TEAM, "Sales team", "Sales teams", "sales.team", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("leaderId", "Leader", Field.MEMBER),
                Field.lines("members", "People", "sales.team_member", Field.link("personId", "Person", Field.MEMBER).asRequired()));
    }

    @Bean
    RecordType salesArea() {
        return RecordType.forSetUp(AREA, "Sales area", "Sales areas", "sales.area", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("tag", "Customers with this tag belong here"));
    }

    @Bean
    RecordType salesTarget(SalesRules rules) {
        return RecordType.forSetUp(TARGET, "Sales target", "Sales targets", "sales.target", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("teamId", "Team", TEAM), Field.link("personId", "Or one person", Field.MEMBER),
                Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("endsOn", "Until", Kind.DATE).asRequired(), Field.of("amount", "Sell for, before tax", Kind.MONEY).asRequired()).sortedBy("-startsOn").beforeSave(rules::checkTarget);
    }

    @Bean Approvable approveQuotes() { return new Approvable(QUOTE, "Quotes"); }
    @Bean Approvable approveSalesOrders() { return new Approvable(ORDER, "Sales orders"); }

    @Bean
    OpenDocument openQuote(Quotes quotes) {
        return new OpenDocument(QUOTE, quotes::choices, List.of(new OpenDocument.Answer("accept", "Accept the quote", true, quotes::open, given -> quotes.accept(given.record(), given.chosen(), given.name())),
                new OpenDocument.Answer("decline", "Decline", false, quotes::open, given -> quotes.decline(given.record(), given.name(), given.note()))));
    }

    @Bean OpenDocument openSalesOrder() { return new OpenDocument(ORDER, r -> List.of(), List.of()); }

    @Bean
    ModuleManifest salesManifest(RecordType quote, RecordType salesOrder, RecordType customerReturn, RecordType salesTeam, RecordType salesArea, RecordType salesTarget, RecordType salesOffer, RecordType commissionRule, RecordType commission, RecordType suggestion, RecordType salesBuild, RecordType salesContract, RecordType salesExportInvoice, RecordType salesPackingList, RecordType salesRound, RecordType salesVisit, RecordType salesDealer, RecordType salesDealerStock, RecordType salesDealerClaim, RecordType salesEdiPartner, RecordType salesEdiMessage, RecordType salesContractObligation) {
        var all = new ArrayList<Permission>(List.of(new Permission(CONFIRM, "Confirm, change and cancel sales orders", false), new Permission(RELEASE, "Allow an order in spite of the credit limit", false), new Permission(FINISH, "Check returns and give credit", false),
                new Permission(MARGIN, "See costs and margins", false), new Permission(REPORTS, "See sales reports", false), new Permission(SETTINGS, "Change sales settings", false), new Permission(Commissions.POST, "Approve and pay commission", false)));
        for (var type : List.of(quote, salesOrder, customerReturn, salesTeam, salesArea, salesTarget, salesOffer, commissionRule, suggestion, salesBuild, salesContract, salesExportInvoice, salesPackingList, salesRound, salesVisit, salesDealer, salesDealerStock, salesDealerClaim, salesEdiPartner, salesEdiMessage, salesContractObligation)) all.addAll(type.permissions());
        // Sellers see what they earn themselves, and nobody else's.
        commission.permissions().forEach(p -> all.add(p.forStaff(p.key().endsWith(".view") ? ModuleManifest.Staff.OWN : ModuleManifest.Staff.NOTHING)));
        return new ModuleManifest("sales", "Sales", List.of("contacts", "catalogue", "accounting"), all);
    }

    @Bean NumberSeries quoteNumbers() { return new NumberSeries("QT", "Quotes"); }
    @Bean NumberSeries salesOrderNumbers() { return new NumberSeries("SO", "Sales orders"); }
    @Bean NumberSeries returnNumbers() { return new NumberSeries("RET", "Returns"); }
    @Bean NumberSeries commissionNumbers() { return new NumberSeries("COM", "Commissions"); }
}
