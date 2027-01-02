package com.modulyard;

import static com.modulyard.Fill.with;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Steps in a gym that several tests take: a membership to sell, two exercises, a programme with two days and two health questions. */
class GymDesk {

    static final String MEMBER = "gym.member", PLAN = "gym.plan", WORKOUT = "gym.workout", MEASURE = "gym.measure", GOAL = "gym.goal", RENT = "gym.rent", CHALLENGE = "gym.challenge", CARE = "gym.care", TRIAL = "gym.trial";
    final IntegrationTest.Browser owner;
    final SubscriptionsDesk subscriptions;
    final String me, plan, squat, plank, programme;

    GymDesk(IntegrationTest.Browser owner) {
        this.owner = owner;
        me = owner.me().get("userId").asString();
        subscriptions = new SubscriptionsDesk(owner);
        settings();
        plan = subscriptions.fixed("Every day", 40);
        squat = Fill.add(owner, "gym.exercise", with("name", "Squat", "muscle", "LEGS", "kind", "WEIGHT"));
        plank = Fill.add(owner, "gym.exercise", with("name", "Plank", "muscle", "CORE", "kind", "TIME", "insteadId", squat));
        programme = Fill.add(owner, "gym.programme", with("name", "Start", "weeks", 4, "about", "Slowly", "lines", List.of(line("A", squat, 2, "8-10", 2.5), line("B", plank, 1, "30", null))));
        Fill.add(owner, "gym.question", with("name", "Pain in the chest?", "place", 1, "stop", true));
        Fill.add(owner, "gym.question", with("name", "Trouble with joints?", "place", 2));
    }

    static LocalDate day(int ahead) { return com.modulyard.platform.Today.in(java.time.ZoneId.systemDefault()).plusDays(ahead); }
    static Map<String, Object> line(String day, String exercise, int sets, String reps, Object step) { return with("day", day, "exerciseId", exercise, "sets", sets, "reps", reps, "rest", 60, "step", step); }
    void settings(Object... more) {
        var v = with("pageOpen", true, "note", "Welcome", "places", 10, "stayMinutes", 60, "riskDays", 14, "weightUnit", "KG", "lengthUnit", "CM", "needHealth", true, "missMail", false, "birthdayMail", false, "autoCharge", false);
        v.putAll(with(more));
        owner.put("/api/gym/settings", v).ok();
    }
    /** A member with an email address and without a membership. */
    String guest(String name, Object... more) {
        var contact = Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail()));
        var v = with("contactId", contact, "trainerId", me, "joinedOn", day(-100));
        v.putAll(with(more));
        return Fill.add(owner, MEMBER, v);
    }
    /** A member whose membership runs. */
    String member(String name, Object... more) {
        var contact = Fill.add(owner, "contacts.contact", with("name", name, "kind", "PERSON", "customer", true, "email", IntegrationTest.newEmail()));
        var id = Fill.add(owner, SubscriptionsDesk.SUBSCRIPTION, with("planId", plan, "contactId", contact, "startsOn", day(0)));
        subscriptions.act(id, "start").ok();
        var v = with("contactId", contact, "trainerId", me, "joinedOn", day(-100));
        v.putAll(with(more));
        return Fill.add(owner, MEMBER, v);
    }
    String email(String member) { return IntegrationTest.everything().sql("SELECT c.email FROM gym.member m JOIN contacts.contact c ON c.id = m.contact_id WHERE m.id = ?::uuid").param(member).query(String.class).single(); }
    void came(String member, int... daysAgo) { for (int d : daysAgo) IntegrationTest.everything().sql("INSERT INTO gym.visit (company_id, member_id, at, left_at) VALUES (?::uuid, ?::uuid, now() - make_interval(days => ?), now() - make_interval(days => ?))").param(owner.companyId()).param(member).param(d).param(d).update(); }
    IntegrationTest.Answer act(String type, String id, String action) { return owner.post("/api/records/" + type + "/" + id + "/actions/" + action); }
    JsonNode values(String type, String id) { return owner.get("/api/records/" + type + "/" + id).ok().body().get("record").get("values"); }
    JsonNode about(String member) { return owner.get("/api/gym/members/" + member).ok().body(); }
    JsonNode enter(String member, String why) { return owner.post("/api/gym/members/" + member + "/in", with("why", why)).ok().body(); }
    static Map<String, Object> set(String exercise, Object weight, Object reps) { return with("exercise", exercise, "weight", weight, "reps", reps, "warmUp", false); }
    IntegrationTest.Answer log(String member, int ahead, String day, Object... sets) { return owner.post("/api/gym/members/" + member + "/workouts", with("day", day, "date", day(ahead), "minutes", 45, "feeling", 3, "sets", List.of(sets))); }
    JsonNode bill(String member) { return owner.get("/api/accounting/running/" + MEMBER + "/" + member).ok().body(); }
    BigDecimal charged(String member) { return new BigDecimal(bill(member).get("charged").asString()); }
    /** The page of the member, as its address without the host. */
    String page(String member) {
        var address = owner.get("/api/gym/members/" + member + "/page").ok().body().get("address").asString();
        return "/api/open/gym/" + owner.companyId() + "/me/" + address.substring(address.lastIndexOf('/') + 1);
    }
    static List<String> texts(JsonNode list, String field) { var all = new ArrayList<String>(); for (var n : list) all.add(n.get(field).asString()); return all; }
}
