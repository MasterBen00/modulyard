package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.Sales;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class WebsiteTypes {

    static final String SETTINGS = "website.settings.manage", REPORTS = "website.reports.view", PUBLISH = PAGE + ".publish", MONEY = STORE_ORDER + ".money";

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.OldData websiteOldData() {
        return new com.modulyard.platform.OldData(com.modulyard.platform.OldData.Place.of("website.message", "Messages from the website that were answered", "website.message", "created_at").only("t.state = 'DONE'").withHistory());
    }

    @Bean
    static com.modulyard.platform.PersonalData websitePersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Website addresses", "website.customer_address").where("t.customer_id IN (SELECT c.id FROM website.customer c WHERE lower(c.email) = who.email)").delete(),
                com.modulyard.platform.PersonalData.Place.of("Website visits while signed in", "website.customer_session").where("t.customer_id IN (SELECT c.id FROM website.customer c WHERE lower(c.email) = who.email)").delete(),
                com.modulyard.platform.PersonalData.Place.of("Website sign-ins", "website.sign_in").where("lower(t.email) = who.email").delete(),
                com.modulyard.platform.PersonalData.Place.of("Waiting for something in the store", "website.stock_wait").where("lower(t.email) = who.email").delete(),
                com.modulyard.platform.PersonalData.Place.of("Reviews in the store", "website.review").where("lower(t.email) = who.email").erase("title = 'Erased'", "name = 'Erased'", "email = 'erased-' || t.id || '@erased.invalid'", "text"),
                com.modulyard.platform.PersonalData.Place.of("Questions about products", "website.question").where("lower(t.email) = who.email").erase("title = 'Erased'", "name = 'Erased'", "email = 'erased@erased.invalid'", "question = 'Erased'"),
                com.modulyard.platform.PersonalData.Place.of("Business customers of the store", "website.buyer").where("lower(t.email) = who.email").erase("name = 'Erased'", "email = 'erased-' || t.id || '@erased.invalid'", "phone", "message", "state = 'STOPPED'"),
                com.modulyard.platform.PersonalData.Place.of("Items in saved reorder lists", "website.saved_list_line").where("""
                        EXISTS (SELECT 1 FROM website.saved_list l JOIN website.customer c
                                   ON c.company_id = l.company_id AND c.id = l.customer_id
                                 WHERE l.company_id = t.company_id AND l.id = t.list_id AND lower(c.email) = who.email)
                        """).delete(),
                com.modulyard.platform.PersonalData.Place.of("Saved reorder lists", "website.saved_list").where("""
                        EXISTS (SELECT 1 FROM website.customer c
                                 WHERE c.company_id = t.company_id AND c.id = t.customer_id AND lower(c.email) = who.email)
                        """).delete(),
                com.modulyard.platform.PersonalData.Place.of("Website account", "website.customer").where("lower(t.email) = who.email").delete(),
                com.modulyard.platform.PersonalData.Place.of("Website carts", "website.cart").where("lower(t.email) = who.email").erase("name", "email", "phone", "line1", "line2", "city", "postcode", "note"),
                com.modulyard.platform.PersonalData.Place.of("Messages from the website", "website.message").where("lower(t.email) = who.email").erase("title = 'Erased'", "email = 'erased@erased.invalid'", "text = 'Erased'", "note"),
                com.modulyard.platform.PersonalData.Place.of("Website orders", "website.store_order").orEmail("email").erase("name = 'Erased person'", "email = 'erased@erased.invalid'", "phone", "address", "note").busyWhen("t.state IN ('WAITING', 'OPEN')", "A website order is not sent yet."));
    }

    @Bean
    static ModuleTables websiteTables() { return new ModuleTables("website", List.of("contacts", "catalogue", "accounting", "sales")); }

    private static Field words(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }

    @Bean
    RecordType websitePage(Pages pages) {
        return new RecordType(PAGE, "Page", "Pages and posts", "website.page", "title", Field.text("title", "Title").asRequired().searchable(), Field.choice("kind", "Kind", "PAGE", "Page", "POST", "Blog post"),
                Field.text("address", "Address, such as about. Use / for the first page"), Field.choice("state", "State", "DRAFT", "Not published", "LIVE", "Online", "CHANGED", "Online, with changes", "OFFLINE", "Taken offline").asReadOnly(), Field.of("date", "Date, for a post", Kind.DATE),
                words("summary", "Short summary"), Field.text("searchTitle", "Title in search engines").hiddenInList(), words("searchText", "Text in search engines"), yes("hidden", "Hide from search engines and lists").hiddenInList(),
                Field.of("publishOn", "Put online by itself on", Kind.DATE).hiddenInList(), Field.of("publishedAt", "Published", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.link("siteId", "Website. Left empty, the main one", OTHER_SITE).hiddenInList())
                .sortedBy("title").beforeSave(pages::check)
                .beforeArchive(p -> { if (List.of("LIVE", "CHANGED").contains(p.text("state"))) throw Problem.conflict("Take this offline first."); })
                .action(new Action("publish", "Publish", PUBLISH, false, p -> !p.is("state", "LIVE"), pages::publish))
                .action(new Action("drop", "Throw changes away", PAGE + ".edit", true, p -> p.is("state", "CHANGED"), pages::drop))
                .action(new Action("offline", "Take offline", PUBLISH, true, p -> List.of("LIVE", "CHANGED").contains(p.text("state")), pages::offline));
    }

    @Bean
    RecordType websiteOtherSite(Sites sites, org.springframework.beans.factory.ObjectProvider<Starter> starter) {
        return new RecordType(OTHER_SITE, "Other website", "Other websites", "website.other_site", "name", Field.text("name", "Name").asRequired().searchable(), Field.text("address", "Address, such as blue-brand. Left empty, made from the name"), yes("online", "Online"),
                yes("shop", "With the store").startingWith("true").hiddenInList(), Field.link("brandId", "Sells only this brand", Catalogue.BRAND), Field.link("categoryId", "Sells only this category, and what is below it", Catalogue.CATEGORY),
                Field.text("tagline", "One line about it").hiddenInList(), words("description", "Text in search engines"), Field.text("color", "Colour, such as #0b6cff").hiddenInList(),
                Field.choice("design", "Design", "CLEAN", "Clean", "FASHION", "Fashion", "FOOD", "Food", "TECH", "Electronics", "HOME", "Home and living", "PLAY", "Playful").startingWith("CLEAN").hiddenInList(), Field.choice("font", "Letters", "MODERN", "Modern", "CLASSIC", "Classic", "FRIENDLY", "Friendly", "ELEGANT", "Elegant", "WARM", "Warm", "ROUND", "Round", "SHARP", "Sharp").hiddenInList(), Field.choice("corners", "Corners", "SOFT", "Soft", "SQUARE", "Square", "ROUND", "Round").hiddenInList(), Field.choice("look", "Light or dark", "LIGHT", "Light", "DARK", "Dark", "DEVICE", "As the visitor's device is set").startingWith("LIGHT").hiddenInList(),
                Field.lines("links", "Menus", "website.other_site_link", Field.choice("menu", "Where", "TOP", "At the top", "BOTTOM", "At the bottom").asRequired(), Field.text("title", "Name").asRequired(), Field.text("leadsTo", "Leads to, such as /about").asRequired()),
                words("footerText", "Text at the bottom"), Field.of("email", "Email", Kind.EMAIL).hiddenInList(), Field.of("phone", "Phone", Kind.PHONE).hiddenInList(), words("place", "Where you are"), words("hours", "When you are open"))
                .sortedBy("name").beforeSave(sites::check)
                .action(new Action("start", "Make the first pages", PAGE + ".create", false, r -> true, r -> starter.getObject().make(r.id())));
    }

    @Bean
    RecordType websiteRedirect(Pages pages) {
        return new RecordType(REDIRECT, "Moved address", "Moved addresses", "website.redirect", "fromPath", Field.text("fromPath", "Old address, such as /old-page").asRequired().searchable(), Field.text("toPath", "New address").asRequired(), Field.link("siteId", "Website. Left empty, the main one", OTHER_SITE))
                .sortedBy("fromPath").beforeSave(pages::checkRedirect);
    }

    @Bean
    RecordType websiteProduct(Products products) {
        return new RecordType(PRODUCT, "Product in the store", "Products in the store", "website.product", "name", Field.link("itemId", "Item", Catalogue.ITEM).asRequired(), Field.text("name", "Name in the store. Left empty, the item's name").searchable(),
                yes("online", "For sale online"), yes("featured", "Show on the first page"), Field.text("address", "Address, such as blue-cup").hiddenInList(), words("summary", "Short summary"), words("about", "Description"),
                Field.link("onlySiteId", "Only on this website. Left empty, on all of them", OTHER_SITE).hiddenInList(),
                Field.link("sellerId", "Seller. Left empty, we sell it ourselves", SELLER).hiddenInList(), Field.of("sellerStock", "How many the seller has", Kind.DECIMAL).hiddenInList(),
                yes("withoutStock", "Sell it when it is out of stock").hiddenInList(), Field.text("searchTitle", "Title in search engines").hiddenInList(), words("searchText", "Text in search engines"),
                Field.lines("facts", "Facts, such as weight or material", "website.product_fact", Field.text("name", "Name").asRequired(), Field.text("value", "Value").asRequired()),
                Field.lines("related", "Shown with it", "website.related_product", Field.link("productId", "Product", PRODUCT).asRequired()))
                .sortedBy("name").beforeSave(products::check).afterSave(products::saved);
    }

    @Bean
    RecordType websiteCoupon(Products products) {
        return new RecordType(COUPON, "Coupon", "Coupons", "website.coupon", "code", Field.text("code", "Code").asRequired().searchable(), Field.choice("kind", "Takes off", "PERCENT", "A percentage", "AMOUNT", "An amount", "DELIVERY", "The delivery charge").asRequired(),
                Field.of("value", "How much", Kind.DECIMAL), Field.of("startsOn", "First day", Kind.DATE), Field.of("endsOn", "Last day", Kind.DATE), Field.of("least", "Only from this order amount", Kind.MONEY).hiddenInList(),
                Field.of("mostUses", "Can be used this many times", Kind.WHOLE_NUMBER).hiddenInList(), yes("once", "Once for each customer").hiddenInList(), Field.of("used", "Used", Kind.WHOLE_NUMBER).asReadOnly())
                .sortedBy("code").beforeSave(products::checkCoupon);
    }

    @Bean
    RecordType websiteDeliveryWay(Products products) {
        return new RecordType(DELIVERY_WAY, "Way of delivery", "Ways of delivery", "website.delivery_way", "name", Field.text("name", "Name").asRequired().searchable(), Field.choice("kind", "Kind", "DELIVER", "We bring it", "COLLECT", "The customer collects it").asRequired(),
                Field.of("charge", "Charge", Kind.MONEY), Field.of("freeFrom", "Free from this order amount", Kind.MONEY), Field.of("places", "Only to these towns or postcodes. Empty means everywhere", Kind.TAGS).hiddenInList(),
                Field.of("place", "Where they collect it", Kind.LONG_TEXT).hiddenInList(), Field.text("takes", "How long it takes, such as 2 to 3 days").hiddenInList(), Field.of("byDrivers", "Our own drivers bring it: name the first day they have room", Kind.YES_NO).hiddenInList(), Field.link("taxGroupId", "Tax group of the charge", Catalogue.TAX_GROUP).hiddenInList(),
                Field.of("sort", "Position", Kind.WHOLE_NUMBER).hiddenInList(),
                yes("times", "Customers choose a time to collect it").hiddenInList(), Field.text("opens", "First time, such as 11:00").hiddenInList().onlyWith("times"), Field.text("closes", "Last time, such as 21:00").hiddenInList().onlyWith("times"), Field.of("stepMinutes", "A time every so many minutes", Kind.WHOLE_NUMBER).hiddenInList().startingWith("15").onlyWith("times"),
                Field.of("most", "Most orders for one time. Empty for no limit", Kind.WHOLE_NUMBER).hiddenInList().onlyWith("times"), Field.of("leadMinutes", "We need so many minutes to prepare", Kind.WHOLE_NUMBER).hiddenInList().startingWith("30").onlyWith("times"),
                Field.of("daysAhead", "So many days ahead, 0 for today only", Kind.WHOLE_NUMBER).hiddenInList().startingWith("1").onlyWith("times"), Field.of("closedOn", "Closed on these days of the week", Kind.TAGS).hiddenInList().onlyWith("times"))
                .sortedBy("sort").beforeSave(products::checkWay);
    }

    private static Action step(String key, String title, String right, boolean confirm, ObjectProvider<Records> records, Predicate<Rec> when, Consumer<Rec> run) {
        // The engine locks a record only when it is saved. Two people must not record one payment twice.
        return new Action(key, title, right, confirm, when, r -> {
            var now = records.getObject().lock(STORE_ORDER, r.id());
            if (!when.test(now)) throw Problem.conflict("Somebody was faster. Open the order again.");
            run.accept(now);
        });
    }

    @Bean
    RecordType websiteOrder(ObjectProvider<StoreOrders> orders, ObjectProvider<Records> records) {
        var edit = STORE_ORDER + ".edit";
        return new RecordType(STORE_ORDER, "Online order", "Online orders", "website.store_order", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.of("date", "Date", Kind.DATE).asReadOnly(), Field.text("name", "Customer").asReadOnly().searchable(),
                Field.choice("state", "State", "WAITING", "Waiting for payment", "OPEN", "To send", "SENT", "Sent", "EXPIRED", "Not paid in time", "CANCELLED", "Cancelled").asReadOnly(), Field.of("total", "Total", Kind.MONEY).asReadOnly(),
                Field.choice("pay", "Payment", "CASH", "Cash", "BANK", "Bank transfer", "CARD", "Online", "TEST", "Test payment", "ACCOUNT", "By invoice").asReadOnly(), Field.of("paidOn", "Paid on", Kind.DATE).asReadOnly(), Field.choice("review", "Check first", "WAITING", "Look at it first", "GOOD", "Looked at, it is good").asReadOnly(), Field.of("reviewWhy", "Why to check it", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.link("orderId", "Sales order", Sales.ORDER).asReadOnly().hiddenInList(),
                Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), Field.of("email", "Email", Kind.EMAIL).asReadOnly().hiddenInList(), Field.of("phone", "Phone", Kind.PHONE).asReadOnly().hiddenInList(),
                Field.of("address", "Goes to", Kind.LONG_TEXT).asReadOnly().hiddenInList(), yes("collect", "The customer collects it").asReadOnly().hiddenInList(), Field.text("way", "Delivery").asReadOnly().hiddenInList(), Field.of("collectAt", "Comes to collect it at", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("wayId", "Way of delivery", DELIVERY_WAY).asReadOnly().hiddenInList(), Field.text("reference", "Customer's purchase reference").asReadOnly().searchable().hiddenInList(), Field.of("note", "Message from the customer", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                Field.link("couponId", "Coupon", COUPON).asReadOnly().hiddenInList(), Field.of("saved", "Saved by the coupon", Kind.MONEY).asReadOnly().hiddenInList(), Field.text("giftCode", "Gift card").asReadOnly().hiddenInList().sensitive(MONEY), Field.of("giftAmount", "Paid with the gift card, before the total", Kind.MONEY).asReadOnly().hiddenInList(), Field.link("giftEntryId", "Booking of the gift card", Accounting.ENTRY).asReadOnly().hiddenInList(), yes("noParcel", "Nothing has to be sent").asReadOnly().hiddenInList(), Field.of("delivery", "Delivery charge", Kind.MONEY).asReadOnly().hiddenInList(),
                Field.of("how", "How we got to this total", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("payBy", "Pay before", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("receiptId", "Payment", Accounting.RECEIPT).asReadOnly().hiddenInList(),
                Field.link("refundId", "Money given back", Accounting.RECEIPT).asReadOnly().hiddenInList(), yes("refunding", "The payment service is giving the money back").asReadOnly().hiddenInList(), Field.of("readyOn", "Ready since", Kind.DATE).asReadOnly().hiddenInList(), Field.of("sentOn", "Sent on", Kind.DATE).asReadOnly().hiddenInList(),
                yes("byStock", "Sent with a delivery from stock").asReadOnly().hiddenInList(), Field.text("code", "Secret part of the customer's link").asReadOnly().hiddenInList(), Field.link("siteId", "Website, when it is not the main one", OTHER_SITE).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-date").beforeArchive(o -> { if (StoreOrders.canCancel(o)) throw Problem.conflict("This order is not finished yet. Send it or cancel it first."); })
                .action(step("paid", "Payment received", MONEY, true, records, o -> o.get("paidOn") == null && !o.is("pay", "ACCOUNT") && List.of("WAITING", "OPEN", "SENT").contains(o.text("state")), o -> orders.getObject().paid(o)))
                .action(step("good", "It is good", edit, false, records, o -> o.is("review", "WAITING"), o -> { records.getObject().set(STORE_ORDER, o.id(), Map.of("review", "GOOD"), "looked at, it is good"); orders.getObject().give(o.id()); }))
                .action(step("ready", "Ready to collect", edit, false, records, o -> o.is("state", "OPEN") && o.yes("collect") && o.get("readyOn") == null && !o.is("review", "WAITING"), o -> orders.getObject().ready(o)))
                .action(step("sent", "Mark as sent", edit, true, records, o -> o.is("state", "OPEN") && !o.yes("byStock") && !o.is("review", "WAITING"), o -> orders.getObject().sent(o)))
                .action(step("cancel", "Cancel order", edit, true, records, StoreOrders::canCancel, o -> orders.getObject().cancel(o)))
                .action(step("refund", "Give the money back", MONEY, true, records, StoreOrders::canRefund, o -> orders.getObject().refund(o)));
    }

    @Bean
    RecordType websiteMessage(ObjectProvider<Records> records) {
        return new RecordType(MESSAGE, "Message", "Messages", "website.message", "title", Field.text("title", "From").asReadOnly().searchable(), Field.of("date", "Date", Kind.DATE).asReadOnly(), Field.choice("state", "State", "NEW", "New", "DONE", "Done").asReadOnly(),
                Field.of("email", "Email", Kind.EMAIL).asReadOnly(), Field.link("pageId", "Page", PAGE).asReadOnly().hiddenInList(), Field.of("text", "Message", Kind.LONG_TEXT).asReadOnly().hiddenInList(), Field.of("note", "Our notes", Kind.LONG_TEXT).hiddenInList())
                .createdBySystem().sortedBy("-date")
                .action(new Action("done", "Done", MESSAGE + ".edit", false, m -> m.is("state", "NEW"), m -> records.getObject().set(MESSAGE, m.id(), Map.of("state", "DONE"), "done")))
                .action(new Action("again", "Open again", MESSAGE + ".edit", false, m -> m.is("state", "DONE"), m -> records.getObject().set(MESSAGE, m.id(), Map.of("state", "NEW"), "opened again")));
    }

    @Bean
    ModuleManifest websiteManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(PUBLISH, "Publish pages and take them offline", false, Staff.NOTHING), new Permission(MONEY, "Record payments of online orders and give money back", false, Staff.NOTHING),
                new Permission(REPORTS, "See website reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change website settings", false, Staff.NOTHING)));
        for (var key : List.of(PAGE, PRODUCT, STORE_ORDER, COUPON, com.modulyard.website.Website.DOWNLOAD, com.modulyard.website.Website.BUYER, DELIVERY_WAY, com.modulyard.website.Website.ORDER_RULE, MESSAGE, REVIEW, QUESTION, REDIRECT, SELLER_ORDER, DISPUTE)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        types.stream().filter(t -> List.of(OTHER_SITE, SELLER, SELLER_PAYOUT).contains(t.key())).forEach(t -> t.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING))));
        return new ModuleManifest("website", "Website", List.of("contacts", "catalogue", "accounting", "sales"), all);
    }
}
