package com.modulyard.law.internal;

import static com.modulyard.law.Law.*;
import static com.modulyard.law.internal.Access.values;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

@Component
class SampleLaw implements SampleData.Part {
    private final DSLContext db;
    private final Company.Current companies;
    private final Records records;
    private final Settings settings;
    private final Matters matters;
    private final Diary diary;
    private final Work work;
    private final Bills bills;
    private final Trust trust;
    private final Documents documents;
    private final SampleData.People people;

    SampleLaw(DSLContext db, Company.Current companies, Records records, Settings settings, Matters matters, Diary diary, Work work, Bills bills,
              Trust trust, Documents documents, SampleData.People people) {
        this.db = db; this.companies = companies; this.records = records; this.settings = settings; this.matters = matters; this.diary = diary;
        this.work = work; this.bills = bills; this.trust = trust; this.documents = documents; this.people = people;
    }

    @Override public int order() { return 110; }

    @Override public void load(String company) {
        if (!"Bright Studio".equals(company) || db.fetchOne("SELECT 1 FROM law.matter LIMIT 1") != null || db.fetchOne("SELECT 1 FROM accounting.settings LIMIT 1") == null) return;
        var today = companies.get().today();
        var lawyer = people.colleague("Nadia Rahman");
        settings.save(new Settings.Values(6, n("1800"), List.of(1, 2, 3, 4, 7), List.of(today.plusDays(24))));
        settings.goal(new Settings.Goal(lawyer, 1500));
        settings.goal(new Settings.Goal(Access.person(), 1200));
        settings.rate(new Settings.Rate(n("2200"), null, null, "Property"));
        var rules = records.create(RULE, values("name", "Response after service", "days", 14, "working", false, "warningDays", 3, "critical", true));
        var template = records.create(TEMPLATE, values("name", "Engagement letter", "body", """
                Dear {{client}},

                We will advise you on {{matter}}, reference {{number}}. Please confirm that you would like us to start work.
                We will tell you before we do any work outside the agreed scope. Contact us if you have questions about the fees.

                {{office}}
                {{date}}
                """));
        var lease = matter("Renewal of the riverside studio lease", "Riverside Design Collective", "Property", "HOURLY", null, false);
        var invoice = matter("Unpaid delivery under the May supply agreement", "Shapla Office Supplies", "Commercial", "CAPPED", n("25000"), false);
        var probate = matter("Estate papers for the Alam family", "Mariam Alam", "Probate", "FIXED", n("21000"), true);
        var closed = matter("Update to the office sharing agreement", "Moss Street Design", "Commercial", "FIXED", n("9000"), false);
        matter("Advice on studio ownership changes", "Cedar Street Arts", "Commercial", "HOURLY", null, false);
        for (var id : List.of(lease, invoice, probate, closed)) matters.move(id, new Matters.Move("OPEN", null));
        matters.team(probate, new Matters.Team(lawyer, List.of(Access.person()), true));
        matters.move(invoice, new Matters.Move("WAITING", null));
        matters.move(closed, new Matters.Move("CLOSED", today.plusYears(6)));

        matters.addParty(lease, new Matters.Party("OTHER_SIDE", null, "Riverside Property Partnership", List.of("River House Estates"), "office@riverhouse.example", null));
        matters.addParty(invoice, new Matters.Party("WITNESS", null, "Sadia Haque", List.of(), null, null));
        diary.add(lease, new Diary.DateForm("DEADLINE", "Send response to the landlord", null, null, null, null, null, rules, today.minusDays(10), null, false, false));
        diary.add(invoice, new Diary.DateForm("HEARING", "Directions hearing", today.plusDays(2), LocalTime.of(10, 30), "District Court", "Room 4", "Nadia Rahman and Sadia Haque", null, null, 2, false, true));
        diary.add(probate, new Diary.DateForm("DEADLINE", "Check estate inventory", today.plusDays(7), null, null, null, null, null, null, 3, false, false));
        work.add(lease, "TIME", new Work.Entry(UUID.randomUUID(), today.minusDays(1), "Reviewed the draft lease and made a list of changes", 43, null, null));
        work.add(invoice, "TIME", new Work.Entry(UUID.randomUUID(), today.minusDays(3), "Checked delivery notes and wrote to the supplier", 76, null, null));
        work.add(probate, "TIME", new Work.Entry(UUID.randomUUID(), today, "Reviewed the list of estate assets", 52, null, null));
        var bill = bills.draft(invoice, new Bills.DraftBill(UUID.randomUUID(), null, n("-120"), "Agreed courtesy reduction"));
        bills.issue(invoice, bill);
        trust.request(lease, new Trust.Move(UUID.randomUUID(), "RECEIPT", n("35000"), "Client money held towards lease costs", null, null));
        trust.request(lease, new Trust.Move(UUID.randomUUID(), "PAYMENT", n("5000"), "Court filing fee to be checked", null, null));
        trust.request(probate, new Trust.Move(UUID.randomUUID(), "RECEIPT", n("15000"), "Estate filing costs held in advance", null, null));
        documents.write(lease, new Documents.Write(template, "Lease advice engagement", true, false));
        documents.write(invoice, new Documents.Write(template, "Supply agreement letter", false, true));
    }

    private UUID matter(String name, String client, String field, String arrangement, BigDecimal fee, boolean confidential) {
        var contact = records.create(Contacts.CONTACT, values("name", client, "kind", "ORGANISATION", "customer", true, "email", client.toLowerCase().replace(" ", ".") + "@example.com"));
        return records.create(MATTER, values("name", name, "clientId", contact, "field", field, "arrangement", arrangement, "fee", fee, "confidential", confidential,
                "scopeChecked", true, "identityChecked", true, "termsChecked", true));
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }
}
