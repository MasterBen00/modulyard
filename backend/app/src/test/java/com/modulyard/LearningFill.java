package com.modulyard;

import static com.modulyard.LearningDesk.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class LearningFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var d = new LearningDesk(owner);
        var page = d.openPage();
        Map<String, Object> read = page("Read this"), quiz = d.quiz("Small quiz"), task = task("Write this"), meeting = meeting("Meet us");
        var first = d.course("Filled first", content(true, page("Only page")));
        var show = lesson("PRACTICE", "Show it");
        var course = d.course("Filled course", content(false, read, quiz, task, meeting), "publicJoin", true, "needs", List.of(Map.of("courseId", first)));
        d.courseFile(first, "notes.txt", "Some notes".getBytes());
        var bought = d.draft("Filled package");
        var play = CoursePackage.lesson(d, bought, CoursePackage.scorm("1.2", "Lift"));
        d.publish(bought, content(true, play));
        owner.post(MY + "/" + d.enrol(bought, owner) + "/lessons/" + key(play) + "/play").ok();
        var before = d.enrol(first, owner);
        for (var l : view(owner, MY, before).get("parts").get(0).get("lessons")) owner.post(MY + "/" + before + "/lessons/" + l.get("key").asString() + "/done").ok();
        owner.put(MY + "/" + before + "/feedback", Map.of("stars", 4, "text", "Fine")).ok();
        owner.post(API + "/courses/" + first + "/requirements", Map.of("role", owner.roleId("Owner"),
                "version", 1, "due", LocalDate.now().plusDays(10))).ok();
        var mine = d.enrol(course, owner);
        take(owner, mine, quiz, 3);
        owner.post(MY + "/" + mine + "/lessons/" + key(task) + "/assignment", Map.of("text", "My work")).ok();
        owner.post(MY + "/" + mine + "/sessions/" + d.session(course, meeting, 5, 4)).ok();
        d.edit(owner, ENROLMENT, mine, "dueOn", LocalDate.now().plusDays(1)).ok();
        Fill.add(owner, "learning.path", Map.of("name", "First month", "courses", List.of(Map.of("courseId", first))));
        Fill.add(owner, "learning.rule", Map.of("name", "Everybody", "courseId", first, "who", "EVERYBODY", "active", true));
        Fill.add(owner, "learning.class", Map.of("name", "Evening", "courseId", course, "startsOn", LocalDate.now().toString(), "kind", "CLASSROOM", "place", "Hall", "places", 5, "times", List.of(Map.of("day", "MONDAY", "starts", "18:00", "minutes", 60)), "breaks", List.of(Map.of("fromOn", "2026-01-01", "untilOn", "2026-01-02")), "learners", List.of(Map.of("enrolmentId", mine))));
        d.edit(owner, COURSE, course, "talk", true).ok();
        owner.post(MY + "/" + mine + "/lessons/" + key(read) + "/talk", Map.of("text", "Why?")).ok();
        owner.daily();
        d.enrol(course, outsider(d.contact("Filled learner", "filled-learner@example.test"))).ok();
        var practical = d.course("Filled practice", content(false, show));
        d.enrol(practical, outsider(d.contact("Filled beginner", "filled-beginner@example.test"))).ok();
        var other = owner.post("/api/records/learning.enrolment/find", Map.of("filters", List.of(Map.of("field", "learner", "operator", "is", "value", "Filled beginner")))).ok().body().get("rows").get(0).get("id").asString();
        owner.post(API + "/enrolments/" + other + "/sign/" + key(show), Map.of("passed", false, "note", "Once more")).ok();
        IntegrationTest.everything().sql("INSERT INTO learning.later_answer (company_id, enrolment_id) SELECT company_id, id FROM learning.enrolment WHERE id = ?::uuid").param(other).update();
        d.owner.post(page + "/register", Map.of("course", course, "name", "Asks", "email", "asks-to-learn@example.test")).ok();
        owner.put(API + "/settings", Map.of("pageOn", true, "title", "Learn with us", "remindBefore", 3, "remindAfter", 1, "points", true)).ok();
        Fill.add(owner, "learning.badge", Map.of("name", "First course", "needs", "COURSES", "amount", 1));
        var unit = Fill.add(owner, "catalogue.unit", Map.of("name", "Place in a course", "symbol", "pl", "decimals", 0));
        var item = Fill.add(owner, "catalogue.item", Map.of("name", "Sold course", "kind", "SERVICE", "unitId", unit, "state", "ACTIVE"));
        var offer = Fill.add(owner, "learning.offer", Map.of("name", "Sold course", "itemId", item, "active", true, "courses", List.of(Map.of("courseId", first))));
        // A purchase comes from a paid document, and those live in modules that may not be there.
        IntegrationTest.everything().sql("""
                WITH bought AS (INSERT INTO learning.purchase (company_id, name, offer_id, contact_id, source_type, source_id, places, paid_on, state)
                    SELECT o.company_id, 'Bought', o.id, c.id, 'filled', uuidv7()::text, 2, current_date, 'PAID' FROM learning.offer o JOIN contacts.contact c ON c.company_id = o.company_id WHERE o.id = ?::uuid LIMIT 1 RETURNING company_id, id, contact_id),
                     seat AS (INSERT INTO learning.seat (company_id, purchase_id, contact_id) SELECT company_id, id, contact_id FROM bought)
                INSERT INTO learning.seat_link (company_id, purchase_id, token_hash, ends_at) SELECT company_id, id, uuid_send(id), now() + interval '1 day' FROM bought""").param(offer).update();
        // Without a foreign key, as the skill lives in a module that may not be there.
        IntegrationTest.everything().sql("INSERT INTO learning.course_skill (company_id, parent_id, position, skill_id, level) SELECT company_id, id, 0, uuidv7(), 3 FROM learning.course WHERE id = ?::uuid").param(course).update();
        owner.daily();
    }
}
