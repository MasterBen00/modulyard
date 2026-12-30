package com.modulyard.property.internal;

import static com.modulyard.property.Property.*;

import com.modulyard.accounting.Accounting;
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
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PropertyTypes {

    static final String REPORTS = "property.reports.see", SETTINGS = "property.settings.manage";
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable();
    private static final Field NOTE = Field.of("note", "Note", Kind.LONG_TEXT);
    private static final String[] METERS = {"ELECTRICITY", "Electricity", "GAS", "Gas", "WATER", "Water", "HEAT", "Heat"};
    private static final String[] CONDITIONS = {"GOOD", "Good", "WORN", "Worn", "BAD", "Broken", "MISSING", "Missing"};

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.OldData propertyOldData() {
        return new com.modulyard.platform.OldData(com.modulyard.platform.OldData.Place.of("property.visitor", "Visitors who left or were refused", "property.visitor", "updated_at").only("t.state IN ('LEFT', 'REFUSED')").withHistory());
    }

    @Bean
    static com.modulyard.platform.PersonalData propertyPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Visits and questions", "property.enquiry").orEmail("email").erase("name = 'Erased person'", "phone", "email", "wants", "note"),
                com.modulyard.platform.PersonalData.Place.of("Notices sent", "property.notice_person").erase("email"),
                com.modulyard.platform.PersonalData.Place.of("Homes lived in", "property.resident").erase("name = 'Erased person'", "note").busyWhen("t.ends_on IS NULL", "This person still lives in one of your units."),
                com.modulyard.platform.PersonalData.Place.of("Leases", "property.lease").busyWhen("t.state IN ('DRAFT', 'ACTIVE', 'NOTICE')", "A lease is still running."),
                com.modulyard.platform.PersonalData.Place.of("Units bought", "property.sale").busyWhen("t.state IN ('DRAFT', 'BOOKED')", "This person is buying a unit."),
                com.modulyard.platform.PersonalData.Place.of("Homes owned", "property.unit_owner").busyWhen("true", "This person still owns a unit."),
                com.modulyard.platform.PersonalData.Place.of("Charges", "property.charge"));
    }

    @Bean static ModuleTables propertyTables() { return new ModuleTables("property", List.of("contacts", "catalogue", "accounting")); }

    @Bean
    RecordType propertyProperty(Places places) {
        return RecordType.forSetUp(PROPERTY, "Property", "Properties", "property.property", "name", NAME, Field.choice("kind", "Kind", "HOMES", "Homes", "OFFICES", "Offices", "MARKET", "Market or shops", "MIXED", "Mixed", "LAND", "Land").asRequired().startingWith("HOMES"),
                Field.of("address", "Address", Kind.LONG_TEXT), Field.text("city", "City").searchable(), NOTE).beforeArchive(places::archiveProperty);
    }

    @Bean
    RecordType propertyBuilding(Places places) {
        return RecordType.forSetUp(BUILDING, "Building", "Buildings", "property.building", "name", NAME, Field.link("propertyId", "Property", PROPERTY).asRequired(), whole("floors", "Floors"), NOTE).beforeArchive(places::archiveBuilding);
    }

    @Bean
    RecordType propertyUnit(Places places) {
        return new RecordType(UNIT, "Unit", "Units", "property.unit", "name", Field.text("name", "Number or name").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.link("buildingId", "Building", BUILDING), Field.text("floor", "Floor"),
                Field.choice("kind", "Kind", "HOME", "Home", "SHOP", "Shop", "OFFICE", "Office", "PARKING", "Parking", "STORE", "Store room", "SHARED", "Shared area", "BED", "Bed in a room").asRequired().startingWith("HOME"), Field.link("roomId", "Room, for a bed", UNIT).hiddenInList(), number("size", "Size in m²"), whole("rooms", "Rooms").hiddenInList(), money("rent", "Usual rent for a month"),
                Field.lines("owners", "Owners", "property.unit_owner", Field.link("contactId", "Owner", Contacts.CONTACT).asRequired(), number("share", "Share %").asRequired(), date("since", "Since")), Field.of("about", "About, for people who want to rent it", Kind.LONG_TEXT), NOTE)
                .beforeSave(places::checkUnit).beforeArchive(places::archiveUnit);
    }

    @Bean
    RecordType propertyResident(Places places) {
        return new RecordType(RESIDENT, "Resident", "Residents", "property.resident", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("contactId", "Person", Contacts.CONTACT).asRequired(), Field.link("unitId", "Unit", UNIT).asRequired(),
                Field.choice("role", "Lives there as", "TENANT", "Tenant", "OWNER", "Owner", "FAMILY", "Family", "STAFF", "Staff of the home").asRequired().startingWith("TENANT"), whole("people", "People, with children").startingWith("1"), date("startsOn", "Since").asRequired().startingWith("TODAY"), date("endsOn", "Until"), NOTE)
                .beforeSave(places::checkResident);
    }

    @Bean
    RecordType propertyEnquiry(Places places) {
        return new RecordType(ENQUIRY, "Enquiry", "Enquiries", "property.enquiry", "name", NAME, Field.of("phone", "Phone", Kind.PHONE), Field.of("email", "Email", Kind.EMAIL), Field.link("unitId", "Unit", UNIT), Field.link("propertyId", "Property", PROPERTY), Field.of("wants", "What they look for", Kind.LONG_TEXT), date("visitOn", "Visit on"),
                Field.choice("state", "State", "NEW", "New", "VISIT", "Visit planned", "OFFERED", "Offered", "WON", "Lease started", "LOST", "Not interested").startingWith("NEW"), Field.link("contactId", "Contact", Contacts.CONTACT).hiddenInList(), NOTE).sortedBy("-createdAt").beforeSave(places::checkEnquiry);
    }

    @Bean
    RecordType propertyLease(Leases leases) {
        return new RecordType(LEASE, "Lease", "Leases", "property.lease", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.link("contactId", "Tenant", Contacts.CONTACT).asRequired(), Field.link("unitId", "Unit", UNIT).asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "ACTIVE", "Running", "NOTICE", "Notice given", "ENDED", "Ended", "CANCELLED", "Cancelled").asReadOnly(), date("startsOn", "First day").asRequired().startingWith("TODAY"), date("endsOn", "Last day, empty without an end"),
                date("noticeOn", "Notice given on").asReadOnly().hiddenInList(), date("lastOn", "Leaves on").asReadOnly(), money("rent", "Rent").asRequired(), Field.choice("months", "Rent is for each", "1", "Month", "3", "Quarter", "6", "Half year", "12", "Year").startingWith("1").hiddenInList(),
                number("salesPercent", "Rent on sales in %, for a shop").hiddenInList(), money("salesFree", "Sales each month without rent on sales").hiddenInList(), yes("firstOfMonth", "Bill from the first of the month").hiddenInList(), date("billFrom", "Bill from this day, when it began earlier").hiddenInList(), number("increase", "Increase each year in %").hiddenInList(), money("deposit", "Deposit").hiddenInList(), whole("noticeDays", "Days of notice").startingWith("30").hiddenInList(),
                Field.link("taxGroupId", "Tax on the rent, which is included", Catalogue.TAX_GROUP).hiddenInList(), yes("paysShared", "Pays the shared costs of the building").startingWith("true").hiddenInList(),
                Field.lines("fees", "Paid with each rent, such as a service charge", "property.lease_fee", Field.text("text", "What for").asRequired(), money("amount", "Amount, with tax").asRequired(), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP)), Field.of("endReason", "Why it ended", Kind.LONG_TEXT).asReadOnly(), NOTE)
                .sortedBy("-startsOn").beforeSave(leases::check).printed(r -> "Lease", r -> null, "note", "endReason", "billFrom", "state", "ownerId")
                .lockedWhen(r -> r.is("state", "DRAFT") || r.archived() ? Optional.empty() : Optional.of(Leases.LIVE.contains(r.text("state")) ? "This lease is running. Change its end or rent on this page, so the reason is kept." : "This lease is over."))
                .beforeArchive(r -> { if (Leases.LIVE.contains(r.text("state"))) throw Problem.conflict("End this lease first."); })
                .action(new Action("start", "Start lease", LEASE + ".edit", true, r -> r.is("state", "DRAFT"), leases::start)).action(new Action("withdraw", "Withdraw notice", LEASE + ".edit", true, r -> r.is("state", "NOTICE"), leases::withdraw))
                .action(new Action("cancel", "Cancel lease", LEASE + ".edit", true, r -> r.is("state", "DRAFT"), leases::cancel));
    }

    @Bean
    RecordType propertyCommittee() {
        return new RecordType(COMMITTEE, "Building committee", "Building committees", "property.committee", "name", NAME, Field.link("propertyId", "Property", PROPERTY).asRequired(), date("startsOn", "From").asRequired().startingWith("TODAY"), date("endsOn", "Until"), Field.link("meetingId", "Chosen at this meeting", MEETING).hiddenInList(),
                Field.lines("people", "Members", "property.committee_person", Field.link("contactId", "Person", Contacts.CONTACT).asRequired(), Field.choice("role", "Task", "CHAIR", "Leads it", "WRITES", "Secretary", "TREASURER", "Looks after the money", "MEMBER", "Member").asRequired().startingWith("MEMBER"), date("leftOn", "Left on")), NOTE).sortedBy("-startsOn").beforeSave(d -> {
                    if (d.date("endsOn") != null && d.date("startsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "The end has to be after the start.");
                    if (d.lines("people").isEmpty()) d.problem("people", "Add at least one person.");
                    if (d.lines("people").stream().filter(l -> l.get("leftOn") == null && "CHAIR".equals(l.get("role"))).count() > 1) d.problem("people", "Only one person can lead it.");
                });
    }

    @Bean
    RecordType propertyRule(Places places) {
        return RecordType.forSetUp(RULE, "Sharing rule", "Sharing rules", "property.rule", "name", NAME, Field.choice("by", "Everyone pays by", "UNIT", "Unit, all the same", "SIZE", "Size of the unit", "PERSON", "People who live there", "METER", "Meter").asRequired().startingWith("UNIT"), Field.choice("meterKind", "Which meters", METERS),
                yes("emptyPays", "Owners pay for empty units").startingWith("true"), Field.lines("weights", "Units that count differently. 0 leaves one out", "property.rule_weight", Field.link("unitId", "Unit", UNIT).asRequired(), number("weight", "Counts as").asRequired()), NOTE).beforeSave(places::checkRule);
    }

    @Bean
    RecordType propertyTariff(Meters meters) {
        return RecordType.forSetUp(TARIFF, "Utility price", "Utility prices", "property.tariff", "name", NAME, Field.choice("kind", "For", METERS).asRequired().startingWith("ELECTRICITY"), Field.text("measure", "Measured in, such as kWh").asRequired().startingWith("kWh"),
                Field.lines("steps", "Prices, tax included", "property.tariff_step", number("upTo", "Up to, empty for the rest"), Field.of("price", "Price for one", Kind.DECIMAL).asRequired()), money("fixed", "Fixed fee for each reading"), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP).hiddenInList(), NOTE).beforeSave(meters::checkTariff);
    }

    @Bean
    RecordType propertyMeter(Meters meters) {
        return RecordType.forSetUp(METER, "Meter", "Meters", "property.meter", "name", Field.text("name", "Number").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.link("unitId", "Unit, empty when shared", UNIT), Field.link("tariffId", "Price", TARIFF).asRequired(),
                number("startValue", "First value"), date("startDate", "Counts from").asRequired().startingWith("TODAY"), NOTE).beforeSave(meters::checkMeter);
    }

    @Bean
    RecordType propertyReading(Meters meters) {
        return new RecordType(READING, "Meter reading", "Meter readings", "property.reading", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("meterId", "Meter", METER).asRequired(), date("date", "Date").asRequired().startingWith("TODAY"), number("value", "Value").asRequired(),
                number("restartValue", "First value of a new meter, when it was replaced").hiddenInList(), number("used", "Used").asReadOnly(), Field.choice("state", "State", "OPEN", "Not charged", "CHARGED", "Charged").asReadOnly(), NOTE)
                .sortedBy("-date").beforeSave(meters::check).beforeArchive(meters::archive).lockedWhen(r -> r.is("state", "CHARGED") ? Optional.of("It is charged. Take the charge back to correct it.") : Optional.empty())
                .action(new Action("charge", "Charge", READING + ".edit", false, meters::chargeable, meters::charge)).action(new Action("back", "Take the charge back", READING + ".edit", true, r -> r.is("state", "CHARGED"), meters::takeBack));
    }

    @Bean
    RecordType propertyCost(Costs costs) {
        return new RecordType(COST, "Shared cost", "Shared costs", "property.cost", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "What for").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.link("buildingId", "Only this building", BUILDING).hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Draft", "APPROVED", "Approved", "SHARED", "Shared", "CANCELLED", "Cancelled").asReadOnly(), date("fromDate", "From").asRequired(), date("toDate", "To").asRequired(), money("amount", "Amount, with tax").asRequired(), Field.link("ruleId", "Shared by", RULE).asRequired(),
                Field.link("billId", "Bill of the supplier", Accounting.BILL).hiddenInList(), Field.text("receipt", "Number of the receipt").hiddenInList(), Field.link("approvedBy", "Approved by", Field.MEMBER).asReadOnly().hiddenInList(), Field.of("approvedAt", "Approved at", Kind.MOMENT).asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-toDate").beforeSave(costs::check).lockedWhen(r -> r.is("state", "DRAFT") || r.archived() ? Optional.empty() : Optional.of("Open it again to change it."))
                .beforeArchive(r -> { if (!r.is("state", "DRAFT") && !r.is("state", "CANCELLED")) throw Problem.conflict("Open it again first."); })
                .action(new Action("approve", "Approve", Costs.APPROVE, true, r -> r.is("state", "DRAFT"), costs::approve)).action(new Action("share", "Charge everyone", Money.CHARGE, true, r -> r.is("state", "APPROVED"), costs::share))
                .action(new Action("again", "Open again", Costs.APPROVE, true, r -> r.is("state", "APPROVED") || r.is("state", "SHARED"), costs::reopen)).action(new Action("cancel", "Cancel cost", COST + ".edit", true, r -> r.is("state", "DRAFT"), costs::cancel));
    }

    @Bean
    RecordType propertyChecklist() {
        return RecordType.forSetUp(CHECKLIST, "List of points", "Lists of points", "property.checklist", "name", NAME, Field.lines("points", "Points", "property.checklist_point", Field.text("room", "Room"), Field.text("text", "What to look at").asRequired()));
    }

    @Bean
    RecordType propertyInspection(Places places) {
        return new RecordType(INSPECTION, "Move-in or move-out check", "Move-in and move-out checks", "property.inspection", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("leaseId", "Lease", LEASE).asRequired(), Field.choice("kind", "Kind", "IN", "Move-in", "OUT", "Move-out").asRequired().startingWith("IN"),
                date("date", "Date").asRequired().startingWith("TODAY"), Field.link("checklistId", "Points from", CHECKLIST).hiddenInList(), Field.text("person", "Who was there"), Field.choice("state", "State", "OPEN", "Open", "DONE", "Finished").asReadOnly(),
                Field.lines("points", "Points", "property.inspection_point", Field.text("room", "Room"), Field.text("text", "What").asRequired(), Field.choice("condition", "How it is", CONDITIONS), Field.text("note", "Note")), NOTE)
                .sortedBy("-date").beforeSave(places::checkInspection).lockedWhen(r -> r.is("state", "DONE") ? Optional.of("This check is finished.") : Optional.empty())
                .action(new Action("finish", "Finish check", INSPECTION + ".edit", true, r -> r.is("state", "OPEN"), places::finish));
    }

    @Bean
    RecordType propertyRepair(Places places) {
        return new RecordType(REPAIR, "Repair request", "Repair requests", "property.repair", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "What is broken").asRequired().searchable(), Field.link("unitId", "Unit", UNIT), Field.link("propertyId", "Property", PROPERTY),
                Field.link("contactId", "Reported by", Contacts.CONTACT).hiddenInList(), Field.of("about", "More about it", Kind.LONG_TEXT), Field.choice("urgent", "How urgent", "LOW", "Can wait", "NORMAL", "Normal", "HIGH", "Urgent", "DANGER", "Danger").startingWith("NORMAL"),
                Field.choice("state", "State", "NEW", "New", "PLANNED", "Planned", "WORKING", "Being repaired", "DONE", "Done", "CANCELLED", "Cancelled").asReadOnly(), date("reportedOn", "Reported on").startingWith("TODAY"), date("plannedOn", "Planned for"), Field.link("assigneeId", "Who does it", Field.MEMBER), Field.link("supplierId", "Or which company", Contacts.CONTACT).choosingFrom("supplier=true").hiddenInList(),
                money("cost", "Cost").hiddenInList(), date("doneOn", "Done on").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-reportedOn").beforeSave(places::checkRepair).afterSave(places::savedRepair).printed(r -> "Repair", r -> null, "note", "cost", "assigneeId", "supplierId", "propertyId", "contactId")
                .action(new Action("start", "Start work", REPAIR + ".edit", false, r -> r.is("state", "NEW") || r.is("state", "PLANNED"), places::startRepair)).action(new Action("done", "Done", REPAIR + ".edit", false, r -> !r.is("state", "DONE") && !r.is("state", "CANCELLED"), places::doneRepair))
                .action(new Action("link", "Send a link", REPAIR + ".edit", true, r -> !r.is("state", "DONE") && !r.is("state", "CANCELLED"), places::linkRepair))
                .action(new Action("cancel", "Cancel request", REPAIR + ".edit", true, r -> !r.is("state", "DONE") && !r.is("state", "CANCELLED"), places::cancelRepair)).action(new Action("again", "Open again", REPAIR + ".edit", false, r -> r.is("state", "DONE") || r.is("state", "CANCELLED"), places::againRepair));
    }
    @Bean OpenDocument openPropertyRepair() { return new OpenDocument(REPAIR, r -> List.of(), List.of()); }

    @Bean
    RecordType propertyNotice(Places places) {
        return new RecordType(NOTICE, "Notice", "Notices to residents", "property.notice", "name", Field.text("name", "Subject").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.link("buildingId", "Only this building", BUILDING).hiddenInList(),
                Field.choice("audience", "For", "ALL", "Everyone", "TENANTS", "Tenants", "OWNERS", "Owners").startingWith("ALL"), Field.of("body", "Text", Kind.LONG_TEXT).asRequired(), Field.choice("state", "State", "DRAFT", "Draft", "SENT", "Sent").asReadOnly(), Field.of("sentAt", "Sent at", Kind.MOMENT).asReadOnly(), whole("reached", "Emails sent").asReadOnly())
                .sortedBy("-createdAt").lockedWhen(r -> r.is("state", "SENT") ? Optional.of("This was sent. Write a new notice to correct it.") : Optional.empty()).action(new Action("send", "Send notice", NOTICE + ".edit", true, r -> r.is("state", "DRAFT"), places::send));
    }

    @Bean
    RecordType propertyMeeting(ObjectProvider<Meetings> meetings) {
        return new RecordType(MEETING, "Owners' meeting", "Owners' meetings", "property.meeting", "name", Field.text("name", "Name, such as Yearly meeting").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.link("buildingId", "Only this building", BUILDING).hiddenInList(),
                Field.of("meetsAt", "When", Kind.MOMENT).asRequired(), Field.text("place", "Where"), Field.of("agenda", "What it is about", Kind.LONG_TEXT),
                Field.lines("topics", "Questions to vote on", "property.meeting_topic", Field.text("name", "Question").asRequired(), Field.choice("needs", "Passes with", "HALF", "More yes than no", "TWO_THIRDS", "Two thirds of the votes", "ALL", "Yes from every unit").asRequired().startingWith("HALF")),
                whole("quorum", "Part of the units that has to vote, %").startingWith("50").hiddenInList(), Field.choice("state", "State", "DRAFT", "Draft", "CALLED", "Owners invited", "CLOSED", "Closed", "CANCELLED", "Cancelled").asReadOnly(),
                whole("reached", "Invited by email").asReadOnly().hiddenInList(), whole("units", "Units that could vote").asReadOnly().hiddenInList(), Field.of("minutes", "Minutes", Kind.LONG_TEXT).asReadOnly().hiddenInList())
                .sortedBy("-meetsAt").beforeSave(d -> meetings.getObject().check(d)).printed(r -> "Owners' meeting", r -> null)
                .lockedWhen(r -> r.is("state", "DRAFT") ? Optional.empty() : Optional.of("The owners were invited with these questions."))
                .action(new Action("call", "Invite the owners", MEETING + ".edit", true, r -> r.is("state", "DRAFT"), r -> meetings.getObject().call(r)))
                .action(new Action("cancel", "Cancel the meeting", MEETING + ".edit", true, r -> r.is("state", "DRAFT") || r.is("state", "CALLED"), r -> meetings.getObject().cancel(r)));
    }

    @Bean
    RecordType propertyVisitor(Places places) {
        return new RecordType(VISITOR, "Visitor", "Visitors", "property.visitor", "name", NAME, Field.link("unitId", "Visits", UNIT).asRequired(), Field.text("why", "Why, such as a delivery"), whole("people", "People").startingWith("1").hiddenInList(), Field.of("phone", "Phone", Kind.PHONE).searchable().hiddenInList(), Field.text("vehicle", "Vehicle").searchable(),
                date("expectedOn", "Expected on").startingWith("TODAY"), Field.choice("state", "State", "WAITING", "Waiting", "APPROVED", "May come in", "REFUSED", "Refused", "INSIDE", "Inside", "LEFT", "Left").asReadOnly(), Field.text("approvedBy", "Approved by").asReadOnly(),
                Field.of("cameAt", "Came in", Kind.MOMENT).asReadOnly(), Field.of("leftAt", "Left", Kind.MOMENT).asReadOnly(), NOTE)
                .sortedBy("-createdAt").beforeSave(places::checkVisitor).lockedWhen(r -> r.is("state", "INSIDE") || r.is("state", "LEFT") ? Optional.of("The gate log stays as it was.") : Optional.empty()).printed(r -> "Visitor", r -> null, "note", "state")
                .beforeArchive(r -> { if (r.is("state", "INSIDE")) throw Problem.conflict("This visitor is still inside."); })
                .action(new Action("ask", "Ask the resident", VISITOR + ".edit", false, r -> r.is("state", "WAITING"), places::ask)).action(new Action("approve", "Approve", VISITOR + ".edit", false, r -> r.is("state", "WAITING") || r.is("state", "REFUSED"), places::approve))
                .action(new Action("refuse", "Refuse", VISITOR + ".edit", false, r -> r.is("state", "WAITING") || r.is("state", "APPROVED"), places::refuse)).action(new Action("in", "Came in", VISITOR + ".edit", false, r -> r.is("state", "APPROVED"), places::in)).action(new Action("out", "Left", VISITOR + ".edit", false, r -> r.is("state", "INSIDE"), places::out));
    }
    @Bean
    OpenDocument openPropertyVisitor(Places places) {
        return new OpenDocument(VISITOR, r -> List.of(), List.of(new OpenDocument.Answer("in", "Let them in", true, r -> r.is("state", "WAITING"), places::approved), new OpenDocument.Answer("no", "Do not let them in", false, r -> r.is("state", "WAITING"), places::refused)));
    }

    @Bean
    RecordType propertyParcel(FrontDesk desk) {
        return new RecordType(PARCEL, "Parcel", "Parcels", "property.parcel", "name", Field.text("name", "From or by, such as a courier").asRequired().searchable(), Field.link("unitId", "For the unit", UNIT).asRequired(), Field.text("addressee", "Name on it").searchable(), whole("pieces", "Pieces").startingWith("1"), Field.text("place", "Where it is kept"),
                Field.choice("state", "State", "KEPT", "Waiting here", "GIVEN", "Picked up", "BACK", "Sent back").asReadOnly(), Field.of("cameAt", "Came", Kind.MOMENT).asReadOnly(), Field.text("takenBy", "Who takes it").hiddenInList(), Field.of("goneAt", "Gone", Kind.MOMENT).asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-cameAt").beforeSave(desk::checkParcel).afterSave(desk::parcelCame).lockedWhen(r -> r.is("state", "KEPT") ? Optional.empty() : Optional.of("This parcel is not here any more."))
                .action(new Action("give", "Picked up", PARCEL + ".edit", false, r -> r.is("state", "KEPT"), desk::giveParcel)).action(new Action("back", "Sent back", PARCEL + ".edit", true, r -> r.is("state", "KEPT"), desk::parcelBack));
    }

    @Bean
    RecordType propertyPass(FrontDesk desk) {
        return new RecordType(PASS, "Vehicle pass", "Vehicle passes", "property.vehicle_pass", "name", Field.text("name", "Number plate").asRequired().searchable(), Field.link("unitId", "Unit", UNIT).asRequired(), Field.link("contactId", "Whose", Contacts.CONTACT),
                Field.choice("kind", "Kind", "CAR", "Car", "MOTORCYCLE", "Motorcycle", "BICYCLE", "Bicycle", "OTHER", "Other").startingWith("CAR"), Field.text("about", "Make and colour"), Field.text("space", "Parking space").searchable(), date("startsOn", "From").startingWith("TODAY"), date("endsOn", "Last day, empty while it is open"), NOTE)
                .sortedBy("name").beforeSave(desk::checkPass).action(new Action("end", "End this pass", PASS + ".edit", true, desk::valid, desk::endPass));
    }

    @Bean
    RecordType propertyFound(FrontDesk desk) {
        return new RecordType(FOUND, "Found thing", "Lost property", "property.found_thing", "name", Field.text("name", "What").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(), date("foundOn", "Found on").startingWith("TODAY"), Field.text("foundAt", "Found where"), Field.text("place", "Where it is kept"),
                Field.choice("state", "State", "KEPT", "Waiting here", "RETURNED", "Given back", "AWAY", "Given away").asReadOnly(), Field.text("takenBy", "Who takes it").hiddenInList(), NOTE)
                .sortedBy("-foundOn").beforeSave(desk::checkFound).lockedWhen(r -> r.is("state", "KEPT") ? Optional.empty() : Optional.of("This is not here any more."))
                .action(new Action("return", "Given back", FOUND + ".edit", false, r -> r.is("state", "KEPT"), desk::returned)).action(new Action("away", "Given or thrown away", FOUND + ".edit", true, r -> r.is("state", "KEPT"), desk::away));
    }

    @Bean
    RecordType propertyHall(FrontDesk desk) {
        return RecordType.forSetUp(HALL, "Hall or facility", "Halls and facilities", "property.hall", "name", NAME, Field.link("propertyId", "Property", PROPERTY).asRequired(), Field.text("opens", "Opens").startingWith("08:00"), Field.text("closes", "Closes").startingWith("22:00"), whole("people", "Most people"),
                money("price", "Price, tax included"), Field.choice("per", "Price for", "BOOKING", "One booking", "HOUR", "One hour").startingWith("BOOKING"), Field.link("taxGroupId", "Tax", Catalogue.TAX_GROUP).hiddenInList(), Field.of("about", "Rules for using it", Kind.LONG_TEXT)).beforeSave(desk::checkHall);
    }

    @Bean
    RecordType propertyHallBooking(FrontDesk desk) {
        return new RecordType(HALL_BOOKING, "Hall booking", "Hall bookings", "property.hall_booking", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("hallId", "Hall or facility", HALL).asRequired().hiddenInList(), Field.link("unitId", "Unit", UNIT).asRequired(), Field.link("contactId", "Who books", Contacts.CONTACT).asRequired(),
                date("date", "Day").asRequired(), Field.text("starts", "From").asRequired(), Field.text("ends", "Until").asRequired(), whole("people", "People").hiddenInList(), money("price", "Price. Empty for the usual one"), Field.choice("state", "State", "ASKED", "Asked", "BOOKED", "Booked", "CANCELLED", "Cancelled").asReadOnly(), yes("charged", "Charged").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-date").beforeSave(desk::checkBooking).lockedWhen(r -> r.is("state", "ASKED") ? Optional.empty() : Optional.of("Cancel it and make a new booking to change it."))
                .action(new Action("book", "Confirm", HALL_BOOKING + ".edit", false, r -> r.is("state", "ASKED"), desk::book)).action(new Action("charge", "Charge the price", Money.CHARGE, false, r -> r.is("state", "BOOKED") && !Boolean.TRUE.equals(r.get("charged")) && r.number("price").signum() > 0, desk::charge))
                .action(new Action("cancel", "Cancel booking", HALL_BOOKING + ".edit", true, r -> !r.is("state", "CANCELLED"), desk::cancel));
    }

    @Bean
    RecordType propertyDuty(FrontDesk desk) {
        return new RecordType(DUTY, "Regular work", "Regular work", "property.duty", "name", Field.text("name", "What").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(),
                Field.choice("kind", "Kind", "LIFT", "Lift", "GENERATOR", "Generator", "WATER", "Water tank and pump", "FIRE", "Fire safety", "CLEANING", "Cleaning", "GUARD", "Guards", "GARDEN", "Garden", "OTHER", "Other").startingWith("OTHER"), whole("every", "Every").startingWith("1"), Field.choice("unit", "Of", "DAY", "Days", "WEEK", "Weeks", "MONTH", "Months").startingWith("MONTH"),
                date("nextOn", "Next on").startingWith("TODAY"), date("lastOn", "Last done").asReadOnly(), Field.link("memberId", "Who sees to it", Field.MEMBER), Field.link("contactId", "Company that does it", Contacts.CONTACT).hiddenInList(), NOTE)
                .sortedBy("nextOn").beforeSave(desk::checkDuty).action(new Action("done", "Done", DUTY + ".edit", false, r -> !r.archived(), desk::done));
    }

    @Bean
    RecordType propertyBigWork(org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.records.Records> records, com.modulyard.platform.Company.Current companies) {
        return new RecordType(BIG_WORK, "Large work", "Long-term plan", "property.big_work", "name", Field.text("name", "What, such as a new roof").asRequired().searchable(), Field.link("propertyId", "Property", PROPERTY).asRequired(),
                whole("year", "Year").asRequired(), Field.of("cost", "Cost at the prices of today", Kind.MONEY).asRequired(), whole("every", "Comes back after how many years"), whole("lastYear", "Last done in").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("year").beforeSave(d -> {
                    if (d.get("year") instanceof Integer n && (n < 1900 || n > 2200)) d.problem("year", "Enter a year such as 2030.");
                    if (d.get("every") instanceof Integer n && (n < 1 || n > 100)) d.problem("every", "Enter between 1 and 100 years.");
                    if (d.number("cost") != null && d.number("cost").signum() < 0) d.problem("cost", "This cannot be below zero.");
                })
                // Once it is done, the next time counts from the year it really happened.
                .action(new Action("done", "Done this year", BIG_WORK + ".edit", true, r -> !r.archived(), r -> {
                    int now = companies.get().today().getYear();
                    var values = new java.util.HashMap<String, Object>(java.util.Map.of("lastYear", now));
                    if (r.get("every") instanceof Integer every) values.put("year", now + every);
                    records.getObject().set(BIG_WORK, r.id(), values, "done");
                    if (r.get("every") == null) records.getObject().archive(BIG_WORK, r.id(), true);
                }));
    }

    @Bean NumberSeries propertyLeaseNumbers() { return new NumberSeries("LEASE", "Leases"); }
    @Bean NumberSeries propertyCostNumbers() { return new NumberSeries("SHARE", "Shared costs of property"); }
    @Bean NumberSeries propertyRepairNumbers() { return new NumberSeries("REPAIR", "Repair requests"); }

    @Bean
    ModuleManifest propertyManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Money.PAY, "Record payments and deposits of tenants", false, Staff.NOTHING), new Permission(Money.CHARGE, "Charge shared costs and extras, and keep deposits", false, Staff.NOTHING), new Permission(Money.BILL, "Make invoices for tenants and owners", false, Staff.NOTHING),
                new Permission(Costs.APPROVE, "Approve shared costs", false, Staff.NOTHING), new Permission(REPORTS, "See property reports", false, Staff.NOTHING), new Permission(SETTINGS, "Change property settings", false, Staff.NOTHING),
                new Permission(BuildingClose.VIEW, "View building reconciliation and owner payouts", false, Staff.NOTHING),
                new Permission(BuildingClose.PREPARE, "Prepare a building close", false, Staff.NOTHING),
                new Permission(BuildingClose.APPROVE, "Approve owner payouts and close a building month", false, Staff.NOTHING)));
        for (var key : List.of(UNIT, LEASE, SALE, RESIDENT, ENQUIRY, REPAIR, INSPECTION, VISITOR, PARCEL, PASS, FOUND, HALL_BOOKING, HALL, DUTY, BIG_WORK, NOTICE, MEETING, COMMITTEE, AGENT_FEE, COST, READING, SHOP_SALES, METER, PROPERTY, BUILDING, RULE, TARIFF, CHECKLIST)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("property", "Property", List.of("contacts", "catalogue", "accounting"), all);
    }
}
