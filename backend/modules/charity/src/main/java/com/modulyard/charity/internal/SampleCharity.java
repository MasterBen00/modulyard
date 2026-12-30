package com.modulyard.charity.internal;

import static com.modulyard.charity.Charity.*;
import static com.modulyard.charity.internal.Settings.with;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A food bank with two appeals, givers, a grant, people who need help and volunteers. All of them are invented. */
@Component
class SampleCharity implements SampleData.Part {

    private static final String[] PEOPLE = {"Nora Lind", "Samir Khan", "Elena Costa", "Hugo Martin", "Aisha Bello", "Paul Weber", "Rosa Diaz", "Ken Mori"};

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Gifts gifts;
    private final Promises promises;
    private final Helping helping;
    private final People people;
    private final Visitors visitors;

    SampleCharity(Records records, DSLContext db, Company.Current companies, Settings settings, Gifts gifts, Promises promises, Helping helping, People people, Visitors visitors) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.gifts = gifts;
        this.promises = promises;
        this.helping = helping;
        this.people = people;
        this.visitors = visitors;
    }

    @Override public int order() { return 107; }

    private static BigDecimal n(String amount) { return new BigDecimal(amount); }
    private OffsetDateTime at(LocalDate day, int hour) { return day.atTime(hour, 0).atZone(companies.get().timeZone()).toOffsetDateTime(); }
    private UUID person(int i) { return visitors.customer(PEOPLE[i], PEOPLE[i].toLowerCase().replace(' ', '.') + "@example.com", null, "gave something"); }
    private void gave(UUID bank, int who, String amount, int ago, UUID appeal, UUID page, String message, boolean anonymous) {
        var day = companies.get().today().minusDays(ago);
        gifts.receive(gifts.expect(new Gifts.New(person(who), "MONEY", n(amount), null, "ONLINE", null, appeal, page, null, null, null, anonymous, null, message, false, day, true, null, null)), new Gifts.Paid(bank, "CARD", null, day));
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM charity.appeal LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        var bank = db.fetchSingle("SELECT id FROM accounting.account WHERE kind = 'BANK' AND currency IS NULL AND archived_at IS NULL ORDER BY code LIMIT 1").get(0, UUID.class);
        settings.save(new Settings.Values(true, "Riverside Food Bank. Nobody here should go to bed hungry.", "Please send it to Example Bank, account 12 34 56.", List.of(10, 25, 50, 100), bank, "Because of you, a family in our town has enough on the table this week.", n("250"), true, n("25"), "I pay tax here, and I agree that you claim it back on my gifts.", false, true, true, null));
        var kitchen = records.create(FUND, with("name", "New kitchen", "restricted", true, "purpose", "Only for building the kitchen", "opening", BigDecimal.ZERO));
        var winter = records.create(FUND, with("name", "Winter help", "restricted", true, "purpose", "Heating and warm clothes", "opening", n("400")));

        var build = records.create(APPEAL, with("name", "A kitchen for everybody", "fundId", kitchen, "goal", n("8000"), "startsOn", today.minusDays(40), "endsOn", today.plusDays(50), "short", "We cook 60 warm meals a day on two camping stoves. Help us build a real kitchen.",
                "about", "Every day at noon, people sit down together in our hall. Some have no kitchen, some have nobody to eat with.\n\nOur two small stoves are old. With a real kitchen we can cook twice as many meals, and teach others how to cook cheaply and well.", "listed", true, "names", true, "peoplePages", true,
                "matchedBy", "Riverside Savings Bank", "matchPercent", n("100"), "matchMost", n("2000"), "amounts", List.of(with("amount", n("15"), "text", "Ten warm meals"), with("amount", n("40"), "text", "A big pot"), with("amount", n("120"), "text", "One metre of worktop")),
                "news", List.of(with("date", today.minusDays(30), "title", "The plans are ready", "text", "The town said yes."), with("date", today.minusDays(6), "title", "The old floor is out", "text", "Twelve volunteers did it in one day."))));
        records.act(APPEAL, build, "open");
        var cold = records.create(APPEAL, with("name", "Warm through the winter", "fundId", winter, "goal", n("3000"), "short", "Blankets, coats and help with the heating bill.", "about", "Many families choose between eating and heating. Nobody should have to.", "listed", true, "names", true));
        records.act(APPEAL, cold, "open");
        var run = records.create(FUNDRAISER, with("name", "Hugo runs 21 km", "appealId", build, "contactId", person(3), "person", PEOPLE[3], "goal", n("500"), "story", "My first half marathon. Every kilometre pays for a shelf."));
        records.act(FUNDRAISER, run, "open");
        records.create(FUNDRAISER, with("name", "Cakes for the kitchen", "appealId", build, "contactId", person(6), "person", PEOPLE[6], "goal", n("200"), "story", "I sell cakes at our school."));

        gave(bank, 0, "120", 34, build, null, "Good luck with the kitchen!", false);
        gave(bank, 1, "40", 21, build, null, null, false);
        gave(bank, 4, "300", 12, build, null, "For my grandmother, who fed everybody.", false);
        gave(bank, 5, "60", 9, build, run, "Run, Hugo!", false);
        gave(bank, 2, "25", 5, build, run, null, true);
        gave(bank, 7, "50", 400, null, null, null, false);
        gave(bank, 2, "80", 3, cold, null, "Stay warm.", false);
        gifts.expect(new Gifts.New(person(6), "GOODS", n("90"), "Thirty tins of soup and a sack of rice", "DESK", null, null, null, null, null, null, false, null, null, false, today.minusDays(2), false, null, null));
        gifts.expect(new Gifts.New(person(7), "MONEY", n("75"), null, "DESK", null, cold, null, null, null, null, false, null, null, false, today.minusDays(16), true, "Promised on the phone", null));
        gifts.set(GIVER, gifts.giver(person(0)).id(), with("taxFrom", today.minusYears(1), "address", "7 Station Road, Riverside"), "agreed to the declaration for the tax office");
        promises.start(new Promises.Start(person(1), n("20"), "MONTH", "BANK", today.plusDays(4), null, null, null, false, null), "ACTIVE");
        promises.start(new Promises.Start(person(4), n("150"), "YEAR", "BANK", today.plusDays(60), null, null, build, false, null), "ACTIVE");

        var trust = records.make(com.modulyard.contacts.Contacts.CONTACT, with("name", "Harbour Trust", "kind", "ORGANISATION", "customer", true));
        var grant = records.create(GRANT, with("name", "Kitchen equipment", "contactId", trust, "asked", n("5000"), "amount", n("4000"), "fundId", kitchen, "startsOn", today.minusDays(20), "endsOn", today.plusDays(340), "about", "Oven, fridge and extraction", "tasks", List.of(with("text", "First report with pictures", "dueOn", today.plusDays(10)), with("text", "Final report", "dueOn", today.plusDays(350)))));
        records.act(GRANT, grant, "won");
        gifts.receive(gifts.expect(new Gifts.New(trust, "MONEY", n("2000"), null, "GRANT", null, null, null, null, grant, null, false, null, null, false, today.minusDays(18), false, null, null)), new Gifts.Paid(bank, "BANK", "HT-118", today.minusDays(18)));
        records.create(GRANT, with("name", "Cooking lessons", "contactId", trust, "asked", n("1800"), "askUntil", today.plusDays(9), "about", "Ten evenings for young people"));
        for (var b : List.of("Bakery on the corner", "Town library")) records.act(BOX, records.create(BOX, with("name", b.equals("Town library") ? "Box 2" : "Box 1", "place", b, "days", 30)), "out");

        var rent = records.create(HELP, with("name", "Maria Santos", "kind", "Heating", "needs", "The heating bill is due and she lost her job last month. Two small children.", "asked", n("180"), "people", 3, "phone", "555 0147", "fundId", winter));
        helping.decide(records.get(HELP, rent), true, n("150"), winter, null, false);
        helping.give(records.get(HELP, rent), new Helping.Give("MONEY", "Part of the heating bill, paid to the gas company", n("100"), winter, bank, today.minusDays(1), null));
        records.create(HELP, with("name", "Ivan Petrov", "kind", "Food", "needs", "A food parcel each week until his pension starts in two months.", "people", 1));

        var mia = records.create(VOLUNTEER, with("name", "Mia Olsen", "email", "mia.olsen@example.com", "phone", "555 0101", "skills", List.of("Cooking", "Driving"), "days", "Weekends", "checkedUntil", today.plusDays(300)));
        var leo = records.create(VOLUNTEER, with("name", "Leo Grant", "email", "leo.grant@example.com", "skills", List.of("Cooking"), "checkedUntil", today.plusDays(20)));
        for (var v : List.of(mia, leo)) people.activate(records.get(VOLUNTEER, v));
        records.create(VOLUNTEER, with("name", "Zoe Adams", "email", "zoe.adams@example.com", "days", "Monday evenings", "skills", List.of("Accounts")));
        var past = records.create(SHIFT, with("name", "Cook lunch", "startsAt", at(today.minusDays(3), 10), "endsAt", at(today.minusDays(3), 14), "place", "Hall kitchen", "needed", 3, "skill", "Cooking", "listed", true));
        for (var v : List.of(mia, leo)) people.join(people.shift(past), v, true);
        for (var s : db.fetch("SELECT id FROM charity.signup WHERE shift_id = ?::uuid ORDER BY name", past).getValues(0, UUID.class)) people.came(people.shift(past), s, true, null);
        var next = records.create(SHIFT, with("name", "Cook lunch", "startsAt", at(today.plusDays(2), 10), "endsAt", at(today.plusDays(2), 14), "place", "Hall kitchen", "needed", 3, "skill", "Cooking", "listed", true, "about", "Please come with your hair tied back. Aprons are here."));
        people.join(people.shift(next), mia, true);
        records.create(SHIFT, with("name", "Homework club", "startsAt", at(today.plusDays(5), 16), "endsAt", at(today.plusDays(5), 18), "place", "Library", "needed", 2, "onlyChecked", true, "listed", true, "about", "Help children between 8 and 12."));
    }
}
