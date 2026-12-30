package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;

import com.modulyard.accounting.RunningBillType;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.NumberSeries;
import com.modulyard.platform.PersonalData;
import com.modulyard.platform.PersonalData.Place;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.RecordType.Action;
import com.modulyard.platform.records.Records;
import com.modulyard.subscriptions.Subscriptions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GymTypes {

    static final String REPORTS = "gym.reports.see", SETTINGS = "gym.settings.manage", MONEY = "gym.money.record";
    private static final String[] LEVELS = {"NEW", "Beginner", "SOME", "Some experience", "GOOD", "Experienced"},
            MUSCLES = {"LEGS", "Legs", "CHEST", "Chest", "BACK", "Back", "SHOULDERS", "Shoulders", "ARMS", "Arms", "CORE", "Core", "WHOLE", "Whole body", "HEART", "Heart and lungs"};
    private static final Field NAME = Field.text("name", "Name").asRequired().searchable(), NOTE = lng("note", "Note for us");

    private static Field whole(String name, String title) { return Field.of(name, title, Kind.WHOLE_NUMBER); }
    private static Field decimal(String name, String title) { return Field.of(name, title, Kind.DECIMAL); }
    private static Field date(String name, String title) { return Field.of(name, title, Kind.DATE); }
    private static Field yes(String name, String title) { return Field.of(name, title, Kind.YES_NO); }
    private static Field lng(String name, String title) { return Field.of(name, title, Kind.LONG_TEXT).hiddenInList(); }
    private static Field picture(String name, String title) { return Field.of(name, title, Kind.FILE).hiddenInList(); }
    private static Field member() { return Field.link("memberId", "Member", MEMBER).asRequired(); }
    private static Field auto() { return Field.text("name", "Name").asReadOnly().searchable(); }
    private static boolean used(DSLContext db, String sql, UUID id) { return db.fetchOne("SELECT 1 FROM " + sql + " LIMIT 1", id) != null; }
    private static Action step(String type, String key, String title, boolean confirm, Access access, Predicate<Rec> when, Consumer<Rec> run) {
        return new Action(key, title, type + ".edit", confirm, when, r -> { access.edit(type, r); run.accept(r); });
    }

    @Bean static ModuleTables gymTables() { return new ModuleTables("gym", List.of("contacts", "catalogue", "accounting", "bookings", "subscriptions")); }
    @Bean
    static PersonalData gymPersonalData() {
        var mine = "t.member_id IN (SELECT m.id FROM gym.member m WHERE m.contact_id = who.contact)";
        return new PersonalData(
                Place.of("Trial visits to the gym", "gym.trial").where("(lower(t.email) = who.email OR " + mine + ")").erase("name = 'Erased person'", "email", "phone", "wishes", "note").busyWhen("t.state IN ('NEW', 'BOOKED')", "There is a trial visit to the gym that is still open."),
                Place.of("Health questions for the gym", "gym.health").where(mine).delete(), Place.of("Body measurements", "gym.measure").where(mine).delete(), Place.of("Talks with a member", "gym.care").where(mine).delete(),
                Place.of("Visits to the gym", "gym.visit").where(mine).delete(), Place.of("Training page of a member", "gym.page_key").where(mine).delete(), Place.of("Places in challenges", "gym.entry").where(mine).delete(),
                Place.of("Goals of a member", "gym.goal").where(mine).erase("name = 'Erased'", "text"), Place.of("Workouts", "gym.workout").where(mine).erase("name = 'Erased'", "text", "reply"), Place.of("Training plans", "gym.plan").where(mine).erase("name = 'Erased'", "about"),
                Place.of("Lockers of a member", "gym.rent").where(mine).erase("name = 'Erased'", "note").busyWhen("t.state = 'ACTIVE'", "This person still has a locker."),
                Place.of("Members of the gym", "gym.member").where("t.contact_id = who.contact").erase("name = 'Erased person'", "born", "sex", "photo", "height", "aim", "emergency", "health", "note", "left_why").busyWhen("t.state = 'ACTIVE'", "This person is still a member of the gym."));
    }
    @Bean NumberSeries gymMemberNumbers() { return new NumberSeries("MEMBER", "Members of the gym"); }
    @Bean NumberSeries gymTrialNumbers() { return new NumberSeries("TRIAL", "Trial visits to the gym"); }
    @Bean
    ModuleManifest gymManifest(List<RecordType> types) {
        var all = new ArrayList<Permission>(List.of(new Permission(Visits.DESK, "Work at the front desk: see who is here and let members in", false), new Permission(Training.WORK, "Train the members they look after", false), new Permission(Training.EVERY, "Train every member", false, Staff.NOTHING),
                new Permission(MONEY, "Charge lockers and other things, take payments and make invoices for members", false, Staff.NOTHING), new Permission(REPORTS, "See the reports of the gym", false, Staff.NOTHING), new Permission(SETTINGS, "Change the settings of the gym", false, Staff.NOTHING)));
        for (var key : List.of(MEMBER, TRIAL, CARE, PLAN, WORKOUT, MEASURE, GOAL, HEALTH, CHALLENGE, RENT, LOCKER, PROGRAMME, EXERCISE, QUESTION)) types.stream().filter(t -> t.key().equals(key)).forEach(t -> all.addAll(t.permissions()));
        return new ModuleManifest("gym", "Gym", List.of("contacts", "catalogue", "accounting", "bookings", "subscriptions"), all);
    }
    @Bean RunningBillType gymBill() { return new RunningBillType(MEMBER, "Gym", MONEY, MONEY, MONEY, r -> null, null, null); }

    // ---- set up

    @Bean
    RecordType gymExercise(DSLContext db) {
        return RecordType.forSetUp(EXERCISE, "Exercise", "Exercises", "gym.exercise", "name", NAME, Field.choice("muscle", "Mostly for", MUSCLES).asRequired(), Field.text("also", "Also for").hiddenInList(), Field.choice("kind", "What is written down", "WEIGHT", "Weight and repetitions", "BODY", "Repetitions", "TIME", "Seconds", "DISTANCE", "Distance and time").asRequired().startingWith("WEIGHT"),
                        Field.text("equipment", "Machine or things you need").searchable(), Field.choice("level", "Level", LEVELS), lng("about", "How to do it"), lng("mistakes", "Common mistakes"), Field.text("video", "Address of a video").hiddenInList(), picture("photo", "Photo"), Field.link("insteadId", "If the machine is taken", EXERCISE).hiddenInList())
                .sortedBy("name").beforeSave(d -> {
                    if (d.text("video") != null && !d.text("video").matches("https://\\S+")) d.problem("video", "Enter an address that begins with https://.");
                    if (!d.isNew() && d.before().id().equals(d.link("insteadId"))) d.problem("insteadId", "Choose another exercise.");
                    if (!d.isNew() && !d.before().is("kind", d.text("kind")) && used(db, "gym.workout_line WHERE exercise_id = ?::uuid", d.before().id())) d.problem("kind", "Members wrote down sets already. Add a new exercise instead.");
                });
    }
    @Bean
    RecordType gymQuestion() { return RecordType.forSetUp(QUESTION, "Health question", "Health questions", "gym.question", "name", Field.text("name", "Question to answer with yes or no").asRequired().searchable(), whole("place", "Place in the list").startingWith("0"), yes("stop", "After a yes, a doctor has to agree first")).sortedBy("place"); }
    @Bean
    RecordType gymLocker(DSLContext db) {
        return RecordType.forSetUp(LOCKER, "Locker", "Lockers", "gym.locker", "name", Field.text("name", "Number or name").asRequired().searchable(), Field.text("area", "Where"), Field.text("size", "Size"), Field.of("price", "Rent each month, with tax", Kind.MONEY), yes("broken", "Broken"), NOTE)
                .sortedBy("name").beforeSave(d -> { if (d.get("price") != null && d.number("price").signum() < 0) d.problem("price", "Use 0 or more."); })
                .beforeArchive(r -> { if (used(db, "gym.rent WHERE state = 'ACTIVE' AND archived_at IS NULL AND locker_id = ?::uuid", r.id())) throw Problem.conflict("Somebody has this locker. End the rent first."); });
    }
    private static Field[] planLines(boolean weight) {
        var all = new ArrayList<Field>(List.of(Field.text("day", "Day, such as A").asRequired(), Field.link("exerciseId", "Exercise", EXERCISE).asRequired(), whole("sets", "Sets").asRequired().startingWith("3"), Field.text("reps", "Repetitions, such as 8-12, or seconds")));
        if (weight) all.add(decimal("weight", "Weight to begin with"));
        all.addAll(List.of(whole("rest", "Rest, seconds"), decimal("step", "More weight when all sets are done"), Field.text("note", "Note")));
        return all.toArray(Field[]::new);
    }
    @Bean
    RecordType gymProgramme(Training rules) {
        return new RecordType(PROGRAMME, "Training programme", "Training programmes", "gym.programme", "name", NAME, Field.text("aim", "Good for"), Field.choice("level", "Level", LEVELS), whole("weeks", "Weeks").asRequired().startingWith("8"), lng("about", "About it. Members read this"), Field.lines("lines", "Exercises", "gym.programme_line", planLines(false)))
                .sortedBy("name").beforeSave(rules::checkProgramme).printed(r -> "Training programme", r -> null);
    }

    // ---- members

    @Bean
    RecordType gymMember(Members rules, Access access, DSLContext db) {
        return new RecordType(MEMBER, "Member", "Members", "gym.member", "name", Field.text("number", "Number").asReadOnly().searchable(), Field.text("name", "Name. Left empty, that of the contact").searchable(), Field.link("contactId", "Contact, who pays", Contacts.CONTACT).asRequired(), Field.link("cardId", "Membership card", Subscriptions.CARD), Field.link("subscriptionId", "Membership", Subscriptions.SUBSCRIPTION),
                Field.link("trainerId", "Trainer", Field.MEMBER), Field.choice("state", "State", "ACTIVE", "Member", "LEFT", "Left").asReadOnly(), date("joinedOn", "Member since").startingWith("TODAY"), date("born", "Date of birth").hiddenInList(), Field.choice("sex", "Sex", "WOMAN", "Woman", "MAN", "Man", "OTHER", "Other").hiddenInList(), picture("photo", "Photo"), decimal("height", "Height").hiddenInList(),
                Field.text("aim", "What they want to reach").hiddenInList(), Field.choice("level", "Level", LEVELS), whole("daysAWeek", "Days a week they plan to come").hiddenInList(), Field.text("emergency", "Whom we call when something happens").hiddenInList(), lng("health", "Injuries and other things to know"),
                Field.choice("healthState", "Health questions", "NONE", "Not answered", "OK", "Fine", "ASK", "A doctor must agree", "CLEARED", "A doctor agreed").asReadOnly(), date("healthOn", "Answered on").asReadOnly().hiddenInList(), yes("board", "Others may see their name in challenges").hiddenInList(), yes("news", "Gets our messages").startingWith("true").hiddenInList(),
                date("leftOn", "Left on").asReadOnly().hiddenInList(), Field.text("leftWhy", "Why they left").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("name").beforeSave(rules::check)
                .beforeArchive(r -> { if (used(db, "gym.rent WHERE state = 'ACTIVE' AND archived_at IS NULL AND member_id = ?::uuid", r.id())) throw Problem.conflict("This member has a locker. End the rent first."); })
                .action(step(MEMBER, "send_page", "Send the training page", true, access, r -> r.is("state", "ACTIVE"), rules::sendPage)).action(step(MEMBER, "back", "Is a member again", true, access, r -> r.is("state", "LEFT"), rules::back));
    }
    @Bean
    RecordType gymPlan(Training rules, Access access, ObjectProvider<Records> records) {
        return new RecordType(PLAN, "Training plan", "Training plans", "gym.plan", "name", Field.text("name", "Name. Left empty, we choose one").searchable(), member(), Field.link("programmeId", "From programme", PROGRAMME), date("startsOn", "First day").startingWith("TODAY"), date("endsOn", "Last day. Left empty, after the weeks of the programme"), Field.choice("state", "State", "ACTIVE", "In use", "DONE", "Finished").asReadOnly(),
                lng("about", "About it. The member reads this"), Field.lines("lines", "Exercises. Left empty, those of the programme", "gym.plan_line", planLines(true)))
                .sortedBy("-startsOn").beforeSave(rules::checkPlan).printed(r -> "Training plan", r -> null, "programmeId").lockedWhen(r -> r.is("state", "DONE") ? java.util.Optional.of("This plan is finished. Make a new one.") : java.util.Optional.empty())
                .action(step(PLAN, "finish", "Finish this plan", true, access, r -> r.is("state", "ACTIVE"), r -> records.getObject().set(PLAN, r.id(), Members.with("state", "DONE"), "finished")));
    }
    @Bean
    RecordType gymWorkout(Training rules) {
        return new RecordType(WORKOUT, "Workout", "Workouts", "gym.workout", "name", auto(), member(), date("date", "Day").startingWith("TODAY"), Field.link("planId", "Plan", PLAN).hiddenInList(), Field.text("day", "Day of the plan"), whole("minutes", "Minutes"), Field.choice("feeling", "How it felt", "1", "Very hard", "2", "Hard", "3", "Right", "4", "Good", "5", "Easy"),
                Field.lines("lines", "Sets", "gym.workout_line", Field.link("exerciseId", "Exercise", EXERCISE).asRequired(), decimal("weight", "Weight"), whole("reps", "Repetitions"), whole("seconds", "Seconds"), decimal("distance", "Kilometres"), yes("warmUp", "Warm-up")),
                Field.text("bests", "New bests").asReadOnly(), decimal("volume", "Weight moved").asReadOnly(), decimal("distance", "Distance").asReadOnly().hiddenInList(), lng("text", "What the member says"), lng("reply", "Answer of the trainer. The member reads this"), yes("online", "From the page of the member").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::checkWorkout).afterSave(rules::savedWorkout);
    }
    @Bean
    RecordType gymMeasure(Members rules) {
        return new RecordType(MEASURE, "Measurement", "Measurements", "gym.measure", "name", auto(), member(), date("date", "Day").startingWith("TODAY"), decimal("weight", "Weight"), decimal("fat", "Body fat, %"), decimal("muscle", "Muscle"), decimal("chest", "Chest").hiddenInList(), decimal("waist", "Waist"), decimal("hips", "Hips").hiddenInList(), decimal("arm", "Upper arm").hiddenInList(), decimal("thigh", "Thigh").hiddenInList(), whole("pulse", "Pulse at rest").hiddenInList(),
                picture("photo", "Photo"), lng("text", "Note. The member reads this"), yes("online", "From the page of the member").asReadOnly().hiddenInList())
                .sortedBy("-date").beforeSave(rules::checkMeasure).afterSave(r -> rules.goals(r.link("memberId")));
    }
    @Bean
    RecordType gymGoal(Members rules, Access access) {
        return new RecordType(GOAL, "Goal", "Goals", "gym.goal", "name", Field.text("name", "Name. Left empty, we choose one").searchable(), member(), Field.choice("kind", "About", "WEIGHT", "Weight", "FAT", "Body fat", "WAIST", "Waist", "LIFT", "Weight in an exercise", "VISITS", "Number of visits", "OTHER", "Something else").asRequired(), Field.link("exerciseId", "Exercise", EXERCISE).hiddenInList(),
                decimal("first", "At the start. Left empty, the last value"), decimal("target", "Goal"), decimal("now", "Now").asReadOnly(), date("startsOn", "From").startingWith("TODAY").hiddenInList(), date("until", "Until"), Field.choice("state", "State", "OPEN", "On the way", "REACHED", "Reached", "MISSED", "Time is over").asReadOnly(), date("reachedOn", "Reached on").asReadOnly().hiddenInList(), lng("text", "More about it"))
                .sortedBy("-startsOn").beforeSave(rules::checkGoal)
                .action(step(GOAL, "reached", "Reached", false, access, r -> !r.is("state", "REACHED"), rules::reached)).action(step(GOAL, "again", "Go on with it", false, access, r -> !r.is("state", "OPEN"), r -> rules.set(GOAL, r.id(), Members.with("state", "OPEN", "reachedOn", null, "until", null), "goes on")));
    }
    @Bean
    RecordType gymHealth(Members rules, Access access) {
        return new RecordType(HEALTH, "Answers about health", "Answers about health", "gym.health", "name", auto(), member().asReadOnly(), date("date", "Day").asReadOnly(), Field.choice("state", "Result", "OK", "Fine", "ASK", "A doctor must agree", "CLEARED", "A doctor agreed").asReadOnly(),
                Field.lines("lines", "Questions", "gym.health_line", Field.text("question", "Question").asRequired(), yes("yes", "Yes"), yes("stop", "Doctor after a yes"), Field.text("text", "More about it")).asReadOnly(), lng("text", "Anything else").asReadOnly(), Field.text("signed", "Signed by").asReadOnly(), date("clearedOn", "A doctor agreed on").asReadOnly().hiddenInList(), yes("online", "From the page of the member").asReadOnly().hiddenInList())
                .sortedBy("-date").createdBySystem().printed(r -> "Health questions", r -> null).action(step(HEALTH, "cleared", "A doctor said yes", true, access, r -> r.is("state", "ASK"), rules::cleared));
    }
    @Bean
    RecordType gymRent(Members rules, Access access) {
        return new RecordType(RENT, "Rent of a locker", "Rents of lockers", "gym.rent", "name", auto(), Field.link("lockerId", "Locker", LOCKER).asRequired(), member(), date("firstDay", "First day").startingWith("TODAY"), date("lastDay", "Last day. Empty until it is ended"), Field.of("price", "Each month, with tax. Left empty, the price of the locker", Kind.MONEY), Field.text("keyNumber", "Key or lock number"),
                Field.choice("state", "State", "ACTIVE", "In use", "ENDED", "Ended").asReadOnly(), date("endedOn", "Ended on").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-firstDay").beforeSave(rules::checkRent).lockedWhen(r -> r.is("state", "ENDED") ? java.util.Optional.of("This rent has ended.") : java.util.Optional.empty())
                .action(step(RENT, "end", "Locker is given back", true, access, r -> r.is("state", "ACTIVE"), rules::endRent));
    }
    @Bean
    RecordType gymChallenge(Training rules) {
        return new RecordType(CHALLENGE, "Challenge", "Challenges", "gym.challenge", "name", NAME, Field.choice("kind", "What counts", "VISITS", "Days with a visit", "WORKOUTS", "Workouts", "VOLUME", "Weight moved", "DISTANCE", "Kilometres", "MINUTES", "Minutes of training").asRequired(), date("firstDay", "First day").asRequired().startingWith("TODAY"), date("lastDay", "Last day").asRequired(), decimal("target", "Goal for each member"), Field.text("prize", "Prize"), lng("about", "About it. Members read this"),
                yes("open", "Members can join on their page").startingWith("true")).sortedBy("-firstDay").beforeSave(rules::checkChallenge);
    }
    @Bean
    RecordType gymCare(Members rules, Access access) {
        return new RecordType(CARE, "Talk with a member", "Talks with members", "gym.care", "name", auto(), member(), date("date", "Day").startingWith("TODAY"), Field.choice("how", "How", "CALL", "Call", "MAIL", "Email", "MESSAGE", "Message", "TALK", "In the gym").asRequired(), Field.choice("result", "What came of it", "COMING", "Comes again", "LATER", "Comes later", "SILENT", "No answer", "UNHAPPY", "Not happy", "LEAVES", "Wants to leave").asRequired(),
                lng("text", "What they said"), date("nextOn", "Ask again on"), yes("done", "Done")).sortedBy("-date").beforeSave(rules::checkCare)
                .action(step(CARE, "done", "Done", false, access, r -> !r.yes("done"), r -> rules.set(CARE, r.id(), Members.with("done", true), "done")));
    }
    @Bean
    RecordType gymTrial(Members rules, Access access) {
        return new RecordType(TRIAL, "Trial visit", "Trial visits", "gym.trial", "name", Field.text("number", "Number").asReadOnly().searchable(), NAME, Field.of("email", "Email", Kind.EMAIL), Field.of("phone", "Phone", Kind.PHONE), Field.choice("cameFrom", "How they found us", "WALK_IN", "Walked in", "FRIEND", "A friend", "WEB", "Our website", "SOCIAL", "Social media", "PAPER", "Paper or poster", "OTHER", "Something else"), Field.text("aim", "What they want to reach").hiddenInList(),
                Field.of("visitAt", "Comes at", Kind.MOMENT), Field.choice("state", "State", "NEW", "New", "BOOKED", "Comes for a visit", "CAME", "Was here", "JOINED", "Is a member", "LOST", "Does not want to").asReadOnly(), lng("wishes", "What they wrote"), Field.text("lostWhy", "Why not").hiddenInList(), Field.link("memberId", "Member", MEMBER).asReadOnly().hiddenInList(), yes("online", "Came online").asReadOnly().hiddenInList(), NOTE)
                .sortedBy("-number").beforeSave(rules::checkTrial).afterSave(rules::savedTrial).lockedWhen(r -> r.is("state", "JOINED") ? java.util.Optional.of("This person is a member now.") : java.util.Optional.empty())
                .action(step(TRIAL, "came", "Was here", false, access, r -> r.is("state", "NEW") || r.is("state", "BOOKED"), r -> rules.trial(r, "CAME", "was here"))).action(step(TRIAL, "lost", "Does not want to", true, access, r -> !r.is("state", "JOINED") && !r.is("state", "LOST"), r -> rules.trial(r, "LOST", "does not want to")))
                .action(step(TRIAL, "again", "Open it again", false, access, r -> r.is("state", "LOST"), r -> rules.trial(r, r.get("visitAt") == null ? "NEW" : "BOOKED", "open again")));
    }
}
