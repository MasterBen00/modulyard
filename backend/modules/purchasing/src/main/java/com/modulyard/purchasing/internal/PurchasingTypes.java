package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.*;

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
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PurchasingTypes {

    static final String OVER_BUDGET = "purchasing.budget.exceed";
    static final String ACCEPT = "purchasing.difference.accept";
    static final String REPORTS = "purchasing.reports.view";
    static final String SETTINGS = "purchasing.settings.manage";
    static final String PLACE = ORDER + ".place";

    private static final Field NUMBER = Field.text("number", "Number").asReadOnly().searchable();
    private static final Field DATE = Field.of("date", "Date", Kind.DATE).startingWith("TODAY");
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT).hiddenInList();
    private static final Field SUPPLIER = Field.link("contactId", "Supplier", Contacts.CONTACT).choosingFrom("supplier=true").asRequired();
    private static final Field LINE_ITEM = Field.link("itemId", "Item", Catalogue.ITEM);
    private static final Field LINE_TEXT = Field.text("description", "Description");
    private static final Field LINE_QUANTITY = Field.of("quantity", "Quantity", Kind.DECIMAL).startingWith("1");
    private static final Field LINE_UNIT = Field.link("unitId", "Unit", Catalogue.UNIT);

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData purchasingPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Purchase orders", "purchasing.purchase_order").busyWhen("t.state IN ('WAITING', 'ORDERED')", "A purchase order is still open."),
                com.modulyard.platform.PersonalData.Place.of("Papers of suppliers", "purchasing.supplier_paper").delete(),
                com.modulyard.platform.PersonalData.Place.of("Supplier applications", "purchasing.application").where("(t.contact_id = who.contact OR lower(t.email) = lower(who.email))").delete(),
                com.modulyard.platform.PersonalData.Place.of("Quotes from suppliers", "purchasing.supplier_quote"));
    }

    @Bean
    static ModuleTables purchasingTables() {
        return new ModuleTables("purchasing", List.of("contacts", "catalogue", "accounting"));
    }

    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }

    private static Optional<String> locked(Rec r, String... open) {
        if (in(open).test(r)) return Optional.empty();
        return Optional.of(switch (r.text("state")) {
            case "WAITING" -> "This waits for approval. Take it back to change it.";
            case "ORDERED" -> "This was ordered. Start a change to edit it.";
            case "CANCELLED" -> "This was cancelled.";
            default -> "This is finished, so it stays as it is.";
        });
    }

    private static void onlyDrafts(Rec r) {
        if (!in("DRAFT", "CANCELLED").test(r)) throw Problem.conflict("Cancel this first.");
        if (r.text("state").equals("DRAFT") && !r.text("number").equals("Draft")) throw Problem.conflict("This already has a number. Cancel it instead.");
    }

    private static List<Field> pricedLine(boolean order) {
        var fields = new ArrayList<>(List.of(LINE_ITEM, LINE_TEXT, LINE_QUANTITY, LINE_UNIT, Field.of("price", "Price", Kind.MONEY), Field.of("discount", "Discount %", Kind.DECIMAL), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP)));
        if (order) fields.add(Field.of("expectedOn", "Expected", Kind.DATE));
        fields.addAll(List.of(Field.of("taxPercent", "Tax %", Kind.DECIMAL).asReadOnly(), Field.of("tax", "Tax amount", Kind.MONEY).asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly()));
        if (order) fields.addAll(List.of(Field.of("received", "Received", Kind.DECIMAL).asReadOnly(), Field.of("returned", "Returned", Kind.DECIMAL).asReadOnly(), Field.of("billed", "Billed", Kind.DECIMAL).asReadOnly()));
        return fields;
    }

    private static List<Field> sums() {
        return List.of(Field.of("net", "Before tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("tax", "Tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("rounding", "Rounding", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("total", "Total", Kind.MONEY).asReadOnly());
    }

    @Bean
    RecordType purchaseRequest(Requests requests, Purposes purposes) {
        var fields = new ArrayList<>(List.of(NUMBER, Field.text("reason", "What is it for?").asRequired().searchable(),
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting for approval", "APPROVED", "Approved", "DONE", "Being bought", "CANCELLED", "Cancelled").asReadOnly(), DATE, Field.of("neededOn", "Needed on", Kind.DATE),
                Field.link("departmentId", "Department", "organisation.department"), Field.link("costCentreId", "Budget label", Accounting.COST_CENTRE).hiddenInList()));
        fields.addAll(purposes.fields());
        fields.addAll(List.of(Field.lines("lines", "What do you need?", "purchasing.request_line", LINE_ITEM, LINE_TEXT, LINE_QUANTITY, LINE_UNIT, Field.of("price", "Price, about", Kind.MONEY), Field.link("supplierId", "Buy from", Contacts.CONTACT).choosingFrom("supplier=true")),
                Field.of("total", "Total, about", Kind.MONEY).asReadOnly(), NOTE));
        return new RecordType(REQUEST, "Purchase request", "Purchase requests", "purchasing.request", "number", fields.toArray(Field[]::new))
                .sortedBy("-date").beforeSave(requests::checkRequest).lockedWhen(r -> locked(r, "DRAFT")).beforeArchive(PurchasingTypes::onlyDrafts)
                .action(new Action("ask", "Ask for this", REQUEST + ".create", false, in("DRAFT"), requests::ask))
                .action(new Action("order", "Start orders", ORDER + ".create", false, in("APPROVED"), requests::orderRequest))
                .action(new Action("quotes", "Ask for quotes", QUOTE_REQUEST + ".create", false, in("APPROVED"), requests::askSuppliers))
                .action(new Action("back", "Take back", REQUEST + ".create", false, in("WAITING", "APPROVED"), r -> requests.close(r, "DRAFT")))
                .action(new Action("cancel", "Cancel request", REQUEST + ".create", true, in("DRAFT", "WAITING", "APPROVED"), r -> requests.close(r, "CANCELLED")));
    }

    @Bean
    RecordType quoteRequest(Requests requests) {
        return new RecordType(QUOTE_REQUEST, "Quote request", "Quote requests", "purchasing.quote_request", "number", NUMBER,
                Field.choice("state", "State", "DRAFT", "Draft", "SENT", "Waiting for quotes", "DONE", "Quote chosen", "CANCELLED", "Cancelled").asReadOnly(), DATE, Field.of("answerBy", "Answer by", Kind.DATE),
                Field.link("requestId", "For request", REQUEST).asReadOnly().hiddenInList(),
                Field.lines("lines", "Goods and services", "purchasing.quote_request_line", LINE_ITEM, LINE_TEXT, LINE_QUANTITY, LINE_UNIT),
                Field.lines("suppliers", "Ask these suppliers", "purchasing.quote_request_supplier", SUPPLIER), NOTE)
                .sortedBy("-date").beforeSave(requests::checkQuoteRequest).lockedWhen(r -> r.text("state").equals("SENT") ? Optional.of("This was sent to suppliers.") : locked(r, "DRAFT")).beforeArchive(PurchasingTypes::onlyDrafts)
                .action(new Action("send", "Send to suppliers", QUOTE_REQUEST + ".create", true, in("DRAFT"), requests::sendQuoteRequest))
                .action(new Action("cancel", "Cancel", QUOTE_REQUEST + ".create", true, in("DRAFT", "SENT"), requests::cancelQuoteRequest));
    }

    @Bean
    RecordType supplierQuote(Requests requests) {
        var fields = new ArrayList<>(List.of(NUMBER, Field.link("quoteRequestId", "Quote request", QUOTE_REQUEST).asRequired(), SUPPLIER,
                Field.choice("state", "State", "WAITING", "Waiting for prices", "RECEIVED", "Received", "CHOSEN", "Chosen", "NOT_CHOSEN", "Not chosen").asReadOnly(), DATE, Field.of("validUntil", "Holds until", Kind.DATE), Field.of("days", "Delivery days", Kind.WHOLE_NUMBER),
                Field.text("reference", "Supplier's number").hiddenInList(), Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).hiddenInList(),
                Field.lines("lines", "Lines", "purchasing.supplier_quote_line", pricedLine(false).toArray(Field[]::new))));
        fields.addAll(sums());
        fields.add(NOTE);
        return new RecordType(SUPPLIER_QUOTE, "Supplier quote", "Supplier quotes", "purchasing.supplier_quote", "number", fields.toArray(Field[]::new)).sortedBy("-date").beforeSave(requests::checkSupplierQuote)
                .lockedWhen(r -> in("CHOSEN", "NOT_CHOSEN").test(r) ? Optional.of("The choice was made, so this stays as it is.") : Optional.empty())
                .beforeArchive(r -> { throw Problem.conflict("Quotes stay with their request, so it is clear how the choice was made."); })
                .printed(r -> r.text("state").equals("WAITING") ? "Request for a quote" : "Supplier quote", r -> null, "state", "quoteRequestId", "taxIncluded", "lines.itemId")
                .action(new Action("choose", "Choose and start the order", ORDER + ".create", true, in("RECEIVED"), requests::choose));
    }

    @Bean
    RecordType supplierPrice(Requests requests) {
        return RecordType.forSetUp(SUPPLIER_PRICE, "Supplier price", "Supplier prices", "purchasing.supplier_price", "name", Field.text("name", "Name").asReadOnly().searchable(), SUPPLIER, Field.link("itemId", "Item", Catalogue.ITEM).asRequired(),
                Field.of("price", "Price", Kind.MONEY).asRequired(), LINE_UNIT, Field.of("minQuantity", "From quantity", Kind.DECIMAL), Field.of("startsOn", "From", Kind.DATE).startingWith("TODAY"), Field.of("endsOn", "Until", Kind.DATE),
                Field.of("days", "Delivery days", Kind.WHOLE_NUMBER), Field.text("code", "Supplier's code").hiddenInList().searchable()).beforeSave(requests::checkPrice);
    }

    @Bean
    RecordType purchaseOrder(Orders orders, ObjectProvider<Goods> goods, Purposes purposes) {
        var fields = new ArrayList<>(List.of(NUMBER, SUPPLIER,
                Field.choice("state", "State", "DRAFT", "Draft", "WAITING", "Waiting for approval", "ORDERED", "Ordered", "DONE", "Finished", "CANCELLED", "Cancelled").asReadOnly(), DATE, Field.of("expectedOn", "Expected", Kind.DATE)));
        if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "Deliver to", goods.getObject().placeType()).hiddenInList());
        fields.addAll(purposes.fields());
        if (goods.getIfAvailable() != null && purposes.straight()) fields.addAll(List.of(Field.of("straight", "The supplier sends it straight to the customer", Kind.YES_NO).startingWith("false").onlyWith("salesOrderId").hiddenInList(), Field.of("shipTo", "Send to", Kind.LONG_TEXT).onlyWith("salesOrderId").hiddenInList()));
        fields.addAll(List.of(Field.text("reference", "Supplier's number").hiddenInList(), Field.of("confirmedOn", "Supplier confirmed", Kind.DATE).asReadOnly().hiddenInList(), Field.of("versionNumber", "Version", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                Field.link("branchId", "Branch", "organisation.branch").hiddenInList(), Field.link("departmentId", "Department", "organisation.department").hiddenInList(), Field.link("costCentreId", "Budget label", Accounting.COST_CENTRE).hiddenInList(),
                Field.link("requestId", "For request", REQUEST).asReadOnly().hiddenInList(), Field.link("quoteId", "From quote", SUPPLIER_QUOTE).asReadOnly().hiddenInList(), Field.link("agreementId", "From agreement", AGREEMENT).asReadOnly().hiddenInList(), Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).hiddenInList(),
                Field.lines("lines", "Lines", "purchasing.purchase_order_line", pricedLine(true).toArray(Field[]::new))));
        fields.addAll(sums());
        fields.addAll(List.of(Field.of("approvedTotal", "Approved up to", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("terms", "Terms", Kind.LONG_TEXT).hiddenInList(), NOTE));
        return new RecordType(ORDER, "Purchase order", "Purchase orders", "purchasing.purchase_order", "number", fields.toArray(Field[]::new)).sortedBy("-date").beforeSave(orders::check).lockedWhen(r -> locked(r, "DRAFT")).beforeArchive(PurchasingTypes::onlyDrafts)
                .printed(r -> "Purchase order", r -> null, "state", "requestId", "quoteId", "agreementId", "projectId", "assetId", "salesOrderId", "straight", "departmentId", "costCentreId", "approvedTotal", "taxIncluded", "note", "lines.itemId", "lines.received", "lines.returned", "lines.billed")
                .action(new Action("place", "Place order", PLACE, true, in("DRAFT"), orders::order))
                .action(new Action("back", "Take back", PLACE, false, in("WAITING"), orders::withdraw))
                .action(new Action("send", "Email to supplier", PLACE, true, in("ORDERED"), orders::send))
                .action(new Action("confirmed", "Supplier confirmed", PLACE, false, r -> in("ORDERED").test(r) && r.get("confirmedOn") == null, r -> orders.confirmed(r, null)))
                .action(new Action("there", "The customer has the goods", PLACE, true, r -> in("ORDERED").test(r) && r.get("salesOrderId") != null && r.yes("straight") && orders.comes(r), orders::there))
                .action(new Action("bill", "Start a bill", Accounting.BILL + ".create", false, in("ORDERED", "DONE"), orders::bill))
                .action(new Action("work", "Ask to confirm the work", PLACE, false, r -> in("ORDERED").test(r) && orders.hasServices(r), orders::startService))
                .action(new Action("change", "Change order", PLACE, false, in("ORDERED"), orders::startChange))
                .action(new Action("return", "Send goods back", PLACE, false, in("ORDERED", "DONE"), orders::startReturn))
                .action(new Action("close", "Expect nothing more", PLACE, true, in("ORDERED"), orders::close))
                .action(new Action("cancel", "Cancel order", PLACE, true, in("DRAFT", "WAITING", "ORDERED"), orders::cancel));
    }

    @Bean
    RecordType serviceReceipt(Orders orders) {
        return new RecordType(SERVICE_RECEIPT, "Service receipt", "Service receipts", "purchasing.service_receipt", "number", NUMBER, Field.link("orderId", "Order", ORDER).asReadOnly(), Field.link("contactId", "Supplier", Contacts.CONTACT).asReadOnly(),
                Field.choice("state", "State", "WAITING", "Waiting to be confirmed", "DONE", "Confirmed", "CANCELLED", "Cancelled").asReadOnly(), DATE, Field.link("confirmById", "Confirmed by", Field.MEMBER).asReadOnly(),
                Field.lines("lines", "Work done", "purchasing.service_receipt_line", Field.text("description", "Description").asReadOnly(), Field.of("quantity", "Done", Kind.DECIMAL).asRequired()), NOTE)
                .createdBySystem().sortedBy("-date").beforeSave(orders::checkService).lockedWhen(r -> r.text("state").equals("WAITING") ? Optional.empty() : locked(r))
                .beforeArchive(r -> { throw Problem.conflict("This belongs to an order, so it stays."); })
                .action(new Action("confirm", "The work is done", SERVICE_RECEIPT + ".edit", true, in("WAITING"), orders::confirmService));
    }

    @Bean Approvable approvePurchaseOrders() { return new Approvable(ORDER, "Purchase orders"); }
    @Bean Approvable approvePurchaseRequests() { return new Approvable(REQUEST, "Purchase requests"); }

    @Bean
    OpenDocument openPurchaseOrder(Orders orders, ObjectProvider<com.modulyard.platform.records.Records> records) {
        Predicate<Rec> open = r -> in("ORDERED").test(r) && r.get("confirmedOn") == null;
        return new OpenDocument(ORDER, r -> List.of(), List.of(new OpenDocument.Answer("confirm", "Confirm this order", true, open, given -> orders.confirmed(given.record(), given.name())),
                new OpenDocument.Answer("refuse", "We cannot deliver this", false, open, given -> records.getObject().set(ORDER, given.record().id(), Map.of(), "refused by " + given.name() + (given.note() == null ? "" : ": " + given.note())))));
    }

    @Bean OpenDocument openSupplierQuote() { return new OpenDocument(SUPPLIER_QUOTE, r -> List.of(), List.of()); }

    @Bean
    ModuleManifest purchasingManifest(RecordType purchaseRequest, RecordType quoteRequest, RecordType supplierQuote, RecordType purchaseOrder, RecordType serviceReceipt, RecordType supplierPrice, RecordType purchaseAgreement, RecordType purchaseTender, RecordType purchaseShipment, RecordType purchaseSupplierPaper, RecordType purchaseApplication) {
        var all = new ArrayList<Permission>(List.of(new Permission(PLACE, "Place, change and cancel purchase orders", false), new Permission(OVER_BUDGET, "Order more than a budget has", false), new Permission(ACCEPT, "Accept a bill that differs from the order", false),
                new Permission(Tenders.OPEN, "Open the bids of a tender", false), new Permission(Tenders.AWARD, "Give points to bids and award tenders", false), new Permission(SupplierPapers.DECIDE, "Accept or refuse papers of suppliers", false), new Permission(SupplierSignUp.DECIDE, "Accept or refuse supplier applications", false), new Permission(REPORTS, "See purchasing reports", false), new Permission(SETTINGS, "Change purchasing settings", false)));
        for (var type : List.of(purchaseRequest, quoteRequest, supplierQuote, purchaseOrder, serviceReceipt, supplierPrice, purchaseAgreement, purchaseTender, purchaseSupplierPaper, purchaseApplication, purchaseShipment)) all.addAll(type.permissions());
        return new ModuleManifest("purchasing", "Purchasing", List.of("contacts", "catalogue", "accounting"), all);
    }

    @Bean
    RecordType purchaseTender(ObjectProvider<Tenders> tenders) {
        return new RecordType(Tenders.TENDER, "Tender", "Tenders", "purchasing.tender", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "What we want to buy").asRequired().searchable(), Field.of("about", "What it has to do, and how to bid", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "RUNNING", "Takes bids", "OPENED", "Bids are open", "AWARDED", "Awarded", "CANCELLED", "Cancelled").asReadOnly(), Field.of("closesAt", "Bids close at", Kind.MOMENT).asRequired(),
                Field.lines("points", "What counts beside the price", "purchasing.tender_point", Field.text("name", "What, such as quality or delivery time").asRequired(), Field.of("weight", "Weight, %", Kind.WHOLE_NUMBER).asRequired()),
                Field.of("priceWeight", "Weight of the price, %", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(), Field.of("openedAt", "Opened", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("openedById", "Opened by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.link("winnerId", "Awarded to", Contacts.CONTACT).asReadOnly(), Field.of("awardedOn", "Awarded on", Kind.DATE).asReadOnly().hiddenInList(), Field.of("awardReason", "Why", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .sortedBy("-number").beforeSave(d -> tenders.getObject().check(d)).printed(r -> "Tender", r -> null)
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("This tender has started. Suppliers must all get the same rules."))
                .action(new Action("start", "Start taking bids", Tenders.TENDER + ".edit", true, r -> r.is("state", "DRAFT"), r -> tenders.getObject().start(r)))
                .action(new Action("open", "Open the bids", Tenders.OPEN, true, r -> r.is("state", "RUNNING"), r -> tenders.getObject().open(r)))
                .action(new Action("cancel", "Cancel the tender", Tenders.TENDER + ".edit", true, r -> List.of("DRAFT", "RUNNING", "OPENED").contains(r.text("state")), r -> tenders.getObject().cancel(r)));
    }

    @Bean NumberSeries tenderNumbers() { return new NumberSeries("TND", "Tenders"); }
    @Bean NumberSeries purchaseRequestNumbers() { return new NumberSeries("PR", "Purchase requests"); }
    @Bean NumberSeries quoteRequestNumbers() { return new NumberSeries("RFQ", "Quote requests"); }
    @Bean NumberSeries purchaseOrderNumbers() { return new NumberSeries("PO", "Purchase orders"); }
    @Bean NumberSeries serviceReceiptNumbers() { return new NumberSeries("SR", "Service receipts"); }
}
