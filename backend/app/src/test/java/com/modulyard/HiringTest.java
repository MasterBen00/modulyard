package com.modulyard;

import static com.modulyard.Fill.add;
import static com.modulyard.HrDesk.with;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class HiringTest extends IntegrationTest {

    private static final String OPENING = "hr.opening", APPLICANT = "hr.applicant", INTERVIEW = "hr.interview", OFFER = "hr.offer";

    static void fill(Browser owner) {
        var opening = add(owner, OPENING, Map.of("name", "Cook", "places", 1));
        act(owner, OPENING, opening, "open").ok();
        var ann = add(owner, APPLICANT, Map.of("name", "Ann Apply", "openingId", opening, "email", "ann.fill@example.com"));
        owner.upload("/api/hr/applicants/" + ann + "/files", "cv.pdf", HrFill.PDF).ok();
        add(owner, INTERVIEW, Map.of("applicantId", ann, "interviewerId", owner.me().get("userId").asString(), "startsAt", "2026-01-05T10:00:00Z"));
        act(owner, APPLICANT, ann, "offer").ok();
    }

    private static Answer act(Browser who, String type, String id, String action) { return who.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    private static JsonNode get(Browser who, String type, String id) { return who.get("/api/records/" + type + "/" + id).ok().body().get("record"); }
    private static String state(Browser who, String type, String id) { return get(who, type, id).get("values").get("state").asString(); }
    private static String only(Browser who, String type) {
        var rows = who.post("/api/records/" + type + "/find", Map.of("filters", List.of())).ok().body().get("rows");
        assertThat(rows).hasSize(1);
        return rows.get(0).get("id").asString();
    }
    private static String mail(String to) { return everything().sql("SELECT string_agg(payload->>'subject' || ' ' || (payload->>'text'), '\n----\n' ORDER BY id) FROM platform.job WHERE payload->>'to' = ?").param(to).query(String.class).optional().orElse(""); }

    @Test
    void somebodyAppliesTalksGetsAnOfferAndBecomesAnEmployee() {
        var owner = signUp("Bakery");
        var position = add(owner, "hr.position", Map.of("name", "Baker"));
        var opening = add(owner, OPENING, Map.of("name", "Night baker", "positionId", position, "places", 1, "onPage", true, "about", "Bread, mostly.", "pay", "From 900"));
        var page = "/api/open/jobs/" + owner.companyId();
        var visitor = new Browser();
        visitor.get(page).is(404);
        act(owner, OPENING, opening, "open").ok();
        assertThat(visitor.get(page).ok().body().get("jobs").get(0).get("pay").asString()).isEqualTo("From 900");

        var apply = page + "/" + opening + "?name=Nora&agreed=true&email=";
        visitor.upload(page + "/" + opening + "?name=Nora&email=nora@hiring.example", "cv.pdf", HrFill.PDF).is(422);
        visitor.upload(apply + "nora@hiring.example", "cv.exe", "MZ program".getBytes()).is(422);
        visitor.upload(apply + "nora@hiring.example&website=spam", "cv.pdf", HrFill.PDF).ok();
        visitor.upload(apply + "nora@hiring.example", "cv.pdf", HrFill.PDF).ok();
        visitor.upload(apply + "NORA@hiring.example", "cv.pdf", HrFill.PDF).ok();
        var nora = only(owner, APPLICANT);
        assertThat(mail("nora@hiring.example")).contains("Your application for Night baker");
        var file = owner.get("/api/hr/applicants/" + nora).ok().body().get("files").get(0).get("id").asString();

        // The interviewer sees this one person, and nothing else of HR.
        var staff = addMember(owner, "Staff");
        staff.get("/api/hr/applicants/" + nora).is(403);
        var talk = add(owner, INTERVIEW, Map.of("applicantId", nora, "interviewerId", staff.me().get("userId").asString(), "startsAt", "2099-01-05T10:00:00Z", "place", "Room 2"));
        assertThat(state(owner, APPLICANT, nora)).isEqualTo("TALKS");
        act(owner, INTERVIEW, talk, "invite").ok();
        assertThat(mail("nora@hiring.example")).contains("Where: Room 2");
        assertThat(staff.get("/api/hr/interviews/" + talk).ok().body().get("applicant").asString()).isEqualTo("Nora");
        staff.get("/api/hr/interviews/" + talk + "/files/" + file).ok();
        addMember(owner, "Staff").get("/api/hr/interviews/" + talk).is(403);
        owner.post("/api/hr/interviews/" + talk + "/answer", with("score", 1, "opinion", "NO", "reason", "x")).is(403);
        staff.post("/api/hr/interviews/" + talk + "/answer", with("score", 5, "opinion", "YES", "reason", " ")).is(422);
        staff.post("/api/hr/interviews/" + talk + "/answer", with("score", 5, "opinion", "YES", "reason", "Knows bread")).ok();

        act(owner, APPLICANT, nora, "hire").is(409);
        act(owner, APPLICANT, nora, "offer").ok();
        var offer = only(owner, OFFER);
        act(owner, OFFER, offer, "send").is(422);
        var record = get(owner, OFFER, offer);
        var values = new java.util.HashMap<String, Object>(Map.of("applicantId", nora, "positionId", position, "pay", 950, "payFor", "MONTH", "startsOn", "2099-02-01", "validUntil", "2099-01-20"));
        owner.put("/api/records/" + OFFER + "/" + offer, Map.of("version", record.get("version").asInt(), "values", values)).ok();
        act(owner, OFFER, offer, "send").ok();
        act(owner, APPLICANT, nora, "refuse").is(409);
        var link = "/api/open/" + mail("nora@hiring.example").replaceAll("(?s).*/open/(\\S+).*", "$1");
        assertThat(visitor.get(link).ok().body().toString()).contains("950").doesNotContain("Knows bread");
        visitor.post(link + "/answers/accept", Map.of("name", "Nora N.")).ok();
        act(owner, APPLICANT, nora, "hire").ok();
        var employee = get(owner, "hr.employee", get(owner, APPLICANT, nora).get("values").get("employeeId").asString()).get("values");
        assertThat(employee.get("name").asString()).isEqualTo("Nora");
        assertThat(employee.get("joinedOn").asString()).isEqualTo("2099-02-01");
        // The one place is taken.
        assertThat(state(owner, OPENING, opening)).isEqualTo("CLOSED");
        visitor.upload(apply + "late@hiring.example", "cv.pdf", HrFill.PDF).is(409);
    }

    @Test
    void detailsOfPeopleWhoWereNotChosenAreErased() {
        var owner = signUp("Forgetful");
        var opening = add(owner, OPENING, Map.of("name", "Clerk", "places", 2));
        var omar = add(owner, APPLICANT, Map.of("name", "Omar Hiddenapplicant", "openingId", opening, "email", "omar@hiring.example", "letter", "Dear Sirs"));
        var kept = add(owner, APPLICANT, Map.of("name", "Kim Keptname", "openingId", opening));
        owner.upload("/api/hr/applicants/" + omar + "/files", "cv.pdf", HrFill.PDF).ok();
        add(owner, INTERVIEW, Map.of("applicantId", omar, "interviewerId", owner.me().get("userId").asString(), "startsAt", "2026-01-05T10:00:00Z"));
        act(owner, APPLICANT, omar, "refuse_mail").ok();
        act(owner, APPLICANT, kept, "refuse").ok();
        assertThat(mail("omar@hiring.example")).contains("chosen somebody else");
        everything().sql("UPDATE hr.applicant SET erase_on = current_date - 1 WHERE id = ?::uuid").param(omar).update();
        owner.daily();
        assertThat(get(owner, APPLICANT, omar).get("values").get("name").asString()).isEqualTo("Erased applicant");
        assertThat(owner.get("/api/hr/applicants/" + omar).ok().body().get("files")).isEmpty();
        for (var place : List.of("platform.record_history WHERE changes::text", "platform.notification WHERE text", "hr.interview WHERE name", "hr.applicant WHERE row_to_json(applicant)::text"))
            assertThat(everything().sql("SELECT count(*) FROM " + place + " LIKE '%Hiddenapplicant%'").query(Integer.class).single()).as(place).isZero();
        assertThat(get(owner, APPLICANT, kept).get("values").get("name").asString()).isEqualTo("Kim Keptname");
    }
}
