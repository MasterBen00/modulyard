package com.modulyard;

import static com.modulyard.Fill.with;
import static com.modulyard.SchoolDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SchoolTest extends IntegrationTest {

    private static int mails(String to, String subject) { return everything().sql("SELECT count(*)::int FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ?").param(to).param(subject + "%").query(Integer.class).single(); }

    @Test
    void studentsHaveOneClassAYearAndClassesGetFull() {
        var s = new SchoolDesk(signUp("Classes"));
        var ada = s.student("Ada");
        var year = s.enrol(ada);
        var v = s.values(YEAR, year);
        assertThat(v.get("roll").asInt()).isEqualTo(1);
        assertThat(v.get("name").asString()).isEqualTo("Ada, 5A, This year");
        assertThat(v.get("payerId").toString()).contains(s.parent);
        assertThat(v.get("feePlanId").toString()).contains(s.plan);
        assertThat(s.values(STUDENT, ada).get("number").asString()).startsWith("STUDENT-");
        var other = s.klass("5B", s.level);
        assertThat(s.tryEnrol(ada, other).is(422).body().toString()).contains("has a class in this year already");
        s.enrol(s.student("Ben"));
        assertThat(s.tryEnrol(s.student("Cy"), s.klass, "roll", 1).is(422).body().toString()).contains("has this number");
        s.enrol(s.student("Dan"));
        var eva = s.student("Eva");
        assertThat(s.tryEnrol(eva, s.klass).is(422).body().toString()).contains("full");
        var evas = s.tryEnrol(eva, other).ok().body().get("id").asString();
        assertThat(s.edit(YEAR, evas, "classId", s.klass).is(422).body().toString()).contains("full");
        // Changing the class gives the next number there.
        s.edit(YEAR, year, "classId", other).ok();
        assertThat(s.values(YEAR, year).get("roll").asInt()).isEqualTo(2);
        s.edit(YEAR, evas, "classId", s.klass).ok();

        // Leaving frees the place, and coming back takes it again.
        assertThat(s.owner.post("/api/records/school.student/" + ada + "/archive").status()).isEqualTo(409);
        s.owner.post("/api/school/students/" + ada + "/leave", with("on", day(0), "why", "Moved away")).ok();
        assertThat(s.values(STUDENT, ada).get("state").asString()).isEqualTo("LEFT");
        assertThat(s.values(YEAR, year).get("state").asString()).isEqualTo("LEFT");
        s.owner.post("/api/school/students/" + ada + "/leave", with("on", day(0))).is(409);
        assertThat(s.values("school.letter", Fill.add(s.owner, "school.letter", with("studentId", ada, "kind", "LEAVING"))).get("text").asString()).contains("Ada").contains("Moved away");
        assertThat(s.owner.post("/api/records/school.letter", with("studentId", ada, "kind", "ENROLLED")).is(422).body().toString()).contains("not at the school");
        s.act(STUDENT, ada, "back").ok();
        assertThat(s.values(YEAR, year).get("state").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void feesAreChargedOnceWithTheBetterDiscount() {
        var s = new SchoolDesk(signUp("Fees"));
        // Ada is older, so Ben is the second child of the same payer.
        var ada = s.enrol(s.student("Ada", "born", day(-4500)));
        var ben = s.tryEnrol(s.student("Ben", "born", day(-4000)), s.klass, "percent", 5).ok().body().get("id").asString();
        int months = 0;
        for (var m = YearMonth.from(s.first); !m.isAfter(YearMonth.from(day(0))); m = m.plusMonths(1)) months++;
        s.owner.post("/api/school/fees", with()).ok();
        assertThat(s.charged(ada)).isEqualByComparingTo(BigDecimal.valueOf(100L * months + 30 + 50));
        assertThat(s.charged(ben)).as("10% for the second child is better than their own 5%").isEqualByComparingTo(BigDecimal.valueOf(90L * months + 30 + 50));
        assertThat(s.bill(ben).toString()).contains("brother or sister here");
        assertThat(s.owner.post("/api/school/fees", with()).ok().body().get("count").asInt()).isZero();
        s.owner.post("/api/accounting/running/" + YEAR + "/" + ada + "/payments", with("amount", 80, "accountId", Books.account(s.owner), "method", "CASH")).ok();
        s.owner.post("/api/accounting/running/" + YEAR + "/" + ada + "/invoice", with()).ok();
        assertThat(s.owner.post("/api/records/" + YEAR + "/" + ada + "/archive").is(409).body().toString()).contains("fees or payments");
        var report = s.owner.get("/api/reports/school.fees").ok().body().get("result").get("rows");
        assertThat(report).as("two students and the total").hasSize(3);

        // A bill that is still open to anybody who sees the page of the family, and to nobody else.
        var visitor = new Browser();
        var children = visitor.get(s.page(s.parent)).ok().body().get("children");
        assertThat(children).hasSize(2);
        assertThat(children.get(0).get("bills").get(0).get("lines")).hasSize(months + 2);
        var aunt = Fill.add(s.owner, "contacts.contact", with("name", "Aunt", "kind", "PERSON"));
        s.student("Cy", "guardians", List.of(with("contactId", aunt, "relation", "OTHER"), with("contactId", s.parent, "relation", "FATHER")));
        assertThat(visitor.get(s.page(aunt)).ok().body().get("children").get(0).get("bills")).isEmpty();
    }

    @Test
    void theTimetableKnowsWhenATeacherCannotCome() {
        var s = new SchoolDesk(signUp("Part time"));
        var free = "school.not_free";
        var id = Fill.add(s.owner, free, with("memberId", s.me, "day", "MONDAY"));
        assertThat(s.values(free, id).get("name").asString()).endsWith(", Monday");
        Fill.add(s.owner, free, with("memberId", s.me, "day", "TUESDAY", "periodId", s.one));
        assertThat(s.owner.post("/api/school/lessons", with("course", s.maths, "day", "MONDAY", "period", s.two)).is(409).body().toString()).contains("cannot come on Monday");
        s.owner.post("/api/school/lessons", with("course", s.maths, "day", "TUESDAY", "period", s.one)).is(409);
        assertThat(s.owner.post("/api/school/timetable/fill", with("year", s.year)).ok().body().get("left")).isEmpty();
        var lessons = s.owner.get("/api/school/timetable?teacher=" + s.me + "&year=" + s.year).ok().body().get("lessons");
        for (var l : lessons) {
            assertThat(l.get("day").asString()).isNotEqualTo("MONDAY");
            if (l.get("day").asString().equals("TUESDAY")) assertThat(l.get("period").asString()).isEqualTo(s.two);
        }
        // Lessons that stand already have to move first.
        s.owner.post("/api/records/" + free, with("memberId", s.me, "day", lessons.get(0).get("day").asString(), "periodId", lessons.get(0).get("period").asString())).is(422);
    }

    @Test
    void theTimetableHasNoClashes() {
        var s = new SchoolDesk(signUp("Timetable"));
        var other = s.klass("5B", s.level, "room", "Room 2");
        var subject = Fill.add(s.owner, "school.subject", with("name", "Science"));
        var science = s.course(other, subject, "teacherId", s.me, "lessons", 3);
        var put = with("course", s.maths, "day", "MONDAY", "period", s.one);
        var slot = s.owner.post("/api/school/lessons", put).ok().body().get("id").asString();
        assertThat(s.owner.post("/api/school/lessons", with("course", s.music, "day", "MONDAY", "period", s.one)).is(409).body().toString()).contains("5A has another lesson");
        assertThat(s.owner.post("/api/school/lessons", with("course", science, "day", "MONDAY", "period", s.one)).is(409).body().toString()).contains("teaches 5A");
        // Two halves of a class can have different subjects at once.
        String french = s.course(s.klass, Fill.add(s.owner, "school.subject", with("name", "French")), "split", true, "lessons", 1), latin = s.course(s.klass, Fill.add(s.owner, "school.subject", with("name", "Latin")), "split", true, "lessons", 1);
        s.owner.post("/api/school/lessons", with("course", french, "day", "TUESDAY", "period", s.one)).ok();
        s.owner.post("/api/school/lessons", with("course", latin, "day", "TUESDAY", "period", s.one)).ok();
        s.owner.post("/api/school/lessons", with("course", s.maths, "day", "TUESDAY", "period", s.one)).is(409);

        var filled = s.owner.post("/api/school/timetable/fill", with("year", s.year)).ok().body();
        assertThat(filled.get("left")).isEmpty();
        assertThat(filled.get("placed").asInt()).isEqualTo(4 + 2 + 3);
        var lessons = s.owner.get("/api/school/timetable?teacher=" + s.me + "&year=" + s.year).ok().body().get("lessons");
        assertThat(lessons).hasSize(8);
        var seen = new java.util.HashSet<String>();
        for (var l : lessons) assertThat(seen.add(l.get("day").asString() + l.get("period").asString())).as("one place at a time").isTrue();
        // The subject is spread over the week.
        var days = new java.util.HashSet<String>();
        for (var l : lessons) if (l.get("className").asString().equals("5A")) days.add(l.get("day").asString());
        assertThat(days).hasSize(5);

        // A new teacher who is busy then is refused.
        var bob = addMember(s.owner, "Manager");
        var bobs = bob.me().get("userId").asString();
        s.edit(COURSE, science, "teacherId", bobs).ok();
        var free = with("course", science, "day", "MONDAY", "period", s.one);
        if (s.owner.post("/api/school/lessons", free).status() == 200) assertThat(s.edit(COURSE, science, "teacherId", s.me).is(409).body().toString()).contains("teaches 5A");

        // While somebody is away, only people who are free can take the lesson.
        int monday = Math.floorMod(1 - day(0).getDayOfWeek().getValue(), 7);
        s.owner.post("/api/school/timetable/clear", with("klass", other)).ok();
        Fill.add(s.owner, "school.away", with("memberId", s.me, "firstDay", day(monday)));
        var gaps = s.owner.get("/api/school/cover?date=" + day(monday)).ok().body().get("lessons");
        assertThat(gaps).isNotEmpty();
        assertThat(s.owner.get("/api/watch").status()).isIn(200, 404);
        var people = s.owner.get("/api/school/cover/free?slot=" + slot + "&date=" + day(monday)).ok().body();
        assertThat(texts(people, "id")).containsExactly(bobs);
        s.owner.put("/api/school/cover", with("slot", slot, "date", day(monday), "teacher", bobs, "cancelled", false, "note", "Page 12")).ok();
        s.owner.put("/api/school/cover", with("slot", slot, "date", day(monday + 1), "teacher", bobs, "cancelled", false)).is(409);
        assertThat(bob.get("/api/school/day?date=" + day(monday)).ok().body().get("lessons").toString()).contains("Page 12");
        assertThat(s.owner.get("/api/school/day?date=" + day(monday)).ok().body().get("lessons").toString()).doesNotContain("Page 12");
    }

    @Test
    void theRegisterTellsTheFamilyOnce() {
        var s = new SchoolDesk(signUp("Register"));
        String ada = s.student("Ada"), ben = s.student("Ben"), a = s.enrol(ada), b = s.enrol(ben);
        s.mark(1, a, "HERE").is(409);
        s.mark(0, a, "SLEEPING").is(422);
        s.mark(0, UUID.randomUUID().toString(), "HERE").is(409);
        s.mark(0, a, "ABSENT").ok();
        s.mark(0, a, "ABSENT").ok();
        assertThat(mails(s.email, "Ada is not at school")).isEqualTo(1);
        assertThat(s.register(0).get("pupils").get(0).get("state").asString()).isEqualTo("ABSENT");

        // The family explains it on its page, and the school excuses it.
        var visitor = new Browser();
        var page = s.page(s.parent);
        visitor.post(page + "/absent", with("student", ada, "firstDay", day(-30), "reason", "ILL")).is(422);
        visitor.post(page + "/absent", with("student", UUID.randomUUID(), "firstDay", day(0), "reason", "ILL")).is(404);
        visitor.post(page + "/absent", with("student", ada, "firstDay", day(0), "lastDay", day(1), "reason", "ILL")).ok();
        visitor.post(page + "/absent", with("student", ada, "firstDay", day(1), "reason", "ILL")).is(409);
        assertThat(s.register(0).get("pupils").get(0).get("asked").asBoolean()).isTrue();
        var note = everything().sql("SELECT id::text FROM school.absence WHERE student_id = ?::uuid").param(ada).query(String.class).single();
        s.act(ABSENCE, note, "allow").ok();
        assertThat(s.register(0).get("pupils").get(0).get("state").asString()).isEqualTo("EXCUSED");
        // Somebody with a note is excused by itself and nobody gets an email.
        Fill.add(s.owner, ABSENCE, with("studentId", ben, "firstDay", day(-1), "reason", "TRIP"));
        s.mark(-1, b, "ABSENT").ok();
        assertThat(s.register(-1).get("pupils").get(1).get("state").asString()).isEqualTo("EXCUSED");
        assertThat(mails(s.email, "Ben is not at school")).isZero();
        Fill.add(s.owner, "school.holiday", with("name", "Storm", "firstDay", day(-2)));
        assertThat(s.mark(-2, a, "HERE").is(409).body().toString()).contains("Storm");

        var about = s.owner.get("/api/school/students/" + ada).ok().body();
        assertThat(about.get("excused").asInt()).isEqualTo(1);
        assertThat(texts(about.get("siblings"), "name")).containsExactly("Ben");
        assertThat(s.owner.get("/api/reports/school.absent").ok().body().get("result").get("rows")).hasSize(2);
    }

    @Test
    void marksBecomeReportCards() {
        var s = new SchoolDesk(signUp("Marks"));
        String ada = s.student("Ada"), a = s.enrol(ada), b = s.enrol(s.student("Ben"));
        String small = s.exam(s.maths, -20, 20, 1), big = s.exam(s.maths, -10, 100, 3), song = s.exam(s.music, -5, 10, 1);
        assertThat(s.give(s.maths, small, a, 21).is(422).body().toString()).contains("0 to 20");
        s.give(s.maths, small, a, 20).ok();
        s.give(s.maths, big, a, 60).ok();
        s.give(s.music, song, a, 10).ok();
        s.give(s.maths, small, b, 5).ok();
        s.owner.put("/api/school/marks", with("course", s.maths, "marks", List.of(with("exam", big, "enrolment", b, "missed", true)))).ok();
        assertThat(s.edit(EXAM, small, "most", 10).is(422).body().toString()).contains("has 20 already");
        assertThat(s.owner.post("/api/records/" + EXAM, with("name", "Late", "courseId", s.maths, "date", day(300))).is(422).body().toString()).contains("not in the school year");
        var sheet = s.owner.get("/api/school/marks?course=" + s.maths + "&from=" + s.first + "&to=" + day(30)).ok().body();
        // (100 * 1 + 60 * 3) / 4, and a missed test counts zero.
        assertThat(sheet.get("rows").get(0).get("average").asDouble()).isEqualTo(70);
        assertThat(sheet.get("rows").get(0).get("grade").asString()).isEqualTo("B");
        assertThat(sheet.get("rows").get(1).get("average").asDouble()).isEqualTo(6.3);

        // Families see marks after they are published.
        var visitor = new Browser();
        var page = s.page(s.parent);
        assertThat(visitor.get(page).ok().body().get("children").get(0).get("marks")).isEmpty();
        s.act(EXAM, small, "publish").ok();
        var child = visitor.get(page).ok().body().get("children").get(0);
        assertThat(child.get("marks")).hasSize(1);
        assertThat(child.get("average").asDouble()).as("only what is published").isEqualTo(100);

        var cards = with("klass", s.klass, "term", s.term);
        assertThat(s.owner.post("/api/school/cards", cards).ok().body().get("made").asInt()).isEqualTo(2);
        var card = everything().sql("SELECT id::text FROM school.report_card WHERE enrolment_id = ?::uuid").param(a).query(String.class).single();
        var v = s.values(CARD, card);
        // Mathematics counts three times: (70 * 3 + 100) / 4.
        assertThat(v.get("average").asDouble()).isEqualTo(77.5);
        assertThat(v.get("place").asInt()).isEqualTo(1);
        assertThat(v.get("passed").asBoolean()).isTrue();
        s.edit(CARD, card, "remark", "Very good").ok();
        s.give(s.maths, big, a, 80).ok();
        s.owner.post("/api/school/cards", cards).ok();
        assertThat(s.values(CARD, card).get("average").asDouble()).isEqualTo(88.8);
        assertThat(s.values(CARD, card).get("remark").asString()).isEqualTo("Very good");
        s.act(CARD, card, "publish").ok();
        assertThat(mails(s.email, "Report card of Ada")).isEqualTo(1);
        assertThat(s.owner.post("/api/school/cards", cards).ok().body().get("kept").asInt()).isEqualTo(1);
        assertThat(visitor.get(page).ok().body().get("children").get(0).get("cards").get(0).get("subjects")).hasSize(2);
        assertThat(s.edit(CARD, card, "remark", "Changed").status()).isIn(409, 422);

        // The year is made of its terms: only the first has marks so far.
        s.owner.post("/api/school/cards", with("klass", s.klass)).ok();
        assertThat(everything().sql("SELECT average FROM school.report_card WHERE enrolment_id = ?::uuid AND term = 'This year'").param(a).query(BigDecimal.class).single()).isEqualByComparingTo("88.8");
    }

    @Test
    void aTeacherWorksOnlyInTheirOwnClasses() {
        var s = new SchoolDesk(signUp("Teachers"));
        var rights = new HashMap<String, Object>(Map.of("school.teach.work", "ALL"));
        for (var t : List.of("student", "enrolment", "class", "course", "exam", "report_card", "homework", "absence")) for (var r : List.of("view", "create", "edit")) rights.put("school." + t + "." + r, "ALL");
        s.owner.post("/api/roles", Map.of("name", "Teacher of ours", "permissions", rights)).ok();
        var tom = addMember(s.owner, "Teacher of ours");
        var a = s.enrol(s.student("Ada"));
        String maths = s.exam(s.maths, -3, 10, 1), music = s.exam(s.music, -3, 10, 1);
        s.edit(COURSE, s.music, "teacherId", tom.me().get("userId").asString()).ok();
        var from = "&from=" + s.first + "&to=" + day(30);
        tom.get("/api/school/marks?course=" + s.music + from).ok();
        tom.get("/api/school/marks?course=" + s.maths + from).is(403);
        tom.put("/api/school/marks", with("course", s.music, "marks", List.of(with("exam", music, "enrolment", a, "points", 9, "missed", false)))).ok();
        tom.put("/api/school/marks", with("course", s.maths, "marks", List.of(with("exam", maths, "enrolment", a, "points", 9, "missed", false)))).is(403);
        // A mark of one subject cannot go into a test of another one.
        tom.put("/api/school/marks", with("course", s.music, "marks", List.of(with("exam", maths, "enrolment", a, "points", 9, "missed", false)))).is(404);
        tom.post("/api/records/" + EXAM, with("name", "Mine", "courseId", s.maths, "date", day(0))).is(403);
        tom.post("/api/records/school.homework", with("name", "Mine", "courseId", s.maths, "dueOn", day(1))).is(403);
        tom.put("/api/school/register", with("klass", s.klass, "date", day(0), "marks", List.of(with("enrolment", a, "state", "HERE")))).ok();
        var other = s.klass("5B", s.level);
        tom.put("/api/school/register", with("klass", other, "date", day(0), "marks", List.of())).is(403);
        assertThat(tom.post("/api/school/cards", with("klass", s.klass, "term", s.term)).is(403).body().toString()).contains("class teacher");
        tom.post("/api/school/fees", with()).is(403);
        tom.get("/api/school/settings").is(403);
        tom.get("/api/school/move?klass=" + s.klass).is(403);
    }

    @Test
    void familiesAnswerAndStudentsHandInHomework() {
        var s = new SchoolDesk(signUp("Families"));
        String ada = s.student("Ada"), ben = s.student("Ben");
        s.enrol(ada);
        s.enrol(ben);
        var visitor = new Browser();
        var page = s.page(s.parent);
        visitor.get("/api/open/school/" + s.owner.companyId() + "/family/" + UUID.randomUUID()).is(404);
        visitor.get("/api/open/school/" + signUp("Other school").companyId() + page.substring(page.indexOf("/family"))).is(404);

        var trip = Fill.add(s.owner, NOTICE, with("name", "Trip", "text", "We go out.", "question", "May your child come?", "answerBy", day(3)));
        assertThat(visitor.get(page).ok().body().get("children").get(0).get("notices")).as("a draft is not shown").isEmpty();
        s.act(NOTICE, trip, "send").ok();
        assertThat(mails(s.email, "Trip")).as("one email for two children").isEqualTo(1);
        visitor.post(page + "/answer", with("student", ada, "notice", trip, "yes", true)).ok();
        s.act(NOTICE, trip, "remind").ok();
        s.act(NOTICE, trip, "remind").is(409);
        assertThat(mails(s.email, "Please answer: Trip")).as("one a day").isEqualTo(1);
        visitor.post(page + "/answer", with("student", ben, "notice", trip, "yes", false, "text", "He is away")).ok();
        s.act(NOTICE, trip, "remind").is(409);
        assertThat(s.owner.get("/api/school/notices/" + trip).ok().body().toString()).contains("He is away").contains("Karim");
        // A notice for another level is not theirs.
        var six = Fill.add(s.owner, NOTICE, with("name", "For six", "text", "Hello", "levelId", s.up));
        s.act(NOTICE, six, "send").is(409);

        var work = Fill.add(s.owner, "school.homework", with("name", "Read", "courseId", s.maths, "dueOn", day(3), "answer", true));
        // A student has an own page: homework, but no notes and no money.
        var own = s.owner.get("/api/school/students/" + ada + "/page").ok().body().get("address").asString();
        var mine = "/api/open/school/" + s.owner.companyId() + "/family/" + own.substring(own.lastIndexOf('/') + 1);
        assertThat(visitor.get(mine).ok().body().get("parent").asBoolean()).isFalse();
        visitor.post(mine + "/homework", with("student", ada, "homework", work, "text", "My answer")).ok();
        visitor.post(mine + "/homework", with("student", ben, "homework", work, "text", "For him")).is(404);
        visitor.post(mine + "/absent", with("student", ada, "firstDay", day(0), "reason", "ILL")).is(403);
        var answers = s.owner.get("/api/school/homework/" + work).ok().body().get("answers");
        assertThat(answers.get(0).get("text").asString()).isEqualTo("My answer");
        s.owner.put("/api/school/homework/" + work, with("answers", List.of(with("enrolment", answers.get(0).get("enrolment").asString(), "state", "GOOD", "comment", "Well done")))).ok();
        visitor.post(mine + "/homework", with("student", ada, "homework", work, "text", "Again")).is(409);
        // A new address makes the old one useless.
        s.owner.post("/api/school/students/" + ada + "/new-page", with()).ok();
        visitor.get(mine).is(404);
        visitor.get(page).is(404);
    }

    @Test
    void anApplicationBecomesAStudent() {
        var s = new SchoolDesk(signUp("Applying"));
        var visitor = new Browser();
        var open = "/api/open/school/" + s.owner.companyId() + "/apply";
        assertThat(visitor.get(open).ok().body().get("levels")).hasSize(2);
        var address = newEmail();
        var form = with("child", "Zoe Martin", "born", day(-3800), "level", s.level, "year", s.year, "name", "Claire Martin", "relation", "MOTHER", "email", address, "health", "Asthma");
        assertThat(visitor.post(open, form).is(422).body().toString()).contains("agree");
        form.put("agreed", true);
        var number = visitor.post(open, form).ok().body().get("number").asString();
        visitor.post(open, form).is(409);
        assertThat(mails(address, "We got your application " + number)).isEqualTo(1);
        var id = everything().sql("SELECT id::text FROM school.application WHERE number = ? AND company_id = ?").param(number).param(s.owner.companyId()).query(String.class).single();
        s.act(APPLY, id, "invite").is(409);
        s.edit(APPLY, id, "meetAt", day(2) + "T10:00:00Z").ok();
        s.act(APPLY, id, "invite").ok();
        s.act(APPLY, id, "offer").ok();
        var token = emailedToken(address);
        assertThat(token).isNotBlank();
        s.act(APPLY, id, "accept").ok();
        var student = s.owner.post("/api/school/applications/" + id + "/enrol", with("klass", s.klass)).ok().body().get("id").asString();
        s.owner.post("/api/school/applications/" + id + "/enrol", with("klass", s.klass)).is(409);
        assertThat(s.values(STUDENT, student).get("health").asString()).isEqualTo("Asthma");
        assertThat(s.values(STUDENT, student).get("guardians")).hasSize(1);
        s.settings("applyOpen", false);
        visitor.get(open).is(404);
        // A program that fills in every field gets a friendly answer and nothing happens.
        form.put("website", "https://spam.example");
        visitor.post(open, form).ok();
        assertThat(everything().sql("SELECT count(*)::int FROM school.application WHERE company_id = ?").param(s.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void theNextYearStartsWithTheSameClasses() {
        var s = new SchoolDesk(signUp("Next year"));
        String ada = s.student("Ada"), a = s.enrol(ada), ben = s.student("Ben"), b = s.enrol(ben), cy = s.student("Cy"), c = s.enrol(cy);
        s.klass("6A", s.up);
        var exam = s.exam(s.maths, -5, 10, 1);
        s.give(s.maths, exam, a, 9).ok();
        s.give(s.maths, exam, b, 1).ok();
        assertThat(s.owner.post("/api/records/school.year", with("name", "Wrong", "firstDay", day(100), "lastDay", day(400))).is(422).body().toString()).contains("This year already");
        var next = Fill.add(s.owner, "school.year", with("name", "Next year", "firstDay", day(230), "lastDay", day(500)));
        assertThat(s.owner.post("/api/school/years/" + next + "/copy", with("from", s.year)).ok().body().get("count").asInt()).isEqualTo(2);
        s.owner.post("/api/school/years/" + next + "/copy", with("from", s.year)).is(409);
        var plan = s.owner.get("/api/school/move?klass=" + s.klass).ok().body();
        var how = texts(plan.get("students"), "how");
        assertThat(how).as("Ben did not pass, so somebody has to decide").containsExactly("UP", "WAIT", "UP");
        var target = plan.get("students").get(0).get("to").asString();
        var same = plan.get("targets").get(0).get("id").asString();
        s.owner.post("/api/school/move", List.of(with("enrolment", a, "how", "UP", "to", target), with("enrolment", b, "how", "REPEAT", "to", same), with("enrolment", c, "how", "LEFT"))).ok();
        assertThat(everything().sql("SELECT k.name FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE e.student_id = ?::uuid AND e.year_id = ?::uuid").param(ada).param(next).query(String.class).single()).isEqualTo("6A");
        assertThat(everything().sql("SELECT k.name FROM school.enrolment e JOIN school.class k ON k.id = e.class_id WHERE e.student_id = ?::uuid AND e.year_id = ?::uuid").param(ben).param(next).query(String.class).single()).isEqualTo("5A");
        assertThat(s.values(STUDENT, cy).get("state").asString()).isEqualTo("LEFT");
        assertThat(s.values(YEAR, a).get("state").asString()).isEqualTo("DONE");
        assertThat(s.owner.post("/api/school/move", List.of(with("enrolment", a, "how", "UP", "to", target))).ok().body().get("count").asInt()).as("not twice").isZero();
        // The new year has not begun, so nothing is charged for it, and admission is charged once in a life.
        s.owner.post("/api/school/fees", with()).ok();
        assertThat(everything().sql("SELECT count(*)::int FROM accounting.running_charge k JOIN accounting.running_bill b ON b.id = k.bill_id JOIN school.enrolment e ON e.id = b.record_id WHERE e.year_id = ?::uuid").param(next).query(Integer.class).single()).isZero();
    }
}
