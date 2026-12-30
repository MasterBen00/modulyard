package com.modulyard.pos.internal;

import static com.modulyard.pos.Pos.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.accounting.Ledger;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.Goods;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PosTypes {

    static final String SELL = "pos.sell";
    static final String EXPLAIN_SHIFT = "pos.shift.explain";
    static final String REVIEW_SHIFT = "pos.shift.review";
    static final String KITCHEN = "pos.kitchen.use";
    static final String REPORTS = "pos.reports.view";
    static final String MARGIN = "pos.margin.view";
    static final String SETTINGS = "pos.settings.manage";

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field BANK = Field.link("accountId", "Money goes to", Accounting.ACCOUNT).choosingFrom("kind=BANK");

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData posPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Shop sales", "pos.sale"),
                com.modulyard.platform.PersonalData.Place.of("Gift cards", "pos.gift_card"),
                com.modulyard.platform.PersonalData.Place.of("Goods kept for them", "pos.layaway").busyWhen("t.state = 'OPEN'", "Goods are kept for them at the till."),
                com.modulyard.platform.PersonalData.Place.of("Points", "pos.point"));
    }

    @Bean
    static ModuleTables posTables() {
        return new ModuleTables("pos", List.of("contacts", "catalogue", "accounting"));
    }

    private static void mustBeBank(DSLContext db, Draft draft) {
        if (draft.get("accountId") != null && !db.fetchSingle("SELECT kind = 'BANK' FROM accounting.account WHERE id = ?::uuid", draft.get("accountId")).get(0, Boolean.class)) draft.problem("accountId", "Choose a cash or bank account.");
    }

    @Bean
    RecordType posTill(DSLContext db, ObjectProvider<Goods> goods) {
        var fields = new ArrayList<>(List.of(NAME, Field.text("code", "Short code").asRequired().searchable(), Field.link("branchId", "Branch", "organisation.branch"),
                Field.link("accountId", "Its cash account", Accounting.ACCOUNT).choosingFrom("kind=BANK").asRequired(),
                Field.link("rulesId", "Rules of its shop", SHOP_RULES), Field.of("pricesAt", "Last got its prices", Kind.MOMENT).asReadOnly(),
                Field.text("reader", "Card reader, as the service knows it").asReadOnly().hiddenInList(), Field.text("readerName", "Card reader").asReadOnly().hiddenInList()));
        if (goods.getIfAvailable() != null) fields.add(Field.link("warehouseId", "Goods leave from", goods.getObject().placeType()));
        return RecordType.forSetUp(TILL, "Till", "Tills", "pos.till", "name", fields.toArray(Field[]::new)).beforeSave(d -> {
            if (d.text("code") != null) {
                d.set("code", d.text("code").strip().toUpperCase(Locale.ROOT));
                if (!d.text("code").matches("[A-Z0-9]{1,6}")) d.problem("code", "Use 1 to 6 letters and digits. It starts every receipt number.");
                else if (!d.isNew() && !d.text("code").equals(d.before().text("code")) && db.fetchOne("SELECT 1 FROM pos.shift WHERE till_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("code", "Receipts already use this code, so it stays.");
                else if (db.fetchOne("SELECT 1 FROM pos.till WHERE code = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("code"), d.isNew() ? null : d.before().id()) != null) d.problem("code", "Another till has this code.");
            }
            mustBeBank(db, d);
        }).beforeArchive(r -> {
            if (db.fetchOne("SELECT 1 FROM pos.shift WHERE till_id = ?::uuid AND state = 'OPEN' LIMIT 1", r.id()) != null) throw Problem.conflict("Close its shift first.");
        });
    }

    @Bean
    RecordType posCashier() {
        return RecordType.forSetUp(CASHIER, "Cashier", "Cashiers", "pos.cashier", "name", NAME, Field.of("manager", "May approve discounts and returns", Kind.YES_NO));
    }

    @Bean
    RecordType posMethod(DSLContext db, ObjectProvider<Ledger> ledger) {
        return RecordType.forSetUp(METHOD, "Way to pay", "Ways to pay", "pos.method", "name", NAME,
                Field.choice("kind", "Kind", "CASH", "Cash", "CARD", "Card", "WALLET", "Mobile wallet", "ACCOUNT", "On the customer's account", "CREDIT", "Store credit", "GIFT", "Gift card", "POINTS", "Points").asRequired(), BANK,
                Field.of("askReference", "Ask for the number on the slip", Kind.YES_NO), Field.of("onReader", "Send the amount to the card reader of the till", Kind.YES_NO).hiddenInList(), Field.of("place", "Place in the list", Kind.WHOLE_NUMBER).hiddenInList()).sortedBy("place").beforeSave(d -> {
            d.setIfEmpty("place", 0);
            d.setIfEmpty("onReader", false);
            if (Boolean.TRUE.equals(d.get("onReader")) && !"CARD".equals(d.text("kind"))) d.problem("onReader", "Only cards are paid on a card reader.");
            boolean outside = List.of("CARD", "WALLET").contains(d.text("kind"));
            if (outside && d.get("accountId") == null) d.problem("accountId", "Choose the account the money arrives in.");
            // A sold card is a debt until it is used. Points are a cost of selling.
            if (!outside) d.set("accountId", "GIFT".equals(d.text("kind")) ? ledger.getObject().accountOrAdd("GIFT_CARDS", "2190", "Gift cards not used yet", "CURRENT_LIABILITY")
                    : "POINTS".equals(d.text("kind")) ? ledger.getObject().accountOrAdd("LOYALTY", "6985", "Points paid by us", "EXPENSE") : null);
            if (List.of("GIFT", "POINTS").contains(d.text("kind")) && db.fetchOne("SELECT 1 FROM pos.method WHERE kind = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("kind"), d.isNew() ? null : d.before().id()) != null) d.problem("kind", "There is one of this kind already.");
            if (!d.isNew() && !d.text("kind").equals(d.before().text("kind")) && db.fetchOne("SELECT 1 FROM pos.payment WHERE method_id = ?::uuid LIMIT 1", d.before().id()) != null) d.problem("kind", "This was used already. Add another way to pay instead.");
            if (outside) mustBeBank(db, d);
        });
    }

    @Bean
    RecordType posCoupon(DSLContext db) {
        return RecordType.forSetUp(COUPON, "Discount code", "Discount codes", "pos.coupon", "name", NAME, Field.text("code", "Code").asRequired().searchable(), Field.of("percent", "Discount %", Kind.DECIMAL).asRequired(),
                Field.of("startsOn", "First day", Kind.DATE), Field.of("endsOn", "Last day", Kind.DATE), Field.of("minimum", "Only when the goods cost at least", Kind.MONEY).hiddenInList(), Field.of("mostUses", "Can be used this many times", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("oneEach", "Once for each customer", Kind.YES_NO).hiddenInList(), Field.of("uses", "Used", Kind.WHOLE_NUMBER).asReadOnly()).beforeSave(d -> {
            d.setIfEmpty("uses", 0);
            d.setIfEmpty("oneEach", false);
            if (d.text("code") != null) {
                d.set("code", Rewards.tidy(d.text("code")));
                if (!d.text("code").matches("[A-Z0-9-]{2,20}")) d.problem("code", "Use 2 to 20 letters, digits and dashes.");
                else if (db.fetchOne("SELECT 1 FROM pos.coupon WHERE code = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("code"), d.isNew() ? null : d.before().id()) != null) d.problem("code", "Another discount has this code.");
            }
            if (d.number("percent") != null && (d.number("percent").signum() <= 0 || d.number("percent").compareTo(BigDecimal.valueOf(100)) >= 0)) d.problem("percent", "Use above 0 and below 100.");
            if (d.number("minimum") != null && d.number("minimum").signum() <= 0) d.problem("minimum", "Use an amount above zero, or leave it empty.");
            if (d.get("mostUses") instanceof Integer n && n < 1) d.problem("mostUses", "Use 1 or more, or leave it empty.");
            if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This must be on or after the first day.");
        });
    }

    @Bean
    RecordType posGiftCard(ObjectProvider<com.modulyard.platform.records.Records> records) {
        return new RecordType(GIFT_CARD, "Gift card", "Gift cards", "pos.gift_card", "code", Field.text("code", "Code").asReadOnly().searchable(), Field.of("value", "Worth when sold", Kind.MONEY).asReadOnly(), Field.of("balance", "Left", Kind.MONEY).asReadOnly(),
                Field.of("soldOn", "Sold on", Kind.DATE).asReadOnly(), Field.of("expiresOn", "Valid until", Kind.DATE).asReadOnly(), Field.of("blocked", "Blocked", Kind.YES_NO).asReadOnly(), Field.link("contactId", "Sold to", Contacts.CONTACT).asReadOnly().hiddenInList(),
                Field.lines("moves", "What happened", "pos.gift_move", Field.of("date", "Date", Kind.DATE), Field.link("saleId", "Receipt", SALE), Field.of("amount", "Amount", Kind.MONEY), Field.text("note", "Where")).asReadOnly())
                .createdBySystem().sortedBy("-soldOn").lockedWhen(r -> Optional.of("Cards change only when somebody buys or uses them.")).beforeArchive(r -> { throw Problem.conflict("Block the card instead. What is left on it is still owed."); })
                .action(new Action("block", "Block", GIFT_CARD + ".edit", true, r -> !Boolean.TRUE.equals(r.get("blocked")), r -> records.getObject().set(GIFT_CARD, r.id(), java.util.Map.of("blocked", true), "blocked")))
                .action(new Action("unblock", "Allow again", GIFT_CARD + ".edit", false, r -> Boolean.TRUE.equals(r.get("blocked")), r -> records.getObject().set(GIFT_CARD, r.id(), java.util.Map.of("blocked", false), "allowed again")));
    }

    @Bean
    RecordType posReason(DSLContext db) {
        return RecordType.forSetUp(REASON, "Cash reason", "Cash reasons", "pos.reason", "name", NAME, Field.choice("way", "Cash goes", "IN", "Into the till", "OUT", "Out of the till").asRequired(),
                Field.link("accountId", "The other account", Accounting.ACCOUNT).asRequired()).beforeSave(d -> {
            if (d.get("accountId") != null && List.of("RECEIVABLE", "PAYABLE").contains(db.fetchSingle("SELECT kind FROM accounting.account WHERE id = ?::uuid", d.get("accountId")).get(0, String.class))) {
                d.problem("accountId", "Use a receipt or a supplier payment for this.");
            }
        });
    }

    /** Prices, buttons and rules that head office gives to some tills. */
    @Bean
    RecordType posShopRules(DSLContext db) {
        return RecordType.forSetUp(SHOP_RULES, "Rules of a shop", "Rules of shops", "pos.shop_rules", "name", NAME, Field.link("priceListId", "Price list of this shop", Catalogue.PRICE_LIST).choosingFrom("chosenOnly=true"),
                Field.of("maxDiscount", "Most discount without a manager, %", Kind.DECIMAL), Field.choice("returnsByManagers", "Returns need a manager", "SAME", "Like everywhere", "YES", "Yes", "NO", "No").startingWith("SAME"),
                Field.of("receiptNote", "Under the receipt", Kind.LONG_TEXT).hiddenInList(), Field.link("assortmentId", "Published assortment", Assortments.TYPE).asReadOnly(),
                Field.lines("buttons", "Buttons on the till, instead of the favourites", "pos.shop_button", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.text("name", "Text on the button")),
                Field.lines("methods", "Ways to pay here, empty for all", "pos.shop_method", Field.link("methodId", "Way to pay", METHOD).asRequired())).beforeSave(d -> {
            if (d.number("maxDiscount") != null && (d.number("maxDiscount").signum() < 0 || d.number("maxDiscount").compareTo(BigDecimal.valueOf(100)) > 0)) d.problem("maxDiscount", "Use between 0 and 100.");
            if (d.link("priceListId") != null && db.fetchOne("SELECT 1 FROM catalogue.price_list WHERE id = ?::uuid AND chosen_only LIMIT 1", d.link("priceListId")) == null) d.problem("priceListId", "Tick \"Only where it is chosen\" in this price list first.");
            if (d.get("name") != null && db.fetchOne("SELECT 1 FROM pos.shop_rules WHERE name = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name"), d.isNew() ? null : d.before().id()) != null) d.problem("name", "There are already rules with this name.");
        }).beforeArchive(r -> {
            if (db.fetchOne("SELECT 1 FROM pos.till WHERE rules_id = ?::uuid AND archived_at IS NULL LIMIT 1", r.id()) != null) throw Problem.conflict("Tills still use these rules. Give them others first.");
        });
    }

    @Bean
    RecordType posFavourite(ItemLookup items) {
        return RecordType.forSetUp(FAVOURITE, "Favourite", "Favourites", "pos.favourite", "name", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.text("name", "Text on the button").searchable(),
                Field.of("place", "Place", Kind.WHOLE_NUMBER)).sortedBy("place").beforeSave(d -> {
            d.setIfEmpty("place", 0);
            if (d.get("itemId") != null) d.setIfEmpty("name", items.get(d.link("itemId")).name());
        });
    }

    @Bean
    RecordType posShift() {
        return new RecordType(SHIFT, "Shift", "Shifts", "pos.shift", "name", Field.text("name", "Shift").asReadOnly().searchable(), Field.link("tillId", "Till", TILL).asReadOnly(), Field.choice("state", "State", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(),
                Field.link("cashierId", "Opened by", CASHIER).asReadOnly(), Field.of("openedAt", "Opened", Kind.MOMENT).asReadOnly(), Field.link("closedById", "Closed by", CASHIER).asReadOnly().hiddenInList(), Field.of("closedAt", "Closed", Kind.MOMENT).asReadOnly(),
                Field.of("opening", "Cash at the start", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("expected", "Cash expected", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("counted", "Cash counted", Kind.MONEY).asReadOnly().hiddenInList(),
                Field.of("difference", "Difference", Kind.MONEY).asReadOnly(), Field.of("late", "Sales that arrived after closing", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(),
                Field.lines("counts", "Ways to pay", "pos.shift_count", Field.link("methodId", "Way to pay", METHOD), Field.of("expected", "Expected", Kind.MONEY), Field.of("counted", "Counted", Kind.MONEY)).asReadOnly(),
                Field.of("note", "Note", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("number", "Number", Kind.WHOLE_NUMBER).asReadOnly().hiddenInList(), Field.text("device", "Device").asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-openedAt").lockedWhen(r -> Optional.of("The till fills this in.")).beforeArchive(r -> { throw Problem.conflict("A shift is kept, as its receipts belong to it."); });
    }

    @Bean
    RecordType posSale(ObjectProvider<SaleGoods> goods) {
        return new RecordType(SALE, "Receipt", "Receipts", "pos.sale", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.of("soldAt", "Sold", Kind.MOMENT).asReadOnly(), Field.of("date", "Date", Kind.DATE).asReadOnly().hiddenInList(),
                Field.link("contactId", "Customer", Contacts.CONTACT).asReadOnly(), Field.link("cashierId", "Cashier", CASHIER).asReadOnly(), Field.link("tillId", "Till", TILL).asReadOnly(), Field.link("shiftId", "Shift", SHIFT).asReadOnly().hiddenInList(),
                Field.link("couponId", "Discount code", COUPON).asReadOnly().hiddenInList(), Field.text("sharedCode", "Offer code").asReadOnly().hiddenInList(), Field.link("returnOfId", "Returns from", SALE).asReadOnly().hiddenInList(), Field.link("approvedById", "Approved by", CASHIER).asReadOnly().hiddenInList(), Field.of("offline", "Sold without a connection", Kind.YES_NO).asReadOnly().hiddenInList(),
                Field.lines("lines", "Items", "pos.sale_line", Field.link("itemId", "Item", Catalogue.ITEM), Field.text("description", "Description"), Field.of("quantity", "Quantity", Kind.DECIMAL), Field.link("unitId", "Unit", Catalogue.UNIT), Field.of("price", "Price", Kind.MONEY),
                        Field.of("listPrice", "Usual price", Kind.MONEY), Field.of("discount", "Discount %", Kind.DECIMAL), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP), Field.of("taxPercent", "Tax %", Kind.DECIMAL), Field.of("tax", "Tax amount", Kind.MONEY), Field.of("amount", "Amount", Kind.MONEY),
                        Field.text("note", "Note"), Field.text("returnsLine", "Returns line"), Field.text("cardCode", "Gift card"), Field.of("damaged", "Damaged", Kind.YES_NO), Field.of("lots", "Batch or serial numbers", Kind.TAGS), Field.of("moved", "Taken from stock", Kind.YES_NO)).asReadOnly(),
                Field.lines("payments", "Paid with", "pos.payment", Field.link("methodId", "Way to pay", METHOD), Field.of("amount", "Amount", Kind.MONEY), Field.of("received", "Received", Kind.MONEY), Field.of("change", "Change", Kind.MONEY), Field.text("reference", "Reference")).asReadOnly(),
                Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).asReadOnly().hiddenInList(), Field.of("net", "Before tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("tax", "Tax", Kind.MONEY).asReadOnly().hiddenInList(), Field.of("rounding", "Rounding", Kind.MONEY).asReadOnly().hiddenInList(),
                Field.of("total", "Total", Kind.MONEY).asReadOnly(), Field.of("tip", "Tip", Kind.MONEY).asReadOnly().hiddenInList(), Field.text("guestOrder", "Table order").asReadOnly().hiddenInList(), Field.choice("goods", "Stock", "NONE", "Nothing to move", "WAITING", "Not taken from stock yet", "DONE", "Taken from stock").asReadOnly().hiddenInList(), Field.text("goodsProblem", "Stock problem").asReadOnly().hiddenInList(),
                Field.text("toCheck", "Somebody should check").asReadOnly().hiddenInList(), Field.of("note", "Note", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.text("clientKey", "Till's own key").asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-soldAt").lockedWhen(r -> Optional.of("A finished sale never changes. Take it back at the till instead.")).beforeArchive(r -> { throw Problem.conflict("A finished sale is kept. Take it back at the till instead."); })
                .printed(r -> r.number("total").signum() < 0 ? "Return receipt" : "Receipt", r -> null, "tillId", "shiftId", "returnOfId", "approvedById", "offline", "taxIncluded", "goods", "goodsProblem", "toCheck", "note", "clientKey", "guestOrder", "date", "lines.itemId", "lines.listPrice", "lines.taxGroupId", "lines.returnsLine", "lines.cardCode", "lines.damaged", "lines.moved")
                .action(new Action("move", "Take from stock now", SALE + ".edit", false, r -> r.is("goods", "WAITING"), r -> goods.getObject().again(r)))
                .action(new Action("moved", "I corrected the stock myself", SALE + ".edit", true, r -> r.is("goods", "WAITING"), r -> goods.getObject().byHand(r)))
                .action(new Action("checked", "Checked", SALE + ".edit", false, r -> r.text("toCheck") != null, r -> goods.getObject().checked(r)));
    }

    @Bean
    RecordType posCardPayment(ObjectProvider<CardPayments> cards, ObjectProvider<com.modulyard.platform.records.Records> records) {
        return new RecordType(CARD_PAYMENT, "Card reader payment", "Card reader payments", "pos.card_payment", "name", Field.text("name", "What").asReadOnly().searchable(), Field.of("askedAt", "When", Kind.MOMENT).asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly(),
                Field.choice("state", "How it ended", "WAITING", "Waiting", "PAID", "Done", "FAILED", "Did not work", "CANCELLED", "Cancelled").asReadOnly(), Field.text("problem", "Why not").asReadOnly(), Field.link("saleId", "Receipt", SALE).asReadOnly(),
                Field.link("refundOfId", "Goes back for", CARD_PAYMENT).asReadOnly().hiddenInList(), Field.link("tillId", "Till", TILL).asReadOnly(), Field.link("shiftId", "Shift", SHIFT).asReadOnly().hiddenInList(), Field.link("methodId", "Way to pay", METHOD).asReadOnly().hiddenInList(),
                Field.text("readerName", "Card reader").asReadOnly().hiddenInList(), Field.text("reader", "Reader's number at the service").asReadOnly().hiddenInList(), Field.text("reference", "Number at the service").asReadOnly().hiddenInList().searchable(), Field.text("currency", "Currency").asReadOnly().hiddenInList(),
                Field.of("settled", "Dealt with", Kind.YES_NO).asReadOnly().hiddenInList(), Field.text("clientKey", "Till's own key").asReadOnly().hiddenInList(), Field.text("billKey", "Key of the bill").asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-askedAt").lockedWhen(r -> Optional.of("The till fills this in.")).beforeArchive(r -> { throw Problem.conflict("Payments are kept."); })
                .action(new Action("back", "Give it back to the card", CARD_PAYMENT + ".edit", true, r -> r.is("state", "PAID") && r.link("refundOfId") == null && r.link("saleId") == null && !Boolean.TRUE.equals(r.get("settled")), r -> cards.getObject().undo(r.id())))
                .action(new Action("again", "Try again", CARD_PAYMENT + ".edit", false, r -> r.is("state", "FAILED") && r.link("refundOfId") != null && !Boolean.TRUE.equals(r.get("settled")), r -> cards.getObject().again(r.id())))
                .action(new Action("settle", "I dealt with this", CARD_PAYMENT + ".edit", true, r -> !Boolean.TRUE.equals(r.get("settled")) && (r.is("state", "PAID") && r.link("refundOfId") == null && r.link("saleId") == null || r.is("state", "FAILED") && r.link("refundOfId") != null),
                        r -> records.getObject().set(CARD_PAYMENT, r.id(), java.util.Map.of("settled", true), "dealt with")));
    }

    @Bean
    RecordType posCashMove() {
        return new RecordType(CASH_MOVE, "Cash movement", "Cash movements", "pos.cash_move", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.of("movedAt", "When", Kind.MOMENT).asReadOnly(), Field.link("reasonId", "Reason", REASON).asReadOnly(),
                Field.choice("way", "Cash went", "IN", "Into the till", "OUT", "Out of the till").asReadOnly(), Field.of("amount", "Amount", Kind.MONEY).asReadOnly(), Field.link("cashierId", "Cashier", CASHIER).asReadOnly(), Field.link("shiftId", "Shift", SHIFT).asReadOnly(),
                Field.text("note", "Note").asReadOnly(), Field.text("clientKey", "Till's own key").asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-movedAt").lockedWhen(r -> Optional.of("Cash that moved is kept. Move it back at the till instead.")).beforeArchive(r -> { throw Problem.conflict("Cash that moved is kept. Move it back at the till instead."); });
    }

    @Bean
    RecordType posTable(DSLContext db) {
        return RecordType.forSetUp(TABLE, "Table", "Tables", "pos.dining_table", "name", NAME, Field.text("area", "Room or area").searchable(), Field.of("seats", "Seats", Kind.WHOLE_NUMBER), Field.of("place", "Place in the list", Kind.WHOLE_NUMBER).hiddenInList(), Field.choice("shape", "Shape", "SQUARE", "Square", "ROUND", "Round", "LONG", "Long").startingWith("SQUARE").hiddenInList(),
                Field.of("leftAt", "In the drawing from the left, %", Kind.DECIMAL).asReadOnly().hiddenInList(), Field.of("topAt", "In the drawing from the top, %", Kind.DECIMAL).asReadOnly().hiddenInList()).sortedBy("place").beforeSave(d -> {
            d.setIfEmpty("place", 0);
            d.setIfEmpty("shape", "SQUARE");
            if (d.get("seats") instanceof Integer n && (n < 1 || n > 1000)) d.problem("seats", "Use between 1 and 1,000.");
            if (d.text("name") != null && db.fetchOne("SELECT 1 FROM pos.dining_table WHERE archived_at IS NULL AND lower(name) = lower(?) AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name").strip(), d.isNew() ? null : d.before().id()) != null) d.problem("name", "Another table has this name.");
        }).beforeArchive(r -> {
            if (db.fetchOne("SELECT 1 FROM pos.guest_order WHERE table_id = ?::uuid AND state = 'OPEN' LIMIT 1", r.id()) != null) throw Problem.conflict("Guests sit here. Finish their order first.");
        }).action(new RecordType.Action("new_code", "Make the printed menu code invalid", TABLE + ".edit", true, r -> !r.archived(), r -> db.execute("UPDATE pos.dining_table SET menu_key = NULL WHERE id = ?::uuid", r.id())));
    }

    @Bean
    RecordType posStation() {
        return RecordType.forSetUp(STATION, "Kitchen station", "Kitchen stations", "pos.station", "name", NAME, Field.of("rest", "Also makes what no other station makes", Kind.YES_NO),
                Field.lines("categories", "Makes", "pos.station_category", Field.link("categoryId", "Category", Catalogue.CATEGORY).asRequired())).beforeSave(d -> d.setIfEmpty("rest", false));
    }

    @Bean
    RecordType posMenuPart(DSLContext db) {
        return RecordType.forSetUp(MENU_PART, "Part of the menu", "Guest menu", "pos.menu_part", "name", NAME, Field.of("place", "Place in the menu", Kind.WHOLE_NUMBER), Field.of("about", "Text under the name", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("dishes", "Dishes and drinks", "pos.menu_dish", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.text("about", "What it is"), Field.text("contains", "Contains, such as nuts or milk"), Field.of("soldOut", "Sold out for now", Kind.YES_NO)))
                .sortedBy("place").beforeSave(d -> {
                    d.setIfEmpty("place", 0);
                    var lines = d.lines("dishes");
                    for (int i = 0; i < lines.size(); i++) {
                        if (lines.get(i).get("soldOut") == null) lines.get(i).put("soldOut", false);
                        if (lines.get(i).get("itemId") != null && db.fetchOne("SELECT 1 FROM catalogue.item WHERE variant_of_id = ?::uuid AND archived_at IS NULL LIMIT 1", lines.get(i).get("itemId")) != null)
                            d.problem("dishes." + i + ".itemId", "This item has several forms. Add the forms themselves.");
                    }
                });
    }

    @Bean
    ModuleManifest posManifest(RecordType posLoyaltyLevel, RecordType posLoyaltyReward, RecordType posTill, RecordType posShopRules, RecordType posAssortment, RecordType posCashier, RecordType posMethod, RecordType posReason, RecordType posFavourite, RecordType posShift, RecordType posSale, RecordType posCashMove, RecordType posCardPayment, RecordType posCoupon, RecordType posGiftCard, RecordType posTable, RecordType posStation, RecordType posMenuPart, RecordType posLayaway, RecordType posRecipe) {
        var all = new ArrayList<Permission>(List.of(new Permission(SELL, "Sell at a till", false), new Permission(KITCHEN, "Use the kitchen screen", false), new Permission(REPORTS, "See till reports", false, Staff.NOTHING), new Permission(MARGIN, "See what till sales earn", false, Staff.NOTHING),
                new Permission(SETTINGS, "Change till settings and PINs", false, Staff.NOTHING), new Permission(Loyalty.GIVE, "Give loyalty rewards and correct points", false, Staff.NOTHING),
                new Permission(EXPLAIN_SHIFT, "Explain shift settlement differences", false, Staff.NOTHING),
                new Permission(REVIEW_SHIFT, "Review shift settlement explanations", false, Staff.NOTHING),
                new Permission(Assortments.REVIEW, "Review till assortments", false, Staff.NOTHING),
                new Permission(Assortments.PUBLISH, "Publish till assortments", false, Staff.NOTHING)));
        for (var type : List.of(posTill, posShopRules, posCashier, posMethod, posReason, posFavourite, posCoupon, posTable, posStation, posMenuPart, posRecipe, posLoyaltyLevel, posLoyaltyReward)) all.addAll(type.permissions());
        for (var type : List.of(posShift, posSale, posCashMove, posCardPayment, posGiftCard, posLayaway)) type.permissions().forEach(p -> all.add(p.key().endsWith(".view") ? p : p.forStaff(Staff.NOTHING)));
        posAssortment.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING)));
        return new ModuleManifest("pos", "Point of sale", List.of("contacts", "catalogue", "accounting"), all);
    }

    static BigDecimal zero(BigDecimal n) { return n == null ? BigDecimal.ZERO : n; }
}
