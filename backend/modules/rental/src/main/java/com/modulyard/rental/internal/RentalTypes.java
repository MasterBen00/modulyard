package com.modulyard.rental.internal;

import static com.modulyard.rental.Rental.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import org.jooq.DSLContext;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RentalTypes {

    static final String REPORTS = "rental.reports.see", SETTINGS = "rental.settings.manage";
    private static final String BRANCH = "organisation.branch";
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT);
    private static final String[] PERIODS = {"HOUR", "Hour", "DAY", "Day", "WEEK", "Week", "MONTH", "Month"};

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData rentalPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Papers shown for renting", "rental.customer_document").erase("name = 'Erased'", "note"),
                com.modulyard.platform.PersonalData.Place.of("Signed rental contracts", "rental.signed").where("t.contract_id IN (SELECT c.id FROM rental.contract c WHERE c.contact_id = who.contact)"),
                com.modulyard.platform.PersonalData.Place.of("Rentals", "rental.contract").erase("note").busyWhen("t.state IN ('WAITING', 'RESERVED', 'OUT', 'BACK')", "A rental is still running."));
    }

    @Bean
    static ModuleTables rentalTables() { return new ModuleTables("rental", List.of("contacts", "catalogue", "accounting")); }

    @Bean
    RecordType rentalContract(Contracts contracts, ContractPaper paper) {
        return new RecordType(CONTRACT, "Rental", "Rentals", "rental.contract", "number",
                Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).choosingFrom("customer=true").asRequired(),
                Field.choice("state", "State", "QUOTE", "Quote", "WAITING", "Waiting for papers", "RESERVED", "Reserved", "OUT", "With the customer", "BACK", "Back, to settle", "CLOSED", "Closed", "CANCELLED", "Cancelled").asReadOnly(),
                date("startDate", "From").asRequired().startingWith("TODAY"), Field.text("startTime", "Start time").hiddenInList(), date("endDate", "Until").asRequired(), Field.text("endTime", "End time").hiddenInList(),
                money("rent", "Rent").asReadOnly(), money("deposit", "Deposit").hiddenInList(), Field.choice("billed", "Rent is billed", "ONCE", "At once", "MONTHLY", "Each month ahead").startingWith("ONCE").hiddenInList(), Field.link("coverId", "Damage cover", COVER).hiddenInList(), money("coverPrice", "Price of the cover").asReadOnly().hiddenInList(), date("validUntil", "Quote counts until").hiddenInList(), Field.link("branchId", "Branch where it starts", BRANCH).hiddenInList(), Field.link("returnBranchId", "Brought back to another branch", BRANCH).hiddenInList(), money("onewayEach", "Price for that, for each unit").asReadOnly().hiddenInList(), Field.of("signedAt", "Signed", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.lines("lines", "What is rented", "rental.contract_line", Field.link("itemId", "Item", ITEM).asRequired(), Field.link("unitId", "Unit", UNIT), whole("quantity", "Pieces").startingWith("1"), Field.text("comesWith", "Comes with").asReadOnly(), money("amount", "Rent").asReadOnly()), NOTE)
                .sortedBy("-startDate").beforeSave(contracts::check).afterSave(contracts::saved)
                .printed(r -> r.is("state", "QUOTE") ? "Rental quote" : "Rental", r -> paper.rules(r.id(), contracts.hires(r.id())), "state", "note", "branchId", "signedAt")
                .lockedWhen(r -> r.is("state", "QUOTE") || r.archived() ? Optional.empty() : Optional.of(Contracts.BEFORE.contains(r.text("state")) ? "This keeps a place. Open it again to change what is rented, or change the end on this page." : "This stays as it was signed."))
                .beforeArchive(r -> { if (List.of("WAITING", "RESERVED", "OUT", "BACK").contains(r.text("state"))) throw Problem.conflict("Cancel or close this rental first."); })
                .action(new Action("reserve", "Reserve", CONTRACT + ".edit", false, r -> r.is("state", "QUOTE") || r.is("state", "WAITING"), contracts::reserve))
                .action(new Action("send", "Send the quote", CONTRACT + ".edit", true, contracts::open, contracts::send))
                .action(new Action("approve", "Approve without the papers", Contracts.APPROVE, true, r -> r.is("state", "WAITING"), contracts::approve))
                .action(new Action("again", "Open again", CONTRACT + ".edit", true, r -> List.of("WAITING", "RESERVED", "CANCELLED").contains(r.text("state")), contracts::again))
                .action(new Action("cancel", "Cancel rental", CONTRACT + ".edit", true, r -> Contracts.BEFORE.contains(r.text("state")), contracts::cancel))
                .action(new Action("close", "Close", CONTRACT + ".edit", false, r -> r.is("state", "BACK"), contracts::close));
    }

    @Bean
    OpenDocument openRental(Contracts contracts) {
        return new OpenDocument(CONTRACT, r -> List.of(), List.of(new OpenDocument.Answer("accept", "Accept and reserve", true, contracts::open, contracts::accepted), new OpenDocument.Answer("decline", "Decline", false, contracts::open, contracts::declined)));
    }

    @Bean
    RecordType rentalItem(Items items) {
        return RecordType.forSetUp(ITEM, "Rental item", "Rental items", "rental.item", "name", NAME, Field.choice("kind", "Kind", "UNIT", "Single units, each with a number", "COUNTED", "Counted pieces", "KIT", "A kit of other items").asRequired().startingWith("UNIT"),
                Field.link("rateId", "Price list", RATE), Field.text("recoveryGroup", "Compatible substitute group").hiddenInList(), Field.of("online", "Customers can ask for it online", Kind.YES_NO).hiddenInList(), whole("stock", "Pieces, when counted"), whole("held", "Of these, broken or missing").hiddenInList(), money("deposit", "Deposit for one"), money("worth", "Price of a new one, when it is lost").hiddenInList(), money("paid", "What we paid for each one").hiddenInList(),
                whole("prepareMinutes", "Minutes to clean and check it after a return").hiddenInList(), whole("graceMinutes", "Free minutes when it is late").hiddenInList(), Field.choice("latePer", "Late fee for each", "HOUR", "Hour", "DAY", "Day").hiddenInList(), money("latePrice", "Late fee").hiddenInList(),
                money("lateMostDay", "Most for a late day").hiddenInList(), money("lateMost", "Most in total").hiddenInList(), Field.choice("meter", "Meter", "KM", "Kilometres", "MILE", "Miles", "HOUR", "Machine hours").hiddenInList(), whole("meterFree", "Free on the meter each day").hiddenInList(),
                money("meterPrice", "Price for each one more").hiddenInList(), money("fuelPrice", "Price for each missing eighth of the tank").hiddenInList(), money("buyPrice", "Price to keep it, when customers may buy it").hiddenInList(), Field.of("rentCounts", "So much of the rent counts for it, in %", Kind.DECIMAL).hiddenInList(), Field.of("photos", "Needs photos at handover and return", Kind.YES_NO).hiddenInList(), Field.link("itemId", "Item for tax and accounts", Catalogue.ITEM).hiddenInList(),
                Field.lines("parts", "Comes with, or what is in the kit", "rental.item_part", Field.link("partId", "Item", ITEM).choosingFrom("kind!=KIT").asRequired(), whole("quantity", "Pieces"), Field.of("included", "Always goes along, for free", Kind.YES_NO).startingWith("true")),
                Field.lines("checks", "What to look at", "rental.item_check", Field.text("text", "Point").asRequired(), Field.choice("moment", "When", "BOTH", "Both times", "OUT", "At handover", "BACK", "At return")),
                Field.lines("documents", "Papers the customer needs", "rental.item_document", Field.link("kindId", "Paper", DOCUMENT_KIND).asRequired()), Field.of("about", "About", Kind.LONG_TEXT))
                .beforeSave(items::check).beforeArchive(items::archiveItem);
    }

    @Bean
    RecordType rentalUnit(Items items) {
        return RecordType.forSetUp(UNIT, "Unit", "Units", "rental.unit", "name", Field.text("name", "Number or name").asRequired().searchable(), Field.link("itemId", "Item", ITEM).choosingFrom("kind=UNIT").asRequired(), Field.link("branchId", "Branch where it is", BRANCH), Field.text("serial", "Serial number").searchable(), money("paid", "What we paid, when not as on the item").hiddenInList(),
                Field.choice("state", "State", "READY", "Ready", "REPAIR", "On repair", "HOLD", "On hold", "RETIRED", "No longer used").asRequired().startingWith("READY"), NOTE).beforeSave(items::checkUnit).beforeArchive(items::archiveUnit);
    }

    @Bean
    RecordType rentalCover() {
        return RecordType.forSetUp(COVER, "Damage cover", "Damage covers", "rental.cover", "name", NAME, Field.of("percent", "Price, % of the rent", Kind.DECIMAL).asRequired(), money("most", "The customer pays at most, for each damage").asRequired(),
                Field.of("missing", "Also when something is lost or stolen", Kind.YES_NO), Field.of("about", "What it does not cover, for the contract", Kind.LONG_TEXT).hiddenInList()).beforeSave(d -> {
                    if (d.number("percent") != null && (d.number("percent").signum() <= 0 || d.number("percent").compareTo(java.math.BigDecimal.valueOf(100)) > 0)) d.problem("percent", "Enter more than 0 and at most 100.");
                    if (d.number("most") != null && d.number("most").signum() < 0) d.problem("most", "This cannot be below zero.");
                    d.setIfEmpty("missing", false);
                });
    }

    @Bean
    RecordType rentalUpkeep(DSLContext db) {
        return new RecordType(UPKEEP, "Cost of an item", "Costs of items", "rental.upkeep", "name", Field.text("name", "What for, such as a repair").asRequired().searchable(), Field.link("itemId", "Item", ITEM).choosingFrom("kind!=KIT").asRequired(), Field.link("unitId", "Unit", UNIT),
                date("date", "Day").asRequired().startingWith("TODAY"), money("amount", "Paid").asRequired(), NOTE).sortedBy("-date").beforeSave(d -> {
                    if (d.number("amount") != null && d.number("amount").signum() < 0) d.problem("amount", "This cannot be below zero.");
                    if (d.link("unitId") != null && d.link("itemId") != null && db.fetchOne("SELECT 1 FROM rental.unit WHERE id = ?::uuid AND item_id = ?::uuid LIMIT 1", d.link("unitId"), d.link("itemId")) == null) d.problem("unitId", "This unit is of another item.");
                });
    }

    @Bean
    RecordType rentalRoute(Items items) {
        return RecordType.forSetUp(ROUTE, "One-way price", "One-way prices", "rental.route", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("fromId", "Starts in", BRANCH).asRequired(), Field.link("toId", "Brought back to", BRANCH).asRequired(),
                money("price", "Price for each unit or kit").asRequired(), money("transferCost", "Internal cost to transfer one unit").hiddenInList(), Field.of("bothWays", "The same the other way round", Kind.YES_NO)).beforeSave(items::checkRoute);
    }

    @Bean
    RecordType rentalBlock(Items items) {
        return new RecordType(BLOCK, "Block", "Blocked days", "rental.block", "name", Field.text("name", "Why, such as yearly service").asRequired().searchable(), Field.link("itemId", "Item", ITEM).choosingFrom("kind!=KIT").asRequired(), Field.link("unitId", "Unit", UNIT), whole("quantity", "Pieces").hiddenInList(),
                date("startsOn", "From").asRequired().startingWith("TODAY"), date("endsOn", "Last day, empty while it is open"), Field.choice("state", "State", "PLANNED", "Blocked", "ENDED", "Ended").asReadOnly(), Field.link("toBranchId", "Moves to this branch meanwhile", BRANCH).hiddenInList(), NOTE)
                .sortedBy("-startsOn").beforeSave(items::checkBlock).afterSave(items::savedBlock).beforeArchive(r -> { if (r.is("state", "PLANNED")) throw Problem.conflict("End this block first."); })
                .action(new Action("end", "End block", BLOCK + ".edit", false, r -> r.is("state", "PLANNED") && !items.recoveryMove(r), items::endBlock))
                .action(new Action("arrive", "Confirm branch arrival", BLOCK + ".edit", true, r -> r.is("state", "PLANNED") && items.recoveryMove(r), items::confirmRecoveryArrival));
    }

    @Bean
    RecordType rentalRate(Items items) {
        return RecordType.forSetUp(RATE, "Price list", "Rental prices", "rental.rate", "name", NAME, Field.lines("prices", "Prices, tax included", "rental.rate_price", Field.choice("per", "For each", PERIODS).asRequired(), money("price", "Price").asRequired(), Field.link("seasonId", "Only in", SEASON)), NOTE).beforeSave(items::checkRate);
    }

    @Bean
    RecordType rentalSeason(Items items) {
        return RecordType.forSetUp(SEASON, "Season", "Seasons", "rental.season", "name", NAME, date("startsOn", "First day").asRequired(), date("endsOn", "Last day").asRequired(), Field.of("everyYear", "Every year", Kind.YES_NO).startingWith("true")).beforeSave(items::checkSeason);
    }

    @Bean
    RecordType rentalDocumentKind() {
        return RecordType.forSetUp(DOCUMENT_KIND, "Kind of paper", "Kinds of papers", "rental.document_kind", "name", NAME, Field.of("about", "What to look at", Kind.LONG_TEXT));
    }

    @Bean
    RecordType rentalCustomerDocument(Items items) {
        return new RecordType(CUSTOMER_DOCUMENT, "Customer paper", "Customer papers", "rental.customer_document", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Customer", Contacts.CONTACT).asRequired(), Field.link("kindId", "Paper", DOCUMENT_KIND).asRequired(), date("validUntil", "Valid until"),
                Field.choice("state", "State", "WAITING", "To look at", "ACCEPTED", "Accepted", "REFUSED", "Refused").asReadOnly(), NOTE).beforeSave(items::checkPaper)
                .action(new Action("accept", "Accept", Contracts.APPROVE, false, r -> !r.is("state", "ACCEPTED"), r -> items.answer(r, true))).action(new Action("refuse", "Refuse", Contracts.APPROVE, false, r -> !r.is("state", "REFUSED"), r -> items.answer(r, false)));
    }

    @Bean
    RecordType rentalHandover() {
        return new RecordType(HANDOVER, "Handover", "Handovers and returns", "rental.handover", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contractId", "Rental", CONTRACT).asReadOnly(), Field.choice("kind", "Kind", "OUT", "Handed over", "BACK", "Returned", "SWAP", "Swapped").asReadOnly(),
                Field.of("at", "When", Kind.MOMENT).asReadOnly(), Field.text("person", "Who").asReadOnly(), NOTE.asReadOnly(),
                Field.lines("lines", "Items", "rental.handover_line", Field.link("itemId", "Item", ITEM), Field.link("unitId", "Unit", UNIT), whole("quantity", "Pieces"), whole("damaged", "Damaged"), whole("missing", "Missing"), Field.text("note", "Note")).asReadOnly(),
                Field.lines("checks", "Looked at", "rental.handover_check", Field.text("about", "Item"), Field.text("text", "Point"), Field.of("good", "Good", Kind.YES_NO), Field.text("note", "Note")).asReadOnly())
                .sortedBy("-at").createdBySystem().lockedWhen(r -> Optional.of("What was written down at the counter stays as it was.")).beforeArchive(r -> { throw Problem.conflict("What was written down at the counter stays as it was."); });
    }

    @Bean
    RecordType rentalDamage(Money money) {
        return new RecordType(DAMAGE, "Damage case", "Damage cases", "rental.damage", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contractId", "Rental", CONTRACT).asRequired(), Field.choice("kind", "Kind", "DAMAGE", "Damaged", "MISSING", "Missing", "REPAIR", "Repair costs").asRequired().startingWith("DAMAGE"),
                Field.choice("state", "State", "OPEN", "Open", "CHARGED", "Charged", "DROPPED", "Dropped").asReadOnly(), Field.link("itemId", "Item", ITEM).asRequired(), Field.link("unitId", "Unit", UNIT).hiddenInList(), whole("quantity", "Pieces").startingWith("1").hiddenInList(), Field.of("reason", "What is wrong", Kind.LONG_TEXT).asRequired(),
                Field.of("proof", "Proof other than photos, such as the number of a repair bill", Kind.LONG_TEXT), money("amount", "Amount to charge, tax included. A cover makes it lower by itself"), Field.of("coverLost", "The cover does not count, because of what the customer did", Kind.YES_NO).hiddenInList(), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP).hiddenInList(), NOTE)
                .sortedBy("-createdAt").beforeSave(money::checkDamage).lockedWhen(r -> r.is("state", "OPEN") || r.archived() ? Optional.empty() : Optional.of("Open it again to change it."))
                .beforeArchive(r -> { if (!r.is("state", "DROPPED")) throw Problem.conflict("Drop this case first."); })
                .action(new Action("charge", "Charge the customer", DAMAGE + ".edit", true, r -> r.is("state", "OPEN"), money::chargeDamage)).action(new Action("drop", "Drop it", DAMAGE + ".edit", true, r -> r.is("state", "OPEN"), money::drop))
                .action(new Action("again", "Open again", DAMAGE + ".edit", true, r -> !r.is("state", "OPEN"), money::reopenDamage));
    }

    @Bean NumberSeries rentalNumbers() { return new NumberSeries("RENT", "Rentals"); }

    @Bean
    ModuleManifest rentalManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Handovers.WORK, "Hand over, take back and swap rented items", false), new Permission(Contracts.APPROVE, "Accept papers of customers, and approve rentals without them", false, Staff.NOTHING),
                new Permission(Money.PAY, "Record payments and deposits of rentals", false, Staff.NOTHING), new Permission(Money.CHARGE, "Add charges and discounts, charge damage and keep deposits", false, Staff.NOTHING), new Permission(Money.BILL, "Start invoices for rentals", false, Staff.NOTHING),
                new Permission(REPORTS, "See rental reports", false, Staff.NOTHING), new Permission(Recovery.PLAN, "Compare and use rental shortage options", false, Staff.NOTHING), new Permission(SETTINGS, "Change rental settings", false, Staff.NOTHING)));
        for (var key : List.of(CONTRACT, HANDOVER, DAMAGE, com.modulyard.rental.Rental.OPERATOR_JOB, com.modulyard.rental.Rental.HIRED_IN, CUSTOMER_DOCUMENT, BLOCK, UPKEEP, COVER, ITEM, UNIT, RATE, ROUTE, SEASON, DOCUMENT_KIND)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("rental", "Rental", List.of("contacts", "catalogue", "accounting"), all);
    }
}
