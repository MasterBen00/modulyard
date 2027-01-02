package com.modulyard;

import static com.modulyard.Fill.add;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Learning steps that several tests take. The usual question bank has one question of each kind that can be marked by itself, one point each. */
class LearningDesk {

    static final String COURSE = "learning.course", BANK = "learning.bank", QUESTION = "learning.question", ENROLMENT = "learning.enrolment", SESSION = "learning.session", ATTEMPT = "learning.attempt", ASSIGNMENT = "learning.assignment", CERTIFICATE = "learning.certificate", CONTACT = "contacts.contact";
    static final String API = "/api/m/learning", MY = API + "/my", OPEN = "/api/open/learning";

    final IntegrationTest.Browser owner;
    final String bank;

    LearningDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        bank = bank("Basics");
        question(bank, "ONE", "Which one is a fruit", "choices", List.of(choice("Apple", true), choice("Stone", false), choice("Chair", false)), "explanation", "Secret why one");
        question(bank, "MANY", "Which are colours", "choices", List.of(choice("Red", true), choice("Blue", true), choice("Seven", false)));
        question(bank, "SHORT", "What is the capital of France", "accepted", "Paris\nParis city", "explanation", "Secret why short");
    }

    static Map<String, Object> with(Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return values;
    }
    static Map<String, Object> choice(String text, boolean right) { return Map.of("choice", text, "correct", right); }

    // ---- making courses

    String bank(String name) { return add(owner, BANK, Map.of("name", name)); }
    IntegrationTest.Answer tryQuestion(String bank, String kind, String text, Object... more) {
        var values = with("bankId", bank, "kind", kind, "name", text);
        values.putAll(with(more));
        return owner.post("/api/records/" + QUESTION, values);
    }
    String question(String bank, String kind, String text, Object... more) { return tryQuestion(bank, kind, text, more).ok().body().get("id").asString(); }

    static Map<String, Object> lesson(String kind, String title, Object... more) {
        var values = with("key", UUID.randomUUID().toString(), "kind", kind, "title", title, "required", true, "blocks", List.of(with("type", "TEXT", "text", "About " + title)));
        values.putAll(with(more));
        return values;
    }
    static Map<String, Object> page(String title) { return lesson("PAGE", title); }
    Map<String, Object> quiz(String title, Object... more) {
        var rules = with("draws", List.of(with("bank", bank)), "pass", 60, "shuffle", true, "show", "ANSWERS");
        rules.putAll(with(more));
        return lesson("QUIZ", title, "quiz", rules);
    }
    static Map<String, Object> task(String title) { return lesson("ASSIGNMENT", title, "task", with("most", 10, "pass", 6, "files", true)); }
    static Map<String, Object> meeting(String title) { return lesson("SESSION", title); }
    @SafeVarargs
    static Map<String, Object> content(boolean inOrder, Map<String, Object>... lessons) {
        return with("inOrder", inOrder, "certificate", true, "validMonths", 12, "sections", List.of(with("key", UUID.randomUUID().toString(), "title", "Part one", "lessons", Arrays.asList(lessons))));
    }
    static String key(Map<String, Object> lesson) { return (String) lesson.get("key"); }

    String draft(String name, Object... more) {
        var values = with("name", name);
        values.putAll(with(more));
        return add(owner, COURSE, values);
    }
    JsonNode editor(String course) { return owner.get(API + "/courses/" + course).ok().body(); }
    IntegrationTest.Answer save(String course, Map<String, Object> content) { return owner.put(API + "/courses/" + course, Map.of("saved", editor(course).get("saved").asInt(), "content", content)); }
    IntegrationTest.Answer publish(String course) { return owner.post(API + "/courses/" + course + "/publish", Map.of("saved", editor(course).get("saved").asInt())); }
    void publish(String course, Map<String, Object> content) {
        save(course, content).ok();
        publish(course).ok();
    }
    String course(String name, Map<String, Object> content, Object... more) {
        var id = draft(name, more);
        publish(id, content);
        return id;
    }

    // ---- learners

    String contact(String name, String email) { return add(owner, CONTACT, with("name", name, "kind", "PERSON", "customer", true, "email", email)); }
    static Map<String, Object> user(IntegrationTest.Browser who) { return with("how", "PERSON", "users", List.of(who.me().get("userId").asString())); }
    static Map<String, Object> outsider(String contact) { return with("how", "PERSON", "contacts", List.of(contact)); }
    IntegrationTest.Answer enrol(String course, Map<String, Object> who) { return owner.post(API + "/courses/" + course + "/enrol", who); }

    /** @return the enrolment */
    String enrol(String course, IntegrationTest.Browser who) {
        enrol(course, user(who)).ok();
        for (var c : who.get(MY).ok().body().get("courses")) if (c.get("state").asString().equals("ACTIVE") && c.get("name").asString().equals(text(COURSE, course, "name"))) return c.get("id").asString();
        throw new AssertionError("Not enrolled");
    }
    /** @return where the private pages of this person are in the API, from the newest email */
    static String privatePlace(String email) { return OPEN + "/my/" + mail(email).replaceAll("(?s).*/open/learning/([A-Za-z0-9_-]+)/.*", "$1"); }

    static String mail(String to) { return IntegrationTest.everything().sql("SELECT payload->>'subject' || E'\\n' || (payload->>'text') FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(to).query(String.class).single(); }
    static int mails(String to, String subject) { return IntegrationTest.everything().sql("SELECT count(*) FROM platform.job WHERE payload->>'to' = ? AND payload->>'subject' LIKE ?").params(to, subject + "%").query(Integer.class).single(); }

    static JsonNode view(IntegrationTest.Browser who, String place, String enrolment) { return who.get(place + "/" + enrolment).ok().body(); }
    static List<String> missing(JsonNode view) {
        var all = new ArrayList<String>();
        view.get("missing").forEach(m -> all.add(m.asString()));
        return all;
    }
    static void read(IntegrationTest.Browser who, String enrolment, Map<String, Object> lesson) { who.post(MY + "/" + enrolment + "/lessons/" + key(lesson) + "/done").ok(); }
    static IntegrationTest.Answer start(IntegrationTest.Browser who, String enrolment, Map<String, Object> lesson) { return who.post(MY + "/" + enrolment + "/lessons/" + key(lesson) + "/attempts"); }

    /** Answers the usual questions: as many right as asked for, the others wrong. */
    static Map<String, Object> answers(JsonNode sheet, int right) {
        var all = new HashMap<String, Object>();
        for (var q : sheet.get("questions")) {
            boolean well = right-- > 0;
            if (q.get("kind").asString().equals("SHORT")) all.put(q.get("key").asString(), Map.of("text", well ? "  PARIS " : "Rome"));
            else if (q.get("kind").asString().equals("OPEN")) all.put(q.get("key").asString(), Map.of("text", "My own words"));
            else {
                var chosen = new ArrayList<String>();
                for (var c : q.get("choices")) if (List.of("Apple", "Red", "Blue").contains(c.get("text").asString()) == well) chosen.add(c.get("key").asString());
                all.put(q.get("key").asString(), Map.of("choices", q.get("kind").asString().equals("ONE") ? chosen.subList(0, 1) : chosen));
            }
        }
        return all;
    }
    static IntegrationTest.Answer submit(IntegrationTest.Browser who, String attempt, Map<String, Object> answers, long seq) { return who.post(MY + "/attempts/" + attempt + "/submit", with("answers", answers, "seq", seq)); }
    /** @return the result */
    static JsonNode take(IntegrationTest.Browser who, String enrolment, Map<String, Object> lesson, int right) {
        var id = start(who, enrolment, lesson).ok().body().get("id").asString();
        return submit(who, id, answers(who.get(MY + "/attempts/" + id).ok().body(), right), 1).ok().body();
    }

    String session(String course, Map<String, Object> lesson, int days, int places) {
        return owner.post(API + "/courses/" + course + "/sessions", with("lesson", key(lesson), "kind", "CLASSROOM", "date", com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(days), "starts", "10:00", "minutes", 60, "place", "Room 1", "places", places)).ok().body().get("id").asString();
    }

    // ---- records

    JsonNode get(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    String text(String type, String id, String field) { return get(type, id).get("values").get(field).asString(); }
    IntegrationTest.Answer edit(IntegrationTest.Browser who, String type, String id, Object... pairs) { return who.put("/api/records/" + type + "/" + id, Map.of("version", get(type, id).get("version").asInt(), "values", with(pairs))); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }

    /** Switches the public page on and gives its address in the API. */
    String openPage() {
        owner.put(API + "/settings", with("pageOn", true, "title", "Learn with us", "remindBefore", 3, "remindAfter", 1)).ok();
        return OPEN + "/page/" + owner.get(API + "/settings").ok().body().get("values").get("code").asString();
    }

    /** Sends a file in as many parts as the server asks for. */
    static String send(IntegrationTest.Browser who, String startAt, String partsAt, String name, byte[] content) {
        var started = who.post(startAt, Map.of("name", name, "size", content.length)).ok().body();
        var id = started.get("id").asString();
        int size = started.get("partSize").asInt();
        for (int i = 0; i < started.get("parts").asInt(); i++) who.upload(partsAt + "/" + id + "/" + i, name, Arrays.copyOfRange(content, i * size, Math.min(content.length, (i + 1) * size))).ok();
        return id;
    }
    String courseFile(String course, String name, byte[] content) { return send(owner, API + "/courses/" + course + "/files", API + "/files", name, content); }
}
