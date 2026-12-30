package com.modulyard.school.internal;

import static com.modulyard.school.School.*;
import static com.modulyard.school.internal.Students.with;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small school with four classes, a filled timetable, two weeks of attendance, some marks and a school trip. */
@Component
class SampleSchool implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Settings settings;
    private final Timetable timetable;
    private final Teach teach;
    private final Grades grades;
    private final Fees fees;
    private final Families families;

    SampleSchool(Records records, DSLContext db, Company.Current companies, Settings settings, Timetable timetable, Teach teach, Grades grades, Fees fees, Families families) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.settings = settings;
        this.timetable = timetable;
        this.teach = teach;
        this.grades = grades;
        this.fees = fees;
        this.families = families;
    }

    @Override public int order() { return 100; }

    private UUID contact(String name) {
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE name = ? AND archived_at IS NULL LIMIT 1", name);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", name.toLowerCase().replace(' ', '.') + "@example.com", "phone", "+880 1700 " + (100000 + Math.floorMod(name.hashCode(), 899999))));
    }

    @Override
    public void load(String company) {
        if (!company.equals("Bright Studio") || db.fetchOne("SELECT 1 FROM school.year LIMIT 1") != null) return;
        var today = companies.get().today();
        // No email goes out about children who do not exist.
        settings.save(new Settings.Values(true, "We are a small school with small classes. After you apply, we invite you and your child to get to know us.", Settings.DAYS.subList(0, 5), false, false, true, false, BigDecimal.valueOf(40), 1, true, false, BigDecimal.TEN, BigDecimal.valueOf(20), false));
        // The year began a few months ago whenever the samples are loaded, so there is always something to see.
        var first = today.minusMonths(4).withDayOfMonth(1);
        var last = first.plusMonths(10).minusDays(1);
        var year = records.create(YEAR, with("name", first.getYear() == last.getYear() ? String.valueOf(first.getYear()) : first.getYear() + "-" + String.valueOf(last.getYear()).substring(2), "firstDay", first, "lastDay", last, "terms", List.of(with("name", "Term 1", "firstDay", first, "lastDay", first.plusMonths(3).minusDays(1), "weight", 1), with("name", "Term 2", "firstDay", first.plusMonths(3), "lastDay", first.plusMonths(6).minusDays(1), "weight", 1), with("name", "Term 3", "firstDay", first.plusMonths(6), "lastDay", last, "weight", 2))));
        records.create(HOLIDAY, with("name", "Spring break", "firstDay", first.plusMonths(6).minusDays(6), "lastDay", first.plusMonths(6).minusDays(1)));
        String[][] times = {{"1", "08:30", "09:15"}, {"2", "09:20", "10:05"}, {"Break", "10:05", "10:25"}, {"3", "10:25", "11:10"}, {"4", "11:15", "12:00"}, {"Lunch", "12:00", "12:45"}, {"5", "12:45", "13:30"}, {"6", "13:35", "14:20"}};
        for (var t : times) records.create(PERIOD, with("name", t[0], "starts", t[1], "ends", t[2], "kind", t[0].length() > 1 ? "BREAK" : "LESSON"));
        var scale = records.create(SCALE, with("name", "Letters", "standard", true, "steps", List.of(with("least", 80, "grade", "A", "points", 5, "words", "Excellent"), with("least", 70, "grade", "B", "points", 4, "words", "Very good"), with("least", 60, "grade", "C", "points", 3, "words", "Good"), with("least", 40, "grade", "D", "points", 2, "words", "Passed"), with("least", 0, "grade", "F", "points", 0, "words", "Not passed"))));
        var plan = records.create(FEE_PLAN, with("name", "Lower school", "fees", List.of(with("text", "School fee", "amount", 6500, "every", "MONTH", "less", true), with("text", "Books and paper", "amount", 2400, "every", "TERM", "less", false), with("text", "Admission", "amount", 12000, "every", "ONCE", "less", false))));
        var six = records.create(LEVEL, with("name", "Grade 6", "place", 6, "scaleId", scale, "feePlanId", plan, "open", true));
        var five = records.create(LEVEL, with("name", "Grade 5", "place", 5, "nextId", six, "scaleId", scale, "feePlanId", plan, "open", true));
        var subjects = new HashMap<String, UUID>();
        String[][] all = {{"Mathematics", "MAT", "BLUE", "5"}, {"English", "ENG", "GREEN", "5"}, {"Science", "SCI", "TEAL", "4"}, {"History", "HIS", "AMBER", "3"}, {"Art", "ART", "PINK", "2"}, {"Sport", "SPO", "RED", "2"}, {"Music", "MUS", "VIOLET", "2"}};
        for (var s : all) subjects.put(s[0], records.create(SUBJECT, with("name", s[0], "code", s[1], "colour", s[2])));
        var staff = db.fetch("SELECT m.user_id FROM platform.membership m WHERE m.company_id = platform.current_company() ORDER BY (m.user_id = ?::uuid) DESC, m.created_at, m.user_id LIMIT 6", Actor.current().userId()).getValues(0, UUID.class);
        var classes = new ArrayList<UUID>();
        String[] names = {"5A", "5B", "6A", "6B"};
        for (int i = 0; i < names.length; i++) {
            var id = records.create(CLASS, with("name", names[i], "yearId", year, "levelId", i < 2 ? five : six, "teacherId", staff.isEmpty() ? null : staff.get(i % staff.size()), "room", "Room " + (11 + i), "seats", 24));
            classes.add(id);
            int k = 0;
            // One person cannot teach every class at once, so in a small company some subjects wait for a teacher.
            for (var s : all) { records.create(COURSE, with("classId", id, "subjectId", subjects.get(s[0]), "teacherId", staff.isEmpty() || i > 0 && staff.size() < 4 || k > 3 ? null : staff.get((k + i) % staff.size()), "lessons", Integer.valueOf(s[3]), "weight", k < 4 ? 2 : 1)); k++; }
        }
        timetable.fill(year, null);

        String[][] people = {
                {"Ada Rahman", "Karim Rahman", "0", "GIRL"}, {"Ben Rahman", "Karim Rahman", "2", "BOY"}, {"Clara Berg", "Jonas Berg", "0", "GIRL"}, {"David Costa", "Lena Costa", "0", "BOY"}, {"Emil Sato", "Mina Sato", "0", "BOY"}, {"Farah Khan", "Omar Khan", "0", "GIRL"}, {"George Weber", "Paul Weber", "0", "BOY"}, {"Hana Lopez", "Maria Lopez", "0", "GIRL"},
                {"Ivan Petrov", "Olga Petrov", "1", "BOY"}, {"Julia Novak", "Eva Novak", "1", "GIRL"}, {"Kiran Das", "Rina Das", "1", "BOY"}, {"Leila Hassan", "Sami Hassan", "1", "GIRL"}, {"Marco Rossi", "Anna Rossi", "1", "BOY"}, {"Nora Lind", "Erik Lind", "2", "GIRL"}, {"Oscar Lind", "Erik Lind", "3", "BOY"}, {"Priya Nair", "Dev Nair", "2", "GIRL"}, {"Quentin Roy", "Marie Roy", "2", "BOY"}, {"Rosa Diaz", "Luis Diaz", "3", "GIRL"}, {"Samir Ali", "Nadia Ali", "3", "BOY"}, {"Tara Singh", "Raj Singh", "3", "GIRL"}};
        var students = new ArrayList<UUID>();
        int n = 0;
        for (var p : people) {
            int k = Integer.parseInt(p[2]);
            var values = with("name", p[0], "sex", p[3], "born", first.minusYears(k < 2 ? 10 : 11).minusDays(17L * n + 5), "joinedOn", first, "guardians", List.of(with("contactId", contact(p[1]), "relation", n % 2 == 0 ? "FATHER" : "MOTHER", "livesWith", true, "collects", true, "news", true)));
            if (n == 3) values.put("health", "Allergic to peanuts. The pen is in the school office.");
            if (n == 9) values.put("needs", "Sits in front, because of the eyes.");
            var id = records.create(STUDENT, values);
            students.add(id);
            records.create(ENROLMENT, with("studentId", id, "classId", classes.get(k), "percent", n == 11 ? BigDecimal.valueOf(50) : null, "percentWhy", n == 11 ? "Scholarship" : null));
            n++;
        }
        // The register of two weeks. Most are here, always the same few are missing or late.
        for (int back = 14; back > 0; back--) {
            var on = today.minusDays(back);
            if (timetable.closed(on) != null) continue;
            for (var k : classes) {
                var marks = new ArrayList<Teach.Mark>();
                for (var p : teach.register(k, on, null)) { int x = Math.floorMod(p.name().hashCode() + back * 7, 23); marks.add(new Teach.Mark(p.enrolment(), x == 0 ? "ABSENT" : x == 1 ? "EXCUSED" : x < 4 ? "LATE" : "HERE", x == 2 ? 10 : null, null)); }
                teach.mark(k, on, null, marks);
            }
        }
        for (int c = 0; c < 2; c++) for (var o : db.fetch("SELECT id FROM school.course WHERE class_id = ?::uuid ORDER BY lessons DESC, name LIMIT 4", classes.get(c)).getValues(0, UUID.class)) {
            var course = records.get(COURSE, o);
            int k = 0;
            for (var name : List.of("Chapter 1", "Chapter 2", "Exam of the term", "Chapter 3")) {
                LocalDate on = List.of(first.plusDays(30), first.plusDays(55), first.plusDays(80), first.plusMonths(3).plusDays(14)).get(k);
                var exam = records.create(EXAM, with("name", name, "courseId", o, "kind", k == 2 ? "EXAM" : "TEST", "date", on, "most", k == 2 ? 100 : 20, "weight", k == 2 ? 3 : 1));
                var marks = new ArrayList<Grades.Entry>();
                for (var row : grades.sheet(course, first, last).rows()) { int x = 45 + Math.floorMod(row.name().hashCode() / 7 + o.hashCode() % 5 + k * 11, 53); marks.add(new Grades.Entry(exam, row.enrolment(), k == 2 ? BigDecimal.valueOf(x) : BigDecimal.valueOf(x / 5), false, null)); }
                grades.enter(course, marks);
                if (k < 3) records.act(EXAM, exam, "publish");
                k++;
            }
            records.create(HOMEWORK, with("name", "Read the next chapter", "courseId", o, "givenOn", today.minusDays(1), "dueOn", today.plusDays(2), "text", "Read it and write down three questions.", "answer", true));
        }
        records.create(EXAM, with("name", "Chapter 4", "courseId", db.fetchSingle("SELECT id FROM school.course WHERE class_id = ?::uuid ORDER BY lessons DESC, name LIMIT 1", classes.getFirst()).get(0), "kind", "TEST", "date", today.plusDays(6), "most", 20, "about", "Everything about fractions."));
        grades.cards(records.get(CLASS, classes.getFirst()), db.fetchSingle("SELECT id FROM school.term WHERE parent_id = ?::uuid ORDER BY position LIMIT 1", year).get(0, UUID.class));
        fees.charge(null, today);
        records.create(BEHAVIOUR, with("name", "Helped a new student", "studentId", students.getFirst(), "date", today.minusDays(3), "kind", "PRAISE", "points", 2, "share", true, "text", "Showed the school to a new student the whole morning."));
        records.create(BEHAVIOUR, with("name", "Quarrel in the break", "studentId", students.get(4), "date", today.minusDays(2), "kind", "INCIDENT", "points", -1, "nextOn", today.plusDays(5), "text", "Two students did not agree about a ball. We talked with both."));
        var trip = records.create(NOTICE, with("name", "Trip to the museum", "date", today, "levelId", five, "text", "We visit the science museum together. We leave at 9:00 and are back at 14:00. Please give your child something to drink.", "question", "May your child come with us?", "answerBy", today.plusDays(7)));
        records.set(NOTICE, trip, with("state", "SENT", "sentAt", java.time.OffsetDateTime.now()), "sent");
        families.answer(records.get(NOTICE, trip), students.get(0), null, true, null);
        families.answer(records.get(NOTICE, trip), students.get(2), null, false, "We are away on this day.");
        String[][] wish = {{"Yusuf Aziz", "Layla Aziz"}, {"Zoe Martin", "Claire Martin"}, {"Tom Becker", "Ute Becker"}};
        for (int i = 0; i < wish.length; i++) records.create(APPLICATION, with("name", wish[i][0], "parentName", wish[i][1], "relation", "MOTHER", "born", first.minusYears(10).minusDays(40L * i), "levelId", i == 1 ? six : five, "yearId", year, "email", wish[i][1].toLowerCase().replace(' ', '.') + "@example.com", "wishes", i == 0 ? "Yusuf loves to build things. Is there a club for that?" : null));
        if (!staff.isEmpty()) records.create(AWAY, with("memberId", staff.getFirst(), "firstDay", today.plusDays(3), "lastDay", today.plusDays(3), "note", "Course for teachers"));
    }
}
