package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;

/** Courses from other tools, in SCORM and xAPI packages. */
class CoursePackagesTest extends IntegrationTest {

    @LocalServerPort private int port;
    private final HttpClient http = HttpClient.newHttpClient();

    /** What the frame of the course does: no sign-in at all. */
    private HttpResponse<String> frame(String method, String address, String body) {
        try {
            return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + address)).header("Origin", "null").method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static String at(String enrolment, Map<String, Object> lesson) { return LearningDesk.MY + "/" + enrolment + "/lessons/" + LearningDesk.key(lesson); }
    private static JsonNode played(Browser who, String enrolment, Map<String, Object> lesson) { return who.get(at(enrolment, lesson)).ok().body().get("played"); }

    @Test
    void aScormCourseTellsWhenItIsPassed() {
        var d = new LearningDesk(signUp("Package trains"));
        var course = d.draft("Lifting");
        var lesson = CoursePackage.lesson(d, course, CoursePackage.scorm("1.2", "Lift", "Carry"));
        d.publish(course, LearningDesk.content(true, lesson));
        var mine = d.enrol(course, d.owner);
        assertThat(d.owner.post(at(mine, lesson) + "/done").status()).isNotEqualTo(200);
        assertThat(d.owner.get(LearningDesk.MY + "/" + mine + "/files/" + ((Map<?, ?>) ((List<?>) lesson.get("blocks")).getFirst()).get("file")).status()).isEqualTo(404);

        var start = d.owner.post(at(mine, lesson) + "/play").ok().body();
        assertThat(start.get("sealed").asBoolean()).isTrue();
        var address = start.get("address").asString();
        var page = frame("GET", address, null);
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).startsWith("<!DOCTYPE html><html><head><script>").contains("LMSGetValue", "Lift with your knees", "\"cmi.student_data.mastery_score\":\"80\"");
        assertThat(page.headers().firstValue("Content-Security-Policy").orElse("")).startsWith("sandbox allow-scripts").doesNotContain("allow-same-origin");
        var base = address.substring(0, address.indexOf("/x/"));
        assertThat(frame("GET", base + "/x/course/style.css", null).body()).isEqualTo("body { color: green }");
        assertThat(frame("GET", base + "/x/outside.html", null).statusCode()).isEqualTo(404);
        assertThat(frame("GET", address.replaceAll("/play/[^/]+", "/play/" + d.owner.companyId() + "wrong"), null).statusCode()).isEqualTo(404);

        assertThat(frame("POST", base + "/said", "{\"cmi.core.lesson_status\":\"failed\",\"cmi.core.score.raw\":\"50\",\"cmi.core.session_time\":\"00:02:00\",\"cmi.suspend_data\":\"page 3\"}").statusCode()).isEqualTo(200);
        assertThat(played(d.owner, mine, lesson).get("state").asString()).isEqualTo("FAILED");
        assertThat(LearningDesk.view(d.owner, LearningDesk.MY, mine).get("state").asString()).isEqualTo("ACTIVE");

        var again = d.owner.post(at(mine, lesson) + "/play").ok().body().get("address").asString();
        assertThat(frame("GET", again, null).body()).contains("\"cmi.suspend_data\":\"page 3\"", "\"cmi.core.total_time\":\"0000:02:00\"", "\"cmi.core.entry\":\"resume\"");
        frame("POST", again.substring(0, again.indexOf("/x/")) + "/said", "{\"cmi.core.lesson_status\":\"passed\",\"cmi.core.score.raw\":\"9\",\"cmi.core.score.max\":\"10\",\"cmi.core.session_time\":\"00:01:00\"}");
        var done = played(d.owner, mine, lesson);
        assertThat(done.get("state").asString()).isEqualTo("DONE");
        assertThat(done.get("score").asDouble()).isEqualTo(90);
        assertThat(done.get("seconds").asInt()).isEqualTo(180);
        assertThat(LearningDesk.view(d.owner, LearningDesk.MY, mine).get("state").asString()).isEqualTo("DONE");
        // Failing it later takes nothing away.
        frame("POST", base + "/said", "{\"cmi.core.lesson_status\":\"failed\"}");
        assertThat(played(d.owner, mine, lesson).get("state").asString()).isEqualTo("DONE");
    }

    @Test
    void aNewerScormCourseIsDoneWhenItIsCompleted() {
        var d = new LearningDesk(signUp("Newer packages"));
        var course = d.draft("Lifting");
        var lesson = CoursePackage.lesson(d, course, CoursePackage.scorm("2004 4th Edition", "Lift"));
        d.publish(course, LearningDesk.content(true, lesson));
        var mine = d.enrol(course, d.owner);
        var address = d.owner.post(at(mine, lesson) + "/play").ok().body().get("address").asString();
        var base = address.substring(0, address.indexOf("/x/"));
        frame("POST", base + "/said", "{\"cmi.completion_status\":\"completed\",\"cmi.success_status\":\"failed\",\"cmi.score.scaled\":\"0.4\"}");
        assertThat(played(d.owner, mine, lesson).get("state").asString()).isEqualTo("FAILED");
        frame("POST", base + "/said", "{\"cmi.completion_status\":\"completed\",\"cmi.success_status\":\"passed\",\"cmi.score.scaled\":\"0.95\",\"cmi.session_time\":\"PT1M30.5S\"}");
        var done = played(d.owner, mine, lesson);
        assertThat(done.get("state").asString()).isEqualTo("DONE");
        assertThat(done.get("score").asDouble()).isEqualTo(95);
        assertThat(done.get("seconds").asInt()).isEqualTo(90);
    }

    @Test
    void anXapiCourseKeepsItsPlaceAndCompletes() {
        var d = new LearningDesk(signUp("Fire trains"));
        var course = d.draft("Fire");
        var activity = "https://example.test/fire";
        var lesson = CoursePackage.lesson(d, course, CoursePackage.xapi(activity));
        d.publish(course, LearningDesk.content(true, lesson));
        var mine = d.enrol(course, d.owner);
        var address = d.owner.post(at(mine, lesson) + "/play").ok().body().get("address").asString();
        assertThat(address).contains("endpoint=", "actor=", "activity_id=");
        var page = frame("GET", address, null);
        assertThat(page.body()).isEqualTo(CoursePackage.PAGE);
        assertThat(page.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
        var xapi = address.substring(0, address.indexOf("/x/")) + "/xapi";
        var state = xapi + "/activities/state?stateId=bookmark&activityId=x&agent=y";
        assertThat(frame("GET", state, null).statusCode()).isEqualTo(404);
        assertThat(frame("PUT", state, "slide 4").statusCode()).isEqualTo(204);
        assertThat(frame("GET", state, null).body()).isEqualTo("slide 4");
        var said = "{\"verb\":{\"id\":\"http://adlnet.gov/expapi/verbs/completed\"},\"object\":{\"id\":\"%s\"},\"result\":{\"score\":{\"scaled\":0.8}}}";
        assertThat(frame("POST", xapi + "/statements", said.formatted(activity + "/slide1")).statusCode()).isEqualTo(200);
        assertThat(played(d.owner, mine, lesson).get("state").asString()).isEqualTo("OPEN");
        assertThat(frame("PUT", xapi + "/statements?statementId=" + UUID.randomUUID(), said.formatted(activity)).statusCode()).isEqualTo(200);
        assertThat(played(d.owner, mine, lesson).get("state").asString()).isEqualTo("DONE");
    }

    @Test
    void onlyRealPackagesAreTaken() {
        var d = new LearningDesk(signUp("Careful packages"));
        var course = d.draft("Lifting");
        var file = d.courseFile(course, "photos.zip", CoursePackage.zip(Map.of("a.txt", "Hello")));
        assertThat(d.owner.post(LearningDesk.API + "/courses/" + course + "/packages", Map.of("file", file)).status()).isEqualTo(422);
        var hostile = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><manifest>&e;</manifest>";
        var bad = d.courseFile(course, "bad.zip", CoursePackage.zip(Map.of("imsmanifest.xml", hostile)));
        assertThat(d.owner.post(LearningDesk.API + "/courses/" + course + "/packages", Map.of("file", bad)).status()).isEqualTo(422);
        d.save(course, LearningDesk.content(true, LearningDesk.lesson("PACKAGE", "Empty"))).ok();
        assertThat(d.publish(course).status()).isNotEqualTo(200);
        assertThat(signUp("Somebody else").post(LearningDesk.API + "/courses/" + course + "/packages", Map.of("file", file)).status()).isEqualTo(404);
    }
}
