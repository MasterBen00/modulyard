package com.modulyard.gym.internal;

import static com.modulyard.gym.Gym.*;
import static com.modulyard.gym.internal.Members.with;

import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Things nearly every gym needs on the first day, in our own words. */
@Component
class Starter {

    /** Name, for, also for, what is written down, things you need, level, how to do it. */
    private static final String[][] EXERCISES = {
            {"Squat", "LEGS", "Core", "WEIGHT", "Barbell and rack", "SOME", "Stand as wide as your hips with the bar on your upper back. Sit down between your feet, keep your chest up and your heels on the floor, and stand up again."},
            {"Leg press", "LEGS", null, "WEIGHT", "Leg press", "NEW", "Put your feet in the middle of the plate. Bend your knees until they are at a right angle, then press without locking them."},
            {"Lunge", "LEGS", "Core", "WEIGHT", "Dumbbells", "NEW", "Take a long step, lower your back knee almost to the floor, and push yourself back."},
            {"Romanian deadlift", "LEGS", "Back", "WEIGHT", "Barbell", "SOME", "With nearly straight legs, push your hips back and let the bar slide down your legs until you feel the back of your legs. Then stand up."},
            {"Leg curl", "LEGS", null, "WEIGHT", "Leg curl", "NEW", "Pull the pad towards you slowly, and let it back even more slowly."},
            {"Leg extension", "LEGS", null, "WEIGHT", "Leg extension", "NEW", "Stretch your legs, hold for a moment, and come back slowly."},
            {"Calf raise", "LEGS", null, "WEIGHT", "Step or machine", "NEW", "Stand on the front of your feet, rise as high as you can, and lower your heels below the step."},
            {"Hip thrust", "LEGS", "Core", "WEIGHT", "Bench and barbell", "SOME", "With your shoulders on the bench and the bar on your hips, push your hips up until your body is straight."},
            {"Bench press", "CHEST", "Arms, shoulders", "WEIGHT", "Barbell and bench", "SOME", "Lower the bar to the middle of your chest with your elbows close to your body, then press it up. Ask somebody to stand by when it is heavy."},
            {"Dumbbell press", "CHEST", "Arms, shoulders", "WEIGHT", "Dumbbells and bench", "NEW", "Press both dumbbells up over your chest and lower them with control."},
            {"Chest press", "CHEST", "Arms", "WEIGHT", "Chest press", "NEW", "Set the seat so that the handles are level with your chest. Press, and come back slowly."},
            {"Push-up", "CHEST", "Arms, core", "BODY", null, "NEW", "Keep your body in one line from head to heels. Put your hands on a bench when it is too hard."},
            {"Deadlift", "BACK", "Legs, core", "WEIGHT", "Barbell", "GOOD", "Stand with the bar over the middle of your feet, keep your back straight, and push the floor away."},
            {"Lat pulldown", "BACK", "Arms", "WEIGHT", "Pulldown machine", "NEW", "Pull the bar to the top of your chest, lead with your elbows, and let it up slowly."},
            {"Seated row", "BACK", "Arms", "WEIGHT", "Cable machine", "NEW", "Sit up straight, pull the handle to your stomach, and bring your shoulder blades together."},
            {"Dumbbell row", "BACK", "Arms", "WEIGHT", "Dumbbell and bench", "NEW", "Put one hand and one knee on the bench and pull the dumbbell to your hip."},
            {"Pull-up", "BACK", "Arms", "BODY", "Bar", "GOOD", "Hang with long arms and pull until your chin is over the bar. Use a band when it is too hard."},
            {"Shoulder press", "SHOULDERS", "Arms", "WEIGHT", "Dumbbells", "SOME", "Press both dumbbells up over your head without bending your back."},
            {"Side raise", "SHOULDERS", null, "WEIGHT", "Dumbbells", "NEW", "Lift your arms to the side up to your shoulders, with your elbows a little bent."},
            {"Face pull", "SHOULDERS", "Back", "WEIGHT", "Cable machine and rope", "NEW", "Pull the rope towards your face and move your hands apart at the end."},
            {"Biceps curl", "ARMS", null, "WEIGHT", "Dumbbells", "NEW", "Keep your elbows at your sides and bend your arms without swinging."},
            {"Triceps pushdown", "ARMS", null, "WEIGHT", "Cable machine", "NEW", "Keep your elbows at your sides and push the bar down until your arms are straight."},
            {"Plank", "CORE", null, "TIME", null, "NEW", "Hold your body in one straight line on your elbows and toes, and keep breathing."},
            {"Dead bug", "CORE", null, "BODY", "Mat", "NEW", "On your back, stretch one arm and the other leg, and keep your lower back on the floor."},
            {"Hanging knee raise", "CORE", null, "BODY", "Bar", "SOME", "Hang from the bar and bring your knees to your chest without swinging."},
            {"Kettlebell swing", "WHOLE", "Legs, back", "WEIGHT", "Kettlebell", "SOME", "Swing the bell with your hips and not with your arms, up to your chest."},
            {"Burpee", "WHOLE", null, "BODY", null, "SOME", "From standing, go down to a push-up, come back to your feet, and jump."},
            {"Treadmill", "HEART", "Legs", "DISTANCE", "Treadmill", "NEW", "Begin with five easy minutes. You should still be able to talk."},
            {"Rowing machine", "HEART", "Back, legs", "DISTANCE", "Rowing machine", "NEW", "Push with your legs first, then lean back, then pull with your arms."},
            {"Exercise bike", "HEART", "Legs", "DISTANCE", "Bike", "NEW", "Set the saddle so that your knee stays a little bent at the lowest point."}};
    /** Exercises to use when a machine is taken. */
    private static final String[][] INSTEAD = {{"Squat", "Leg press"}, {"Leg press", "Squat"}, {"Bench press", "Dumbbell press"}, {"Chest press", "Push-up"}, {"Lat pulldown", "Pull-up"}, {"Seated row", "Dumbbell row"}, {"Leg curl", "Romanian deadlift"}, {"Treadmill", "Exercise bike"}, {"Exercise bike", "Rowing machine"}};
    /** General questions before sport. A gym should check them against the rules of its country. */
    private static final String[][] QUESTIONS = {
            {"Has a doctor ever told you that you have a heart condition or high blood pressure?", "1"}, {"Do you feel pain in your chest when you rest or when you do sport?", "1"}, {"Did you lose your balance because you were dizzy, or faint, in the last 12 months?", "1"}, {"Do you take medicine for a long illness?", "1"},
            {"Do you have trouble with bones, joints or muscles that could get worse when you do more sport?", ""}, {"Are you pregnant, or did you have a baby in the last six months?", "1"}, {"Did you have an operation in the last six months?", "1"}, {"Is there anything else your trainer should know?", ""}};

    private final DSLContext db;
    private final Records records;

    Starter(DSLContext db, Records records) {
        this.db = db;
        this.records = records;
    }

    UUID exercise(String name) { return db.fetchOne("SELECT id FROM gym.exercise WHERE name = ? AND archived_at IS NULL LIMIT 1", name).get(0, UUID.class); }
    private boolean has(String table, String name) { return db.fetchOne("SELECT 1 FROM gym." + table + " WHERE lower(name) = lower(?) AND archived_at IS NULL LIMIT 1", name) != null; }

    /** @return how many things are new */
    int add() {
        int n = 0;
        for (var e : EXERCISES) if (!has("exercise", e[0])) { records.create(EXERCISE, with("name", e[0], "muscle", e[1], "also", e[2], "kind", e[3], "equipment", e[4], "level", e[5], "about", e[6])); n++; }
        for (var i : INSTEAD) db.execute("UPDATE gym.exercise SET instead_id = ?::uuid WHERE id = ?::uuid AND instead_id IS NULL", exercise(i[1]), exercise(i[0]));
        // Questions are only added to an empty list, because a gym that wrote its own knows what it wants to ask.
        if (db.fetchOne("SELECT 1 FROM gym.question WHERE archived_at IS NULL LIMIT 1") == null) for (int i = 0; i < QUESTIONS.length; i++) { records.create(QUESTION, with("name", QUESTIONS[i][0], "place", i + 1, "stop", !QUESTIONS[i][1].isEmpty())); n++; }
        if (!has("programme", "First steps")) { records.create(PROGRAMME, with("name", "First steps", "aim", "Getting used to training", "level", "NEW", "weeks", 6, "about", "Two or three times a week, the whole body each time. Leave a day between two visits.", "lines", lines(
                "A", "Leg press", 3, "10-12", 90, 5, "A", "Chest press", 3, "10-12", 90, 2.5, "A", "Seated row", 3, "10-12", 90, 2.5, "A", "Plank", 3, "30-45", 60, null, "A", "Exercise bike", 1, "15 minutes", null, null,
                "B", "Lunge", 3, "10-12", 90, 2, "B", "Lat pulldown", 3, "10-12", 90, 2.5, "B", "Shoulder press", 3, "10-12", 90, 1, "B", "Dead bug", 3, "8-10", 60, null, "B", "Treadmill", 1, "15 minutes", null, null))); n++; }
        if (!has("programme", "Stronger in ten weeks")) { records.create(PROGRAMME, with("name", "Stronger in ten weeks", "aim", "Strength", "level", "SOME", "weeks", 10, "about", "Three visits a week, A, B and C in turn. Rest well between the heavy sets.", "lines", lines(
                "A", "Squat", 5, "5", 180, 2.5, "A", "Bench press", 5, "5", 180, 2.5, "A", "Dumbbell row", 3, "8-10", 90, 2, "A", "Plank", 3, "45-60", 60, null,
                "B", "Deadlift", 3, "5", 180, 5, "B", "Shoulder press", 4, "6-8", 120, 1, "B", "Lat pulldown", 4, "8-10", 90, 2.5, "B", "Hanging knee raise", 3, "10-15", 60, null,
                "C", "Leg press", 4, "8-10", 120, 5, "C", "Dumbbell press", 4, "8-10", 90, 2, "C", "Seated row", 4, "8-10", 90, 2.5, "C", "Biceps curl", 3, "10-12", 60, 1, "C", "Triceps pushdown", 3, "10-12", 60, 1))); n++; }
        return n;
    }
    /** Day, exercise, sets, repetitions, rest and step, again and again. */
    private List<Map<String, Object>> lines(Object... parts) {
        var all = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < parts.length; i += 6) all.add(with("day", parts[i], "exerciseId", exercise((String) parts[i + 1]), "sets", parts[i + 2], "reps", parts[i + 3], "rest", parts[i + 4], "step", parts[i + 5]));
        return all;
    }
}
