package com.modulyard.helpdesk.internal;

import static com.modulyard.helpdesk.Helpdesk.*;
import static com.modulyard.platform.reports.Report.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** One cause behind many tickets: everybody hears the same news, and all are solved at once. Also checks of answers, and senders nobody wants to hear from. */
@Component
class Problems {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Tickets tickets;
    private final Outgoing outgoing;
    private final Company.Current companies;

    Problems(DSLContext db, ObjectProvider<Records> records, Tickets tickets, Outgoing outgoing, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.tickets = tickets;
        this.outgoing = outgoing;
        this.companies = companies;
    }

    /** The tickets that are not finished, always in the same order, so two people never wait for each other. */
    private List<UUID> waiting(Rec problem) {
        var open = db.fetch("SELECT t.id FROM helpdesk.problem_ticket p JOIN helpdesk.ticket t ON t.id = p.ticket_id WHERE p.parent_id = ?::uuid AND t.state IN ('NEW', 'OPEN', 'WAITING') AND t.archived_at IS NULL ORDER BY t.id", problem.id()).getValues(0, UUID.class);
        if (open.size() > 500) throw Problem.conflict("At most 500 customers can be told at once.");
        return open;
    }

    private String news(Rec problem) {
        if (problem.get("news") == null) throw Problem.conflict("Write the news for the customers first.");
        return problem.text("news");
    }

    void tell(Rec problem) {
        var text = news(problem);
        var open = waiting(problem);
        if (open.isEmpty()) throw Problem.conflict("No open ticket is linked, so there is nobody to tell.");
        for (var ticket : open) outgoing.reply(ticket, text);
        var values = new HashMap<String, Object>();
        values.put("toldOn", companies.get().today());
        records.getObject().set(PROBLEM, problem.id(), values, "told " + open.size() + (open.size() == 1 ? " customer" : " customers"));
    }

    void solve(Rec problem) {
        var open = waiting(problem);
        var text = open.isEmpty() ? null : news(problem);
        for (var ticket : open) tickets.reply(ticket, new Tickets.Reply(text, "SOLVED", null, true));
        records.getObject().set(PROBLEM, problem.id(), Map.of("state", "SOLVED", "solvedOn", companies.get().today()), "solved with " + open.size() + (open.size() == 1 ? " ticket" : " tickets"));
    }

    void again(Rec problem) {
        var values = new HashMap<String, Object>();
        values.put("state", "OPEN");
        values.put("solvedOn", null);
        records.getObject().set(PROBLEM, problem.id(), values, "opened again");
    }

    void checkQuality(Draft d) {
        d.setIfEmpty("checkedOn", companies.get().today());
        if (d.get("ticketId") == null) return;
        var ticket = db.fetchOne("SELECT number, assignee_id FROM helpdesk.ticket WHERE id = ?::uuid", d.get("ticketId"));
        d.setIfEmpty("personId", ticket.get(1));
        if (d.get("personId") == null) d.problem("personId", "Nobody has this ticket. Choose who answered.");
        else if (d.get("personId").equals(Actor.current().userId())) d.problem("personId", "Nobody checks their own answers.");
        for (var name : List.of("correct", "clear", "friendly")) if (d.get(name) instanceof Integer n && (n < 1 || n > 5)) d.problem(name, "Use 1 to 5.");
        d.set("name", ticket.get(0, String.class));
    }

    /** @return whether nobody wants to hear from this address */
    boolean blocked(String address) {
        return db.fetchOne("SELECT 1 FROM helpdesk.blocked_sender WHERE archived_at IS NULL AND address IN (?, ?) LIMIT 1", address, address.substring(address.lastIndexOf('@'))) != null;
    }

    /** The newest open ticket of somebody who made many in an hour. One more would only hide the others, so what they write goes there. */
    Optional<UUID> flood(String address) {
        var row = db.fetchOne("SELECT count(*), (max(id::text) FILTER (WHERE state IN ('NEW', 'OPEN', 'WAITING')))::uuid FROM helpdesk.ticket WHERE lower(requester_email) = ? AND source = 'EMAIL' AND archived_at IS NULL AND created_at > now() - interval '1 hour'", address);
        return row.get(0, Integer.class) < MOST_AN_HOUR ? Optional.empty() : Optional.ofNullable(row.get(1, UUID.class));
    }

    static final int MOST_AN_HOUR = 10;

    @Configuration
    static class Types {

        @Bean
        RecordType helpProblem(ObjectProvider<Problems> problems) {
            return new RecordType(PROBLEM, "Problem", "Problems", "helpdesk.problem", "name", Field.text("name", "What is wrong").asRequired().searchable(), Field.choice("state", "State", "OPEN", "Looking for the cause", "KNOWN", "Cause known", "SOLVED", "Solved").asReadOnly(),
                    Field.link("personId", "Who works on it", Field.MEMBER), Field.of("cause", "Cause", Kind.LONG_TEXT).hiddenInList(), Field.of("untilThen", "What helps until it is solved", Kind.LONG_TEXT).hiddenInList(),
                    Field.of("news", "News for the customers", Kind.LONG_TEXT).hiddenInList(), Field.lines("tickets", "Tickets", "helpdesk.problem_ticket", Field.link("ticketId", "Ticket", TICKET).asRequired()),
                    Field.of("toldOn", "Customers told on", Kind.DATE).asReadOnly(), Field.of("solvedOn", "Solved on", Kind.DATE).asReadOnly())
                    .beforeSave(d -> {
                        if (!"SOLVED".equals(d.text("state"))) d.set("state", d.get("cause") == null ? "OPEN" : "KNOWN");
                        if (d.lines("tickets").stream().map(l -> l.get("ticketId")).distinct().count() < d.lines("tickets").size()) d.problem("tickets", "A ticket is listed twice.");
                    }).lockedWhen(r -> r.is("state", "SOLVED") ? Optional.of("This is solved. Open it again to change it.") : Optional.empty())
                    .action(new Action("tell", "Send the news to all its customers", HelpdeskTypes.ANSWER, true, r -> !r.is("state", "SOLVED"), r -> problems.getObject().tell(r)))
                    .action(new Action("solve", "Solved: send the news and solve all tickets", HelpdeskTypes.ANSWER, true, r -> !r.is("state", "SOLVED"), r -> problems.getObject().solve(r)))
                    .action(new Action("again", "Open again", PROBLEM + ".edit", false, r -> r.is("state", "SOLVED"), r -> problems.getObject().again(r)));
        }

        @Bean
        RecordType helpQuality(ObjectProvider<Problems> problems) {
            return new RecordType(QUALITY, "Answer check", "Answer checks", "helpdesk.quality", "name", Field.text("name", "Ticket number").asReadOnly().searchable(), Field.link("ticketId", "Ticket", TICKET).asRequired(), Field.link("personId", "Who answered", Field.MEMBER),
                    Field.of("correct", "Correct, 1 to 5", Kind.WHOLE_NUMBER).asRequired(), Field.of("clear", "Easy to follow, 1 to 5", Kind.WHOLE_NUMBER).asRequired(), Field.of("friendly", "Friendly, 1 to 5", Kind.WHOLE_NUMBER).asRequired(),
                    Field.of("note", "What to do better", Kind.LONG_TEXT).hiddenInList(), Field.of("checkedOn", "Checked on", Kind.DATE)).sortedBy("-checkedOn").beforeSave(d -> problems.getObject().checkQuality(d));
        }

        @Bean
        RecordType helpBlockedSender() {
            return RecordType.forSetUp(BLOCKED_SENDER, "Blocked sender", "Blocked senders", "helpdesk.blocked_sender", "address", Field.text("address", "Email address, or @example.com for everybody there").asRequired().searchable(), Field.of("note", "Why", Kind.LONG_TEXT).hiddenInList())
                    .beforeSave(d -> {
                        if (d.get("address") == null) return;
                        d.set("address", d.text("address").strip().toLowerCase(Locale.ROOT));
                        if (!d.text("address").matches("[^\\s@]*@[^\\s@]+\\.[^\\s@]+")) d.problem("address", "Write an address such as name@example.com or @example.com.");
                    });
        }

        @Bean
        Report helpQualityReport(DSLContext db) {
            return new Report("helpdesk.quality", "Quality of answers", "The average of the answer checks for each person, up to 5.", QUALITY + ".view", List.of(Field.of("from", "From", Kind.DATE), Field.of("to", "To", Kind.DATE)), a -> {
                var sheet = sheet(text("Person"), number("Checks"), number("Correct"), number("Easy to follow"), number("Friendly"), number("All"));
                for (var r : db.fetch("SELECT u.name, count(*), round(avg(q.correct), 1), round(avg(q.clear), 1), round(avg(q.friendly), 1), round(avg((q.correct + q.clear + q.friendly) / 3.0), 1) FROM helpdesk.quality q JOIN platform.app_user u ON u.id = q.person_id WHERE q.archived_at IS NULL AND q.checked_on BETWEEN ?::date AND ?::date GROUP BY u.id ORDER BY 6, 1",
                        a.date("from"), a.date("to"))) sheet.row(0, null, r.get(0), r.get(1, BigDecimal.class), r.get(2, BigDecimal.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, BigDecimal.class));
                return sheet.done();
            });
        }
    }
}
