package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a school that several tests take: a year that runs, lessons every day of the week, one class with two subjects, and one family. */
class SchoolDesk {

    static final String STUDENT = "school.student", YEAR = "school.enrolment", EXAM = "school.exam", CARD = "school.report_card", APPLY = "school.application", NOTICE = "school.notice", ABSENCE = "school.absence", COURSE = "school.course";
    static final List<String> DAYS = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");
    final IntegrationTest.Browser owner;
    final String me, year, term, second, level, up, klass, maths, music, one, two, plan, parent, email = IntegrationTest.newEmail();
    final LocalDate first;

    SchoolDesk(IntegrationTest.Browser owner) { this(owner, day(-60), day(30), day(200)); }

    SchoolDesk(IntegrationTest.Browser owner, LocalDate first, LocalDate half, LocalDate last) {
        this.first = first;
        this.owner = owner;
        me = owner.me().get("userId").asString();
        settings();
        year = Fill.add(owner, "school.year", with("name", "This year", "firstDay", first, "lastDay", last, "terms", List.of(with("name", "Term 1", "firstDay", first, "lastDay", half, "weight", 1), with("name", "Term 2", "firstDay", half.plusDays(1), "lastDay", last, "weight", 2))));
        var terms = owner.get("/api/school/years").ok().body().get(0).get("terms");
        term = terms.get(0).get("id").asString();
        second = terms.get(1).get("id").asString();
        one = Fill.add(owner, "school.period", with("name", "1", "starts", "08:00", "ends", "08:45"));
        two = Fill.add(owner, "school.period", with("name", "2", "starts", "09:00", "ends", "09:45"));
        Fill.add(owner, "school.scale", with("name", "Letters", "standard", true, "steps", List.of(with("least", 80, "grade", "A"), with("least", 50, "grade", "B"), with("least", 0, "grade", "F"))));
        plan = Fill.add(owner, "school.fee_plan", with("name", "Usual", "fees", List.of(with("text", "School fee", "amount", 100, "every", "MONTH", "less", true), with("text", "Books", "amount", 30, "every", "TERM", "less", false), with("text", "Admission", "amount", 50, "every", "ONCE", "less", false))));
        up = Fill.add(owner, "school.level", with("name", "Grade 6", "place", 6, "feePlanId", plan, "open", true));
        level = Fill.add(owner, "school.level", with("name", "Grade 5", "place", 5, "nextId", up, "feePlanId", plan, "open", true));
        klass = klass("5A", level, "room", "Room 1", "seats", 3, "teacherId", me);
        maths = course(klass, Fill.add(owner, "school.subject", with("name", "Mathematics", "code", "MAT")), "teacherId", me, "lessons", 5, "weight", 3);
        music = course(klass, Fill.add(owner, "school.subject", with("name", "Music")), "lessons", 2);
        parent = Fill.add(owner, "contacts.contact", with("name", "Karim", "kind", "PERSON", "customer", true, "email", email));
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(ahead); }
    void settings(Object... more) {
        var v = with("applyOpen", true, "note", "Welcome", "lessonDays", DAYS, "byLesson", false, "tellAbsent", true, "showMarks", true, "showPlace", true, "passPercent", 40, "chargeDay", 1, "autoCharge", false, "autoInvoice", false, "secondChild", 10, "thirdChild", 20);
        v.putAll(with(more));
        owner.put("/api/school/settings", v).ok();
    }
    String klass(String name, String level, Object... more) { var v = with("name", name, "levelId", level, "yearId", year); v.putAll(with(more)); return Fill.add(owner, "school.class", v); }
    String course(String klass, String subject, Object... more) { var v = with("classId", klass, "subjectId", subject); v.putAll(with(more)); return Fill.add(owner, COURSE, v); }
    String student(String name, Object... more) {
        var v = with("name", name, "born", day(-4000), "joinedOn", first, "guardians", List.of(with("contactId", parent, "relation", "FATHER", "livesWith", true, "collects", true, "news", true)));
        v.putAll(with(more));
        return Fill.add(owner, STUDENT, v);
    }
    IntegrationTest.Answer tryEnrol(String student, String klass, Object... more) { var v = with("studentId", student, "classId", klass); v.putAll(with(more)); return owner.post("/api/records/" + YEAR, v); }
    /** @return the year of the student in the class */
    String enrol(String student) { return tryEnrol(student, klass).ok().body().get("id").asString(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    IntegrationTest.Answer edit(String type, String id, Object... values) {
        return owner.put("/api/records/" + type + "/" + id, Map.of("version", owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", with(values)));
    }
    IntegrationTest.Answer mark(int ahead, String enrolment, String state) { return owner.put("/api/school/register", with("klass", klass, "date", day(ahead), "marks", List.of(with("enrolment", enrolment, "state", state)))); }
    JsonNode register(int ahead) { return owner.get("/api/school/register?klass=" + klass + "&date=" + day(ahead)).ok().body(); }
    String exam(String course, int ahead, Object most, Object weight) { return Fill.add(owner, EXAM, with("name", "Test " + ahead, "courseId", course, "date", day(ahead), "most", most, "weight", weight)); }
    IntegrationTest.Answer give(String course, String exam, String enrolment, Object points) { return owner.put("/api/school/marks", with("course", course, "marks", List.of(with("exam", exam, "enrolment", enrolment, "points", points, "missed", false)))); }
    JsonNode bill(String enrolment) { return owner.get("/api/accounting/running/" + YEAR + "/" + enrolment).ok().body(); }
    BigDecimal charged(String enrolment) { return new BigDecimal(bill(enrolment).get("charged").asString()); }
    /** The page of the family, as its address without the host. */
    String page(String contact) {
        IntegrationTest.everything().sql("INSERT INTO school.page_key (company_id, contact_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING").param(owner.companyId()).param(contact).update();
        return "/api/open/school/" + owner.companyId() + "/family/" + IntegrationTest.everything().sql("SELECT key::text FROM school.page_key WHERE contact_id = ?::uuid").param(contact).query(String.class).single();
    }
    static List<String> texts(JsonNode list, String field) { var all = new ArrayList<String>(); for (var n : list) all.add(n.get(field).asString()); return all; }
}
