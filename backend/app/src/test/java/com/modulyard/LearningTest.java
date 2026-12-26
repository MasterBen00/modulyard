package com.modulyard;

import static com.modulyard.LearningDesk.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LearningTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static <T> List<T> together(int people, java.util.function.IntFunction<T> work) throws Exception {
        var start = new CyclicBarrier(people);
        try (var pool = Executors.newFixedThreadPool(people)) {
            var all = new ArrayList<Callable<T>>();
            for (int i = 0; i < people; i++) {
                int me = i;
                all.add(() -> {
                    start.await();
                    return work.apply(me);
                });
            }
            var found = new ArrayList<T>();
            for (var f : pool.invokeAll(all)) found.add(f.get());
            return found;
        }
    }

    private static int count(String sql, Object... values) { return everything().sql("SELECT count(*) FROM " + sql).params(values).query(Integer.class).single(); }
    private static int sql(String sql, Object... values) { return everything().sql(sql).params(values).update(); }
    private static String problem(Answer a) { return a.body().toString(); }

    // ---- questions and publishing

    @Test
    void questionsNeedARightAnswer() {
        var d = new LearningDesk(signUp("Questions"));
        d.tryQuestion(d.bank, "ONE", "None right", "choices", List.of(choice("A", false), choice("B", false))).is(422);
        d.tryQuestion(d.bank, "ONE", "Two right", "choices", List.of(choice("A", true), choice("B", true))).is(422);
        d.tryQuestion(d.bank, "MANY", "One choice", "choices", List.of(choice("A", true))).is(422);
        d.tryQuestion(d.bank, "SHORT", "No answer").is(422);
        d.tryQuestion(d.bank, "OPEN", "With choices", "choices", List.of(choice("A", true))).is(422);
        d.tryQuestion(d.bank, "OPEN", "Worth nothing", "points", 0).is(422);
        d.tryQuestion(d.bank, "OPEN", "Fine").ok();
    }

    @Test
    void publishingSaysWhatIsMissingAndAVersionNeverChanges() {
        var d = new LearningDesk(signUp("Publishing"));
        var course = d.draft("Unfinished");
        assertThat(problem(d.publish(course).is(422))).contains("Add at least one lesson.");
        var saved = d.save(course, content(true, lesson("PAGE", "Empty", "blocks", List.of()), lesson("QUIZ", "No bank", "quiz", with("draws", List.of(), "pass", 50)), d.quiz("Too many", "draws", List.of(with("bank", d.bank, "count", 9))),
                lesson("PAGE", "Bad link", "blocks", List.of(with("type", "LINK", "text", "Click", "url", "javascript:alert(1)"))))).ok().body();
        assertThat(saved.get("issues").toString()).contains("“Empty” is empty.", "“No bank” has no questions.", "asks 9 questions from a bank that has only 3", "“Bad link” has a link without a complete address");
        d.publish(course).is(422);
        d.enrol(course, user(d.owner)).is(409);

        d.publish(course, content(true, page("Good")));
        // Two trainers who work from the same draft do not overwrite each other.
        d.owner.put(API + "/courses/" + course, Map.of("saved", 1, "content", content(true, page("Other")))).is(409);
        assertThatThrownBy(() -> sql("UPDATE learning.course_version SET note = 'x' WHERE course_id = ?::uuid", course)).hasMessageContaining("never changes");
        assertThatThrownBy(() -> sql("DELETE FROM learning.course_version WHERE course_id = ?::uuid", course)).hasMessageContaining("never changes");
    }

    @Test
    void coursesCannotNeedEachOther() {
        var d = new LearningDesk(signUp("Circles"));
        var a = d.draft("A");
        var b = d.draft("B", "needs", List.of(Map.of("courseId", a)));
        var c = d.draft("C", "needs", List.of(Map.of("courseId", b)));
        assertThat(problem(d.edit(d.owner, COURSE, a, "needs", List.of(Map.of("courseId", c))).is(422))).contains("nobody could start either");
        d.edit(d.owner, COURSE, a, "needs", List.of(Map.of("courseId", a))).is(422);
    }

    // ---- quizzes

    @Test
    void rightAnswersNeverLeaveTheServerBeforeSubmitting() {
        var d = new LearningDesk(signUp("Secrets"));
        var quiz = d.quiz("Quiz", "attempts", 2);
        var course = d.course("Secret course", content(true, quiz));
        var ann = addMember(d.owner, "Staff");
        var mine = d.enrol(course, ann);
        var id = start(ann, mine, quiz).ok().body().get("id").asString();
        // Everything a learner can ask for before submitting, as the browser gets it.
        for (var path : List.of(MY, MY + "/" + mine, MY + "/" + mine + "/lessons/" + key(quiz), MY + "/attempts/" + id)) {
            var raw = new String(ann.download("GET", path, null).body());
            assertThat(raw).doesNotContain("correct", "accepted", "explanation", "Secret why", "Paris", "\"right\"");
        }
        assertThat(ann.get(MY + "/attempts/" + id).ok().body().get("questions")).hasSize(3);
        for (var type : List.of(QUESTION, BANK, ATTEMPT, COURSE, ENROLMENT, ASSIGNMENT, CERTIFICATE)) ann.post("/api/records/" + type + "/find", Map.of()).is(403);
        ann.get(API + "/courses/" + course).is(403);
        ann.get(API + "/attempts/" + id).is(403);
        // Not even the trainer sees them of an open attempt, and saving tells nothing.
        d.owner.get(API + "/attempts/" + id).is(409);
        var sheet = ann.get(MY + "/attempts/" + id).ok().body();
        assertThat(ann.put(MY + "/attempts/" + id + "/answers", with("answers", answers(sheet, 1), "seq", 1)).ok().body().toString()).doesNotContain("Paris", "points");

        // Failed with one attempt left: the marks, but not yet the answers.
        var failed = submit(ann, id, answers(sheet, 1), 2).ok().body();
        assertThat(failed.get("passed").asBoolean()).isFalse();
        assertThat(failed.toString()).contains("\"points\"").doesNotContain("Secret why", "Paris\"]");
        failed.get("questions").forEach(q -> assertThat(q.get("right").isNull() && q.get("accepted").isNull()).isTrue());
        assertThat(missing(view(ann, MY, mine))).containsExactly("Pass the quiz “Quiz”: your best score is 33.33%, and 60% is needed. 1 attempt is left");
        // Passed: now everything.
        var passed = take(ann, mine, quiz, 3);
        assertThat(passed.get("score").asString()).isEqualTo("100");
        assertThat(passed.toString()).contains("Secret why one", "Paris city");
        start(ann, mine, quiz).is(409);
    }

    @Test
    void anAttemptKeepsItsQuestionsAndMarks() {
        var d = new LearningDesk(signUp("Kept"));
        var question = d.owner.post("/api/records/" + QUESTION + "/find", Map.of()).ok().body().get("rows").get(0).get("id").asString();
        var quiz = d.quiz("Quiz", "show", "MARKS");
        var course = d.course("Kept course", content(true, quiz, page("After")));
        var mine = d.enrol(course, d.owner);
        var done = take(d.owner, mine, quiz, 3);
        d.edit(d.owner, QUESTION, question, "name", "Something else", "points", 7).ok();
        d.publish(course, content(true, quiz, page("After")));
        var again = d.owner.get(MY + "/attempts/" + done.get("id").asString()).ok().body();
        assertThat(again).isEqualTo(done);
        assertThat(again.toString()).contains("Which one is a fruit").doesNotContain("Something else");
        for (var change : List.of("questions = '[]'", "marks = '{}'", "points = 1", "answers = '{}'", "rules = '{}'"))
            assertThatThrownBy(() -> sql("UPDATE learning.attempt SET " + change + " WHERE id = ?::uuid", done.get("id").asString())).hasMessageContaining("never change");
        // Somebody new gets the new question.
        var ann = addMember(d.owner, "Staff");
        var hers = d.enrol(course, ann);
        assertThat(ann.get(MY + "/attempts/" + start(ann, hers, quiz).ok().body().get("id").asString()).ok().body().toString()).contains("Something else");
    }

    @Test
    void startingAndSubmittingManyTimesAtOnceCountsOnce() throws Exception {
        var d = new LearningDesk(signUp("Clicks"));
        var quiz = d.quiz("Quiz", "attempts", 1);
        var course = d.course("Click course", content(true, quiz));
        var mine = d.enrol(course, d.owner);
        var started = together(8, i -> start(d.owner, mine, quiz).ok().body().get("id").asString());
        assertThat(started).containsOnly(started.getFirst());
        var id = started.getFirst();
        var sheet = d.owner.get(MY + "/attempts/" + id).ok().body();
        // Half of them send other answers. The first one counts, and all get that same result.
        var results = together(8, i -> submit(d.owner, id, answers(sheet, i % 2 == 0 ? 3 : 2), 1).ok().body());
        assertThat(results).containsOnly(results.getFirst());
        assertThat(results.getFirst().get("passed").asBoolean()).isTrue();
        assertThat(count("learning.attempt WHERE enrolment_id = ?::uuid", mine)).isEqualTo(1);
        assertThat(count("learning.certificate WHERE enrolment_id = ?::uuid", mine)).isEqualTo(1);
        assertThat(count("platform.record_history WHERE record_id = ?::uuid AND action LIKE 'submitted%'", id)).isEqualTo(1);
    }

    @Test
    void theServerKeepsTheTimeAndWhatWasSaved() {
        var d = new LearningDesk(signUp("Time"));
        var quiz = d.quiz("Quiz", "minutes", 10, "attempts", 3);
        var course = d.course("Timed course", content(true, quiz));
        var mine = d.enrol(course, d.owner);
        var id = start(d.owner, mine, quiz).ok().body().get("id").asString();
        var at = MY + "/attempts/" + id;
        var sheet = d.owner.get(at).ok().body();
        assertThat(sheet.get("secondsLeft").asInt()).isBetween(590, 600);
        d.owner.put(at + "/answers", with("answers", answers(sheet, 2), "seq", 5)).ok();
        // An older save that arrives late changes nothing.
        d.owner.put(at + "/answers", with("answers", Map.of(), "seq", 4)).ok();
        assertThat(d.owner.get(at).ok().body().get("answers")).hasSize(3);
        // Answers to questions nobody asked are left out.
        d.owner.put(at + "/answers", with("answers", Map.of(UUID.randomUUID().toString(), Map.of("text", "x")), "seq", 6)).ok();
        assertThat(d.owner.get(at).ok().body().get("answers")).isEmpty();
        d.owner.put(at + "/answers", with("answers", answers(sheet, 2), "seq", 7)).ok();

        // After the time only the saved answers count: two right, though three are sent now.
        sql("UPDATE learning.attempt SET ends_at = now() - interval '1 minute' WHERE id = ?::uuid", id);
        var late = submit(d.owner, id, answers(sheet, 3), 8).ok().body();
        assertThat(late.get("late").asBoolean()).isTrue();
        assertThat(late.get("points").asString()).isEqualTo("2");
        assertThat(submit(d.owner, id, answers(sheet, 3), 9).ok().body()).isEqualTo(late);
        assertThat(d.owner.put(at + "/answers", with("answers", Map.of(), "seq", 10)).ok().body().get("open").asBoolean()).isFalse();
    }

    @Test
    void anAttemptThatNobodyEndsIsEndedByAJob() {
        var d = new LearningDesk(signUp("Left"));
        var quiz = d.quiz("Quiz", "minutes", 10, "attempts", 1);
        var course = d.course("Left course", content(true, quiz));
        var mine = d.enrol(course, d.owner);
        var id = start(d.owner, mine, quiz).ok().body().get("id").asString();
        sql("UPDATE learning.attempt SET ends_at = now() - interval '1 minute' WHERE id = ?::uuid", id);
        sql("UPDATE platform.job SET run_at = now() WHERE kind = 'learning_close' AND payload->>'attempt' = ?", id);
        worker.runWaiting();
        assertThat(everything().sql("SELECT state FROM learning.attempt WHERE id = ?::uuid").param(id).query(String.class).single()).isEqualTo("MARKED");
        assertThat(missing(view(d.owner, MY, mine))).containsExactly("Pass the quiz “Quiz”: your best score is 0%, and 60% is needed. No attempts are left, so ask your trainer");
        start(d.owner, mine, quiz).is(409);
        d.owner.post(API + "/enrolments/" + mine + "/extra/" + key(quiz)).ok();
        assertThat(take(d.owner, mine, quiz, 3).get("passed").asBoolean()).isTrue();
    }

    @Test
    void openAnswersWaitForATrainer() {
        var d = new LearningDesk(signUp("Open"));
        var bank = d.bank("Open");
        d.question(bank, "OPEN", "Tell us", "points", 4);
        var quiz = d.quiz("Quiz", "draws", List.of(with("bank", d.bank), with("bank", bank)), "pass", 80);
        var course = d.course("Open course", content(true, quiz));
        var ann = addMember(d.owner, "Staff");
        var mine = d.enrol(course, ann);
        var waiting = take(ann, mine, quiz, 7);
        assertThat(waiting.get("state").asString()).isEqualTo("WAITING");
        assertThat(waiting.get("score").isNull()).isTrue();
        assertThat(missing(view(ann, MY, mine))).containsExactly("The quiz “Quiz” waits for marking");
        start(ann, mine, quiz).is(409);
        var id = waiting.get("id").asString();
        assertThat(d.owner.get(API + "/marking").ok().body().toString()).contains(id);
        String open = null;
        for (var q : d.owner.get(API + "/attempts/" + id).ok().body().get("result").get("questions")) if (q.get("kind").asString().equals("OPEN")) open = q.get("key").asString();
        d.owner.post(API + "/attempts/" + id + "/mark", Map.of("marks", Map.of())).is(422);
        d.owner.post(API + "/attempts/" + id + "/mark", Map.of("marks", Map.of(open, Map.of("points", 5)))).is(422);
        ann.post(API + "/attempts/" + id + "/mark", Map.of("marks", Map.of(open, Map.of("points", 4)))).is(403);
        d.owner.post(API + "/attempts/" + id + "/mark", Map.of("marks", Map.of(open, Map.of("points", 3, "note", "Nice")))).ok();
        d.owner.post(API + "/attempts/" + id + "/mark", Map.of("marks", Map.of(open, Map.of("points", 0)))).is(409);
        var result = ann.get(MY + "/attempts/" + id).ok().body();
        assertThat(result.get("score").asString()).isEqualTo("85.71");
        assertThat(result.toString()).contains("Nice");
        assertThat(view(ann, MY, mine).get("state").asString()).isEqualTo("DONE");
    }

    // ---- finishing

    @Test
    void aCertificateNeedsEveryRuleAndNotCompleteSaysWhatIsMissing() {
        var d = new LearningDesk(signUp("Rules"));
        Map<String, Object> read = page("Read"), quiz = d.quiz("Quiz"), task = task("Work"), meeting = meeting("Meet"), extra = lesson("PAGE", "Extra", "required", false);
        var before = page("First page");
        var first = d.course("First", content(true, before));
        var course = d.course("Main", content(false, read, quiz, task, meeting, extra), "needs", List.of(Map.of("courseId", first)));
        var ann = addMember(d.owner, "Staff");
        var mine = d.enrol(course, ann);
        assertThat(missing(view(ann, MY, mine))).containsExactly("Finish the course “First” first", "Read the lesson “Read”", "Pass the quiz “Quiz”: 60% is needed", "Hand in the assignment “Work”", "Attend the session “Meet”: choose a date");
        // The server says no as well, not only the page.
        ann.post(MY + "/" + mine + "/lessons/" + key(read) + "/done").is(409);
        start(ann, mine, quiz).is(409);
        read(ann, d.enrol(first, ann), before);

        read(ann, mine, read);
        // Only a page is done by saying so.
        for (var other : List.of(quiz, task, meeting)) ann.post(MY + "/" + mine + "/lessons/" + key(other) + "/done").is(404);
        take(ann, mine, quiz, 2);
        var hand = MY + "/" + mine + "/lessons/" + key(task) + "/assignment";
        ann.post(hand, Map.of("text", " ")).is(422);
        ann.post(hand, Map.of("text", "First try")).ok();
        ann.post(hand, Map.of("text", "Pressed twice")).ok();
        assertThat(count("learning.assignment WHERE enrolment_id = ?::uuid", mine)).isEqualTo(1);
        var work = d.owner.get(API + "/marking").ok().body().get(0).get("id").asString();
        d.owner.post(API + "/assignments/" + work + "/mark", Map.of("points", 4)).is(422);
        d.owner.post(API + "/assignments/" + work + "/mark", Map.of("points", 4, "feedback", "Say more")).ok();
        assertThat(missing(view(ann, MY, mine))).containsExactly("Hand in the assignment “Work” again: it got 4 points, and 6 are needed", "Attend the session “Meet”: choose a date");
        ann.post(hand, Map.of("text", "Second try")).ok();
        d.owner.post(API + "/assignments/" + d.owner.get(API + "/marking").ok().body().get(0).get("id").asString() + "/mark", Map.of("points", 6)).ok();

        var session = d.session(course, meeting, 1, 5);
        ann.post(MY + "/" + mine + "/sessions/" + session).ok();
        assertThat(missing(view(ann, MY, mine)).getFirst()).startsWith("Attend the session “Meet” on ").endsWith(", 10:00");
        assertThat(count("learning.certificate WHERE enrolment_id = ?::uuid", mine)).isZero();
        assertThatThrownBy(() -> sql("INSERT INTO learning.certificate (company_id, number, enrolment_id, course_id, contact_id, learner, course, issued_on, code) SELECT company_id, 'X', id, course_id, contact_id, 'X', 'X', current_date, '0000000000000000' FROM learning.enrolment WHERE id = ?::uuid", mine)).hasMessageContaining("needs a finished course");
        ann.put(MY + "/" + mine + "/feedback", Map.of("stars", 5)).is(409);
        d.owner.put(API + "/sessions/" + session + "/attendance", Map.of("people", Map.of(mine, "CAME"))).is(409);
        sql("UPDATE learning.session SET date = current_date, starts_at = now() - interval '1 hour' WHERE id = ?::uuid", session);
        d.owner.put(API + "/sessions/" + session + "/attendance", Map.of("people", Map.of(mine, "MISSED"))).ok();
        assertThat(missing(view(ann, MY, mine)).getFirst()).contains("you missed it on");
        d.owner.put(API + "/sessions/" + session + "/attendance", Map.of("people", Map.of(mine, "CAME"))).ok();

        var done = view(ann, MY, mine);
        assertThat(done.get("state").asString()).isEqualTo("DONE");
        assertThat(done.get("progress").asInt()).isEqualTo(100);
        assertThat(missing(done)).isEmpty();
        var certificate = done.get("issued").get("id").asString();
        assertThat(done.get("issued").get("expiresOn").asString()).isEqualTo(LocalDate.parse(done.get("issued").get("issuedOn").asString()).plusMonths(12).toString());
        ann.put(MY + "/" + mine + "/feedback", Map.of("stars", 5, "text", "Good")).ok();
        // Attendance that led to a certificate is not taken back in silence.
        d.owner.put(API + "/sessions/" + session + "/attendance", Map.of("people", Map.of(mine, "MISSED"))).is(409);

        // Everybody with the code sees the name, the course, the dates and whether it counts, and nothing else.
        var address = d.owner.get(API + "/certificates/" + certificate + "/address").ok().body().get("url").asString();
        var check = OPEN + address.substring(address.indexOf("/check/"));
        var shown = new Browser().get(check).ok().body();
        assertThat(shown.propertyNames()).containsExactlyInAnyOrder("name", "course", "issuedOn", "expiresOn", "state");
        assertThat(shown.get("state").asString()).isEqualTo("VALID");
        new Browser().get(check.toLowerCase().replace("-", "").replace(d.owner.companyId().toString().replace("-", ""), d.owner.companyId().toString())).ok();
        new Browser().get(OPEN + "/check/" + d.owner.companyId() + "/0000-0000-0000-0000").is(404);
        new Browser().get(OPEN + "/check/" + UUID.randomUUID() + "/" + address.substring(address.lastIndexOf('/') + 1)).is(404);
        sql("UPDATE learning.certificate SET issued_on = current_date - 400, expires_on = current_date - 30 WHERE id = ?::uuid", certificate);
        assertThat(new Browser().get(check).ok().body().get("state").asString()).isEqualTo("EXPIRED");
        d.act(CERTIFICATE, certificate, "withdraw").ok();
        assertThat(new Browser().get(check).ok().body().get("state").asString()).isEqualTo("WITHDRAWN");
        ann.get(MY + "/certificates/" + certificate + "/pdf").is(409);
    }

    @Test
    void lessonsOpenInOrder() {
        var d = new LearningDesk(signUp("Order"));
        Map<String, Object> one = page("One"), two = d.quiz("Two"), three = page("Three");
        var course = d.course("Ordered", content(true, one, two, three));
        var mine = d.enrol(course, d.owner);
        d.owner.get(MY + "/" + mine + "/lessons/" + key(three)).is(409);
        d.owner.post(MY + "/" + mine + "/lessons/" + key(three) + "/done").is(409);
        start(d.owner, mine, two).is(409);
        assertThat(view(d.owner, MY, mine).get("resume").asString()).isEqualTo(key(one));
        read(d.owner, mine, one);
        d.owner.get(MY + "/" + mine + "/lessons/" + key(two)).ok();
        var view = view(d.owner, MY, mine);
        assertThat(view.get("resume").asString()).isEqualTo(key(two));
        assertThat(view.get("progress").asInt()).isEqualTo(33);
    }

    @Test
    void aNewVersionChangesNothingForThoseWhoStartedUntilTheyAreMoved() {
        var d = new LearningDesk(signUp("Versions"));
        Map<String, Object> one = page("One"), two = page("Two"), three = page("Three");
        var course = d.course("Changing", content(true, one));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff");
        var hers = d.enrol(course, ann);
        read(ann, hers, one);
        var finished = view(ann, MY, hers);
        d.publish(course, content(true, one, two));
        var his = d.enrol(course, bob);
        read(bob, his, one);
        d.publish(course, content(true, one, two, three));
        assertThat(missing(view(bob, MY, his))).containsExactly("Read the lesson “Two”");
        assertThat(view(ann, MY, hers)).isEqualTo(finished);

        assertThat(d.owner.post(API + "/courses/" + course + "/move").ok().body().get("moved").asInt()).isEqualTo(1);
        assertThat(missing(view(bob, MY, his))).containsExactly("Read the lesson “Two”", "Read the lesson “Three”");
        assertThat(view(bob, MY, his).get("progress").asInt()).isEqualTo(33);
        assertThat(view(ann, MY, hers)).isEqualTo(finished);
        assertThat(count("learning.certificate WHERE enrolment_id = ?::uuid", hers)).isEqualTo(1);
        d.owner.post(API + "/enrolments/" + hers + "/move").is(409);
        // Even removing the course from sight leaves what she finished.
        d.act(ENROLMENT, his, "stop").ok();
        d.owner.post("/api/records/" + COURSE + "/" + course + "/archive").ok();
        assertThat(view(ann, MY, hers).get("state").asString()).isEqualTo("DONE");
        d.owner.post("/api/records/" + ENROLMENT + "/" + hers + "/archive").is(409);
    }

    // ---- sessions

    @Test
    void theLastPlaceIsGivenOnce() throws Exception {
        var d = new LearningDesk(signUp("Places"));
        var meeting = meeting("Meet");
        var course = d.course("Meeting", content(true, meeting));
        var people = new ArrayList<Browser>();
        var enrolments = new ArrayList<String>();
        for (int i = 0; i < 6; i++) {
            people.add(addMember(d.owner, "Staff"));
            enrolments.add(d.enrol(course, people.get(i)));
        }
        String small = d.session(course, meeting, 3, 2), large = d.session(course, meeting, 4, 6);
        var statuses = together(6, i -> people.get(i).post(MY + "/" + enrolments.get(i) + "/sessions/" + small).status());
        assertThat(statuses.stream().filter(s -> s == 200)).hasSize(2);
        assertThat(statuses.stream().filter(s -> s == 409)).hasSize(4);
        assertThat(count("learning.session_place WHERE session_id = ?::uuid", small)).isEqualTo(2);
        // Everybody goes to the other date at once, some of them back again.
        together(6, i -> people.get(i).post(MY + "/" + enrolments.get(i) + "/sessions/" + large).ok().status());
        assertThat(count("learning.session_place WHERE session_id = ?::uuid", small)).isZero();
        together(6, i -> people.get(i).post(MY + "/" + enrolments.get(i) + "/sessions/" + (i % 2 == 0 ? small : large)).status());
        for (var s : List.of(small, large)) assertThat(Integer.parseInt(d.text(SESSION, s, "taken"))).isEqualTo(count("learning.session_place WHERE session_id = ?::uuid", s));

        d.edit(d.owner, SESSION, large, "places", 1).is(422);
        d.act(SESSION, large, "cancel").ok();
        assertThat(mails(people.get(1).email, "Session cancelled")).isEqualTo(1);
        people.get(1).post(MY + "/" + enrolments.get(1) + "/sessions/" + large).is(409);
    }

    @Test
    void theAddressOfAnOnlineSessionIsOnlyForThoseWithAPlace() {
        var d = new LearningDesk(signUp("Online"));
        var meeting = meeting("Call");
        var course = d.course("Calls", content(true, meeting));
        var mine = d.enrol(course, d.owner);
        var plan = with("lesson", key(meeting), "kind", "ONLINE", "date", LocalDate.now().plusDays(2), "starts", "09:30", "minutes", 30, "places", 3);
        d.owner.post(API + "/courses/" + course + "/sessions", plan).is(422);
        plan.put("link", "https://meet.example.com/room");
        var id = d.owner.post(API + "/courses/" + course + "/sessions", plan).ok().body().get("id").asString();
        var at = MY + "/" + mine + "/lessons/" + key(meeting);
        assertThat(d.owner.get(at).ok().body().toString()).doesNotContain("meet.example.com");
        d.owner.post(MY + "/" + mine + "/sessions/" + id).ok();
        assertThat(d.owner.get(at).ok().body().toString()).contains("meet.example.com");
        d.owner.post(MY + "/" + mine + "/sessions/" + id + "/leave").ok();
        assertThat(d.text(SESSION, id, "taken")).isEqualTo("0");
    }

    // ---- who sees what

    @Test
    void learnersFindOnlyTheirOwn() {
        var d = new LearningDesk(signUp("Own"));
        Map<String, Object> quiz = d.quiz("Quiz"), task = task("Work");
        var course = d.course("Shared", content(false, quiz, task));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff");
        String hers = d.enrol(course, ann), his = d.enrol(course, bob);
        var attempt = start(ann, hers, quiz).ok().body().get("id").asString();
        var file = send(ann, MY + "/" + hers + "/files", MY + "/" + hers + "/files", "plan.txt", "Her plan".getBytes());
        String email = newEmail();
        var contact = d.contact("Outside", email);
        d.enrol(course, outsider(contact)).ok();
        var place = privatePlace(email);
        var visitor = new Browser();
        var theirs = visitor.get(place).ok().body().get("courses");
        assertThat(theirs).hasSize(1);
        var outside = theirs.get(0).get("id").asString();
        visitor.get(place + "/" + outside).ok();

        for (var who : List.of(Map.entry(bob, MY), Map.entry(visitor, place))) {
            who.getKey().get(who.getValue() + "/" + hers).is(404);
            who.getKey().get(who.getValue() + "/" + hers + "/lessons/" + key(quiz)).is(404);
            who.getKey().get(who.getValue() + "/attempts/" + attempt).is(404);
            who.getKey().post(who.getValue() + "/attempts/" + attempt + "/submit", with("answers", Map.of(), "seq", 1)).is(404);
            who.getKey().get(who.getValue() + "/" + hers + "/files/" + file).is(404);
        }
        bob.get(MY + "/" + his + "/files/" + file).is(404);
        visitor.get(place + "/" + outside + "/files/" + file).is(404);
        visitor.get(MY).is(401);
        visitor.get(OPEN + "/my/" + "A".repeat(54)).is(404);
        visitor.post(place + "/join/" + course).is(404);
        // A file that somebody else handed in cannot be claimed.
        bob.post(MY + "/" + his + "/lessons/" + key(task) + "/assignment", Map.of("files", List.of(file))).is(422);
        ann.post(MY + "/" + hers + "/lessons/" + key(task) + "/assignment", Map.of("files", List.of(file))).ok();
        assertThat(d.owner.download("GET", API + "/files/" + file, null).body()).isEqualTo("Her plan".getBytes());
        assertThat(visitor.download("GET", place, null).headers().firstValue("X-Robots-Tag")).contains("noindex");

        // Links can be stopped, and a merged contact card keeps its learning.
        var other = d.contact("Same person", newEmail());
        d.owner.post("/api/contacts/" + other + "/merge", Map.of("other", contact)).ok();
        assertThat(visitor.get(place).ok().body().get("courses")).hasSize(1);
        d.owner.delete(API + "/enrolments/" + outside + "/link").ok();
        visitor.get(place).is(404);
        // Another company finds nothing.
        var stranger = signUp("Elsewhere");
        stranger.get(API + "/courses/" + course).is(404);
        stranger.get(MY + "/" + hers).is(404);
        stranger.get(API + "/files/" + file).is(404);
    }

    @Test
    void aRuleGivesACourseToNewPeopleAndAgainBeforeTheCertificateEnds() {
        var d = new LearningDesk(signUp("Course rules"));
        var read = page("Read");
        var course = d.course("Fire safety", content(true, read));
        var ann = addMember(d.owner, "Staff");
        String annId = ann.me().get("userId").asString(), staff = d.owner.roleId("Staff");
        d.owner.post("/api/records/learning.rule", Map.of("name", "Wrong", "courseId", course, "who", "ROLE")).is(422);
        ann.post("/api/records/learning.rule", Map.of("name", "Not mine", "courseId", course, "who", "EVERYBODY")).is(403);
        var rule = Fill.add(d.owner, "learning.rule", Map.of("name", "Staff", "courseId", course, "who", "ROLE", "roleId", staff, "days", 14, "active", true));
        var of = "learning.enrolment WHERE how = 'RULE' AND course_id = '" + course + "'::uuid AND user_id = ?::uuid";
        d.owner.daily();
        d.owner.daily();
        assertThat(count(of, annId)).isEqualTo(1);
        assertThat(count(of, d.owner.me().get("userId").asString())).isZero();
        // Somebody new, without waiting for the morning.
        var bob = addMember(d.owner, "Staff").me().get("userId").asString();
        d.act("learning.rule", rule, "now").ok();
        assertThat(count(of, bob)).isEqualTo(1);
        var mine = everything().sql("SELECT id::text FROM learning.enrolment WHERE course_id = ?::uuid AND user_id = ?::uuid").params(course, annId).query(String.class).single();
        read(ann, mine, read);
        d.act("learning.rule", rule, "now").ok();
        assertThat(count(of, annId)).isEqualTo(1);
        sql("UPDATE learning.certificate SET issued_on = current_date - 300, expires_on = current_date + 20 WHERE enrolment_id = ?::uuid", mine);
        d.act("learning.rule", rule, "now").ok();
        d.act("learning.rule", rule, "now").ok();
        assertThat(count(of, annId)).isEqualTo(2);
        // Whoever was stopped by a person is not started again by the rule.
        var his = everything().sql("SELECT id::text FROM learning.enrolment WHERE course_id = ?::uuid AND user_id = ?::uuid").params(course, bob).query(String.class).single();
        d.act(ENROLMENT, his, "stop").ok();
        d.act("learning.rule", rule, "now").ok();
        assertThat(count(of, bob)).isEqualTo(1);
    }

    @Test
    void aTrainerSeesOnlyTheirOwnCourses() {
        var d = new LearningDesk(signUp("Trainers"));
        var rights = with("learning.own.edit", "ALL", "learning.reports.view", "ALL");
        for (var type : List.of(COURSE, BANK, QUESTION, ENROLMENT, SESSION, ATTEMPT, ASSIGNMENT, CERTIFICATE)) {
            rights.put(type + ".view", "OWN");
            rights.put(type + ".edit", "OWN");
            rights.put(type + ".create", "ALL");
        }
        d.owner.post("/api/roles", Map.of("name", "Trainer", "permissions", rights)).ok();
        var tom = addMember(d.owner, "Trainer");
        var task = task("Work");
        String hidden = d.course("Hidden", content(true, task)), given = d.course("Given", content(true, task));
        var ann = addMember(d.owner, "Staff");
        String one = d.enrol(hidden, ann), two = d.enrol(given, ann);
        for (var e : List.of(one, two)) ann.post(MY + "/" + e + "/lessons/" + key(task) + "/assignment", Map.of("text", "Work")).ok();
        assertThat(tom.get(API + "/marking").ok().body()).isEmpty();
        // Giving the course gives everything that belongs to it.
        d.edit(d.owner, COURSE, given, "ownerId", tom.me().get("userId").asString()).ok();
        assertThat(tom.get(API + "/marking").ok().body()).hasSize(1);
        tom.get(API + "/enrolments/" + two).ok();
        tom.get(API + "/enrolments/" + one).is(404);
        tom.get(API + "/courses/" + hidden).is(404);
        tom.post(API + "/courses/" + hidden + "/enrol", user(tom)).is(404);
        tom.post("/api/records/" + QUESTION, with("bankId", d.bank, "kind", "OPEN", "name", "Mine now")).is(422);
        var report = tom.get("/api/reports/learning.progress").ok().body().toString();
        assertThat(report).contains("Given").doesNotContain("Hidden");
        for (var r : List.of("learning.scores", "learning.overdue", "learning.feedback", "learning.attendance")) tom.get("/api/reports/" + r).ok();
        ann.get("/api/reports/learning.progress").is(403);
    }

    // ---- adding people

    @Test
    void peopleAreAddedByNameRoleOrThemselvesAndNeverTwice() throws Exception {
        var d = new LearningDesk(signUp("Adding"));
        var one = page("One");
        String open = d.course("Open to staff", content(true, one), "staffJoin", true, "daysToFinish", 10), closed = d.course("By invitation", content(true, one));
        Browser ann = addMember(d.owner, "Staff"), bob = addMember(d.owner, "Staff");
        var role = with("how", "ROLE", "group", d.owner.roleId("Staff"));
        assertThat(d.owner.post(API + "/courses/" + closed + "/enrol/look", role).ok().body()).hasSize(2);
        d.enrol(closed, user(ann)).ok();
        var added = d.enrol(closed, role).ok().body();
        assertThat(added.get("added").asInt()).isEqualTo(1);
        assertThat(added.get("skipped").get(0).get("problem").asString()).contains("already learning");
        assertThat(problem(d.enrol(closed, outsider(d.contact("No mail", null))).ok())).contains("Has no email address");
        d.enrol(closed, with("how", "PERSON")).is(422);
        d.enrol(closed, with("how", "ROLE", "group", d.owner.roleId("Staff"), "dueOn", LocalDate.now().minusDays(3))).is(422);

        assertThat(ann.get(MY).ok().body().get("open")).hasSize(1);
        ann.post(MY + "/join/" + closed).is(404);
        var ids = together(6, i -> ann.post(MY + "/join/" + open).ok().body().get("id").asString());
        assertThat(ids).containsOnly(ids.getFirst());
        assertThat(view(ann, MY, ids.getFirst()).get("due").asString()).isNotBlank();
        d.act(COURSE, open, "close").ok();
        bob.post(MY + "/join/" + open).is(409);
        // Who has started can still finish, and may take it again later.
        read(ann, ids.getFirst(), one);
        d.act(COURSE, open, "open").ok();
        assertThat(ann.post(MY + "/join/" + open).ok().body().get("id").asString()).isNotEqualTo(ids.getFirst());
        d.owner.post("/api/records/" + COURSE + "/" + open + "/archive").is(409);
    }

    @Test
    void everybodyCanRegisterForAPublicCourseAfterConfirming() {
        var d = new LearningDesk(signUp("Public"));
        var one = page("One");
        String open = d.course("For everybody", content(true, one), "publicJoin", true), staff = d.course("Only staff", content(true, one), "staffJoin", true);
        var page = d.openPage();
        var visitor = new Browser();
        assertThat(visitor.get(page).ok().body().get("courses")).hasSize(1);
        var email = newEmail();
        visitor.post(page + "/register", with("course", staff, "name", "Rita", "email", email)).is(422);
        visitor.post(page + "/register", with("course", open, "name", "", "email", "no")).is(422);
        visitor.post(page + "/register", with("course", open, "name", "Robot", "email", email, "website", "x")).ok();
        assertThat(mails(email, "Confirm")).isZero();
        for (int i = 0; i < 5; i++) visitor.post(page + "/register", with("course", open, "name", "Rita", "email", email)).ok();
        assertThat(mails(email, "Confirm")).isEqualTo(3);
        // Nothing exists before the link in the email is used, and only looking at it does nothing.
        var confirm = OPEN + "/confirm/" + mail(email).replaceAll("(?s).*/open/learning/confirm/(\\S+).*", "$1");
        assertThat(visitor.get(confirm).ok().body().get("course").asString()).isEqualTo("For everybody");
        assertThat(count("contacts.contact WHERE email = ?", email)).isZero();
        var first = visitor.post(confirm).ok().body();
        var second = visitor.post(confirm).ok().body();
        assertThat(second.get("enrolment")).isEqualTo(first.get("enrolment"));
        assertThat(count("contacts.contact WHERE email = ?", email)).isEqualTo(1);
        var place = OPEN + "/my/" + first.get("token").asString();
        var mine = first.get("enrolment").asString();
        visitor.post(place + "/" + mine + "/lessons/" + key(one) + "/done").ok();
        var issued = view(visitor, place, mine);
        assertThat(issued.get("learner").asString()).isEqualTo("Rita");
        assertThat(issued.get("issued").isNull()).isFalse();
        assertThat(mail(email)).contains("Your certificate is ready.");
        d.owner.put(API + "/settings", with("pageOn", false, "title", "Off", "remindBefore", 3, "remindAfter", 1)).ok();
        visitor.get(page).is(404);
    }

    @Test
    void registeringTooOftenIsSlowedDown() {
        var d = new LearningDesk(signUp("Slow"));
        var open = d.course("For everybody", content(true, page("One")), "publicJoin", true);
        var page = d.openPage();
        var last = 200;
        for (int i = 0; i < 12 && last == 200; i++) last = new Browser().post(page + "/register", with("course", open, "name", "Many", "email", newEmail())).status();
        assertThat(last).isEqualTo(429);
    }

    // ---- reminders

    @Test
    void everyReminderIsSentOnce() {
        var d = new LearningDesk(signUp("Reminders"));
        d.openPage();
        var one = page("One");
        var course = d.course("Reminded", content(true, one));
        var email = newEmail();
        d.enrol(course, with("how", "PERSON", "contacts", List.of(d.contact("Rem", email)), "dueOn", LocalDate.now().plusDays(10))).ok();
        var id = everything().sql("SELECT e.id::text FROM learning.enrolment e JOIN contacts.contact c ON c.id = e.contact_id WHERE c.email = ?").param(email).query(String.class).single();
        d.owner.daily();
        assertThat(mails(email, "Due soon")).isZero();
        d.edit(d.owner, ENROLMENT, id, "dueOn", LocalDate.now().plusDays(2)).ok();
        for (int i = 0; i < 3; i++) d.owner.daily();
        assertThat(mails(email, "Due soon")).isEqualTo(1);
        assertThat(mail(email)).contains("- Read the lesson “One”");
        sql("UPDATE learning.enrolment SET due_on = current_date - 3 WHERE id = ?::uuid", id);
        for (int i = 0; i < 3; i++) d.owner.daily();
        assertThat(mails(email, "Overdue")).isEqualTo(1);
        assertThat(d.owner.get("/api/reports/learning.overdue").ok().body().toString()).contains("Read the lesson “One”");
        // Finished people hear nothing more.
        new Browser().post(privatePlace(email) + "/" + id + "/lessons/" + key(one) + "/done").ok();
        sql("DELETE FROM learning.reminder WHERE enrolment_id = ?::uuid", id);
        d.owner.daily();
        assertThat(mails(email, "Overdue")).isEqualTo(1);
    }

    // ---- files

    @Test
    void aVideoIsReadFromAnyPlaceAndOnlyByThoseWhoMay() {
        var d = new LearningDesk(signUp("Video"));
        var course = d.draft("Film");
        // Longer than one part, so a range can cross from one to the next.
        var video = new byte[9 * 1024 * 1024 + 17];
        new Random(7).nextBytes(video);
        System.arraycopy(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p', 'm', 'p', '4', '2', 0}, 0, video, 0, 13);
        var file = d.courseFile(course, "film.mp4", video);
        Map<String, Object> first = page("First"), film = lesson("PAGE", "Film", "blocks", List.of(with("type", "VIDEO", "text", "Our film", "file", file)));
        d.publish(course, content(true, first, film));
        var ann = addMember(d.owner, "Staff");
        ann.get(API + "/files/" + file).is(403);
        var mine = d.enrol(course, ann);
        var at = MY + "/" + mine + "/files/" + file;
        // The lesson is still locked, so its film is too.
        ann.get(at).is(404);
        read(ann, mine, first);
        assertThat(ann.download("GET", at, null).body()).isEqualTo(video);
        for (var range : List.of(new int[] {0, 99}, new int[] {8 * 1024 * 1024 - 10, 8 * 1024 * 1024 + 10}, new int[] {video.length - 5, video.length - 1})) {
            var part = range(ann, at, "bytes=" + range[0] + "-" + range[1]);
            assertThat(part.statusCode()).isEqualTo(206);
            assertThat(part.headers().firstValue("Content-Range")).contains("bytes " + range[0] + "-" + range[1] + "/" + video.length);
            assertThat(part.body()).isEqualTo(Arrays.copyOfRange(video, range[0], range[1] + 1));
        }
        assertThat(range(ann, at, "bytes=" + (video.length + 5) + "-").statusCode()).isEqualTo(416);
        assertThat(ann.download("GET", at, null).headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        d.act(ENROLMENT, mine, "stop").ok();
        ann.get(at).is(404);
    }

    private java.net.http.HttpResponse<byte[]> range(Browser who, String path, String range) {
        try {
            return who.http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path)).header("Range", range).build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void filesAreCheckedAndCleanedUp() {
        var d = new LearningDesk(signUp("Files"));
        var course = d.draft("Files");
        var start = API + "/courses/" + course + "/files";
        d.owner.post(start, Map.of("name", "run.exe", "size", 10)).is(422);
        d.owner.post(start, Map.of("name", "page.html", "size", 10)).is(422);
        d.owner.post(start, Map.of("name", "big.pdf", "size", 200L * 1024 * 1024)).is(422);
        var fake = d.owner.post(start, Map.of("name", "fake.mp4", "size", 20)).ok().body().get("id").asString();
        d.owner.upload(API + "/files/" + fake + "/0", "fake.mp4", new byte[20]).is(422);
        d.owner.upload(API + "/files/" + fake + "/1", "fake.mp4", new byte[20]).is(409);
        d.owner.get(API + "/files/" + fake).is(404);
        String used = d.courseFile(course, "used.txt", "Used".getBytes()), unused = d.courseFile(course, "unused.txt", "Unused".getBytes());
        // A part that is sent again changes nothing.
        d.owner.upload(API + "/files/" + used + "/0", "used.txt", "Else".getBytes()).ok();
        assertThat(d.owner.download("GET", API + "/files/" + used, null).body()).isEqualTo("Used".getBytes());
        var other = d.draft("Other");
        d.save(other, content(true, lesson("PAGE", "Taken", "blocks", List.of(with("type", "FILE", "text", "Notes", "file", used))))).is(422);
        d.publish(course, content(true, lesson("PAGE", "Uses it", "blocks", List.of(with("type", "FILE", "text", "Notes", "file", used)))));
        d.save(course, content(true, page("No longer"))).ok();
        sql("UPDATE learning.file SET created_at = now() - interval '9 days' WHERE course_id = ?::uuid", course);
        d.owner.daily();
        // The published version still needs it.
        assertThat(everything().sql("SELECT name FROM learning.file WHERE course_id = ?::uuid").param(course).query(String.class).list()).containsExactly("used.txt");
        d.owner.get(API + "/files/" + unused).is(404);
    }

    @Test
    void theModuleCanBeSwitchedOff() {
        var d = new LearningDesk(signUp("Off"));
        var page = d.openPage();
        var email = newEmail();
        d.enrol(d.course("Course", content(true, page("One"))), outsider(d.contact("Out", email))).ok();
        var place = privatePlace(email);
        new Browser().get(place).ok();
        sql("UPDATE platform.company SET modules_off = '{learning}' WHERE id = ?", d.owner.companyId());
        new Browser().get(place).is(404);
        new Browser().get(page).is(404);
        d.owner.get(MY).is(403);
    }
    @Test
    void aSupervisorSignsWhatSomebodyCanReallyDo() {
        var desk = new LearningDesk(signUp("Practical checks"));
        var learner = addMember(desk.owner, "Staff");
        var text = page("Read this");
        var check = lesson("PRACTICE", "Lift a box");
        var course = desk.course("Safe lifting", content(true, text, check));
        var enrolment = desk.enrol(course, learner);
        var sign = API + "/enrolments/" + enrolment + "/sign/";
        desk.owner.post(sign + key(check), Map.of("passed", true)).is(409);
        read(learner, enrolment, text);
        learner.post(MY + "/" + enrolment + "/lessons/" + key(check) + "/done").is(404);
        desk.owner.post(sign + key(text), Map.of("passed", true)).is(404);
        desk.owner.post(sign + key(check), Map.of("passed", false)).is(422);
        desk.owner.post(sign + key(check), Map.of("passed", false, "note", "Bend your knees")).ok();
        assertThat(desk.owner.get(API + "/enrolments/" + enrolment).ok().body().get("missing").toString()).contains("Bend your knees");
        desk.owner.post(sign + key(check), Map.of("passed", true)).ok();
        assertThat(desk.text("learning.enrolment", enrolment, "state")).isEqualTo("DONE");
        assertThat(desk.owner.get(API + "/enrolments/" + enrolment).ok().body().get("practice")).hasSize(2);
        learner.post(sign + key(check), Map.of("passed", true)).is(403);
        // Also the owner cannot sign for themselves.
        var own = desk.enrol(course, desk.owner);
        read(desk.owner, own, text);
        desk.owner.post(API + "/enrolments/" + own + "/sign/" + key(check), Map.of("passed", true)).is(403);
    }

    @Test
    void aPathGivesOneCourseAfterTheOther() {
        var d = new LearningDesk(signUp("Learning path"));
        var read = page("Read");
        String one = d.course("Welcome", content(false, read)), two = d.course("The till", content(false, read));
        var ann = addMember(d.owner, "Staff");
        String annId = ann.me().get("userId").asString();
        d.owner.post("/api/records/learning.path", Map.of("name", "Twice", "courses", List.of(Map.of("courseId", one), Map.of("courseId", one)))).is(422);
        var path = Fill.add(d.owner, "learning.path", Map.of("name", "First month", "courses", List.of(Map.of("courseId", one), Map.of("courseId", two))));
        d.owner.post("/api/records/learning.rule", Map.of("name", "Both", "courseId", one, "pathId", path, "who", "EVERYBODY")).is(422);
        d.owner.post("/api/records/learning.rule", Map.of("name", "None", "who", "EVERYBODY")).is(422);
        Fill.add(d.owner, "learning.rule", Map.of("name", "New people", "pathId", path, "who", "ROLE", "roleId", d.owner.roleId("Staff"), "active", true));
        var of = "learning.enrolment WHERE how = 'RULE' AND course_id = '%s'::uuid AND user_id = ?::uuid";
        d.owner.daily();
        d.owner.daily();
        assertThat(count(of.formatted(one), annId)).isEqualTo(1);
        assertThat(count(of.formatted(two), annId)).isZero();
        read(ann, everything().sql("SELECT id::text FROM learning.enrolment WHERE course_id = ?::uuid AND user_id = ?::uuid").params(one, annId).query(String.class).single(), read);
        d.owner.daily();
        d.owner.daily();
        assertThat(count(of.formatted(one), annId)).isEqualTo(1);
        assertThat(count(of.formatted(two), annId)).isEqualTo(1);
        var row = d.owner.get("/api/reports/learning.paths?path=" + path).ok().body().get("result").get("rows").get(0).get("values");
        assertThat(row.get(1).asInt()).isEqualTo(1);
        assertThat(row.get(2).asInt()).isEqualTo(2);
        assertThat(row.get(3).asString()).isEqualTo("The till");
    }

    @Test
    void someWeeksLaterPeopleSayWhetherItHelpedAndTheHeadSeesTheTeam() {
        var d = new LearningDesk(signUp("Later"));
        var read = page("Read");
        var course = d.course("Knots", content(true, read));
        d.edit(d.owner, "learning.course", course, "laterWeeks", 60).is(422);
        d.edit(d.owner, "learning.course", course, "laterWeeks", 4).ok();
        var ann = addMember(d.owner, "Staff");
        var mine = d.enrol(course, ann);
        read(ann, mine, read);
        d.owner.daily();
        ann.put(MY + "/" + mine + "/later", Map.of("stars", 4)).is(409);
        everything().sql("UPDATE learning.enrolment SET completed_on = completed_on - 29 WHERE id = ?::uuid").param(mine).update();
        d.owner.daily();
        d.owner.daily();
        assertThat(count("learning.later_answer WHERE enrolment_id = ?::uuid", mine)).isEqualTo(1);
        assertThat(count("platform.job WHERE payload->>'subject' = 'Did it help? Knots' AND payload->>'to' = ?", ann.email)).isEqualTo(1);
        assertThat(view(ann, MY, mine).get("later").get("stars").isNull()).isTrue();
        ann.put(MY + "/" + mine + "/later", Map.of("stars", 4, "text", "Every day")).ok();
        assertThat(d.owner.get("/api/reports/learning.later").ok().body().toString()).contains("Every day");

        // Only people of the same department, and only with the right to see it.
        ann.get("/api/reports/learning.team").is(403);
        assertThat(d.owner.get("/api/reports/learning.team").ok().body().get("result").get("rows")).isEmpty();
        everything().sql("WITH d AS (INSERT INTO platform.department (company_id, name) SELECT company_id, 'Deck' FROM platform.membership WHERE user_id = ?::uuid RETURNING id, company_id) UPDATE platform.membership m SET department_id = d.id FROM d WHERE m.company_id = d.company_id")
                .param(ann.me().get("userId").asString()).update();
        assertThat(d.owner.get("/api/reports/learning.team").ok().body().get("result").get("rows").toString()).contains("Knots").contains("Finished");
    }

    @Test
    void aClassPutsItsLessonsOnTheTimetableAndGivesEverybodyAPlace() {
        var d = new LearningDesk(signUp("Coaching"));
        var course = d.course("English", content(false, meeting("Greetings"), meeting("Numbers"), meeting("Food")));
        List<String> learners = new ArrayList<>();
        for (var name : List.of("Ann", "Ben")) {
            d.enrol(course, outsider(d.contact(name, newEmail()))).ok();
            learners.add(d.owner.post("/api/records/learning.enrolment/find", Map.of("filters", List.of(Map.of("field", "learner", "operator", "is", "value", name)))).ok().body().get("rows").get(0).get("id").asString());
        }
        var start = LocalDate.now().plusDays(1);
        var values = with("name", "Evening", "courseId", course, "trainerId", d.owner.me().get("userId").asString(), "startsOn", start.toString(), "kind", "CLASSROOM", "place", "Hall", "places", 2,
                "times", List.of(Map.of("day", start.getDayOfWeek().name(), "starts", "18:00", "minutes", 90), Map.of("day", start.plusDays(2).getDayOfWeek().name(), "starts", "18:00", "minutes", 90)),
                "breaks", List.of(Map.of("fromOn", start.plusDays(1).toString(), "untilOn", start.plusDays(3).toString())), "learners", List.of(Map.of("enrolmentId", learners.get(0))));
        var group = Fill.add(d.owner, "learning.class", values);
        d.act("learning.class", group, "plan").ok();
        java.util.function.Supplier<List<String>> days = () -> everything().sql("SELECT date || ' ' || topic || ' ' || taken FROM learning.session WHERE class_id = ?::uuid AND state = 'PLANNED' ORDER BY starts_at").param(group).query(String.class).list();
        assertThat(days.get()).containsExactly(start + " Greetings 1", start.plusDays(7) + " Numbers 1", start.plusDays(9) + " Food 1");
        d.edit(d.owner, "learning.class", group, "learners", List.of(Map.of("enrolmentId", learners.get(1)))).ok();
        assertThat(count("learning.session_place WHERE enrolment_id = ?::uuid", learners.get(0))).isZero();
        assertThat(count("learning.session_place WHERE enrolment_id = ?::uuid", learners.get(1))).isEqualTo(3);
        d.edit(d.owner, "learning.class", group, "place", "Other").is(422);
        // The same trainer cannot stand in two rooms.
        values.put("name", "Second");
        var second = Fill.add(d.owner, "learning.class", values);
        assertThat(d.act("learning.class", second, "plan").is(422).body().toString()).contains("The trainer is busy then");
        d.act("learning.class", group, "cancel").ok();
        assertThat(days.get()).isEmpty();
        d.act("learning.class", second, "plan").ok();
    }

    @Test
    void learnersAskUnderALessonAndTheTrainerAnswers() {
        var d = new LearningDesk(signUp("Asking"));
        var page = page("Prices");
        var course = d.course("Selling", content(false, page));
        String ann = newEmail(), ben = newEmail();
        d.enrol(course, outsider(d.contact("Ann Secret", ann))).ok();
        d.enrol(course, outsider(d.contact("Ben Secret", ben))).ok();
        var outside = new Browser();
        String annPlace = privatePlace(ann), benPlace = privatePlace(ben);
        java.util.function.Function<String, String> talk = place -> place + "/" + outside.get(place).ok().body().get("courses").get(0).get("id").asString() + "/lessons/" + key(page) + "/talk";
        outside.post(talk.apply(annPlace), Map.of("text", "How much?")).is(404);
        d.edit(d.owner, COURSE, course, "talk", true).ok();
        outside.post(talk.apply(annPlace), Map.of("text", " ")).is(422);
        outside.post(talk.apply(annPlace), Map.of("text", "How much?")).ok();
        var seen = outside.get(talk.apply(benPlace)).ok().body().get(0);
        assertThat(seen.get("who").asString()).isEqualTo("Ann");
        outside.post(talk.apply(benPlace), Map.of("text", "Ten", "answers", seen.get("id").asString())).ok();
        var waiting = d.owner.get("/api/m/learning/talk").ok().body();
        assertThat(waiting).hasSize(1);
        assertThat(waiting.get(0).get("lesson").asString()).isEqualTo("Prices");
        assertThat(waiting.get(0).get("answers").get(0).get("who").asString()).isEqualTo("Ben Secret");
        d.owner.post("/api/m/learning/talk/" + waiting.get(0).get("answers").get(0).get("id").asString() + "/hide").ok();
        d.owner.post("/api/m/learning/talk/" + seen.get("id").asString() + "/answer", Map.of("text", "Twelve")).ok();
        assertThat(mails(ann, "Your question%")).isEqualTo(1);
        assertThat(d.owner.get("/api/m/learning/talk").ok().body()).isEmpty();
        var answers = outside.get(talk.apply(annPlace)).ok().body().get(0).get("answers");
        assertThat(answers).hasSize(1);
        assertThat(answers.get(0).get("trainer").asBoolean()).isTrue();
        var stranger = addMember(d.owner, "Staff");
        stranger.get("/api/m/learning/talk").is(403);
    }

    @Test
    void pointsAndBadgesFollowFinishedCourses() {
        var owner = signUp("Badges");
        var d = new LearningDesk(owner);
        var ann = addMember(owner, "Staff");
        var read = page("Read this");
        var first = d.course("First", content(false, read));
        assertThat(ann.get(MY).ok().body().get("praise").isNull()).as("switched off").isTrue();
        owner.put(API + "/settings", with("pageOn", false, "title", "Learn", "remindBefore", 3, "remindAfter", 1, "points", true)).ok();
        assertThat(owner.post("/api/records/learning.badge", with("name", "Nothing", "needs", "COURSE")).status()).isEqualTo(422);
        Fill.add(owner, "learning.badge", with("name", "First step", "needs", "COURSES", "amount", 1));
        Fill.add(owner, "learning.badge", with("name", "Two done", "needs", "COURSES", "amount", 2));
        LearningDesk.read(ann, d.enrol(first, ann), read);
        // Taking the same course again counts once.
        LearningDesk.read(ann, d.enrol(first, ann), read);
        var praise = ann.get(MY).ok().body().get("praise");
        assertThat(praise.get("points").asInt()).isEqualTo(100);
        assertThat(praise.get("badges").toString()).contains("First step").doesNotContain("Two done");
        Fill.add(owner, "learning.badge", with("name", "Reader", "needs", "COURSE", "courseId", first));
        owner.daily();
        owner.daily();
        assertThat(ann.get(MY).ok().body().get("praise").get("badges").size()).isEqualTo(2);
        assertThat(owner.get("/api/reports/learning.points").ok().body().get("result").get("rows").get(0).get("values").toString()).contains("First step, Reader", "100");
    }
}
