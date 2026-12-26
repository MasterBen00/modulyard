package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.*;

import com.modulyard.contacts.Contacts;
import com.modulyard.learning.internal.Content.Block;
import com.modulyard.learning.internal.Content.Draw;
import com.modulyard.learning.internal.Content.Lesson;
import com.modulyard.learning.internal.Content.Quiz;
import com.modulyard.learning.internal.Content.Section;
import com.modulyard.learning.internal.Content.Task;
import com.modulyard.learning.internal.Progress.Who;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Two courses with every kind of lesson, and people who are at different places in them. */
@Component
class SampleLearning implements SampleData.Part {

    private final Records records;
    private final DSLContext db;
    private final Company.Current companies;
    private final Courses courses;
    private final Enrolments enrolments;
    private final Progress progress;
    private final Quizzes quizzes;
    private final Assignments assignments;
    private final ClassDates dates;
    private final Settings settings;

    SampleLearning(Records records, DSLContext db, Company.Current companies, Courses courses, Enrolments enrolments, Progress progress, Quizzes quizzes, Assignments assignments, ClassDates dates, Settings settings) {
        this.records = records;
        this.db = db;
        this.companies = companies;
        this.courses = courses;
        this.enrolments = enrolments;
        this.progress = progress;
        this.quizzes = quizzes;
        this.assignments = assignments;
        this.dates = dates;
        this.settings = settings;
    }

    @Override public int order() { return 100; }

    private static Block words(String text) { return new Block("TEXT", text, null, null); }
    private static Lesson page(String title, int minutes, Block... blocks) { return new Lesson(UUID.randomUUID(), "PAGE", title, true, minutes, List.of(blocks), null, null); }
    private static Map<String, Object> choice(String text, boolean right) { return Map.of("choice", text, "correct", right); }

    private void question(UUID bank, String kind, String text, String explanation, Object more) {
        var values = new HashMap<String, Object>(Map.of("bankId", bank, "kind", kind, "name", text, "points", kind.equals("OPEN") ? 5 : 1));
        values.put("explanation", explanation);
        if (more instanceof String accepted) values.put("accepted", accepted);
        else if (more != null) values.put("choices", more);
        records.create(QUESTION, values);
    }

    private UUID person(String name) {
        var email = name.toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@learners.example";
        var found = db.fetchOne("SELECT id FROM contacts.contact WHERE email = ? AND archived_at IS NULL LIMIT 1", email);
        return found != null ? found.get(0, UUID.class) : records.create(Contacts.CONTACT, Map.of("name", name, "kind", "PERSON", "customer", true, "email", email));
    }

    private UUID enrol(UUID course, Who who) {
        enrolments.add(course, new Enrolments.Ask("PERSON", who.user() == null ? null : List.of(who.user()), who.contact() == null ? null : List.of(who.contact()), null, null));
        return db.fetchSingle("SELECT id FROM learning.enrolment WHERE course_id = ?::uuid AND user_id IS NOT DISTINCT FROM ?::uuid AND contact_id IS NOT DISTINCT FROM ?::uuid", course, who.user(), who.contact()).get(0, UUID.class);
    }

    private void take(Who who, UUID enrolment, Lesson quiz, boolean well) {
        var attempt = quizzes.start(who, enrolment, quiz.key());
        var answers = new HashMap<UUID, Quizzes.Answer>();
        for (var q : quizzes.asked(attempt)) {
            if (q.choices().isEmpty()) answers.put(q.key(), new Quizzes.Answer(null, q.accepted().isEmpty() ? "I would stop, tell the others, and ask before I go on." : q.accepted().getFirst()));
            else answers.put(q.key(), new Quizzes.Answer(q.choices().stream().filter(c -> c.correct() == well).map(Content.Choice::key).limit(q.kind().equals("ONE") ? 1 : 20).toList(), null));
        }
        quizzes.submit(who, attempt, answers, 1);
    }

    @Override
    public void load(String company) {
        if (db.fetchOne("SELECT 1 FROM learning.course LIMIT 1") != null) return;
        boolean harbour = company.startsWith("Harbour");
        var today = companies.get().today();

        var bank = records.create(BANK, Map.of("name", harbour ? "Lifting and loading" : "Working with customers' data"));
        if (harbour) {
            question(bank, "ONE", "What do you do first, before you lift a box?", "Looking first shows how heavy it is, and whether the way is free.", List.of(choice("Look at the box and the way you will go", true), choice("Bend your back", false), choice("Pull it to you quickly", false)));
            question(bank, "MANY", "What keeps your back safe?", "Your legs are stronger than your back, and a load close to you weighs less on it.", List.of(choice("Lift with your legs", true), choice("Keep the box close to you", true), choice("Turn your upper body while you lift", false)));
            question(bank, "SHORT", "From how many kilograms do we lift with two people?", "Our own rule is 25 kg.", "25\n25 kg\ntwenty five");
            question(bank, "ONE", "The floor is wet. What now?", "Somebody else could slip a minute later.", List.of(choice("Walk around it", false), choice("Close the place off and dry it", true)));
        } else {
            question(bank, "ONE", "A customer asks for a file by phone. What do you do first?", "Anybody can say a name on the phone.", List.of(choice("Call back on the number we know", true), choice("Send it at once", false), choice("Ask a friend", false)));
            question(bank, "MANY", "Where may you keep customers' files?", "Both are backed up, and only our own people can open them.", List.of(choice("In our documents", true), choice("On the studio server", true), choice("On your own phone", false)));
            question(bank, "SHORT", "How long may a finished project stay on your laptop, in days?", "Our own rule is 30 days.", "30\n30 days\nthirty");
            question(bank, "ONE", "You lost your laptop. When do you tell us?", "The first hour counts most.", List.of(choice("At once", true), choice("On Monday", false)));
        }
        var open = records.create(BANK, Map.of("name", "Think for yourself"));
        question(open, "OPEN", harbour ? "Tell about a time when lifting went wrong, or nearly. What would you do now?" : "Tell about a time when data nearly went to the wrong person. What would you do now?", "There is no single right answer. We look for a clear next step.", null);

        var usual = new Lesson(UUID.randomUUID(), "QUIZ", "What do you know?", true, 10, List.of(words("Take your time. Your answers are saved while you work.")), new Quiz(List.of(new Draw(bank, 3)), 15, 3, BigDecimal.valueOf(60), true, "ANSWERS"), null);
        var first = page(harbour ? "Why it matters" : "Why it matters to customers", 5, words(harbour ? "## A strong back lasts a lifetime\n\nMost injuries in a warehouse come from **lifting**, not from machines.\n\n- Look first\n- Use your legs\n- Ask for help" : "## Trust is our work\n\nCustomers give us things they would **never publish**.\n\n- Take only what you need\n- Keep it in one place\n- Delete it when you are done"));
        var second = page("Step by step", 10, words(harbour ? "1. Stand close, with your feet apart.\n2. Bend your knees.\n3. Hold the box with both hands.\n4. Stand up slowly, and turn with your feet." : "1. Ask what the file is for.\n2. Save it in the project's folder.\n3. Share a link, never a copy.\n4. Remove it when the project ends."), new Block("LINK", "Read more about safe work", null, "https://example.com/safe-work"));
        var small = course(harbour ? "Safe lifting" : "Handling customers' data", harbour ? "Learn in 25 minutes how to lift without hurting yourself. For our people, and for drivers of our customers." : "What everybody who works with customers' files has to know, in 25 minutes.", null, true,
                new Content(true, true, 24, List.of(new Section(UUID.randomUUID(), "Learn", List.of(first, second)), new Section(UUID.randomUUID(), "Show it", List.of(usual)))));

        var plan = new Lesson(UUID.randomUUID(), "ASSIGNMENT", harbour ? "Plan your work corner" : "Plan a project folder", true, 30, List.of(words(harbour ? "Draw or describe how you would place the shelves, so that nobody lifts above the shoulder." : "Describe the folders of a project, and who may open each of them.")), null, new Task(BigDecimal.TEN, BigDecimal.valueOf(6), true));
        var day = new Lesson(UUID.randomUUID(), "SESSION", harbour ? "Practice in the warehouse" : "Workshop in the studio", true, 90, List.of(words("We do it together. Choose a date that suits you.")), null, null);
        var think = new Lesson(UUID.randomUUID(), "QUIZ", "In your own words", false, 10, List.of(), new Quiz(List.of(new Draw(open, null)), null, null, BigDecimal.valueOf(50), false, "MARKS"), null);
        var intro = page("Welcome", 3, words("This course has three parts: a page to read, something to hand in, and a session with others."));
        var big = course(harbour ? "Warehouse start" : "Studio start", "For everybody who starts here. Takes about two hours, spread over two weeks.", 14, false,
                new Content(false, true, null, List.of(new Section(UUID.randomUUID(), "Start", List.of(intro, plan)), new Section(UUID.randomUUID(), "Together", List.of(day, think)))));

        var me = new Who(Actor.current().userId(), null);
        var a = new Who(null, person(harbour ? "Rina Das" : "Holly Grant"));
        var b = new Who(null, person(harbour ? "Babul Mia" : "Owen Price"));
        var c = new Who(null, person(harbour ? "Shirin Alam" : "Mina Cole"));

        var one = enrol(small, a);
        progress.done(progress.lock(one), first.key());
        progress.done(progress.lock(one), second.key());
        take(a, one, usual, true);
        db.execute("INSERT INTO learning.feedback (company_id, enrolment_id, stars, text) VALUES (?::uuid, ?::uuid, 5, 'Short and clear. I use it every day.')", Actor.current().requireCompany(), one);
        var two = enrol(small, b);
        progress.done(progress.lock(two), first.key());
        progress.done(progress.lock(two), second.key());
        take(b, two, usual, false);
        progress.done(progress.lock(enrol(small, me)), first.key());

        var soon = session(big, day, 9, "10:00", 8);
        session(big, day, 16, "14:00", 12);
        var three = enrol(big, c);
        progress.done(progress.lock(three), intro.key());
        assignments.handIn(c, three, plan.key(), harbour ? "Heavy boxes at hip height, light ones above. The packing table stands between the shelves and the door." : "One folder for what the customer sends, one for our work, and one for what we deliver. Only the team opens the first.", null);
        dates.choose(c, three, soon);
        var four = enrol(big, b);
        progress.done(progress.lock(four), intro.key());
        take(b, four, think, true);
        db.execute("UPDATE learning.enrolment SET due_on = ?::date WHERE id = ?::uuid", today.minusDays(4), four);
        enrol(big, me);

        settings.save(new Settings.Values(null, true, harbour ? "Learn with Harbour Wholesale" : "Learn with Bright Studio", "Free short courses. Register with your email address and start right away.", 3, 1, true));
    }

    private UUID course(String name, String about, Integer days, boolean everybody, Content content) {
        var values = new HashMap<String, Object>(Map.of("name", name, "about", about, "staffJoin", true, "publicJoin", everybody));
        values.put("daysToFinish", days);
        var id = records.create(COURSE, values);
        courses.publish(id, courses.save(id, 1, content).saved(), "First version");
        return id;
    }

    private UUID session(UUID course, Lesson lesson, int days, String time, int places) {
        return dates.plan(course, new ClassDates.Plan(lesson.key(), "CLASSROOM", companies.get().today().plusDays(days), time, 90, "Training room", null, places));
    }
}
