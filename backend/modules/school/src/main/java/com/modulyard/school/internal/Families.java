package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Notices to families and what they answer. */
@Component
class Families {

    /** @param yes null while nobody answered; @param reached somebody in the family gets our email */
    record Reply(UUID student, String name, String klass, Boolean yes, String text, String person, OffsetDateTime at, boolean reached) {}

    /** The students a notice is for. Add the level and the class, each twice. */
    static final String FOR = " JOIN school.enrolment e ON e.student_id = s.id AND e.state = 'ACTIVE' AND e.archived_at IS NULL JOIN school.class k ON k.id = e.class_id JOIN school.year y ON y.id = e.year_id AND y.id = (SELECT id FROM school.year WHERE archived_at IS NULL ORDER BY last_day < ?::date, abs(first_day - ?::date) LIMIT 1) AND (?::uuid IS NULL OR k.level_id = ?::uuid) AND (?::uuid IS NULL OR k.id = ?::uuid) ";
    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Students students;

    Families(DSLContext db, ObjectProvider<Records> records, Company.Current companies, Students students) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.students = students;
    }

    void checkNotice(Draft d) {
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("date", companies.get().today());
        if (d.text("question") == null && d.get("answerBy") != null) d.problem("question", "Write the question that they answer.");
        if (d.get("answerBy") != null && d.date("answerBy").isBefore(companies.get().today())) d.problem("answerBy", "This day is over.");
        if (d.link("classId") != null && d.link("levelId") != null && db.fetchOne("SELECT 1 FROM school.class WHERE id = ?::uuid AND level_id = ?::uuid LIMIT 1", d.link("classId"), d.link("levelId")) == null) d.problem("classId", "This class is of another level.");
    }
    private Object[] whom(Rec n) { var today = companies.get().today(); return new Object[] {today, today, n.link("levelId"), n.link("levelId"), n.link("classId"), n.link("classId")}; }

    private int mail(Rec n, boolean open) {
        var people = new LinkedHashMap<UUID, List<String>>();
        var names = new LinkedHashMap<UUID, String[]>();
        var values = new ArrayList<Object>(List.of(whom(n)[0], whom(n)[1]));
        for (int i = 2; i < 6; i++) values.add(whom(n)[i]);
        values.add(!open);
        values.add(n.id());
        for (var r : db.fetch("SELECT c.id, c.name, c.email, s.name FROM school.student s" + FOR + "JOIN school.guardian g ON g.parent_id = s.id AND g.news JOIN contacts.contact c ON c.id = g.contact_id AND c.email IS NOT NULL AND c.archived_at IS NULL WHERE s.archived_at IS NULL AND (? OR NOT EXISTS (SELECT 1 FROM school.answer a WHERE a.notice_id = ?::uuid AND a.student_id = s.id)) ORDER BY c.id, s.name", values.toArray())) {
            people.computeIfAbsent(r.get(0, UUID.class), k -> new ArrayList<>()).add(r.get(3, String.class));
            names.put(r.get(0, UUID.class), new String[] {r.get(1, String.class), r.get(2, String.class)});
        }
        people.forEach((id, children) -> students.mail(names.get(id)[1], (open ? "Please answer: " : "") + n.text("name"), "Hello " + names.get(id)[0] + ",\n\n" + n.text("text") + (n.text("question") == null ? "" : "\n\n" + n.text("question") + "\nFor: " + String.join(", ", children) + (n.get("answerBy") == null ? "" : "\nPlease answer until " + companies.get().date(n.date("answerBy")) + ".")) + "\n\n" + (n.text("question") == null ? "Everything from the school is on your page:\n" : "Answer on your page:\n") + students.page(id, null)));
        return people.size();
    }
    void send(Rec n) {
        if (db.fetchOne("SELECT 1 FROM school.student s" + FOR + "WHERE s.archived_at IS NULL LIMIT 1", whom(n)) == null) throw Problem.conflict("There is no student for this notice.");
        mail(n, false);
        records.getObject().set(NOTICE, n.id(), Students.with("state", "SENT", "sentAt", OffsetDateTime.now()), "sent");
    }
    void remind(Rec n) {
        var today = companies.get().today();
        if (today.equals(n.get("remindedOn"))) throw Problem.conflict("They got a reminder today already. Try again tomorrow.");
        if (mail(n, true) == 0) throw Problem.conflict("Everybody answered, or nobody who is missing has an email address.");
        records.getObject().set(NOTICE, n.id(), Students.with("remindedOn", today), "reminded");
    }

    List<Reply> replies(Rec n) {
        var values = new ArrayList<Object>(List.of(whom(n)[0], whom(n)[1]));
        for (int i = 2; i < 6; i++) values.add(whom(n)[i]);
        values.add(n.id());
        return db.fetch("SELECT s.id, s.name, k.name, a.yes, a.text, c.name, a.at, EXISTS (SELECT 1 FROM school.guardian g JOIN contacts.contact x ON x.id = g.contact_id WHERE g.parent_id = s.id AND g.news AND x.email IS NOT NULL) FROM school.student s" + FOR + "LEFT JOIN school.answer a ON a.notice_id = ?::uuid AND a.student_id = s.id LEFT JOIN contacts.contact c ON c.id = a.contact_id WHERE s.archived_at IS NULL ORDER BY k.name, s.name", values.toArray())
                .map(r -> new Reply(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, Boolean.class), r.get(4, String.class), r.get(5, String.class), r.get(6, OffsetDateTime.class), r.get(7, Boolean.class)));
    }
    /** @param contact who answered, or null when the school wrote down what somebody said */
    void answer(Rec n, UUID student, UUID contact, boolean yes, String text) {
        if (!n.is("state", "SENT") || n.text("question") == null) throw Problem.conflict("There is no question to answer.");
        if (contact != null && n.get("answerBy") != null && n.date("answerBy").isBefore(companies.get().today())) throw Problem.conflict("The time to answer is over. Please call the school.");
        if (replies(n).stream().noneMatch(r -> r.student().equals(student))) throw Problem.notFound();
        var t = Timetable.blank(text);
        db.execute("INSERT INTO school.answer (company_id, notice_id, student_id, contact_id, yes, text) VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, notice_id, student_id) DO UPDATE SET yes = excluded.yes, text = excluded.text, contact_id = excluded.contact_id, at = now()", Actor.current().requireCompany(), n.id(), student, contact, yes, t != null && t.length() > 1000 ? t.substring(0, 1000) : t);
    }
}
