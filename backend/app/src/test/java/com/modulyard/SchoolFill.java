package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.RentalDesk.with;
import static com.modulyard.SchoolDesk.*;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class SchoolFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var s = new SchoolDesk(owner);
        add(owner, "school.holiday", with("name", "Break", "firstDay", day(100), "lastDay", day(110)));
        var student = s.student("Ada");
        var year = s.enrol(student);
        var slot = owner.post("/api/school/lessons", with("course", s.maths, "day", day(0).getDayOfWeek().name(), "period", s.one)).ok().body().get("id").asString();
        owner.put("/api/school/cover", with("slot", slot, "date", day(0), "cancelled", true, "note", "Fire drill")).ok();
        s.mark(0, year, "LATE").ok();
        var exam = s.exam(s.maths, -3, 20, 1);
        s.give(s.maths, exam, year, 15).ok();
        owner.post("/api/school/cards", with("klass", s.klass, "term", s.term)).ok();
        var work = add(owner, "school.homework", with("name", "Read", "courseId", s.maths, "dueOn", day(3), "answer", true));
        owner.put("/api/school/homework/" + work, with("answers", List.of(with("enrolment", year, "state", "GOOD")))).ok();
        add(owner, ABSENCE, with("studentId", student, "firstDay", day(5), "reason", "DOCTOR"));
        add(owner, "school.behaviour", with("name", "Helped", "studentId", student, "kind", "PRAISE", "points", 1));
        var notice = add(owner, NOTICE, with("name", "Trip", "text", "We go out.", "question", "May your child come?"));
        s.act(NOTICE, notice, "send").ok();
        owner.post("/api/school/notices/" + notice, with("student", student, "yes", true)).ok();
        add(owner, "school.letter", with("studentId", student, "kind", "ENROLLED"));
        add(owner, "school.away", with("memberId", s.me, "firstDay", day(20)));
        add(owner, "school.not_free", with("memberId", s.me, "day", "SUNDAY", "periodId", s.two));
        add(owner, APPLY, with("name", "Zoe", "levelId", s.level, "parentName", "Claire", "email", s.email));
        owner.post("/api/school/fees", with()).ok();
        owner.get("/api/school/students/" + student + "/page").ok();
    }
}
