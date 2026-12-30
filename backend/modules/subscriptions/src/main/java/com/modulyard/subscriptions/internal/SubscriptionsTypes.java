package com.modulyard.subscriptions.internal;

import static com.modulyard.subscriptions.Subscriptions.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SubscriptionsTypes {

    /** Starting, changing and stopping makes invoices, so it is more than changing a record. */
    static final String RUN = "subscriptions.run", MOVE = "subscriptions.prices.move", USAGE = "subscriptions.usage.report", REPORTS = "subscriptions.reports.view", SETTINGS = "subscriptions.settings.manage";
    static final String RETRY_BILLING = "subscriptions.billing.retry";
    private static final List<String> NEEDS = List.of("contacts", "catalogue", "accounting");

    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData subscriptionsPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Subscriptions", "subscriptions.subscription").erase("note", "end_reason", "send_to").busyWhen("t.state IN ('PLANNED', 'TRIAL', 'ACTIVE', 'PAUSED')", "A subscription is still running."));
    }

    @Bean
    static ModuleTables subscriptionsTables() {
        return new ModuleTables("subscriptions", NEEDS);
    }

    @Bean NumberSeries subscriptionsNumbers() { return new NumberSeries("SUB", "Subscriptions"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }

    @Bean
    RecordType subscriptionsSubscription(SubscriptionRules rules, Life life) {
        return new RecordType(SUBSCRIPTION, "Subscription", "Subscriptions", "subscriptions.subscription", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.link("payerId", "Somebody else pays, such as the head office", Contacts.CONTACT).hiddenInList(), Field.link("partnerId", "Partner who sells this or brought the customer", Contacts.CONTACT).hiddenInList(), Field.link("planId", "Plan", PLAN).choosingFrom("kind=PLAN").asRequired(),
                Field.link("priceId", "Price version. Empty for the newest", PRICE).hiddenInList(), whole("people", "People").startingWith("1"),
                Field.choice("state", "State", "DRAFT", "Not started", "PLANNED", "Starts later", "TRIAL", "Free trial", "ACTIVE", "Running", "PAUSED", "Paused", "ENDED", "Ended").asReadOnly(),
                Field.lines("addOns", "Add-ons", "subscriptions.subscription_add_on", Field.link("planId", "Add-on", PLAN).choosingFrom("kind=ADD_ON").asRequired(), whole("quantity", "How many").startingWith("1"),
                        Field.link("priceId", "Price version", PRICE).asReadOnly(), date("since", "Since").asReadOnly(), Field.link("nextPriceId", "Next price version", PRICE).asReadOnly()),
                date("startsOn", "Starts on").asRequired().startingWith("TODAY"), whole("trialDays", "Free trial days. Empty for the plan's own").hiddenInList(), Field.link("couponId", "Coupon", COUPON).hiddenInList(), money("usageCap", "Most to spend on usage in one period, before tax. Empty for no limit").hiddenInList(),
                Field.text("payRef", "Customer's reference at the payment service, to collect payments automatically").hiddenInList(), Field.link("branchId", "Branch", "organisation.branch").hiddenInList(),
                Field.lines("goods", "What is in the box, when it is not what the plan says", "subscriptions.own_goods", Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(), Field.of("quantity", "How many", Kind.DECIMAL).asRequired().startingWith("1")), Field.of("sendTo", "Send boxes to another address", Kind.LONG_TEXT).hiddenInList(), date("nextBoxOn", "Next box on").asReadOnly().hiddenInList(),
                Field.of("test", "Only a test. It makes no invoices and has its own clock", Kind.YES_NO).hiddenInList(), NOTE,
                money("monthly", "Income each month").asReadOnly(), date("periodStart", "This period from").asReadOnly().hiddenInList(), date("periodEnd", "This period until").asReadOnly().hiddenInList(), date("nextOn", "Next step on").asReadOnly(),
                Field.choice("atEnd", "When this period is over", "RENEW", "Go on", "PAUSE", "Pause", "END", "End").asReadOnly().hiddenInList(), date("resumeOn", "Starts again on").asReadOnly().hiddenInList(),
                Field.link("nextPriceId", "Next price version", PRICE).asReadOnly().hiddenInList(), Field.of("unpaid", "Payment is late", Kind.YES_NO).asReadOnly(), Field.of("taxIncluded", "Prices include tax", Kind.YES_NO).asReadOnly().hiddenInList(),
                date("clockOn", "Test clock").asReadOnly().hiddenInList(), date("endedOn", "Ended on").asReadOnly().hiddenInList(), Field.text("endReason", "Why it stopped").asReadOnly().hiddenInList(),
                Field.choice("leftBecause", "Reason", "PRICE", "Too expensive", "UNUSED", "Not used enough", "MISSING", "Something was missing", "OTHER_FIRM", "Went to somebody else", "SERVICE", "Not happy with the service", "CLOSED", "Business closed or moved", "OTHER", "Something else").asReadOnly().hiddenInList())
                .sortedBy("-startsOn").beforeSave(rules::check).beforeArchive(SubscriptionRules::archive)
                .lockedWhen(r -> r.is("state", "ENDED") ? Optional.of("This subscription has ended. Start a new one instead.") : Optional.empty())
                .action(new Action("start", "Start", RUN, true, r -> r.is("state", "DRAFT"), r -> life.start(life.lock(r.id(), null))))
                .action(new Action("resume", "Start again", RUN, true, r -> r.is("state", "PAUSED"), r -> life.resume(life.lock(r.id(), null))))
                .action(new Action("keep", "Keep going", RUN, false, r -> List.of("TRIAL", "ACTIVE").contains(r.text("state")) && !r.is("atEnd", "RENEW"), r -> life.keep(life.lock(r.id(), null))))
                .printed(r -> "Subscription", r -> null, "note", "payRef", "partnerId", "test", "monthly", "unpaid", "clockOn", "endReason", "leftBecause", "atEnd");
    }

    @Bean
    RecordType subscriptionsPlan(SubscriptionRules rules) {
        return RecordType.forSetUp(PLAN, "Plan", "Plans", "subscriptions.plan", "name", NAME, Field.choice("kind", "Kind", "PLAN", "Plan", "ADD_ON", "Add-on to a plan").asRequired().startingWith("PLAN"),
                whole("every", "Paid every").asRequired().startingWith("1"), Field.choice("unit", "Period", "DAY", "Days", "WEEK", "Weeks", "MONTH", "Months", "YEAR", "Years").asRequired().startingWith("MONTH"),
                whole("trialDays", "Free trial days").startingWith("0"), Field.link("itemId", "Catalogue item, for its tax and sales account", Catalogue.ITEM).choosingFrom("kind=SERVICE").hiddenInList(),
                Field.of("online", "Customers can choose it on their own page", Kind.YES_NO), Field.of("about", "About it, for customers", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("features", "What it gives, for your app to ask", "subscriptions.plan_feature", Field.text("name", "Name, such as projects or api-access").asRequired(), Field.of("most", "At most, empty for no limit", Kind.DECIMAL)),
                whole("boxEvery", "Send goods every").hiddenInList(), Field.choice("boxUnit", "Of these", "DAY", "Days", "WEEK", "Weeks", "MONTH", "Months").hiddenInList(), whole("boxLead", "Make it ready so many days before").startingWith("0").hiddenInList(),
                Field.lines("goods", "What is in each box", "subscriptions.plan_goods", Field.link("itemId", "Item", Catalogue.ITEM).choosingFrom("kind=GOODS").asRequired(), Field.of("quantity", "How many", Kind.DECIMAL).asRequired().startingWith("1")))
                .beforeSave(rules::checkPlan).afterSave(rules::savedPlan);
    }

    @Bean
    RecordType subscriptionsPrice(SubscriptionRules rules) {
        return RecordType.forSetUp(PRICE, "Price version", "Price versions", "subscriptions.price", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("planId", "Plan or add-on", PLAN).asRequired().hiddenInList(), whole("number", "Version").asReadOnly(),
                Field.choice("kind", "How it is priced", "FIXED", "Fixed price", "PERSON", "For each person", "USAGE", "By usage, paid afterwards").asRequired().startingWith("FIXED"), money("basePrice", "Fixed price each period").startingWith("0"),
                money("unitPrice", "Price for one person or unit").startingWith("0"), Field.text("unit", "What is counted, such as GB or messages"), Field.of("included", "How many are included", Kind.DECIMAL).startingWith("0").hiddenInList(),
                Field.choice("stepping", "Price in steps", "NONE", "One price for all", "VOLUME", "The step that is reached counts for all", "GRADUATED", "Each step has its own price").asRequired().startingWith("NONE").hiddenInList(),
                Field.lines("steps", "Steps, after what is included. Leave the last one open", "subscriptions.price_step", Field.of("upTo", "Up to", Kind.DECIMAL), money("price", "Price for one").asRequired()),
                money("setupFee", "Set-up fee, once").startingWith("0").hiddenInList(), date("startsOn", "For new customers from").asRequired().startingWith("TODAY"), NOTE)
                .sortedBy("-startsOn").beforeSave(rules::checkPrice).lockedWhen(rules::lockedPrice);
    }

    @Bean
    RecordType subscriptionsCoupon(SubscriptionRules rules) {
        return RecordType.forSetUp(COUPON, "Coupon", "Coupons", "subscriptions.coupon", "code", Field.text("code", "Code").asRequired().searchable(), Field.of("percent", "Percent off", Kind.DECIMAL), money("amount", "Or an amount off the plan, each period"),
                whole("periods", "For so many periods. Empty for always"), Field.link("planId", "Only for plan", PLAN).choosingFrom("kind=PLAN").hiddenInList(), date("lastDay", "Last day to start with it"), whole("mostUses", "How often it can be used"), whole("used", "Used").asReadOnly(), NOTE)
                .beforeSave(rules::checkCoupon);
    }

    @Bean
    ModuleManifest subscriptionsManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(RUN, "Start, change, pause and end subscriptions", false, Staff.NOTHING), new Permission(RETRY_BILLING, "Retry due subscription billing", false, Staff.NOTHING), new Permission(MOVE, "Move customers to a new price", false, Staff.NOTHING),
                new Permission(USAGE, "Send usage, for other systems", false, Staff.NOTHING), new Permission(Cards.DOOR_CHECK, "Check membership cards at a door", false, Staff.OWN), new Permission(REPORTS, "See subscription reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change subscription settings", false, Staff.NOTHING)));
        for (var key : List.of(SUBSCRIPTION, PLAN, PRICE, COUPON, com.modulyard.subscriptions.Subscriptions.CREDIT, com.modulyard.subscriptions.Subscriptions.TERM, com.modulyard.subscriptions.Subscriptions.PARTNER, com.modulyard.subscriptions.Subscriptions.PARTNER_PAYOUT, com.modulyard.subscriptions.Subscriptions.CARD, com.modulyard.subscriptions.Subscriptions.DOOR)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("subscriptions", "Subscriptions", NEEDS, all);
    }
}
