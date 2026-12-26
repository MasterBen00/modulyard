package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Invented requests of the last weeks. Nothing here sends an email. */
@Component
class SampleHelpdesk implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Settings settings;
    private final Company.Current companies;

    SampleHelpdesk(Records records, DSLContext db, Settings settings, Company.Current companies) {
        this.records = records;
        this.db = db;
        this.settings = settings;
        this.companies = companies;
    }

    @Override public int order() { return 80; }

    private UUID contact(String name) { return db.fetchSingle("SELECT id FROM contacts.contact WHERE name = ? ORDER BY id LIMIT 1", name).get(0, UUID.class); }

    private void message(UUID ticket, String kind, String name, String text, OffsetDateTime at) {
        var me = kind.equals("CUSTOMER") ? null : Actor.current().userId();
        db.execute("INSERT INTO helpdesk.message (company_id, ticket_id, kind, author_id, author_name, text, sent_to, created_at) VALUES (?::uuid, ?::uuid, ?, ?::uuid, coalesce((SELECT name FROM platform.app_user WHERE id = ?::uuid), ?), ?, CASE WHEN ? = 'REPLY' THEN (SELECT requester_email FROM helpdesk.ticket WHERE id = ?::uuid) END, ?::timestamptz)",
                Actor.current().requireCompany(), ticket, kind, me, me, name, text, kind, ticket, at);
    }

    /** A finished ticket from the past, with clocks that ran for the given minutes. */
    private UUID past(int daysAgo, String source, String subject, String text, UUID contact, UUID queue, String priority, String kind, int firstMinutes, int solvedMinutes, String answer, Integer score, String comment) {
        var id = records.make(TICKET, new HashMap<>(Map.of("subject", subject, "description", text, "contactId", contact, "queueId", queue, "priority", priority, "kind", kind, "source", source)));
        var start = workday(daysAgo);
        var replied = start.plusMinutes(firstMinutes);
        var solved = start.plusMinutes(solvedMinutes);
        records.set(TICKET, id, Map.of("firstReplyAt", replied, "solvedAt", solved, "state", "WAITING"), "answered");
        records.set(TICKET, id, Map.of("state", "OPEN"), "changed");
        db.execute("UPDATE helpdesk.message SET created_at = ?::timestamptz WHERE ticket_id = ?::uuid", start, id);
        message(id, "REPLY", null, answer, replied);
        db.execute("DELETE FROM helpdesk.target_pause WHERE ticket_id = ?::uuid", id);
        // Short enough to stay inside one working day, so the used time is simply the difference.
        db.execute("UPDATE helpdesk.target_clock SET started_at = ?::timestamptz, due_at = ?::timestamptz + make_interval(mins => target_minutes), warn_at = ?::timestamptz, escalate_at = ?::timestamptz, stopped_at = CASE kind WHEN 'SOLUTION' THEN ?::timestamptz ELSE ?::timestamptz END, used_minutes = CASE kind WHEN 'SOLUTION' THEN ? ELSE ? END, met = CASE kind WHEN 'SOLUTION' THEN ? ELSE ? END <= target_minutes WHERE ticket_id = ?::uuid",
                start, start, start, start, solved, replied, solvedMinutes, firstMinutes, solvedMinutes, firstMinutes, id);
        db.execute("UPDATE helpdesk.ticket SET state = 'SOLVED', solved_at = ?::timestamptz, created_at = ?::timestamptz, due_at = NULL WHERE id = ?::uuid", solved, start, id);
        db.execute("INSERT INTO helpdesk.survey (company_id, name, ticket_id, contact_id, owner_id, asked_at, answered_at, score, comment) SELECT company_id, number || ': ' || subject, id, contact_id, assignee_id, ?::timestamptz, ?::timestamptz, ?, ? FROM helpdesk.ticket WHERE id = ?::uuid",
                solved, score == null ? null : solved.plusHours(3), score, comment, id);
        return id;
    }

    /** Ten in the morning on a working day about this long ago. */
    private OffsetDateTime workday(int daysAgo) {
        var day = companies.get().today().minusDays(daysAgo);
        while (List.of("FRIDAY", "SATURDAY", "SUNDAY").contains(day.getDayOfWeek().name())) day = day.minusDays(1);
        return day.atTime(10, 0).atZone(companies.get().timeZone()).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM helpdesk.queue LIMIT 1") != null) return;
        boolean wholesale = company.startsWith("Harbour");
        settings.start();
        var support = settings.get().queueId();
        var year = companies.get().today().getYear();
        var hours = db.fetchSingle("SELECT id FROM helpdesk.working_hours LIMIT 1").get(0, UUID.class);
        records.change(WORKING_HOURS, hours, 1, Map.of("holidays", wholesale
                ? List.of(Map.of("date", year + "-12-16", "title", "Victory Day"), Map.of("date", (year + 1) + "-03-26", "title", "Independence Day"))
                : List.of(Map.of("date", year + "-12-25", "title", "Christmas Day"), Map.of("date", (year + 1) + "-01-01", "title", "New Year's Day"))));
        var target = db.fetchSingle("SELECT service_target_id, team_id FROM helpdesk.queue WHERE id = ?::uuid", support);
        var billing = records.create(QUEUE, Map.of("name", "Bills and payments", "teamId", target.get(1), "assignBy", "WORKLOAD", "serviceTargetId", target.get(0), "inForm", true));
        records.create(QUEUE, Map.of("name", "Computers and office", "teamId", target.get(1), "assignBy", "WORKLOAD", "serviceTargetId", target.get(0), "forStaff", true));
        records.create(ARTICLE, Map.of("title", "How to join the office network", "topic", "Computers", "state", "STAFF", "body", "Choose the network \"Office\" and use the password on the card at the front desk. If it does not work, ask Computers and office."));
        settings.save(new Settings.All(wholesale ? "help@harbour.example.test" : "help@bright.example.test", support, null, true, true, true, true, 75, 90, true, true));

        records.create(SAVED_REPLY, Map.of("name", "We are looking into it", "text", "Hello {first name},\n\nThank you for telling us. We are looking into it and will write again today.\n\n{me}\n{company}"));
        records.create(SAVED_REPLY, Map.of("name", "Ask for the invoice number", "queueId", billing, "text", "Hello {first name},\n\nWhich invoice is this about? The number is at the top, such as INV-" + year + "-0001.\n\n{me}\n{company}"));
        records.create(ARTICLE, Map.of("title", "How to report damaged goods", "topic", "Deliveries", "state", "PUBLIC", "body", "Tell us within three days.\n\n1. Keep the goods and the packaging.\n2. Send us a request with the delivery number and how many are damaged.\n3. We will collect them and send new ones, or give the money back."));
        records.create(ARTICLE, Map.of("title", "When will I get my invoice?", "topic", "Bills", "state", "PUBLIC", "body", "We send it by email on the day the goods leave us. Look in your spam folder first.\n\nIf it is not there after two days, send us a request and choose \"Bills and payments\"."));
        records.create(ARTICLE, Map.of("title", "Refunds above the usual limit", "topic", "Bills", "state", "DRAFT", "body", "Not finished yet."));

        var first = contact(wholesale ? "Karim Traders" : "Oak and Ash Cafe");
        var second = contact(wholesale ? "Meghna Stores" : "Northside Gym");
        var buyer = contact(wholesale ? "Nadia Karim" : "Alex Turner");
        past(40, "EMAIL", "Two cartons were wet", "Two cartons in the last delivery were wet. What should we do?", first, support, "HIGH", "PROBLEM", 45, 300, "Sorry about that. We will collect them tomorrow and bring two new ones.", 5, "Very quick, thank you.");
        past(26, "FORM", "Copy of an invoice", "Please send last month's invoice again.", second, billing, "NORMAL", "REQUEST", 90, 95, "Here it is again. Tell me if anything else is missing.", 4, null);
        past(12, "EMAIL", "Wrong price on the bill", "The bill has the old price.", first, billing, "URGENT", "COMPLAINT", 130, 390, "You are right. We made a credit for the difference.", 2, "It took most of a day.");
        past(6, "MANUAL", "Change of address", "They called: the shop moved to 14 Market Road.", second, support, "LOW", "REQUEST", 20, 25, "The new address is saved. Thank you for calling.", null, null);

        var now = OffsetDateTime.now();
        var late = records.make(TICKET, Map.of("subject", wholesale ? "Biscuits are missing from the delivery" : "Posters came in the wrong size", "description", wholesale ? "We ordered 400 packs and got 380. Can you send the rest this week?" : "We asked for A2 and got A3. The opening is on Saturday!", "contactId", buyer, "queueId", support, "priority", "HIGH", "kind", "PROBLEM", "source", "EMAIL", "tags", List.of("delivery")));
        message(late, "NOTE", null, wholesale ? "The driver says all cartons were on the truck. Check with the store before we promise anything." : "The order says A2, so this is our mistake. Ask the printer if Friday is possible before we promise anything.", now.plusSeconds(1));
        var waiting = records.make(TICKET, Map.of("subject", "Can we pay in two parts?", "description", "Is it possible to pay half now and half next month?", "contactId", first, "queueId", billing, "source", "FORM", "kind", "QUESTION"));
        message(waiting, "REPLY", null, "Yes, that is fine. Which invoice is it about?", now.plusSeconds(2));
        records.set(TICKET, waiting, Map.of("state", "WAITING", "firstReplyAt", now.plusSeconds(2)), "answered");
        records.make(TICKET, Map.of("subject", "Do you deliver on holidays?", "description", "We need something on the day before New Year.", "contactId", second, "queueId", support, "source", "FORM", "kind", "QUESTION", "priority", "LOW"));
    }
}
