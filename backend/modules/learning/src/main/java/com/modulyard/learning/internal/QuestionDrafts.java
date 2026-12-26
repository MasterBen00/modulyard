package com.modulyard.learning.internal;

import static com.modulyard.learning.Learning.QUESTION;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Assistant;
import com.modulyard.platform.Problem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Questions made from the words of a course. Nothing is saved: the trainer corrects them and adds the good ones. */
@RestController
@RequestMapping("/api/m/learning/question-drafts")
class QuestionDrafts {

    record Lesson(UUID key, String title) {}
    /** @param lesson only from this one, or null for all of them */
    record Wanted(UUID lesson, Integer count) {}
    record Choice(String choice, boolean correct) {}
    /** @param kind ONE or MANY */
    record Drafted(String kind, String name, List<Choice> choices, String explanation) {}

    private static final Assistant.Shape SHAPE = new Assistant.Shape("give_questions", "Gives the drafted questions to the trainer.", Map.of("questions", Map.of("type", "array", "items", Map.of("type", "object",
            "properties", Map.of("question", Map.of("type", "string"), "explanation", Map.of("type", "string", "description", "One sentence: why the answer is right, from the material"),
                    "choices", Map.of("type", "array", "description", "Three to five choices, with one or more right ones", "items", Map.of("type", "object", "properties", Map.of("text", Map.of("type", "string"), "right", Map.of("type", "boolean")),
                            "required", List.of("text", "right"), "additionalProperties", false))),
            "required", List.of("question", "choices", "explanation"), "additionalProperties", false))), List.of("questions"));

    private final Courses courses;
    private final Assistant assistant;
    private final TransactionTemplate transaction;

    QuestionDrafts(Courses courses, Assistant assistant, TransactionTemplate transaction) {
        this.courses = courses;
        this.assistant = assistant;
        this.transaction = transaction;
    }

    @GetMapping
    Map<String, Boolean> ready() { return Map.of("ready", Actor.current().can(QUESTION + ".create") && assistant.ready()); }

    @GetMapping("/{course}")
    List<Lesson> lessons(@PathVariable UUID course) {
        Actor.current().require(QUESTION + ".create");
        return content(course).lessons().stream().filter(l -> !words(l).isBlank()).map(l -> new Lesson(l.key(), l.title() == null ? "A lesson" : l.title())).toList();
    }

    @PostMapping("/{course}")
    List<Drafted> draft(@PathVariable UUID course, @RequestBody Wanted wanted) {
        Actor.current().require(QUESTION + ".create");
        int count = wanted.count() == null ? 5 : wanted.count();
        if (count < 1 || count > 20) throw Problem.invalidField("count", "Enter 1 to 20.");
        var text = new StringBuilder();
        for (var l : content(course).lessons()) if (wanted.lesson() == null || wanted.lesson().equals(l.key())) if (!words(l).isBlank()) text.append("# ").append(l.title()).append("\n\n").append(words(l)).append("\n\n");
        if (text.length() < 40) throw Problem.invalid("There is too little text to ask about. Write more, or add captions to the video.");
        var answer = assistant.draft("You draft quiz questions for a trainer from the material of a course. Draft " + count + " questions in the language of the material. Ask about what matters for the work, not about small details. "
                + "Every wrong choice must be clearly wrong according to the material, and believable. Give no hints by the length of the right choice.", text.toString(), SHAPE);
        var drafts = new ArrayList<Drafted>();
        for (var q : answer.path("questions")) {
            var choices = new ArrayList<Choice>();
            for (var c : q.path("choices")) if (choices.size() < 20 && Content.line(c.path("text").asString(""), 300) != null) choices.add(new Choice(Content.line(c.path("text").asString(""), 300), c.path("right").asBoolean(false)));
            long right = choices.stream().filter(Choice::correct).count();
            var name = Content.line(q.path("question").asString(""), 500);
            // A question that could never be saved is of no use to anybody.
            if (name != null && choices.size() >= 2 && right > 0 && drafts.size() < count) drafts.add(new Drafted(right == 1 ? "ONE" : "MANY", name, choices, Content.text(q.path("explanation").asString(""), 1000)));
        }
        if (drafts.isEmpty()) throw Problem.invalid("No useful question came out of this text. Try again, or choose another lesson.");
        return drafts;
    }

    private Content content(UUID course) { return transaction.execute(s -> courses.editor(course).content()); }

    private static String words(Content.Lesson lesson) {
        var all = new StringBuilder();
        for (var b : lesson.blocks()) {
            if (b.type().equals("TEXT") && b.text() != null) all.append(b.text()).append("\n");
            if (b.captions() != null) for (var c : b.captions()) all.append(c.text()).append("\n");
        }
        return all.toString();
    }
}
