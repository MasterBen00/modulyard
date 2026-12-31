package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class LearningTypes {

    /** Named like the right to change records, which is what the ready-made Staff role gets. */
    static final String LEARN = "learning.own.edit", REPORTS = "learning.reports.view", SETTINGS = "learning.settings.manage";

    private static final Field COURSE_LINK = Field.link("courseId", "Course", COURSE).asReadOnly(), ENROLMENT_LINK = Field.link("enrolmentId", "Learner", ENROLMENT).asReadOnly().hiddenInList();

    /** Business papers stay as they are: the law asks for them, and the contact on them has no name any more. */
    @Bean
    static com.modulyard.platform.PersonalData learningPersonalData() {
        return new com.modulyard.platform.PersonalData(
                com.modulyard.platform.PersonalData.Place.of("Course sign-ups", "learning.registration").where("lower(t.email) = who.email").delete(),
                com.modulyard.platform.PersonalData.Place.of("Questions under lessons", "learning.talk").where("t.enrolment_id IN (SELECT id FROM learning.enrolment WHERE contact_id = who.contact)").erase("text = 'Erased'"),
                com.modulyard.platform.PersonalData.Place.of("Course links", "learning.link").delete(),
                com.modulyard.platform.PersonalData.Place.of("Places in bought courses", "learning.seat").erase("name = 'Erased person'"),
                com.modulyard.platform.PersonalData.Place.of("Badges", "learning.badge_given").delete(),
                com.modulyard.platform.PersonalData.Place.of("Certificates", "learning.certificate").erase("learner = 'Erased person'"),
                com.modulyard.platform.PersonalData.Place.of("Courses", "learning.enrolment").erase("learner = 'Erased person'"));
    }

    @Bean static ModuleTables learningTables() { return new ModuleTables("learning", List.of("contacts", "catalogue")); }
    @Bean NumberSeries learningNumbers() { return new NumberSeries("CRT", "Certificates"); }

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field number(String name, String title) { return Field.of(name, title, Kind.DECIMAL).asReadOnly(); }
    private static Field name() { return Field.text("name", "Name").asReadOnly().searchable(); }

    private static Action act(Access access, String type, String key, String title, boolean confirm, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r.id()); run.accept(r); });
    }

    private static Consumer<Rec> stays(String why) { return r -> { throw Problem.conflict(why); }; }

    static final String TEAM = "learning.team";

    @Bean
    RecordType learningCourse(Courses courses, Access access, org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.SkillBook> skills) {
        var fields = new java.util.ArrayList<Field>(List.of(Field.text("name", "Name").asRequired().searchable(), Field.of("about", "About it, for learners", Kind.LONG_TEXT).hiddenInList(),
                Field.choice("state", "State", "DRAFT", "Not published", "LIVE", "Open", "CLOSED", "Closed for new learners").asReadOnly().startingWith("DRAFT"), whole("liveNumber", "Version").asReadOnly(),
                whole("daysToFinish", "Days to finish. Empty for no due date"), whole("laterWeeks", "Ask this many weeks after the end whether it helped. Empty to ask nothing").hiddenInList(), Field.of("staffJoin", "Staff can join by themselves", Kind.YES_NO), Field.of("publicJoin", "Everybody can register on the public page", Kind.YES_NO),
                Field.of("talk", "Learners ask under each lesson, and see what others ask", Kind.YES_NO).hiddenInList(),
                Field.lines("needs", "Courses to finish first", "learning.course_need", Field.link("courseId", "Course", COURSE).asRequired()), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList()));
        var teaches = SkillGaps.teaches(skills);
        if (teaches != null) fields.add(teaches);
        return new RecordType(COURSE, "Course", "Courses", "learning.course", "name", fields.toArray(Field[]::new))
                .beforeSave(d -> { courses.check(d); if (teaches != null) SkillGaps.check(d); }).afterSave(courses::saved).beforeArchive(courses::archive)
                .action(act(access, COURSE, "close", "Close for new learners", true, r -> r.is("state", "LIVE"), courses::close))
                .action(act(access, COURSE, "open", "Open for new learners", false, r -> r.is("state", "CLOSED"), courses::open));
    }

    @Bean
    RecordType learningRule(Rules rules, Access access) {
        return RecordType.forSetUp(Rules.RULE, "Course rule", "Course rules", "learning.rule", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("courseId", "Course", COURSE), Field.link("pathId", "Or a learning path", Rules.PATH),
                Field.choice("who", "Who has to take it", "EVERYBODY", "Everybody who signs in", "ROLE", "Everybody with a role", "DEPARTMENT", "A department, from HR", "POSITION", "A position, from HR").asRequired().startingWith("EVERYBODY"),
                Field.link("roleId", "Role", Field.ROLE).hiddenInList(), Field.link("departmentId", "Department", "organisation.department").hiddenInList(), Field.text("position", "Position, as it is called in HR").hiddenInList(),
                Field.of("since", "Only people who came on this day or later", Kind.DATE).hiddenInList(), whole("days", "Days to finish. Empty for what the course says").hiddenInList(),
                whole("renewBefore", "Start again this many days before a certificate ends").startingWith("30").hiddenInList(), Field.of("active", "In use", Kind.YES_NO).startingWith("true"))
                .beforeSave(rules::check).action(act(access, Rules.RULE, "now", "Look now", false, r -> r.yes("active"), rules::now));
    }

    @Bean
    RecordType learningPath(Rules rules) {
        return new RecordType(Rules.PATH, "Learning path", "Learning paths", "learning.path", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("about", "About it", Kind.LONG_TEXT).hiddenInList(),
                Field.lines("courses", "Courses, in the order people take them", "learning.path_course", Field.link("courseId", "Course", COURSE).asRequired())).beforeSave(rules::checkPath);
    }

    @Bean
    RecordType learningBank(Courses courses) {
        return new RecordType(BANK, "Question bank", "Question banks", "learning.bank", "name", Field.text("name", "Name").asRequired().searchable(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList()).afterSave(courses::bankSaved);
    }

    @Bean
    RecordType learningQuestion(Courses courses) {
        return new RecordType(QUESTION, "Question", "Questions", "learning.question", "name", Field.text("name", "Question").asRequired().searchable(), Field.link("bankId", "Question bank", BANK).asRequired(),
                Field.choice("kind", "Kind", "ONE", "One right choice", "MANY", "Several right choices", "SHORT", "Short answer", "OPEN", "Open answer, marked by a person").asRequired().startingWith("ONE"), Field.of("points", "Points", Kind.DECIMAL).startingWith("1"),
                Field.lines("choices", "Choices, for a question with choices", "learning.question_choice", Field.text("choice", "Choice").asRequired(), Field.of("correct", "Right", Kind.YES_NO)),
                Field.of("accepted", "Right short answers, one on each line. Capitals do not matter", Kind.LONG_TEXT).hiddenInList(), Field.of("explanation", "Explanation, shown with the right answer", Kind.LONG_TEXT).hiddenInList())
                .sortedBy("createdAt").beforeSave(courses::checkQuestion);
    }

    @Bean
    RecordType learningEnrolment(Enrolments enrolments, Access access) {
        return new RecordType(ENROLMENT, "Learner", "Learners", "learning.enrolment", "name", name().hiddenInList(), Field.text("learner", "Learner").asReadOnly().searchable(), COURSE_LINK,
                Field.choice("state", "State", "ACTIVE", "Learning", "DONE", "Finished", "STOPPED", "Stopped").asReadOnly(), whole("progress", "Progress %").asReadOnly(), number("score", "Quiz score %"), Field.of("dueOn", "Due", Kind.DATE), Field.of("completedOn", "Finished on", Kind.DATE).asReadOnly(),
                Field.choice("how", "Added", "PERSON", "By name", "ROLE", "With a role", "DEPARTMENT", "With a department", "POSITION", "With a position", "RULE", "By a rule", "SELF", "Joined", "PUBLIC", "Registered on the public page", "BOUGHT", "Bought it", "REQUIRED", "Required by a published issue").asReadOnly().hiddenInList(), Field.of("openUntil", "Paid until", Kind.DATE).asReadOnly().hiddenInList(),
                Field.link("userId", "Signs in as", Field.MEMBER).asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-createdAt").beforeSave(enrolments::check).beforeArchive(stays("Stop this person instead, so what they did is kept."))
                .lockedWhen(r -> r.is("state", "ACTIVE") ? Optional.empty() : Optional.of(r.is("state", "DONE") ? "This course is finished." : "This person was stopped."))
                .action(act(access, ENROLMENT, "stop", "Stop", true, r -> r.is("state", "ACTIVE"), enrolments::stop))
                .action(act(access, ENROLMENT, "again", "Let them go on", false, r -> r.is("state", "STOPPED"), enrolments::again));
    }

    @Bean
    RecordType learningSession(ClassDates dates, Access access) {
        return new RecordType(SESSION, "Session", "Sessions", "learning.session", "name", name(), COURSE_LINK, Field.text("topic", "Lesson").asReadOnly().hiddenInList(), Field.choice("kind", "Kind", "CLASSROOM", "Classroom", "ONLINE", "Online").asRequired(),
                Field.of("date", "Date", Kind.DATE).asRequired(), Field.text("starts", "Time, such as 14:30").asRequired(), whole("minutes", "Minutes").asRequired().hiddenInList(), Field.text("place", "Place").hiddenInList(), Field.text("link", "Address to join online").hiddenInList(),
                Field.link("trainerId", "Trainer", Field.MEMBER), Field.link("classId", "Class", CLASS).asReadOnly().hiddenInList(), whole("places", "Places").asRequired(), whole("taken", "Taken").asReadOnly(), Field.choice("state", "State", "PLANNED", "Planned", "CANCELLED", "Cancelled").asReadOnly().startingWith("PLANNED"), Field.of("startsAt", "Starts", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("note", "Note for us", Kind.LONG_TEXT).hiddenInList())
                .createdBySystem().sortedBy("-date").beforeSave(dates::check).beforeArchive(stays("Cancel this session instead, so everybody is told."))
                .lockedWhen(r -> r.is("state", "CANCELLED") ? Optional.of("This session was cancelled. Plan a new one instead.") : Optional.empty())
                .action(act(access, SESSION, "cancel", "Cancel session", true, r -> r.is("state", "PLANNED"), dates::cancel));
    }

    @Bean
    RecordType learningAttempt() {
        return new RecordType(ATTEMPT, "Quiz attempt", "Quiz attempts", "learning.attempt", "name", name(), COURSE_LINK, ENROLMENT_LINK, Field.text("quiz", "Quiz").asReadOnly().hiddenInList(), whole("number", "Attempt").asReadOnly(),
                Field.choice("state", "State", "OPEN", "Not submitted", "WAITING", "Waits for marking", "MARKED", "Marked").asReadOnly(), number("score", "Score %"), number("points", "Points").hiddenInList(), number("most", "Out of").hiddenInList(), Field.of("passed", "Passed", Kind.YES_NO).asReadOnly(),
                Field.of("late", "Ended by the time limit", Kind.YES_NO).asReadOnly().hiddenInList(), Field.of("startedAt", "Started", Kind.MOMENT).asReadOnly().hiddenInList(), Field.of("submittedAt", "Submitted", Kind.MOMENT).asReadOnly())
                .createdBySystem().sortedBy("-startedAt").beforeArchive(stays("Attempts are kept, so a result can always be explained.")).lockedWhen(r -> Optional.of("An attempt never changes."));
    }

    @Bean
    RecordType learningAssignment() {
        return new RecordType(ASSIGNMENT, "Assignment", "Assignments", "learning.assignment", "name", name(), COURSE_LINK, ENROLMENT_LINK, Field.text("task", "Assignment").asReadOnly().hiddenInList(), whole("number", "Time handed in").asReadOnly().hiddenInList(),
                Field.choice("state", "State", "WAITING", "Waits for marking", "PASSED", "Passed", "AGAIN", "Has to be done again").asReadOnly(), number("points", "Points"), number("most", "Out of"), number("pass", "To pass").hiddenInList(), Field.of("feedback", "Feedback", Kind.LONG_TEXT).asReadOnly().hiddenInList(),
                Field.of("handedInAt", "Handed in", Kind.MOMENT).asReadOnly(), Field.of("markedAt", "Marked", Kind.MOMENT).asReadOnly().hiddenInList(), Field.link("markedById", "Marked by", Field.MEMBER).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-handedInAt").beforeArchive(stays("Assignments are kept, so a result can always be explained.")).lockedWhen(r -> Optional.of("What was handed in never changes."));
    }

    @Bean
    RecordType learningCertificate(Certificates certificates, Access access) {
        return new RecordType(CERTIFICATE, "Certificate", "Certificates", "learning.certificate", "number", Field.text("number", "Number").asReadOnly().searchable(), Field.text("learner", "Name").asReadOnly().searchable(), Field.text("course", "Course").asReadOnly().searchable(),
                Field.of("issuedOn", "Issued", Kind.DATE).asReadOnly(), Field.of("expiresOn", "Valid until", Kind.DATE).asReadOnly(), Field.choice("state", "State", "VALID", "Issued", "WITHDRAWN", "Withdrawn").asReadOnly().startingWith("VALID"), Field.text("code", "Check code").asReadOnly().hiddenInList(),
                Field.link("courseId", "Course page", COURSE).asReadOnly().hiddenInList(), ENROLMENT_LINK, Field.link("userId", "Signs in as", Field.MEMBER).asReadOnly().hiddenInList(), Field.link("contactId", "Contact", Contacts.CONTACT).asReadOnly().hiddenInList())
                .createdBySystem().sortedBy("-issuedOn").beforeArchive(stays("Withdraw this certificate instead, so its check page says so.")).lockedWhen(r -> Optional.of("A certificate never changes."))
                .action(act(access, CERTIFICATE, "withdraw", "Withdraw", true, r -> r.is("state", "VALID"), certificates::withdraw));
    }

    @Bean
    ModuleManifest learningManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(LEARN, "Take courses, and join open ones", false, Staff.USUAL), new Permission(REPORTS, "See learning reports", false, Staff.NOTHING), new Permission(TEAM, "See how far the people of the own department are", false, Staff.NOTHING), new Permission(SETTINGS, "Change learning settings", false, Staff.NOTHING),
                new Permission(Requirements.VIEW, "See mandatory learning evidence", false, Staff.NOTHING),
                new Permission(Requirements.ISSUE, "Publish a course requirement for a staff role", false, Staff.NOTHING),
                new Permission(Requirements.EXEMPT, "Approve a mandatory learning exemption", false, Staff.NOTHING)));
        // Staff learn. What others do and score, and the right answers, are for trainers.
        for (var key : List.of(COURSE, Rules.PATH, Rules.RULE, BANK, QUESTION, ENROLMENT, CLASS, SESSION, ATTEMPT, ASSIGNMENT, CERTIFICATE, com.modulyard.learning.Learning.BADGE, com.modulyard.learning.Learning.OFFER, com.modulyard.learning.Learning.PURCHASE)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> t.permissions().forEach(p -> all.add(p.forStaff(Staff.NOTHING))));
        return new ModuleManifest("learning", "Learning", List.of("contacts", "catalogue"), all);
    }
}
