package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;

import com.modulyard.accounting.Accounting;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CharityTypes {

    static final String TAKE = "charity.gifts.take", MONEY = "charity.money.change", DECIDE = "charity.help.decide", REPORTS = "charity.reports.see", SETTINGS = "charity.settings.manage";
    private static final List<String> BASIS = List.of("contacts", "accounting");
    static final String[] CHANNELS = {"ONLINE", "Online", "DESK", "By us", "BOX", "From a box", "REGULAR", "Regular gift", "GRANT", "Grant"}, EVERY = {"MONTH", "Every month", "QUARTER", "Every three months", "YEAR", "Every year"};

    private static Field text(String name, String title) { return Field.text(name, title); }
    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field email() { return Field.of("email", "Email", Kind.EMAIL).searchable(); }
    private static Field phone() { return Field.of("phone", "Phone", Kind.PHONE).searchable(); }
    private static Field fund() { return Field.link("fundId", "Fund. Left empty, for general purposes", FUND); }
    private static Field appeal() { return Field.link("appealId", "Appeal", APPEAL); }
    private static Field contact(String title) { return Field.link("contactId", title, Contacts.CONTACT); }
    private static Field note() { return lng("note", "Note for us"); }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }
    private static Predicate<Rec> in(String... states) { return r -> List.of(states).contains(r.text("state")); }
    private static void never(Rec r) { throw Problem.conflict("This stays, as it is part of the books or of what we promised."); }

    @Bean static ModuleTables charityTables() { return new ModuleTables("charity", BASIS); }
    @Bean
    static PersonalData charityPersonalData() {
        var same = "t.contact_id = who.contact OR lower(t.email) = (SELECT lower(c.email) FROM contacts.contact c WHERE c.id = who.contact)";
        return new PersonalData(Place.of("Givers", "charity.giver").where("t.contact_id = who.contact").erase("name = 'Erased'", "address", "source", "note"), Place.of("Gifts", "charity.gift").where("t.contact_id = who.contact").erase("name = 'Erased'", "in_memory", "message", "note"),
                Place.of("Regular gifts", "charity.promise").where("t.contact_id = who.contact").erase("name = 'Erased'", "pay_ref", "note"), Place.of("Pages of people who collect", "charity.fundraiser").where("t.contact_id = who.contact").erase("person = 'Erased'", "story"),
                Place.of("Requests for help", "charity.help").where(same).erase("name = 'Erased'", "needs = 'Erased'", "email", "phone", "address", "reason", "note"),
                Place.of("Help that was given", "charity.given").where("t.help_id IN (SELECT t.id FROM charity.help t WHERE " + same + ")").erase("name = 'Erased'"),
                Place.of("Volunteers", "charity.volunteer").where(same).erase("name = 'Erased'", "email", "phone", "days", "emergency", "note"),
                Place.of("Times of volunteers", "charity.signup").where("t.volunteer_id IN (SELECT t.id FROM charity.volunteer t WHERE " + same + ")").erase("name = 'Erased'"));
    }
    @Bean NumberSeries charityGiftNumbers() { return new NumberSeries("GIFT", "Gifts"); }
    @Bean NumberSeries charityHelpNumbers() { return new NumberSeries("HLP", "Requests for help"); }
    @Bean NumberSeries charityGivenNumbers() { return new NumberSeries("HGV", "Help that was given"); }
    @Bean NumberSeries charityClaimNumbers() { return new NumberSeries("TBK", "Claims for tax on gifts"); }
    @Bean
    ModuleManifest charityManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(TAKE, "Write down gifts and count boxes", false, Staff.NOTHING), new Permission(MONEY, "Give gifts back, pay out help, move money between funds and claim tax", false, Staff.NOTHING), new Permission(DECIDE, "Decide about requests for help", false, Staff.NOTHING),
                new Permission(REPORTS, "See the reports about gifts and help", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings for charities", false, Staff.NOTHING)));
        for (var key : List.of(APPEAL, FUND, SHIFT)) for (var type : types) if (type.key().equals(key)) all.addAll(type.permissions());
        for (var key : List.of(GIFT, GIVER, PROMISE, FUNDRAISER, BOX, GRANT, CLAIM, HELP, GIVEN, VOLUNTEER, SIGNUP)) for (var type : types) if (type.key().equals(key)) for (var p : type.permissions()) all.add(p.forStaff(Staff.NOTHING));
        return new ModuleManifest("charity", "Charity", BASIS, all);
    }

    // ---- asking for gifts

    @Bean
    RecordType charityFund(Funds rules) {
        return RecordType.forSetUp(FUND, "Fund", "Funds", "charity.fund", "name", text("name", "Name").asRequired().searchable(), yes("restricted", "Only for its purpose. We never spend more than it has"), text("purpose", "Purpose"), money("opening", "Money in it before we used this app").asRequired().startingWith("0").hiddenInList(),
                Field.link("costCentreId", "Cost centre. Left empty, a new one", Accounting.COST_CENTRE).hiddenInList(), yes("usual", "For gifts without a purpose").asReadOnly().hiddenInList(), note()).sortedBy("name").beforeSave(rules::check).beforeArchive(rules::archive);
    }
    @Bean
    RecordType charityAppeal(DSLContext db, Access access, ObjectProvider<Records> records) {
        Consumer<Draft> check = d -> {
            if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before it starts.");
            if ((d.number("matchPercent") == null) != (d.text("matchedBy") == null)) d.problem(d.text("matchedBy") == null ? "matchedBy" : "matchPercent", "Fill in both, who doubles the gifts and how much they add.");
            if (d.lines("amounts").size() > 6) d.problem("amounts", "Use up to six.");
        };
        return new RecordType(APPEAL, "Appeal", "Appeals", "charity.appeal", "name", text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "DRAFT", "Not open yet", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), fund(), money("goal", "Goal"), date("startsOn", "From"), date("endsOn", "Until"),
                text("short", "In one sentence").hiddenInList(), lng("about", "The story"), Field.of("picture", "Picture", Kind.FILE).hiddenInList(), Field.lines("amounts", "Amounts to choose from", "charity.appeal_amount", money("amount", "Amount").asRequired(), text("text", "What it does, such as Food for a week")),
                Field.lines("news", "News", "charity.appeal_news", date("date", "Day").asRequired().startingWith("TODAY"), text("title", "What happened").asRequired(), Field.of("text", "More about it", Kind.LONG_TEXT)), yes("listed", "Show it on our page. Otherwise only with its address").hiddenInList().startingWith("true"), yes("names", "Show who gave, except gifts without a name").hiddenInList().startingWith("true"),
                yes("peoplePages", "People can collect for it with a page of their own").hiddenInList(), text("matchedBy", "Somebody adds to each gift: who").hiddenInList(), Field.of("matchPercent", "They add, in %", Kind.DECIMAL).hiddenInList(), money("matchMost", "At most").hiddenInList(), lng("thanks", "Words in the thank you mail"), money("cost", "What the appeal costs us").hiddenInList(), note())
                .sortedBy("-createdAt").beforeSave(check).beforeArchive(r -> { if (r.is("state", "OPEN")) throw Problem.conflict("Close it first."); if (db.fetchOne("SELECT 1 FROM charity.promise WHERE appeal_id = ?::uuid AND state IN ('ACTIVE', 'PAUSED') LIMIT 1", r.id()) != null) throw Problem.conflict("Regular gifts still come for this appeal."); })
                .action(step(APPEAL, "open", "Open it", true, access, in("DRAFT", "CLOSED"), r -> records.getObject().set(APPEAL, r.id(), Map.of("state", "OPEN"), "opened"))).action(step(APPEAL, "close", "Close it", true, access, in("OPEN"), r -> records.getObject().set(APPEAL, r.id(), Map.of("state", "CLOSED"), "closed")));
    }
    @Bean
    RecordType charityFundraiser(Access access, ObjectProvider<Records> records, Letters letters) {
        return new RecordType(FUNDRAISER, "Page of somebody who collects", "Pages of people", "charity.fundraiser", "name", text("name", "Title, such as Mia runs 10 km").asRequired().searchable(), appeal().asRequired(), contact("Contact").asRequired(), text("person", "Name on the page").asRequired().searchable(), Field.choice("state", "State", "WAITING", "Waits for us", "OPEN", "Open", "CLOSED", "Closed").asReadOnly(), money("goal", "Goal"), lng("story", "Story"))
                .sortedBy("-createdAt").action(step(FUNDRAISER, "open", "Open it", true, access, in("WAITING", "CLOSED"), r -> { records.getObject().set(FUNDRAISER, r.id(), Map.of("state", "OPEN"), "opened"); letters.fundraiserOpen(r); })).action(step(FUNDRAISER, "close", "Close it", true, access, in("WAITING", "OPEN"), r -> records.getObject().set(FUNDRAISER, r.id(), Map.of("state", "CLOSED"), "closed")));
    }

    // ---- gifts

    @Bean
    RecordType charityGiver(DSLContext db, Access access, Letters letters) {
        Consumer<Draft> check = d -> {
            if (d.link("contactId") != null) {
                if (d.isNew() && db.fetchOne("SELECT 1 FROM charity.giver WHERE contact_id = ?::uuid AND archived_at IS NULL LIMIT 1", d.link("contactId")) != null) d.problem("contactId", "This giver is here already.");
                var name = db.fetchOne("SELECT name FROM contacts.contact WHERE id = ?::uuid", d.link("contactId"));
                if (name != null) d.set("name", name.get(0));
            }
            if (d.date("taxFrom") != null && d.date("taxUntil") != null && d.date("taxUntil").isBefore(d.date("taxFrom"))) d.problem("taxUntil", "This is before the first day.");
        };
        return new RecordType(GIVER, "Giver", "Givers", "charity.giver", "name", text("name", "Name").asReadOnly().searchable(), contact("Contact").asRequired().hiddenInList(), money("total", "Gave").asReadOnly(), whole("gifts", "Gifts").asReadOnly(), date("lastOn", "Last gift").asReadOnly(), date("firstOn", "First gift").asReadOnly().hiddenInList(), money("largest", "Largest gift").asReadOnly().hiddenInList(),
                Field.choice("thankBy", "We say thank you", "EMAIL", "By mail", "LETTER", "With a letter", "PHONE", "With a call", "NOTHING", "Not at all").asRequired().startingWith("EMAIL"), yes("anonymous", "Never show the name").hiddenInList(), yes("statement", "Gets a statement each year").hiddenInList().startingWith("true"), Field.of("address", "Address, for letters and the tax office", Kind.LONG_TEXT).hiddenInList(),
                date("taxFrom", "Declaration for the tax office, from").hiddenInList(), date("taxUntil", "Declaration until").hiddenInList(), text("source", "How they found us").hiddenInList(), note())
                .sortedBy("-lastOn").beforeSave(check).beforeArchive(r -> { if (db.fetchOne("SELECT 1 FROM charity.promise WHERE contact_id = ?::uuid AND state IN ('ACTIVE', 'PAUSED') LIMIT 1", r.link("contactId")) != null) throw Problem.conflict("This giver has a regular gift."); })
                .action(step(GIVER, "send", "Send the address of their page", true, access, r -> !r.is("thankBy", "NOTHING"), letters::giverPage));
    }
    @Bean
    RecordType charityGift(Gifts gifts, Access access, Letters letters, Company.Current companies, ObjectProvider<Records> records) {
        return new RecordType(GIFT, "Gift", "Gifts", "charity.gift", "number", text("number", "Number").asReadOnly().searchable(), date("date", "Day").asReadOnly(), text("name", "From").asReadOnly().searchable(), money("amount", "Amount").asReadOnly(), Field.choice("state", "State", "EXPECTED", "Expected", "RECEIVED", "Received", "RETURNED", "Given back", "CANCELLED", "Did not come").asReadOnly(),
                Field.choice("kind", "Kind", "MONEY", "Money", "GOODS", "Things").asReadOnly().hiddenInList(), text("what", "What was given").asReadOnly().hiddenInList(), Field.link("fundId", "Fund", FUND).asReadOnly(), appeal().asReadOnly(), Field.choice("channel", "Came", CHANNELS).asReadOnly().hiddenInList(), contact("Contact").asReadOnly().hiddenInList(),
                Field.link("fundraiserId", "Page of", FUNDRAISER).asReadOnly().hiddenInList(), Field.link("promiseId", "Regular gift", PROMISE).asReadOnly().hiddenInList(), Field.link("grantId", "Grant", GRANT).asReadOnly().hiddenInList(), Field.link("boxId", "Box", BOX).asReadOnly().hiddenInList(), Field.link("claimId", "Tax claim", CLAIM).asReadOnly().hiddenInList(),
                yes("anonymous", "Do not show the name").hiddenInList(), text("inMemory", "In memory or honour of").hiddenInList(), Field.of("message", "Message", Kind.LONG_TEXT).hiddenInList(), yes("tax", "Tax can be claimed").asReadOnly().hiddenInList(), date("dueOn", "Expected on").asReadOnly().hiddenInList(), date("thankedOn", "Thanked on").asReadOnly().hiddenInList(),
                text("method", "Paid by").asReadOnly().hiddenInList(), text("reference", "Reference").asReadOnly().hiddenInList().searchable(), Field.link("receiptId", "Receipt", Accounting.RECEIPT).asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(), text("trouble", "Look at this").asReadOnly().hiddenInList(), note())
                .sortedBy("-number").createdBySystem().beforeArchive(r -> { if (!r.is("state", "CANCELLED")) never(r); })
                .action(step(GIFT, "thanked", "We said thank you", false, access, r -> r.is("state", "RECEIVED") && r.get("thankedOn") == null, r -> records.getObject().set(GIFT, r.id(), Map.of("thankedOn", companies.get().today()), "said thank you")))
                .action(step(GIFT, "send", "Send the receipt again", false, access, in("RECEIVED"), r -> letters.thanks(r, gifts.giver(r.link("contactId")), true)))
                .action(new Action("cancel", "It does not come", TAKE, true, in("EXPECTED"), r -> gifts.cancel(r, "does not come")));
    }
    @Bean
    RecordType charityPromise(Promises promises, Access access) {
        return new RecordType(PROMISE, "Regular gift", "Regular gifts", "charity.promise", "name", text("name", "From").asReadOnly().searchable(), contact("Contact").asReadOnly().hiddenInList(), money("amount", "Amount").asReadOnly(), Field.choice("every", "How often", EVERY).asReadOnly(), Field.choice("payBy", "Paid", "CARD", "From a card", "BANK", "By their bank").asReadOnly(),
                Field.choice("state", "State", "NEW", "Not paid yet", "ACTIVE", "Running", "PAUSED", "Paused", "ENDED", "Ended").asReadOnly(), date("nextOn", "Next one").asReadOnly(), date("startsOn", "Since").asReadOnly().hiddenInList(), date("untilOn", "Until").asReadOnly().hiddenInList(), whole("day", "Day of the month").asReadOnly().hiddenInList(), Field.link("fundId", "Fund", FUND).hiddenInList(), appeal().hiddenInList(),
                yes("tax", "Tax can be claimed").asReadOnly().hiddenInList(), text("payRef", "Card at the payment service").asReadOnly().hiddenInList(), text("trouble", "Look at this").asReadOnly().hiddenInList(), note())
                .sortedBy("name").createdBySystem().beforeArchive(r -> { if (!r.is("state", "ENDED")) throw Problem.conflict("End it first."); })
                .action(step(PROMISE, "pause", "Pause", true, access, in("ACTIVE"), r -> promises.pause(r, "paused"))).action(step(PROMISE, "resume", "Go on", true, access, in("PAUSED"), r -> promises.resume(r, "goes on"))).action(step(PROMISE, "end", "End it", true, access, in("NEW", "ACTIVE", "PAUSED"), r -> promises.end(r, "ended")));
    }
    @Bean
    RecordType charityBox(Access access, Company.Current companies, ObjectProvider<Records> records) {
        return new RecordType(BOX, "Collection box", "Collection boxes", "charity.box", "name", text("name", "Number or name").asRequired().searchable(), text("place", "Where it stands").searchable(), contact("Who looks after it"), Field.choice("state", "State", "HOME", "With us", "OUT", "Out", "GONE", "Lost").asReadOnly(), date("outOn", "Out since").asReadOnly(), whole("days", "Empty it after days").asRequired().startingWith("30").hiddenInList(),
                date("countedOn", "Counted on").asReadOnly(), fund().hiddenInList(), appeal().hiddenInList(), note()).sortedBy("name")
                .action(step(BOX, "out", "Give it out", false, access, in("HOME", "GONE"), r -> records.getObject().set(BOX, r.id(), Map.of("state", "OUT", "outOn", companies.get().today()), "given out")))
                .action(step(BOX, "home", "Take it back", false, access, in("OUT", "GONE"), r -> records.getObject().set(BOX, r.id(), Map.of("state", "HOME"), "back with us"))).action(step(BOX, "gone", "It is lost", true, access, in("OUT", "HOME"), r -> records.getObject().set(BOX, r.id(), Map.of("state", "GONE"), "lost")));
    }
    @Bean
    RecordType charityGrant(Access access, ObjectProvider<Records> records, Company.Current companies) {
        Consumer<Draft> check = d -> {
            if (d.date("startsOn") != null && d.date("endsOn") != null && d.date("endsOn").isBefore(d.date("startsOn"))) d.problem("endsOn", "This is before it starts.");
            if (!d.isNew() && List.of("WON", "DONE").contains(d.text("state")) && d.number("amount") == null) d.problem("amount", "Write down how much we get.");
        };
        Consumer<Rec> won = r -> {
            if (r.number("amount") == null && r.number("asked") == null) throw Problem.conflict("Write down the amount first.");
            records.getObject().set(GRANT, r.id(), Map.of("state", "WON", "amount", r.number("amount") == null ? r.number("asked") : r.number("amount")), "we get it");
        };
        return new RecordType(GRANT, "Grant", "Grants", "charity.grant_won", "name", text("name", "Name").asRequired().searchable(), contact("Who gives it").asRequired(), Field.choice("state", "State", "IDEA", "Idea", "ASKED", "Asked", "WON", "We get it", "LOST", "Refused", "DONE", "Finished").asReadOnly(), money("asked", "We ask for"), money("amount", "We get"), date("askUntil", "Ask until"), date("answerOn", "Answer expected").hiddenInList(),
                date("startsOn", "From").hiddenInList(), date("endsOn", "Until").hiddenInList(), fund().hiddenInList(), text("link", "Address with the rules").hiddenInList(), lng("about", "What it is for"), Field.lines("tasks", "What we owe them, such as reports", "charity.grant_task", text("text", "What").asRequired(), date("dueOn", "Until").asRequired(), date("doneOn", "Done on")), note())
                .sortedBy("-createdAt").beforeSave(check).beforeArchive(r -> { if (r.is("state", "WON")) throw Problem.conflict("Finish it first."); })
                .action(step(GRANT, "ask", "We asked for it", false, access, in("IDEA"), r -> records.getObject().set(GRANT, r.id(), Map.of("state", "ASKED"), "asked"))).action(step(GRANT, "won", "We get it", true, access, in("IDEA", "ASKED", "LOST"), won))
                .action(step(GRANT, "lost", "Refused", true, access, in("ASKED"), r -> records.getObject().set(GRANT, r.id(), Map.of("state", "LOST"), "refused")))
                .action(step(GRANT, "done", "Finish it", true, access, in("WON"), r -> { if (r.lines("tasks").stream().anyMatch(t -> t.get("doneOn") == null)) throw Problem.conflict("Something we owe them is not done yet."); records.getObject().set(GRANT, r.id(), Map.of("state", "DONE"), "finished"); }));
    }
    @Bean
    RecordType charityClaim(Helping helping) {
        return new RecordType(CLAIM, "Tax claim", "Tax claims", "charity.claim", "number", text("number", "Number").asReadOnly().searchable(), date("fromOn", "From").asReadOnly(), date("toOn", "Until").asReadOnly(), whole("gifts", "Gifts").asReadOnly(), money("base", "Gifts together").asReadOnly(), Field.of("percent", "Added, in %", Kind.DECIMAL).asReadOnly().hiddenInList(), money("amount", "We claim").asReadOnly(),
                Field.choice("state", "State", "MADE", "Claimed", "PAID", "Paid", "CANCELLED", "Cancelled").asReadOnly(), date("paidOn", "Paid on").asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList(), note()).sortedBy("-number").createdBySystem().beforeArchive(r -> { if (!r.is("state", "CANCELLED")) never(r); })
                .action(new Action("cancel", "Cancel it", MONEY, true, in("MADE"), helping::claimCancel));
    }

    // ---- help

    @Bean
    RecordType charityHelp(Helping helping, Access access, ObjectProvider<Records> records) {
        return new RecordType(HELP, "Request for help", "Requests for help", "charity.help", "number", text("number", "Number").asReadOnly().searchable(), text("name", "Name").asRequired().searchable(), Field.choice("state", "State", "ASKED", "Waits for us", "AGREED", "We help", "REFUSED", "Refused", "DONE", "Finished").asReadOnly(), text("kind", "Kind, such as Food or Rent").searchable(), Field.of("needs", "What they need", Kind.LONG_TEXT).asRequired().hiddenInList(),
                money("asked", "They ask for"), money("amount", "We agreed to").asReadOnly(), email().hiddenInList(), phone().hiddenInList(), Field.of("address", "Address", Kind.LONG_TEXT).hiddenInList(), whole("people", "People in the household").hiddenInList(), contact("Contact").hiddenInList(), Field.link("fundId", "Fund", FUND).hiddenInList(), date("againOn", "Look at it again").hiddenInList(),
                Field.link("madeBy", "Written down by", Field.MEMBER).asReadOnly().hiddenInList(), Field.link("decidedBy", "Decided by", Field.MEMBER).asReadOnly().hiddenInList(), date("decidedOn", "Decided on").asReadOnly().hiddenInList(), text("reason", "What we told them").asReadOnly().hiddenInList(), note())
                .sortedBy("-number").beforeSave(helping::check).beforeArchive(r -> { if (!r.is("state", "REFUSED") && !r.is("state", "DONE")) throw Problem.conflict("Decide or finish it first."); })
                .action(step(HELP, "done", "Finish it", true, access, in("AGREED"), r -> records.getObject().set(HELP, r.id(), Map.of("state", "DONE"), "finished"))).action(step(HELP, "again", "Look at it again", true, access, in("REFUSED", "DONE"), r -> records.getObject().set(HELP, r.id(), Settings.with("state", "ASKED", "amount", null, "decidedBy", null, "decidedOn", null), "opened again")));
    }
    @Bean
    RecordType charityGiven(Helping helping) {
        return new RecordType(GIVEN, "Help given", "Help given", "charity.given", "number", text("number", "Number").asReadOnly().searchable(), text("name", "For").asReadOnly().searchable(), Field.link("helpId", "Request", HELP).asReadOnly(), date("date", "Day").asReadOnly(), Field.choice("kind", "Kind", "MONEY", "Money", "GOODS", "Things", "TIME", "Time and advice").asReadOnly(), text("what", "What").asReadOnly(), money("amount", "Worth").asReadOnly(),
                Field.link("fundId", "Fund", FUND).asReadOnly().hiddenInList(), Field.choice("state", "State", "GIVEN", "Given", "UNDONE", "Taken back").asReadOnly().hiddenInList(), Field.link("entryId", "Journal entry", Accounting.ENTRY).asReadOnly().hiddenInList()).sortedBy("-number").createdBySystem().beforeArchive(CharityTypes::never)
                .action(new Action("undo", "Take it back", MONEY, true, in("GIVEN"), helping::undo));
    }

    // ---- volunteers

    @Bean
    RecordType charityVolunteer(People people, Access access, Letters letters) {
        return new RecordType(VOLUNTEER, "Volunteer", "Volunteers", "charity.volunteer", "name", text("name", "Name").asRequired().searchable(), email(), phone(), Field.choice("state", "State", "WAITING", "Waits for us", "ACTIVE", "Helps", "ENDED", "Stopped").asReadOnly(), Field.of("skills", "Can do", Kind.TAGS), text("days", "Has time").hiddenInList(), date("checkedUntil", "Background check valid until").hiddenInList(), date("agreedOn", "Agreed to our rules on").hiddenInList(),
                text("emergency", "Whom to call in an emergency").hiddenInList(), contact("Contact").hiddenInList(), Field.of("hours", "Hours", Kind.DECIMAL).asReadOnly(), date("lastOn", "Helped last").asReadOnly().hiddenInList(), note())
                .sortedBy("name").beforeSave(people::check).beforeArchive(r -> { if (!r.is("state", "ENDED")) throw Problem.conflict("Write down that they stopped first."); })
                .action(step(VOLUNTEER, "accept", "They can help", true, access, in("WAITING", "ENDED"), people::activate)).action(step(VOLUNTEER, "stop", "They stopped", true, access, in("WAITING", "ACTIVE"), people::stop)).action(step(VOLUNTEER, "send", "Send the address of their page", true, access, r -> r.is("state", "ACTIVE") && r.text("email") != null, r -> letters.volunteerPage(r.id())));
    }
    @Bean
    RecordType charityShift(People people, Access access) {
        return new RecordType(SHIFT, "Time to help", "Times to help", "charity.shift", "name", text("name", "What").asRequired().searchable(), Field.choice("state", "State", "OPEN", "Takes place", "CANCELLED", "Called off").asReadOnly(), Field.of("startsAt", "From", Kind.MOMENT).asRequired(), Field.of("endsAt", "Until", Kind.MOMENT).asRequired(), text("place", "Where"), whole("needed", "People needed").asRequired().startingWith("1"), whole("coming", "Come").asReadOnly(),
                lng("about", "What to know"), text("skill", "Needs somebody who can").hiddenInList(), yes("onlyChecked", "Only with a valid background check").hiddenInList(), yes("listed", "Volunteers can take it themselves").hiddenInList().startingWith("true"), note())
                .sortedBy("-startsAt").beforeSave(people::checkShift).afterSave(people::shiftSaved).beforeArchive(r -> { if (r.is("state", "OPEN") && (Integer) r.get("coming") > 0 && People.at(r, "startsAt").isAfter(java.time.OffsetDateTime.now())) throw Problem.conflict("Call it off first, so everybody hears of it."); })
                .lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This was called off.") : Optional.empty()).action(step(SHIFT, "callOff", "Call it off", true, access, in("OPEN"), people::callOff));
    }
    @Bean
    RecordType charitySignup() {
        return new RecordType(SIGNUP, "Volunteer at a time", "Who helped when", "charity.signup", "name", text("name", "Name").asReadOnly().searchable(), Field.link("shiftId", "Time", SHIFT).asReadOnly(), Field.link("volunteerId", "Volunteer", VOLUNTEER).asReadOnly(), Field.choice("state", "State", "COMING", "Comes", "CAME", "Came", "MISSED", "Did not come", "CANCELLED", "Cancelled").asReadOnly(), Field.of("hours", "Hours", Kind.DECIMAL).asReadOnly()).sortedBy("-createdAt").createdBySystem().beforeArchive(CharityTypes::never);
    }
}
