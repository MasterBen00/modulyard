package com.modulyard.learning.internal;

import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What a course is made of. It holds no questions and no right answers, so it can be shown to learners.
 *
 * @param inOrder a lesson opens when every required lesson before it is done
 * @param validMonths how long the certificate counts, or null for always
 */
record Content(boolean inOrder, boolean certificate, Integer validMonths, List<Section> sections) {

    record Section(UUID key, String title, List<Lesson> lessons) {}
    /**
     * @param key stays the same from version to version, so what somebody did keeps counting when they move to a newer one
     * @param kind PAGE, QUIZ, ASSIGNMENT or SESSION
     */
    record Lesson(UUID key, String kind, String title, boolean required, Integer minutes, List<Block> blocks, Quiz quiz, Task task) {}
    /** @param type TEXT, VIDEO, PICTURE, FILE or LINK; @param text the words, or what the file, picture or link is called; @param captions what is said in a video, or null */
    record Block(String type, String text, UUID file, String url, List<Cue> captions) {
        Block(String type, String text, UUID file, String url) { this(type, text, file, url, null); }
    }
    /** One piece of what is said. @param at the second it starts; @param to the second it ends */
    /** @param at seconds from the start, as numbers, because players count with them */
    record Cue(Double at, Double to, String text) {}
    /** @param minutes the time limit, or null; @param attempts the most, or null; @param show SCORE, MARKS or ANSWERS */
    record Quiz(List<Draw> draws, Integer minutes, Integer attempts, BigDecimal pass, boolean shuffle, String show) {}
    /** @param count how many questions are picked by chance, or null for all of them */
    record Draw(UUID bank, Integer count) {}
    record Task(BigDecimal most, BigDecimal pass, boolean files) {}
    /** @param stop must be fixed before publishing */
    record Issue(boolean stop, String text, UUID lesson) {}

    static final Content EMPTY = new Content(true, false, null, List.of());
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final Set<String> KINDS = Set.of("PAGE", "QUIZ", "ASSIGNMENT", "SESSION", "PRACTICE", "PACKAGE"), TYPES = Set.of("TEXT", "VIDEO", "PICTURE", "FILE", "LINK", "PACKAGE"), SHOWS = Set.of("SCORE", "MARKS", "ANSWERS");

    List<Lesson> lessons() { return sections.stream().flatMap(s -> s.lessons().stream()).toList(); }
    Lesson lesson(UUID key) { return lessons().stream().filter(l -> l.key().equals(key)).findFirst().orElseThrow(Problem::notFound); }
    Set<UUID> files() { return lessons().stream().flatMap(l -> l.blocks().stream()).map(Block::file).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet()); }

    static String text(String text, int most) {
        if (text == null || text.isBlank()) return null;
        var clean = text.replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").strip();
        return clean.length() > most ? clean.substring(0, most) : clean;
    }
    static String line(String text, int most) { return text == null ? null : text(text.replaceAll("\\s+", " "), most); }
    static boolean isLink(String url) { return url != null && url.length() <= 2000 && url.matches("(?i)https?://[^\\s\"<>\\\\^`{}|]+"); }

    private static <T> List<T> some(List<T> list, int most, String what) {
        if (list == null) return List.of();
        if (list.size() > most) throw Problem.invalid("Use at most " + most + " " + what + ".");
        if (list.stream().anyMatch(java.util.Objects::isNull)) throw Problem.invalid("Something is missing. Reload the page and try again.");
        return list;
    }

    private static Integer within(Integer n, int least, int most, String what) {
        if (n != null && (n < least || n > most)) throw Problem.invalid("Enter between " + least + " and " + most + " for " + what + ".");
        return n;
    }

    /** Takes what the editor sent and leaves only what we know. A half-finished draft is fine; {@link Courses} says what is missing. */
    static Content clean(Content c) {
        if (c == null) throw Problem.invalid("Something is missing. Reload the page and try again.");
        var keys = new HashSet<UUID>();
        var sections = new ArrayList<Section>();
        for (var s : some(c.sections(), 100, "sections")) {
            var lessons = new ArrayList<Lesson>();
            for (var l : some(s.lessons(), 200, "lessons in a section")) lessons.add(clean(l, keys));
            sections.add(new Section(fresh(s.key(), keys), line(s.title(), 200), lessons));
        }
        return new Content(c.inOrder(), c.certificate(), c.certificate() ? within(c.validMonths(), 1, 600, "the months a certificate counts") : null, sections);
    }

    private static UUID fresh(UUID key, Set<UUID> keys) {
        var good = key == null || keys.contains(key) ? UUID.randomUUID() : key;
        keys.add(good);
        return good;
    }

    private static Lesson clean(Lesson l, Set<UUID> keys) {
        if (!KINDS.contains(String.valueOf(l.kind()))) throw Problem.invalid("Choose what kind of lesson this is.");
        var blocks = new ArrayList<Block>();
        for (var b : some(l.blocks(), 100, "blocks in a lesson")) {
            if (!TYPES.contains(String.valueOf(b.type()))) throw Problem.invalid("Choose what kind of block this is.");
            // One package makes one lesson.
            if (b.type().equals("PACKAGE") && (!l.kind().equals("PACKAGE") || blocks.stream().anyMatch(x -> x.type().equals("PACKAGE")))) continue;
            boolean link = b.type().equals("LINK"), text = b.type().equals("TEXT");
            blocks.add(new Block(b.type(), text ? text(b.text(), 20_000) : line(b.text(), 300), link || text ? null : b.file(), link || b.type().equals("PACKAGE") ? line(b.url(), 2000) : null, b.type().equals("VIDEO") ? captions(b.captions()) : null));
        }
        Quiz quiz = null;
        if (l.kind().equals("QUIZ")) {
            var q = l.quiz() == null ? new Quiz(null, null, null, null, true, null) : l.quiz();
            quiz = new Quiz(some(q.draws(), 20, "question banks in a quiz").stream().map(d -> new Draw(d.bank(), within(d.count(), 1, 200, "the number of questions"))).toList(), within(q.minutes(), 1, 600, "the time limit in minutes"),
                    within(q.attempts(), 1, 100, "the attempts"), percent(q.pass() == null ? BigDecimal.valueOf(80) : q.pass()), q.shuffle(), SHOWS.contains(String.valueOf(q.show())) ? q.show() : "MARKS");
        }
        Task task = null;
        if (l.kind().equals("ASSIGNMENT")) {
            var t = l.task() == null ? new Task(null, null, true) : l.task();
            var most = t.most() == null ? HUNDRED : t.most();
            var pass = t.pass() == null ? most.divide(BigDecimal.TWO) : t.pass();
            if (most.signum() <= 0 || most.compareTo(BigDecimal.valueOf(1000)) > 0 || most.scale() > 2) throw Problem.invalid("Enter between 1 and 1000 points for an assignment.");
            if (pass.signum() < 0 || pass.compareTo(most) > 0 || pass.scale() > 2) throw Problem.invalid("The points to pass an assignment cannot be more than all its points.");
            task = new Task(most, pass, t.files());
        }
        return new Lesson(fresh(l.key(), keys), l.kind(), line(l.title(), 200), l.required(), within(l.minutes(), 1, 6000, "the minutes a lesson takes"), blocks, quiz, task);
    }

    private static List<Cue> captions(List<Cue> cues) {
        if (cues == null || cues.isEmpty()) return null;
        var clean = new ArrayList<Cue>();
        for (var c : some(cues, 5000, "captions in a video")) {
            var text = text(c.text(), 500);
            if (text == null) continue;
            if (c.at() == null || c.to() == null || !(c.at() >= 0) || !(c.to() > c.at()) || c.to() > 86_400) throw Problem.invalid("The captions have a time that cannot be right.");
            clean.add(new Cue(Math.round(c.at() * 1000) / 1000.0, Math.round(c.to() * 1000) / 1000.0, text));
        }
        clean.sort(java.util.Comparator.comparing(Cue::at));
        return clean.isEmpty() ? null : clean;
    }

    private static BigDecimal percent(BigDecimal n) {
        if (n.signum() < 0 || n.compareTo(HUNDRED) > 0 || n.scale() > 2) throw Problem.invalid("Enter between 0 and 100 for the score to pass.");
        return n;
    }

    /** One question as it was at one moment, with its right answers. It never goes to a learner before they have submitted. */
    record Question(UUID key, String kind, String text, BigDecimal points, List<Choice> choices, List<String> accepted, String explanation) {}
    record Choice(UUID key, String text, boolean correct) {}
    /** Questions of one bank that a quiz picks from. */
    record Pool(Integer count, List<Question> questions) {}
}
