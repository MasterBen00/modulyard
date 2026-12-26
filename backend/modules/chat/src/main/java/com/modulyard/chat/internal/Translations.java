package com.modulyard.chat.internal;

import com.modulyard.platform.Assistant;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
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

/** A message in the reader's language, from the company's own AI service. Only the reader sees it, and it is kept nowhere. */
@RestController
@RequestMapping("/api/chat")
class Translations {

    record Ready(boolean ready) {}
    record Into(String language) {}
    record Said(String text) {}

    private final Assistant assistant;
    private final Reading reading;
    private final Channels channels;
    private final TransactionTemplate transaction;
    private final Throttle throttle;

    Translations(Assistant assistant, Reading reading, Channels channels, TransactionTemplate transaction, Throttle throttle) {
        this.assistant = assistant;
        this.reading = reading;
        this.channels = channels;
        this.transaction = transaction;
        this.throttle = throttle;
    }

    @GetMapping("/translate")
    Ready ready() { return new Ready(assistant.ready()); }

    @PostMapping("/messages/{id}/translate")
    Said translate(@PathVariable UUID id, @RequestBody Into into) {
        var me = ChatTypes.person().userId();
        var language = into.language() == null ? "" : into.language().strip();
        if (!language.matches("[\\p{L} ()-]{2,60}")) throw Problem.invalidField("language", "Enter a language.");
        if (!assistant.ready()) throw Problem.unavailable("Connect an AI service in the settings first.");
        throttle.use("chat translations", me.toString(), 200);
        var text = transaction.execute(t -> {
            var message = reading.one(id);
            channels.place(message.channelId(), false);
            return message.deleted() ? null : message.text();
        });
        if (text == null || text.isBlank()) throw Problem.invalid("There is no text to translate.");
        var answer = assistant.draft("You translate a chat message between colleagues into " + language + ". Keep names, numbers, links, @mentions and marks such as * or ` as they are. Add nothing.", text,
                new Assistant.Shape("translation", "The message in " + language, Map.of("text", Map.of("type", "string")), List.of("text")));
        return new Said(answer.path("text").asString(""));
    }
}
