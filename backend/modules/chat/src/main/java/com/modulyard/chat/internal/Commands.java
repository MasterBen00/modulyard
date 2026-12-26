package com.modulyard.chat.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.ChatCommand;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Questions typed with a slash. The answer goes only to who asked, so nobody shows others more than they mean to. */
@Configuration
class Commands {

    record Offer(String word, String hint, String about) {}
    record Wish(String word, String text) {}

    @Bean
    ChatCommand chatFind(ObjectProvider<RecordType> types, Records records) {
        return new ChatCommand("find", "words to look for", "Looks through every list you may see", null, text -> {
            if (text.length() < 2) throw Problem.invalidField("text", "Type at least 2 letters after /find.");
            var found = new ArrayList<ChatCommand.Found>();
            var lines = new ArrayList<String>();
            for (var type : types.orderedStream().filter(t -> Actor.current().can(t.key() + ".view") && t.fields().stream().anyMatch(Field::search)).toList()) {
                for (var row : records.find(type.key(), new Records.Query(text, List.of(), null, false, 0, 3)).rows()) {
                    if (lines.size() == 12) break;
                    var name = String.valueOf(row.get(type.nameField()));
                    lines.add("- " + type.title() + ": " + name);
                    if (found.size() < 5) found.add(new ChatCommand.Found(type.key(), row.id(), name));
                }
            }
            return new ChatCommand.Answer(lines.isEmpty() ? "Nothing found for \"" + text + "\"." : "Found for \"" + text + "\":\n" + String.join("\n", lines), found);
        });
    }

    @RestController
    @RequestMapping("/api/chat/commands")
    static class Web {

        private final List<ChatCommand> commands;
        private final Channels channels;

        Web(List<ChatCommand> commands, Channels channels) {
            this.commands = commands.stream().sorted(Comparator.comparing(ChatCommand::word)).toList();
            this.channels = channels;
        }

        private List<ChatCommand> mine() {
            var actor = ChatTypes.person();
            return channels.guest() ? List.of() : commands.stream().filter(c -> c.permission() == null || actor.can(c.permission())).toList();
        }

        @GetMapping
        @Transactional(readOnly = true)
        public List<Offer> offers() { return mine().stream().map(c -> new Offer(c.word(), c.hint(), c.about())).toList(); }

        @PostMapping
        @Transactional(readOnly = true)
        public ChatCommand.Answer ask(@RequestBody Wish wish) {
            var command = mine().stream().filter(c -> c.word().equals(wish.word())).findFirst().orElseThrow(() -> Problem.invalidField("text", "There is no command /" + wish.word() + "."));
            return command.run().apply(wish.text() == null ? "" : wish.text().strip());
        }
    }
}
