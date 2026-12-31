package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.blank;
import static com.modulyard.construction.internal.Pages.with;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.Numbers;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.projects.Projects;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What needs an answer from outside: questions, variations and defects. */
@Component
class Talks implements Daily {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Numbers numbers;
    private final Pages pages;
    private final Site site;

    Talks(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Numbers numbers, Pages pages, Site site) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.numbers = numbers;
        this.pages = pages;
        this.site = site;
    }

    /** Two clicks at the same moment come one after the other. */
    Rec hold(String type, UUID id) {
        db.execute("SELECT 1 FROM " + type + " WHERE id = ?::uuid FOR UPDATE", id);
        return records.getObject().get(type, id);
    }
    private void set(String type, Rec r, Map<String, Object> values, String did) { records.getObject().set(type, r.id(), values, did); }
    private String project(Rec r) { return db.fetchSingle("SELECT name FROM projects.project WHERE id = ?::uuid", r.link("projectId")).get(0, String.class); }
    private String day(LocalDate day) { return companies.get().date(day); }

    // ---- questions

    void checkQuestion(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("QSN", companies.get().today()));
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("changesCost", false);
        Site.stays(d, "projectId", "This stays with its project.");
        site.sameProject(d, "drawingId", "construction.drawing", d.link("drawingId"));
        site.sameProject(d, "workItemId", "projects.work_item", d.link("workItemId"));
    }
    void ask(Rec q) {
        pages.mail(QUESTION, q, q.link("contactId"), project(q) + ": " + q.text("name"), "we have a question about " + project(q) + ":\n\n" + q.text("text") + (q.date("neededBy") == null ? "" : "\n\nWe need the answer by " + day(q.date("neededBy")) + ".") + "\n\nPlease answer here:");
        set(QUESTION, q, with("state", "SENT", "sentAt", OffsetDateTime.now()), "sent");
    }
    void answer(Rec q, String text, String by, Integer extraDays, boolean changesCost) {
        if (q.is("state", "CLOSED")) throw Problem.conflict("This question is closed.");
        if (blank(text) == null) throw Problem.invalidField("text", "Write the answer.");
        if (text.length() > 10_000) throw Problem.invalidField("text", "Use at most 10000 characters.");
        if (extraDays != null && (extraDays < 0 || extraDays > 3650)) throw Problem.invalidField("extraDays", "Use 0 to 3650.");
        set(QUESTION, q, with("state", "ANSWERED", "answer", text.strip(), "answeredBy", by, "answeredAt", OffsetDateTime.now(), "extraDays", extraDays, "changesCost", changesCost), "answered by " + by);
        pages.tell(QUESTION, q, by + " answered " + q.text("number") + ", " + q.text("name"));
    }
    void closeQuestion(Rec q) { set(QUESTION, q, Map.of("state", "CLOSED"), "closed"); }
    void openQuestion(Rec q) { set(QUESTION, q, with("state", q.get("answer") != null ? "ANSWERED" : q.get("sentAt") != null ? "SENT" : "DRAFT"), "opened again"); }

    // ---- variations

    void checkVariation(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("VAR", companies.get().today()));
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("days", 0);
        Site.stays(d, "projectId", "This stays with its project.");
        site.sameProject(d, "questionId", "construction.question", d.link("questionId"));
        BigDecimal total = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        var lines = d.lines("lines");
        if (lines.isEmpty() && d.get("days") instanceof Integer n && n == 0) d.problem("lines", "Add the work that changes, or say how many days it takes.");
        for (int i = 0; i < lines.size(); i++) {
            var l = lines.get(i);
            site.sameProject(d, "lines." + i + ".workItemId", "projects.work_item", l.get("workItemId"));
            if (l.get("workItemId") != null) {
                // More or less of agreed work has the agreed price.
                var w = db.fetchSingle("SELECT code, name, unit, coalesce(price, 0), cost_price FROM projects.work_item WHERE id = ?::uuid", l.get("workItemId"));
                l.putAll(with("code", w.get(0), "unit", w.get(2), "price", w.get(3), "cost", w.get(4)));
                if (blank((String) l.get("name")) == null) l.put("name", w.get(1));
            }
            for (var f : List.of("name", "unit")) if (blank((String) l.get(f)) == null) d.problem("lines." + i + "." + f, "Enter this, or choose a work item.");
            if (l.get("price") == null) d.problem("lines." + i + ".price", "Enter the price.");
            if (l.get("quantity") instanceof BigDecimal q && (q.signum() == 0 || q.signum() < 0 && l.get("workItemId") == null)) d.problem("lines." + i + ".quantity", l.get("workItemId") == null ? "Enter more than 0." : "Enter how much more, or less with a minus.");
            for (var f : List.of("price", "cost")) if (l.get(f) instanceof BigDecimal n && n.signum() < 0) d.problem("lines." + i + "." + f, "Use 0 or more.");
            if (l.get("quantity") instanceof BigDecimal q && l.get("price") instanceof BigDecimal p) {
                total = total.add(pages.round(q.multiply(p)));
                if (l.get("cost") instanceof BigDecimal c) cost = cost.add(q.multiply(c));
            }
        }
        if (d.problems().isEmpty()) d.set("lines", lines);
        d.set("total", total);
        d.set("cost", pages.round(cost));
    }
    void propose(Rec v) {
        var client = db.fetchSingle("SELECT contact_id FROM projects.project WHERE id = ?::uuid", v.link("projectId")).get(0, UUID.class);
        if (client == null) throw Problem.conflict("Choose the client of the project first.");
        int days = (Integer) v.get("days");
        pages.mail(VARIATION, v, client, project(v) + ": " + v.text("name"), "something changes in " + project(v) + ": " + v.text("name") + ".\nThe price changes by " + pages.money(v.number("total")) + ", without tax" + (days == 0 ? "." : ", and the end by " + days + (Math.abs(days) == 1 ? " day." : " days.")) + "\n\nRead everything, and say yes or no, here:");
        set(VARIATION, v, with("state", "SENT", "sentAt", OffsetDateTime.now()), "sent to the client");
    }
    /** The yes changes the project: its work items, its last day, and a fixed price. */
    void agree(Rec v, String by) {
        if (!v.is("state", "SENT") && !v.is("state", "DRAFT")) throw Problem.conflict("This was answered already.");
        var p = db.fetchSingle("SELECT id, billing, coalesce(price, 0), budget, ends_on, state, archived_at FROM projects.project WHERE id = ?::uuid FOR UPDATE", v.link("projectId"));
        if (p.get(6) != null || List.of("DONE", "CANCELLED").contains(p.get(5, String.class))) throw Problem.conflict("This project is over.");
        int n = 0;
        for (var l : v.lines("lines")) {
            var q = (BigDecimal) l.get("quantity");
            if (l.get("workItemId") != null) {
                var id = (UUID) l.get("workItemId");
                var w = db.fetchSingle("SELECT quantity, measured, name FROM projects.work_item WHERE id = ?::uuid", id);
                var next = w.get(0, BigDecimal.class).add(q);
                if (next.compareTo(w.get(1, BigDecimal.class)) < 0) throw Problem.conflict("More than what would be left of " + w.get(2) + " was measured already.");
                records.getObject().set(Projects.WORK_ITEM, id, with("quantity", next), "changed by " + v.text("number"));
            } else {
                n++;
                var code = blank((String) l.get("code")) == null || db.fetchOne("SELECT 1 FROM projects.work_item WHERE project_id = ?::uuid AND lower(code) = lower(?) AND archived_at IS NULL LIMIT 1", v.link("projectId"), l.get("code")) != null ? v.text("number") + "." + n : l.get("code");
                Actor.withModuleRights(() -> records.getObject().make(Projects.WORK_ITEM, with("projectId", v.link("projectId"), "code", code, "name", l.get("name"), "section", "Variations", "unit", l.get("unit"), "quantity", q, "price", l.get("price"), "costPrice", l.get("cost"))));
            }
        }
        var next = new HashMap<String, Object>();
        int days = (Integer) v.get("days");
        if (days != 0 && p.get(4) != null) next.put("endsOn", p.get(4, LocalDate.class).plusDays(days));
        if (p.get(3) != null && v.number("cost").signum() != 0) next.put("budget", p.get(3, BigDecimal.class).add(v.number("cost")).max(BigDecimal.ZERO));
        if ("FIXED".equals(p.get(1)) && v.number("total").signum() != 0) {
            var price = p.get(2, BigDecimal.class).add(v.number("total"));
            if (price.signum() < 0) throw Problem.conflict("The price of the project would be below zero.");
            next.put("price", price);
        }
        if (!next.isEmpty()) records.getObject().set(Projects.PROJECT, v.link("projectId"), next, "changed by " + v.text("number"));
        set(VARIATION, v, with("state", "AGREED", "answeredAt", OffsetDateTime.now(), "answeredBy", by, "refusedWhy", null), "agreed by " + by);
        pages.tell(VARIATION, v, by + " said yes to " + v.text("number") + ", " + v.text("name"));
    }
    void refuse(Rec v, String by, String why) {
        if (!v.is("state", "SENT") && !v.is("state", "DRAFT")) throw Problem.conflict("This was answered already.");
        set(VARIATION, v, with("state", "REFUSED", "answeredAt", OffsetDateTime.now(), "answeredBy", by, "refusedWhy", blank(why)), "refused by " + by);
        pages.tell(VARIATION, v, by + " said no to " + v.text("number") + ", " + v.text("name"));
    }
    void openVariation(Rec v) { set(VARIATION, v, with("state", "DRAFT", "answeredAt", null, "answeredBy", null, "refusedWhy", null), "opened again"); }

    // ---- defects

    void checkDefect(Draft d) {
        if (d.isNew()) d.set("number", numbers.next("DFT", companies.get().today()));
        d.setIfEmpty("state", "OPEN");
        d.setIfEmpty("stage", "BUILDING");
        d.setIfEmpty("urgent", false);
        Site.stays(d, "projectId", "This stays with its project.");
        site.sameProject(d, "drawingId", "construction.drawing", d.link("drawingId"));
        for (var f : List.of("x", "y")) if (d.number(f) != null && (d.number(f).signum() < 0 || d.number(f).compareTo(BigDecimal.ONE) > 0)) d.problem(f, "Use 0 to 1.");
        if ((d.get("x") == null) != (d.get("y") == null)) d.problem("x", "Give both, or none.");
    }
    void send(Rec f) {
        if (f.link("contactId") == null) throw Problem.conflict("Choose who repairs it first.");
        pages.mail(DEFECT, f, f.link("contactId"), project(f) + ": please repair " + f.text("name"), "please repair this at " + project(f) + ":\n\n" + f.text("name") + (blank(f.text("place")) == null ? "" : "\nWhere: " + f.text("place")) + (f.date("dueOn") == null ? "" : "\nUntil: " + day(f.date("dueOn"))) + "\n\nSee the photo and the place, and tell us when it is done, here:");
        set(DEFECT, f, with("toldAt", OffsetDateTime.now()), "sent to who repairs it");
    }
    void fixed(Rec f, String note, String by, UUID photo) {
        if (!f.is("state", "OPEN")) throw Problem.conflict("This is repaired already.");
        var values = with("state", "FIXED", "fixedAt", OffsetDateTime.now(), "fixedNote", blank(note));
        if (photo != null) values.put("fixedPhoto", photo);
        set(DEFECT, f, values, "repaired by " + by);
        pages.tell(DEFECT, f, by + " repaired " + f.text("number") + ", " + f.text("name") + ". Please look at it");
    }
    void accept(Rec f) { set(DEFECT, f, with("state", "DONE", "doneAt", OffsetDateTime.now()), "checked, it is good"); }
    void back(Rec f) {
        set(DEFECT, f, with("state", "OPEN", "fixedAt", null, "doneAt", null), "not good yet");
        if (f.get("toldAt") != null && f.link("contactId") != null) pages.mail(DEFECT, f, f.link("contactId"), project(f) + ": not good yet, " + f.text("name"), "we looked at it, and it is not good yet: " + f.text("name") + (blank(f.text("note")) == null ? "" : "\n\n" + f.text("note")) + "\n\nPlease look at it again:");
    }

    /** One reminder: two days before an answer is needed, and on the day a defect has to be repaired. */
    @Override
    public void run(LocalDate today) {
        for (var id : db.fetch("SELECT q.id FROM construction.question q JOIN contacts.contact c ON c.id = q.contact_id WHERE q.state = 'SENT' AND q.needed_by = ?::date + 2 AND q.archived_at IS NULL AND c.email IS NOT NULL", today).getValues(0, UUID.class)) {
            var q = records.getObject().get(QUESTION, id);
            pages.mail(QUESTION, q, q.link("contactId"), "Reminder: " + q.text("name"), "we still need your answer by " + day(q.date("neededBy")) + ":\n\n" + q.text("text") + "\n\nPlease answer here:");
        }
        for (var id : db.fetch("SELECT f.id FROM construction.defect f JOIN contacts.contact c ON c.id = f.contact_id WHERE f.state = 'OPEN' AND f.told_at IS NOT NULL AND f.due_on = ?::date AND f.archived_at IS NULL AND c.email IS NOT NULL", today).getValues(0, UUID.class)) {
            var f = records.getObject().get(DEFECT, id);
            pages.mail(DEFECT, f, f.link("contactId"), "Reminder: " + f.text("name"), "this should be repaired by today: " + f.text("name") + (blank(f.text("place")) == null ? "" : ", " + f.text("place")) + "\n\nTell us when it is done here:");
        }
    }
}
