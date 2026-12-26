package com.modulyard.hr.internal;

import com.modulyard.hr.Hr;
import com.modulyard.platform.ChatCommand;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@code /away} in the team chat. It says that somebody is away, never why. */
@Configuration
class WhoIsAway {

    @Bean
    ChatCommand hrAway(DSLContext db, AwayFromWork away) {
        return new ChatCommand("away", "", "Which colleagues are away right now", Hr.LEAVE_REQUEST + ".view", text -> {
            var names = db.fetch("SELECT DISTINCT e.user_id, e.name FROM hr.employee e WHERE e.user_id IS NOT NULL AND e.archived_at IS NULL").intoMap(r -> r.get(0, java.util.UUID.class), r -> r.get(1, String.class));
            var now = OffsetDateTime.now();
            var gone = away.between(names.keySet(), now, now.plusSeconds(1)).stream().map(s -> names.get(s.person())).distinct().sorted().toList();
            return ChatCommand.Answer.of(gone.isEmpty() ? "Nobody is away right now." : "Away right now:\n" + gone.stream().map(n -> "- " + n).collect(Collectors.joining("\n")));
        });
    }
}
