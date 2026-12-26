package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.Signatures;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A pretend service of every kind, for local work and tests. Nothing leaves this computer.
 * Send data with "to" ending in 000 to be refused, or in 999 to be unreachable.
 */
@Component
@ConditionalOnProperty("modulyard.fake-connectors")
class FakeConnectors implements BeanDefinitionRegistryPostProcessor {

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        for (var kind : Connector.Kind.values()) registry.registerBeanDefinition("fake" + kind, BeanDefinitionBuilder.genericBeanDefinition(Connector.class, () -> new Fake(kind)).getBeanDefinition());
    }

    record Fake(Kind kind) implements Connector {
        @Override public String key() { return "fake-" + kind.name().toLowerCase(java.util.Locale.ROOT); }
        @Override public String title() { return "Practice " + (kind == Kind.SMS || kind == Kind.AI ? kind.name() : kind.name().toLowerCase(java.util.Locale.ROOT)) + " service"; }
        @Override public List<Setting> settings() {
            var all = List.of(new Setting("account", "Account name", false), new Setting("key", "Key", true));
            return kind != Kind.AI ? all : List.of(all.get(0), all.get(1), new Setting(Claude.LIMIT, "Most to spend in a month, in US dollars", false));
        }

        @Override
        public Map<String, Object> call(Call call) throws IOException {
            if (call.live()) throw new Refused("This practice service has no live mode.");
            if (call.settings().get("key").startsWith("wrong")) throw new KeyRefused("The key " + call.settings().get("key") + " is not valid.");
            if (kind == Kind.AI && !call.operation().equals(TEST)) return talk(call.data());
            var to = String.valueOf(call.data().get("to"));
            if (to.endsWith("000")) throw new Refused("This number cannot be reached.");
            if (to.endsWith("999")) throw new IOException("The service did not answer.");
            // The same reference gives the same id, like services that ignore repeats.
            return Map.of("id", UUID.nameUUIDFromBytes(call.reference().getBytes()).toString(), "status", "accepted");
        }

        /** Write "use", the name of a tool and its input as JSON. It uses that tool and repeats what came back. */
        private static Map<String, Object> talk(Map<String, Object> data) {
            var last = JsonMapper.shared().valueToTree(((List<?>) data.get("turns")).getLast()).get("content");
            var text = last.get(last.size() - 1);
            var uses = new java.util.ArrayList<Map<String, Object>>();
            if (text.get("type").asString().equals("tool_result")) return said("Practice answer: " + text.get("content").asString());
            for (var line : text.get("text").asString().split("\n")) {
                var part = line.strip().split(" ", 3);
                if (part.length == 3 && part[0].equals("use")) uses.add(Map.of("type", "tool_use", "id", "t" + uses.size() + "_" + UUID.randomUUID(), "name", part[1], "input", JsonMapper.shared().readValue(part[2], new TypeReference<Map<String, Object>>() {})));
            }
            return uses.isEmpty() ? said("This is a practice helper. It cannot think, but it can look something up when you write \"use search\" and what to use.")
                    : Map.of("turn", Map.of("role", "assistant", "content", uses), "stop", "tool_use", "cost", new java.math.BigDecimal("0.01"));
        }

        private static Map<String, Object> said(String text) {
            return Map.of("turn", Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", text))), "stop", "end_turn", "cost", new java.math.BigDecimal("0.01"));
        }

        @Override
        public String wrongKeys(Map<String, String> settings, boolean live) {
            return settings.get("key").startsWith("live") && !live ? "This is a live key. Use a test key, or say that these are live keys." : null;
        }

        @Override public boolean listens() { return true; }

        /** Signed like many real services do it: the time, a dot and the message. */
        @Override
        public Message read(Incoming incoming) {
            var time = String.valueOf(incoming.headers().get("x-practice-time"));
            if (!Signatures.recent(time, Duration.ofMinutes(5))
                    || !Signatures.same(Signatures.hmacSha256(incoming.settings().get("key"), (time + ".").getBytes(), incoming.body()), incoming.headers().get("x-practice-signature"))) throw new Refused("Wrong signature");
            Map<String, Object> data = JsonMapper.shared().readValue(incoming.body(), new TypeReference<>() {});
            return new Message(String.valueOf(data.get("id")), String.valueOf(data.get("operation")), data, (String) data.get("list"));
        }

        /** Only the marketplace needs a sign-in and has a list, so both ways can be tried. */
        @Override
        public SignIn signIn() {
            return kind != Kind.MARKETPLACE ? null : new SignIn() {
                @Override
                public URI start(Map<String, String> settings, boolean live, String state, String challenge, URI back) {
                    return URI.create(back + "?state=" + state + "&code=practice");
                }

                @Override
                public Tokens finish(Map<String, String> settings, boolean live, String code, String verifier, URI back) { return new Tokens("practice", "practice-renewal", Duration.ofHours(1)); }

                @Override
                public Tokens renew(Map<String, String> settings, boolean live, String renewal) { return new Tokens("practice", null, Duration.ofHours(1)); }
            };
        }

        @Override public List<Feed> feeds() { return kind == Kind.MARKETPLACE ? List.of(new Feed("customers", "Customers", "contacts.contact")) : List.of(); }

        @Override
        public Page pull(Call call, String feed, String cursor) {
            int from = cursor == null ? 1 : Integer.parseInt(cursor);
            var items = IntStream.range(from, Math.min(from + 10, 26)).mapToObj(i -> new Item("P" + i, Map.of("name", "Practice customer " + i, "kind", i % 2 == 0 ? "business" : "private",
                    "contact", Map.of("mail", "customer" + i + "@practice.example", "town", i % 3 == 0 ? "Leeds" : "York")))).toList();
            return new Page(items, from + 10 < 26 ? String.valueOf(from + 10) : null, from + 10 < 26);
        }
    }
}
