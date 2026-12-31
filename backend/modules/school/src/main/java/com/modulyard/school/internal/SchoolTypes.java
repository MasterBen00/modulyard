package com.modulyard.school.internal;

import static com.modulyard.school.School.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.catalogue.Catalogue;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Company;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.OpenDocument;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SchoolTypes {

    static final String REPORTS = "school.reports.see", SETTINGS = "school.settings.manage", PLAN = "school.timetable.manage", MONEY = "school.money.record", NEXT = "school.classes.move";
    private static final String[] RELATIONS = {"MOTHER", "Mother", "FATHER", "Father", "GRANDPARENT", "Grandparent", "GUARDIAN", "Guardian", "OTHER", "Somebody else"}, SEXES = {"GIRL", "Girl", "BOY", "Boy", "OTHER", "Other"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable(), NOTE = lng("note", "Note for us");

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field decimal(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field money(String name, String title) { return Field.of(name, title, Kind.MONEY); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field file(String name, String title) { return Field.of(name, title, Kind.FILE).hiddenInList(); }
    private static void between(Draft d, String field, int least, int most) { if (d.get(field) instanceof Integer n && (n < least || n > most)) d.problem(field, "Use " + least + " to " + most + "."); }
    private static void order(Draft d, String first, String last) { if (d.get(first) != null && d.get(last) != null && d.date(last).isBefore(d.date(first))) d.problem(last, "This is before the first day."); }
    private static void time(Draft d, String field) { if (d.text(field) != null && !d.text(field).matches("([01][0-9]|2[0-3]):[0-5][0-9]")) d.problem(field, "Enter a time such as 08:30."); }
    private static boolean used(DSLContext db, String sql, UUID id) { return db.fetchOne("SELECT 1 FROM " + sql + " LIMIT 1", id) != null; }

    @Bean static ModuleTables schoolTables() { return new ModuleTables("school", List.of("contacts", "catalogue", "accounting")); }
    @Bean
    static PersonalData schoolPersonalData() {
        var child = "EXISTS (SELECT 1 FROM school.guardian g WHERE g.parent_id = t.%s AND g.contact_id = who.contact)";
        return new PersonalData(
                Place.of("Applications to the school", "school.application").orEmail("email").erase("parent_name = 'Erased person'", "email", "phone", "address", "wishes", "health", "note").busyWhen("t.state IN ('NEW', 'INVITED', 'WAITING', 'OFFERED', 'ACCEPTED')", "There is an application to the school that is not finished."),
                Place.of("Answers to notices of the school", "school.answer").erase("text"), Place.of("Pages for families of the school", "school.page_key").delete(),
                Place.of("Years in the school that this person pays", "school.enrolment").where("t.payer_id = who.contact").busyWhen("t.state = 'ACTIVE'", "This person pays for a student who is still at the school."),
                Place.of("Notes about absence of their children", "school.absence").where(child.formatted("student_id")).erase("text"),
                Place.of("Children at the school", "school.student").where(child.formatted("id")).erase("email", "phone", "address", "health", "needs", "doctor", "note").busyWhen("t.state = 'ACTIVE'", "A child of this person is still at the school."));
    }
    @Bean NumberSeries schoolStudentNumbers() { return new NumberSeries("STUDENT", "Students"); }
    @Bean NumberSeries schoolApplicationNumbers() { return new NumberSeries("APPLY", "Applications to the school"); }
    @Bean NumberSeries schoolLetterNumbers() { return new NumberSeries("LETTER", "Letters of the school"); }
    @Bean
    ModuleManifest schoolManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Teach.WORK, "Take the register, and give marks and homework, in their own classes", false), new Permission(Teach.ALL, "Do this in every class", false, Staff.NOTHING),
                new Permission(PLAN, "Make the timetable, and find somebody for lessons", false, Staff.NOTHING), new Permission(NEXT, "Move classes to the next year", false, Staff.NOTHING), new Permission(MONEY, "Charge fees, take payments and make invoices for students", false, Staff.NOTHING),
                new Permission(REPORTS, "See the reports of the school", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the school", false, Staff.NOTHING)));
        for (var key : List.of(STUDENT, ENROLMENT, APPLICATION, ABSENCE, BEHAVIOUR, LETTER, CLASS, COURSE, EXAM, CARD, HOMEWORK, NOTICE, AWAY, NOT_FREE, YEAR, HOLIDAY, PERIOD, LEVEL, SUBJECT, SCALE, FEE_PLAN)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("school", "School", List.of("contacts", "catalogue", "accounting"), all);
    }

    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    // ---- set up

    @Bean
    RecordType schoolYear(DSLContext db) {
        return RecordType.forSetUp(YEAR, "School year", "School years", "school.year", "name", Field.text("name", "Name, such as 2026-27").asRequired().searchable(), date("firstDay", "First day").asRequired(), date("lastDay", "Last day").asRequired(),
                Field.lines("terms", "Terms", "school.term", Field.text("name", "Name").asRequired(), date("firstDay", "First day").asRequired(), date("lastDay", "Last day").asRequired(), decimal("weight", "Weight in the mark of the year").startingWith("1")))
                .sortedBy("-firstDay").beforeSave(d -> {
                    order(d, "firstDay", "lastDay");
                    LocalDate end = null;
                    for (var t : d.lines("terms")) {
                        t.putIfAbsent("weight", BigDecimal.ONE);
                        if (t.get("weight") instanceof BigDecimal w && w.signum() < 0) d.problem("terms", "A weight cannot be below zero.");
                        if (!(t.get("firstDay") instanceof LocalDate a) || !(t.get("lastDay") instanceof LocalDate b)) continue;
                        if (b.isBefore(a)) d.problem("terms", t.get("name") + " ends before it starts.");
                        if (end != null && !a.isAfter(end)) d.problem("terms", t.get("name") + " starts before the term above it ends.");
                        if (d.get("firstDay") != null && a.isBefore(d.date("firstDay")) || d.get("lastDay") != null && b.isAfter(d.date("lastDay"))) d.problem("terms", t.get("name") + " is not inside the year.");
                        end = b;
                    }
                    var id = d.isNew() ? null : d.before().id();
                    if (d.get("firstDay") != null && d.get("lastDay") != null) { var other = db.fetchOne("SELECT name FROM school.year WHERE archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND first_day <= ?::date AND last_day >= ?::date LIMIT 1", id, d.date("lastDay"), d.date("firstDay")); if (other != null) d.problem("firstDay", "These days belong to " + other.get(0) + " already."); }
                }).beforeArchive(r -> { if (used(db, "school.enrolment WHERE year_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", r.id())) throw Problem.conflict("There are students in this year."); });
    }
    @Bean RecordType schoolHoliday() { return RecordType.forSetUp(HOLIDAY, "School holiday", "School holidays", "school.holiday", "name", NAME, date("firstDay", "First day").asRequired(), date("lastDay", "Last day. Left empty, only the first")).sortedBy("-firstDay").beforeSave(d -> { d.setIfEmpty("lastDay", d.get("firstDay")); order(d, "firstDay", "lastDay"); }); }
    @Bean
    RecordType schoolPeriod(DSLContext db) {
        return RecordType.forSetUp(PERIOD, "Lesson time", "Lesson times", "school.period", "name", Field.text("name", "Name, such as 1").asRequired().searchable(), Field.text("starts", "Starts, such as 08:30").asRequired(), Field.text("ends", "Ends").asRequired(), Field.choice("kind", "Kind", "LESSON", "Lesson", "BREAK", "Break").startingWith("LESSON"))
                .sortedBy("starts").beforeSave(d -> {
                    d.setIfEmpty("kind", "LESSON");
                    time(d, "starts");
                    time(d, "ends");
                    if (d.text("starts") != null && d.text("ends") != null && d.text("ends").compareTo(d.text("starts")) <= 0) d.problem("ends", "This is not after the start.");
                    var other = db.fetchOne("SELECT name FROM school.period WHERE archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts < ? AND ends > ? LIMIT 1", d.isNew() ? null : d.before().id(), d.text("ends"), d.text("starts"));
                    if (other != null) d.problem("starts", "This is at the same time as " + other.get(0) + ".");
                }).beforeArchive(r -> { if (used(db, "school.slot WHERE period_id = ?::uuid", r.id())) throw Problem.conflict("There are lessons at this time. Take them off the timetable first."); });
    }
    @Bean
    RecordType schoolSubject(DSLContext db) {
        return RecordType.forSetUp(SUBJECT, "School subject", "School subjects", "school.subject", "name", NAME, Field.text("code", "Short, such as MAT"), Field.text("area", "Area, such as Languages"), Field.choice("colour", "Colour", "BLUE", "Blue", "GREEN", "Green", "AMBER", "Amber", "RED", "Red", "VIOLET", "Violet", "TEAL", "Teal", "PINK", "Pink", "GREY", "Grey").hiddenInList(), NOTE)
                .beforeArchive(r -> { if (used(db, "school.course c JOIN school.class k ON k.id = c.class_id JOIN school.year y ON y.id = k.year_id WHERE c.subject_id = ?::uuid AND c.archived_at IS NULL AND y.last_day >= current_date", r.id())) throw Problem.conflict("Classes of this year have this subject."); });
    }
    @Bean
    RecordType schoolScale(DSLContext db) {
        return RecordType.forSetUp(SCALE, "Grade scale", "Grade scales", "school.scale", "name", NAME, Field.lines("steps", "Grades", "school.scale_step", decimal("least", "From, %").asRequired(), Field.text("grade", "Grade, such as A").asRequired(), decimal("points", "Points"), Field.text("words", "In words")), yes("standard", "For every level that has no other"))
                .beforeSave(d -> {
                    if (d.lines("steps").isEmpty()) d.problem("steps", "Add the grades.");
                    // A new standard takes the place of the one before.
                    if (d.yes("standard")) db.execute("UPDATE school.scale SET standard = false WHERE standard AND id IS DISTINCT FROM ?::uuid", d.isNew() ? null : d.before().id());
                    var seen = new HashSet<BigDecimal>();
                    for (var s : d.lines("steps")) if (s.get("least") instanceof BigDecimal n) { if (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100)) > 0) d.problem("steps", "Use 0 to 100%."); if (!seen.add(n.stripTrailingZeros())) d.problem("steps", "Two grades start at " + n.toPlainString() + "%."); }
                });
    }
    @Bean
    RecordType schoolFeePlan() {
        return RecordType.forSetUp(FEE_PLAN, "Fee plan", "Fee plans", "school.fee_plan", "name", Field.text("name", "Name, such as Lower school").asRequired().searchable(),
                Field.lines("fees", "Fees, with tax", "school.fee_line", Field.text("text", "What for").asRequired(), money("amount", "Amount").asRequired(), Field.choice("every", "How often", "MONTH", "Every month", "TERM", "Every term", "YEAR", "Every year", "ONCE", "Once, in the first year").asRequired(), Field.link("itemId", "Item, for its tax and account", Catalogue.ITEM), yes("less", "Discounts count").startingWith("true")), NOTE)
                .beforeSave(d -> {
                    if (d.lines("fees").isEmpty()) d.problem("fees", "Add at least one fee.");
                    var names = new HashSet<String>();
                    for (var f : d.lines("fees")) { f.putIfAbsent("less", true); if (f.get("amount") instanceof BigDecimal n && n.signum() < 0) d.problem("fees", "An amount cannot be below zero."); if (f.get("text") instanceof String t && !names.add(t.strip().toLowerCase())) d.problem("fees", "Two fees are called " + t + "."); }
                });
    }
    @Bean
    RecordType schoolLevel(DSLContext db) {
        return RecordType.forSetUp(LEVEL, "Level", "Levels", "school.level", "name", Field.text("name", "Name, such as Grade 5").asRequired().searchable(), whole("place", "Place in the list").startingWith("0"), Field.link("nextId", "Next level. Empty for the last", LEVEL), Field.link("scaleId", "Grade scale", SCALE), Field.link("feePlanId", "Usual fee plan", FEE_PLAN), yes("open", "People can apply").startingWith("true"))
                .sortedBy("place").beforeSave(d -> { d.setIfEmpty("place", 0); if (!d.isNew() && d.before().id().equals(d.link("nextId"))) d.problem("nextId", "Choose another level."); })
                .beforeArchive(r -> { if (used(db, "school.class k JOIN school.year y ON y.id = k.year_id WHERE k.level_id = ?::uuid AND k.archived_at IS NULL AND y.last_day >= current_date", r.id())) throw Problem.conflict("There are classes of this level."); });
    }
    @Bean
    RecordType schoolClass(DSLContext db, Company.Current companies) {
        return new RecordType(CLASS, "Class", "Classes", "school.class", "name", Field.text("name", "Name, such as 5A").asRequired().searchable(), Field.link("yearId", "Year. Left empty, this or the next one", YEAR), Field.link("levelId", "Level", LEVEL).asRequired(), Field.link("teacherId", "Class teacher", Field.MEMBER), Field.text("room", "Room"), whole("seats", "Most students"), NOTE)
                .beforeSave(d -> {
                    if (d.link("yearId") == null) { var y = db.fetchOne("SELECT id FROM school.year WHERE archived_at IS NULL AND last_day >= ?::date ORDER BY first_day LIMIT 1", companies.get().today()); if (y != null) d.set("yearId", y.get(0)); else d.problem("yearId", "Add a school year first."); }
                    between(d, "seats", 1, 1000);
                    if (!d.isNew() && !java.util.Objects.equals(d.before().link("yearId"), d.link("yearId")) && used(db, "school.enrolment WHERE class_id = ?::uuid", d.before().id())) d.problem("yearId", "There are students in this class already.");
                    if (d.text("name") != null && d.link("yearId") != null && db.fetchOne("SELECT 1 FROM school.class WHERE lower(name) = lower(?) AND year_id = ?::uuid AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", d.text("name"), d.link("yearId"), d.isNew() ? null : d.before().id()) != null) d.problem("name", "There is a class with this name in this year.");
                }).beforeArchive(r -> { if (used(db, "school.enrolment WHERE class_id = ?::uuid AND state = 'ACTIVE' AND archived_at IS NULL", r.id())) throw Problem.conflict("There are students in this class."); });
    }
    @Bean
    RecordType schoolCourse(Timetable rules, DSLContext db) {
        return new RecordType(COURSE, "Subject of a class", "Subjects of classes", "school.course", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("classId", "Class", CLASS).asRequired(), Field.link("subjectId", "Subject", SUBJECT).asRequired(), Field.link("teacherId", "Teacher", Field.MEMBER), whole("lessons", "Lessons each week").startingWith("1"), Field.text("room", "Room, when it is not that of the class"),
                decimal("weight", "Weight in the average").startingWith("1").hiddenInList(), yes("split", "Part of the class has it, while others have something else").hiddenInList(), Field.text("book", "Book").hiddenInList())
                .beforeSave(rules::checkCourse).afterSave(rules::savedCourse).beforeArchive(r -> {
                    if (used(db, "school.exam WHERE course_id = ?::uuid AND archived_at IS NULL", r.id())) throw Problem.conflict("There are marks in this subject. They would be missing on report cards.");
                    db.execute("DELETE FROM school.slot WHERE course_id = ?::uuid", r.id());
                });
    }

    // ---- students

    @Bean
    RecordType schoolStudent(Students rules, Access access) {
        return new RecordType(STUDENT, "Student", "Students", "school.student", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Full name").asRequired().searchable(), Field.text("knownAs", "Known as").hiddenInList(), date("born", "Date of birth"), Field.choice("sex", "Girl or boy", SEXES).hiddenInList(), file("photo", "Photo"),
                Field.choice("state", "State", "ACTIVE", "At the school", "LEFT", "Left", "FINISHED", "Finished the school").asReadOnly(), date("joinedOn", "At the school since").startingWith("TODAY"),
                Field.lines("guardians", "Family", "school.guardian", Field.link("contactId", "Person", Contacts.CONTACT).asRequired(), Field.choice("relation", "Is the", RELATIONS).asRequired(), yes("livesWith", "Lives with them").startingWith("true"), yes("collects", "May collect the child").startingWith("true"), yes("news", "Gets our messages").startingWith("true")),
                Field.of("email", "Own email", Kind.EMAIL).hiddenInList(), Field.of("phone", "Own phone", Kind.PHONE).hiddenInList(), lng("address", "Address"), Field.text("nationality", "Nationality").hiddenInList(), Field.text("language", "Language at home").hiddenInList(), lng("health", "Allergies, medicine and illness"), lng("needs", "Help they need to learn"),
                Field.text("doctor", "Doctor and phone").hiddenInList(), Field.text("beforeSchool", "School before").hiddenInList(), date("leftOn", "Left on").asReadOnly().hiddenInList(), Field.text("leftWhy", "Why they left").asReadOnly().hiddenInList(), NOTE)
                .beforeSave(rules::check).beforeArchive(r -> { if (r.is("state", "ACTIVE")) throw Problem.conflict("Say first that this student leaves."); })
                .action(step(STUDENT, "back", "Is back at the school", true, access, r -> !r.is("state", "ACTIVE"), rules::back))
                .action(step(STUDENT, "send_page", "Send the family its page", true, access, r -> r.is("state", "ACTIVE") && !r.lines("guardians").isEmpty(), rules::sendPages));
    }
    @Bean
    RecordType schoolEnrolment(Students rules) {
        return new RecordType(ENROLMENT, "Year of a student", "Years of students", "school.enrolment", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("studentId", "Student", STUDENT).asRequired(), Field.link("classId", "Class", CLASS).asRequired(), Field.link("yearId", "Year", YEAR).asReadOnly(), whole("roll", "Number in the class. Left empty, the next"), date("startsOn", "From. Left empty, the first day of the year").hiddenInList(), date("endsOn", "Until").asReadOnly().hiddenInList(),
                Field.choice("state", "State", "ACTIVE", "In the class", "LEFT", "Left during the year", "DONE", "Finished the year").asReadOnly(), Field.link("payerId", "Who pays. Left empty, the first of the family", Contacts.CONTACT), Field.link("feePlanId", "Fee plan. Left empty, that of the level", FEE_PLAN), decimal("percent", "Own discount, %").hiddenInList(), Field.text("percentWhy", "Why").hiddenInList(), NOTE)
                .beforeSave(rules::checkYear).afterSave(rules::savedYear).beforeArchive(rules::removeYear);
    }
    @Bean RunningBillType schoolBill() { return new RunningBillType(ENROLMENT, "School fees", MONEY, MONEY, MONEY, r -> null, null, null); }

    @Bean
    RecordType schoolApplication(Students rules, Access access, DSLContext db) {
        Predicate<Rec> open = r -> List.of("NEW", "INVITED", "WAITING").contains(r.text("state"));
        return new RecordType(APPLICATION, "Application", "Applications", "school.application", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Name of the child").asRequired().searchable(), date("born", "Date of birth"), Field.choice("sex", "Girl or boy", SEXES).hiddenInList(), Field.link("levelId", "For level", LEVEL).asRequired(), Field.link("yearId", "For year", YEAR),
                Field.choice("state", "State", "NEW", "New", "INVITED", "Invited to a talk", "WAITING", "Waiting list", "OFFERED", "Offered a place", "ACCEPTED", "Accepted", "ENROLLED", "Is a student", "REFUSED", "Refused", "WITHDRAWN", "Does not want to any more").asReadOnly(),
                Field.text("parentName", "Parent").asRequired().searchable(), Field.choice("relation", "Is the", RELATIONS).startingWith("GUARDIAN").hiddenInList(), Field.of("email", "Email", Kind.EMAIL), Field.of("phone", "Phone", Kind.PHONE), lng("address", "Address"), Field.text("beforeSchool", "School now").hiddenInList(), lng("health", "Allergies, medicine and illness"), lng("wishes", "What they wrote"),
                Field.of("meetAt", "Talk or test at", Kind.MOMENT), decimal("score", "Result of the test"), date("answerBy", "Place is kept until").hiddenInList(), yes("online", "Came online").asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList(), Field.link("studentId", "Student", STUDENT).asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-number").beforeSave(rules::checkApplication).lockedWhen(r -> List.of("ENROLLED", "REFUSED", "WITHDRAWN").contains(r.text("state")) ? java.util.Optional.of("This application is finished.") : java.util.Optional.empty())
                .printed(r -> "Application", r -> null, "note", "score", "health", "contactId", "studentId", "online")
                .action(step(APPLICATION, "invite", "Invite to a talk", true, access, r -> r.is("state", "NEW") || r.is("state", "WAITING"), rules::invite)).action(step(APPLICATION, "wait", "Put on the waiting list", true, access, r -> r.is("state", "NEW") || r.is("state", "INVITED"), rules::waiting))
                .action(step(APPLICATION, "offer", "Offer a place", true, access, open, rules::offer)).action(step(APPLICATION, "accept", "They accepted", false, access, r -> r.is("state", "OFFERED"), rules::accept))
                .action(step(APPLICATION, "refuse", "Refuse", true, access, open, rules::refuse)).action(step(APPLICATION, "withdraw", "They do not want to", true, access, r -> open.test(r) || r.is("state", "OFFERED") || r.is("state", "ACCEPTED"), rules::withdraw))
                .action(step(APPLICATION, "again", "Open it again", true, access, r -> r.is("state", "REFUSED") || r.is("state", "WITHDRAWN"), rules::again));
    }
    @Bean
    OpenDocument openSchoolApplication(Students rules) {
        return new OpenDocument(APPLICATION, r -> List.of(), List.of(new OpenDocument.Answer("accept", "Accept the place", true, r -> r.is("state", "OFFERED"), g -> rules.accept(g.record())),
                new OpenDocument.Answer("withdraw", "We do not need the place", false, r -> List.of("NEW", "INVITED", "WAITING", "OFFERED", "ACCEPTED").contains(r.text("state")), g -> rules.withdraw(g.record()))));
    }
    @Bean
    RecordType schoolAbsence(Teach rules, Access access) {
        return new RecordType(ABSENCE, "Note about absence", "Notes about absence", "school.absence", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("studentId", "Student", STUDENT).asRequired(), date("firstDay", "First day").asRequired().startingWith("TODAY"), date("lastDay", "Last day. Left empty, only the first"),
                Field.choice("reason", "Reason", "ILL", "Ill", "DOCTOR", "Doctor", "FAMILY", "Family", "TRIP", "Trip or holiday", "OTHER", "Something else").asRequired(), lng("text", "More about it"), Field.choice("state", "State", "ASKED", "Parents ask", "FINE", "Excused", "REFUSED", "Not excused").asReadOnly(), yes("online", "From the page of the family").asReadOnly().hiddenInList())
                .sortedBy("-firstDay").beforeSave(rules::checkAbsence).afterSave(rules::savedAbsence)
                .action(step(ABSENCE, "allow", "Excuse", false, access, r -> !r.is("state", "FINE"), r -> rules.decide(r, true))).action(step(ABSENCE, "refuse", "Do not excuse", true, access, r -> r.is("state", "ASKED"), r -> rules.decide(r, false)));
    }
    @Bean
    RecordType schoolBehaviour(Teach rules, Access access) {
        return new RecordType(BEHAVIOUR, "Note about behaviour", "Notes about behaviour", "school.behaviour", "name", Field.text("name", "In short, such as Helped a new student").asRequired().searchable(), Field.link("studentId", "Student", STUDENT).asRequired(), date("date", "Day").startingWith("TODAY"),
                Field.choice("kind", "Kind", "PRAISE", "Praise", "CONCERN", "Worry", "INCIDENT", "Something happened", "TALK", "Talk with the family").asRequired(), whole("points", "Points, such as 2 or -1").startingWith("0"), lng("text", "What happened"), yes("share", "The family may read it"), date("nextOn", "Look at it again on"), yes("done", "Done").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(d -> { d.setIfEmpty("points", 0); between(d, "points", -100, 100); })
                .action(step(BEHAVIOUR, "done", "Nothing more to do", false, access, r -> r.get("nextOn") != null && !r.yes("done"), rules::doneBehaviour))
                .action(step(BEHAVIOUR, "tell", "Email the family", true, access, r -> true, rules::tellBehaviour));
    }
    @Bean
    RecordType schoolLetter(Students rules) {
        return new RecordType(LETTER, "Letter about a student", "Letters about students", "school.letter", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Name").asReadOnly().searchable(), Field.link("studentId", "Student", STUDENT).asRequired(), Field.choice("kind", "Kind", "ENROLLED", "Is a student here", "LEAVING", "Leaving the school", "CHARACTER", "Character", "OTHER", "Something else").asRequired(), date("date", "Date").startingWith("TODAY"),
                Field.of("text", "Text. Left empty, we write it", Kind.LONG_TEXT)).sortedBy("-number").beforeSave(rules::checkLetter)
                .printed(r -> switch (r.text("kind")) { case "ENROLLED" -> "Confirmation"; case "LEAVING" -> "Leaving certificate"; case "CHARACTER" -> "Certificate of character"; default -> "Letter"; }, r -> "Signature and stamp:\n\n\n______________________________", "kind", "name");
    }

    // ---- teaching

    @Bean
    RecordType schoolExam(Grades rules, Access access) {
        return new RecordType(EXAM, "Test or exam", "Tests and exams", "school.exam", "name", Field.text("name", "Name, such as Chapter 3").asRequired().searchable(), Field.link("courseId", "Subject of a class", COURSE).asRequired(), Field.choice("kind", "Kind", "TEST", "Test", "EXAM", "Exam", "HOMEWORK", "Homework", "PROJECT", "Project", "ORAL", "Oral").startingWith("TEST"), date("date", "Day").asRequired().startingWith("TODAY"),
                Field.text("time", "Time, such as 10:15").hiddenInList(), Field.text("room", "Room").hiddenInList(), decimal("most", "Full marks").asRequired().startingWith("100"), decimal("weight", "Weight").startingWith("1"), lng("about", "What it is about. Families see this"), yes("published", "Marks are published").asReadOnly())
                .sortedBy("-date").beforeSave(rules::checkExam).beforeArchive(r -> rules.may(r.link("courseId")))
                .action(step(EXAM, "publish", "Publish the marks", true, access, r -> !r.yes("published"), rules::publish)).action(step(EXAM, "hide", "Hide the marks again", true, access, r -> r.yes("published"), rules::hide));
    }
    @Bean
    RecordType schoolCard(Grades rules, Access access) {
        return new RecordType(CARD, "Report card", "Report cards", "school.report_card", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("enrolmentId", "Student and class", ENROLMENT).asReadOnly(), Field.text("term", "Term").asReadOnly(), date("firstDay", "From").asReadOnly().hiddenInList(), date("lastDay", "Until").asReadOnly().hiddenInList(),
                Field.lines("subjects", "Subjects", "school.card_line", Field.text("subject", "Subject").asRequired(), decimal("percent", "Mark, %"), Field.text("grade", "Grade"), Field.text("teacher", "Teacher"), Field.text("remark", "Remark")), decimal("average", "Average, %").asReadOnly(), Field.text("grade", "Grade").asReadOnly(), yes("passed", "Passed"),
                whole("place", "Place in the class").asReadOnly().hiddenInList(), whole("outOf", "Of").asReadOnly().hiddenInList(), whole("daysAbsent", "Days missed").asReadOnly().hiddenInList(), whole("daysLate", "Times late").asReadOnly().hiddenInList(), lng("remark", "From the class teacher"), Field.choice("state", "State", "DRAFT", "Not finished", "PUBLISHED", "Published").asReadOnly(), Field.of("publishedAt", "Published at", Kind.MOMENT).asReadOnly().hiddenInList())
                .createdBySystem().lockedWhen(r -> r.is("state", "PUBLISHED") ? java.util.Optional.of("The family can see this report card. Take it back to change it.") : java.util.Optional.empty())
                .printed(r -> "Report card, " + r.text("term"), r -> "Class teacher:                                        Parents:\n\n\n__________________________          __________________________", "state", "publishedAt", "enrolmentId", "term")
                .action(step(CARD, "publish", "Publish", false, access, r -> r.is("state", "DRAFT"), rules::publishCard)).action(step(CARD, "take_back", "Take back", true, access, r -> r.is("state", "PUBLISHED"), rules::takeBackCard));
    }
    @Bean
    RecordType schoolHomework(Teach rules) {
        return new RecordType(HOMEWORK, "Homework", "Homework", "school.homework", "name", Field.text("name", "In short, such as Read chapter 4").asRequired().searchable(), Field.link("courseId", "Subject of a class", COURSE).asRequired(), date("givenOn", "Given on").startingWith("TODAY").hiddenInList(), date("dueOn", "Until").asRequired(), lng("text", "What to do"), file("file", "File"), yes("answer", "Students can answer online"))
                .sortedBy("-dueOn").beforeSave(rules::checkHomework);
    }
    @Bean
    RecordType schoolNotice(Families rules, Access access) {
        return new RecordType(NOTICE, "Notice to families", "Notices to families", "school.notice", "name", Field.text("name", "Title").asRequired().searchable(), date("date", "Day").startingWith("TODAY"), Field.of("text", "Text", Kind.LONG_TEXT).asRequired().hiddenInList(), file("file", "File"), Field.link("levelId", "Only this level", LEVEL), Field.link("classId", "Only this class", CLASS),
                Field.text("question", "Question to answer with yes or no, such as May your child come with us?").hiddenInList(), date("answerBy", "Answer until").hiddenInList(), Field.choice("state", "State", "DRAFT", "Draft", "SENT", "Sent").asReadOnly(), Field.of("sentAt", "Sent at", Kind.MOMENT).asReadOnly().hiddenInList(), date("remindedOn", "Last reminder").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::checkNotice).lockedWhen(r -> r.is("state", "SENT") ? java.util.Optional.of("Families got this. Send another notice to correct it.") : java.util.Optional.empty())
                .action(step(NOTICE, "send", "Send to the families", true, access, r -> r.is("state", "DRAFT"), rules::send)).action(step(NOTICE, "remind", "Remind who did not answer", true, access, r -> r.is("state", "SENT") && r.text("question") != null, rules::remind));
    }
    @Bean
    RecordType schoolAway(DSLContext db) {
        return new RecordType(AWAY, "Teacher who is away", "Teachers who are away", "school.away", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("memberId", "Teacher", Field.MEMBER).asRequired(), date("firstDay", "First day").asRequired().startingWith("TODAY"), date("lastDay", "Last day. Left empty, only the first"), NOTE)
                .sortedBy("-firstDay").beforeSave(d -> {
                    d.setIfEmpty("lastDay", d.get("firstDay"));
                    order(d, "firstDay", "lastDay");
                    if (d.link("memberId") != null) d.set("name", db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", d.link("memberId")).get(0));
                });
    }

    @Bean
    RecordType schoolNotFree(DSLContext db, Timetable timetable) {
        return new RecordType(NOT_FREE, "Time a teacher cannot come", "Times teachers cannot come", "school.not_free", "name", Field.text("name", "Name").asReadOnly().searchable(), Field.link("memberId", "Teacher", Field.MEMBER).asRequired(),
                Field.choice("day", "Every", "MONDAY", "Monday", "TUESDAY", "Tuesday", "WEDNESDAY", "Wednesday", "THURSDAY", "Thursday", "FRIDAY", "Friday", "SATURDAY", "Saturday", "SUNDAY", "Sunday").asRequired(), Field.link("periodId", "Only this lesson. Empty for the whole day", PERIOD), NOTE)
                .sortedBy("name").beforeSave(timetable::checkNotFree);
    }
}
