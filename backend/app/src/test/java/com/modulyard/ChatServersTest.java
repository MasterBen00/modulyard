package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;

/** Two copies of the app on one database, as when it runs on several servers. */
class ChatServersTest extends IntegrationTest {

    @Autowired ConfigurableEnvironment here;

    @Test
    void messagesReachPeopleOnAnotherServerAndItsPagesEndWithIt() {
        var owner = new ChatDesk(signUp("Two servers"));
        var ann = new ChatDesk(addMember(owner.who(), "Staff"));
        var channel = owner.channel("PRIVATE", "Team", ann.id());
        var settings = new LinkedHashSet<String>();
        for (var source : here.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> s) for (var name : s.getPropertyNames()) if (name.startsWith("MODULYARD_") || name.startsWith("modulyard.")) settings.add("--" + name + "=" + here.getProperty(name));
        }
        settings.add("--server.port=0");
        settings.add("--spring.jmx.enabled=false");
        var second = new SpringApplicationBuilder(ModulyardApplication.class).run(settings.toArray(String[]::new));
        try (var there = ann.listen(second.getEnvironment().getProperty("local.server.port", Integer.class)); var near = ann.listen(port)) {
            owner.say(channel, "Can you hear me?");
            ChatDesk.until(() -> there.hears(channel) && near.hears(channel));
            // Only numbers go between servers, never what was said.
            assertThat(there.heard).noneMatch(h -> h.contains("hear me"));
            owner.who().delete("/api/chat/channels/" + channel + "/people/" + ann.id()).ok();
            ChatDesk.until(() -> there.hears("LIST"));
            int before = there.heard.size();
            owner.say(channel, "Gone");
            var direct = owner.direct(ann.id());
            owner.say(direct, "Still here");
            ChatDesk.until(() -> there.hears(direct));
            assertThat(there.heard.subList(before, there.heard.size())).noneMatch(h -> h.contains(channel));
            second.close();
            ChatDesk.until(() -> there.ended);
            assertThat(near.ended).isFalse();
        } finally {
            second.close();
        }
    }
}
