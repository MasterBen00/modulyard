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
        @Override public String title() { return "Practice " + (kind == Kind.WHATSAPP ? "WhatsApp" : kind == Kind.SMS || kind == Kind.AI ? kind.name() : kind.name().toLowerCase(java.util.Locale.ROOT)) + " service"; }
        @Override public List<Setting> settings() {
            var all = List.of(new Setting("account", "Account name", false), new Setting("key", "Key", true));
            return kind != Kind.AI ? all : List.of(all.get(0), all.get(1), new Setting(Claude.LIMIT, "Most to spend in a month, in US dollars", false));
        }

        @Override
        public Map<String, Object> call(Call call) throws IOException {
            if (call.live()) throw new Refused("This practice service has no live mode.");
            if (call.settings().get("key").startsWith("wrong")) throw new KeyRefused("The key " + call.settings().get("key") + " is not valid.");
            if (kind == Kind.CALENDAR && !call.operation().equals(TEST)) return calendar(call);
            if (kind == Kind.AI && !call.operation().equals(TEST)) return talk(call.data());
            if (kind == Kind.COURIER && List.of("rates", "book", "look", "cancel").contains(call.operation())) return courier(call.operation(), call.data(), call.reference());
            if (kind == Kind.TERMINAL && List.of("readers", "prepare", "show", "look", "cancel", "refund").contains(call.operation())) return reader(call.operation(), call.data());
            if (kind == Kind.MARKETPLACE && List.of("orders", "stock", "level", "sent").contains(call.operation())) return market(call.operation(), call.data(), "cancels".equals(call.settings().get("account")));
            if (kind == Kind.BANK && List.of("accounts", "lines").contains(call.operation())) return bank(call.operation(), call.data());
            if (kind == Kind.PAYMENT && !call.operation().equals(TEST) && !call.operation().equals("charge")) return pay(call.operation(), call.data(), call.reference());
            if (kind == Kind.WHATSAPP && call.operation().equals("file")) return Map.of("content", java.util.Base64.getEncoder().encodeToString("%PDF-1.4 practice".getBytes()));
            var to = String.valueOf(call.data().get("to"));
            if (to.endsWith("000")) throw new Refused("This number cannot be reached.");
            if (to.endsWith("999")) throw new IOException("The service did not answer.");
            // The same reference gives the same id, like services that ignore repeats.
            return Map.of("id", UUID.nameUUIDFromBytes(call.reference().getBytes()).toString(), "status", "accepted");
        }

        /** Two couriers for every parcel. For a postcode that ends in 000 there is no label in the end, and with 777 a label cannot be cancelled. */
        private static Map<String, Object> courier(String operation, Map<String, Object> data, String reference) {
            var shipment = String.valueOf(data.get("shipment"));
            return switch (operation) {
                case "rates" -> {
                    var code = data.get("to") instanceof Map<?, ?> to ? String.valueOf(to.get("postcode")) : "";
                    yield Map.of("shipment", "practice_" + UUID.nameUUIDFromBytes(reference.getBytes()) + "_" + code.substring(Math.max(0, code.length() - 3)), "notes", List.of("Practice Freight: This parcel is too light."), "rates", List.of(
                            Map.of("id", "fast", "courier", "Practice Express", "service", "Next day", "price", "14.90", "currency", "USD", "days", 1), Map.of("id", "slow", "courier", "Practice Post", "service", "Parcel", "price", "6.20", "currency", "USD", "days", 4)));
                }
                case "book" -> {
                    if (shipment.endsWith("_000")) throw new Refused("This address is not known.");
                    yield Map.of("shipment", shipment, "number", "PR" + Math.abs(shipment.hashCode()), "price", "fast".equals(data.get("rate")) ? "14.90" : "6.20", "currency", "USD", "link", "https://practice.example/track", "label", LABEL);
                }
                case "look" -> Map.of("state", "ON_WAY", "text", "On its way");
                default -> {
                    if (shipment.endsWith("_777")) throw new Refused("The courier has it already.");
                    yield Map.of("status", "asked");
                }
            };
        }

        /** Everybody pays at once. With an amount that ends in .13 the card is refused, with .77 the reader waits until it is cancelled, and .99 cannot be sent back. */
        private static Map<String, Object> reader(String operation, Map<String, Object> data) {
            var id = String.valueOf(data.get("id"));
            var part = id.split("_");
            return switch (operation) {
                case "readers" -> Map.of("readers", List.of(Map.of("id", "front", "name", "Practice reader", "online", true), Map.of("id", "back", "name", "Practice reader in the back", "online", false)));
                case "prepare" -> Map.of("id", "practice_" + data.get("amount") + "_" + data.get("currency") + "_" + UUID.nameUUIDFromBytes(String.valueOf(data.get("reference")).getBytes()));
                case "show" -> {
                    if ("back".equals(data.get("reader"))) throw new Refused("The card reader is off or has no internet.");
                    yield Map.of("status", "shown");
                }
                case "look" -> "back".equals(data.get("reader")) || part[1].endsWith(".13") ? Map.of("state", "FAILED", "problem", "Your card was declined.", "amount", "0", "currency", part[2])
                        : Map.of("state", part[1].endsWith(".77") ? "WAITING" : "PAID", "amount", part[1], "currency", part[2]);
                case "cancel" -> Map.of("state", "CANCELLED", "amount", "0", "currency", part[2]);
                default -> {
                    if (String.valueOf(data.get("payment")).split("_")[1].endsWith(".99")) throw new Refused("The money could not be sent back.");
                    yield Map.of("id", "refund", "status", "done");
                }
            };
        }

        /** The smallest picture there is. */
        private static final String LABEL = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

        /** Two orders: one of the item with the code DEMO-1, one of something nobody knows here. The number 000 is not taken. With the account "cancels" the buyers changed their minds. */
        private static Map<String, Object> market(String operation, Map<String, Object> data, boolean cancelled) {
            return switch (operation) {
                case "orders" -> Map.of("orders", List.of(sold("P-1001", "DEMO-1", 2, "19.80", "4.90", cancelled), sold("P-1002", "UNKNOWN-9", 1, "7.00", "0", cancelled)));
                case "stock" -> Map.of("items", List.of(Map.of("code", "DEMO-1", "title", "Practice item", "quantity", 3), Map.of("code", "UNKNOWN-9", "title", "Something else", "quantity", 1)));
                case "sent" -> {
                    if ("000".equals(data.get("number"))) throw new Refused("This number is not of a parcel.");
                    yield Map.of("status", "told");
                }
                default -> Map.of("status", "set");
            };
        }
        private static Map<String, Object> sold(String id, String code, int quantity, String amount, String postage, boolean cancelled) {
            var o = new java.util.HashMap<String, Object>(Map.of("id", id, "at", "2026-01-05T10:00:00Z", "buyer", "practice_buyer", "address", "Ann Bell, 1 Main Street, Dhaka", "note", "", "currency", "BDT", "postage", postage,
                    "total", new java.math.BigDecimal(amount).add(new java.math.BigDecimal(postage)).toPlainString()));
            o.putAll(Map.of("lines", List.of(Map.of("line", id + "-1", "code", code, "title", "Practice item", "quantity", quantity, "amount", amount)), "taxDone", false, "paid", true, "sent", false, "cancelled", cancelled));
            return o;
        }

        /** Three payments on the first day that is asked for. The account "closed" is no longer shared. */
        private static Map<String, Object> bank(String operation, Map<String, Object> data) {
            if (operation.equals("accounts")) return Map.of("accounts", List.of(Map.of("id", "practice-main", "name", "Practice account", "number", "PRACTICE 0001", "currency", ""), Map.of("id", "closed", "name", "Closed account", "number", "PRACTICE 0002", "currency", "XTS")));
            if ("closed".equals(data.get("account"))) throw new Refused("The bank no longer shares this account.");
            var day = String.valueOf(data.get("from"));
            var currency = String.valueOf(data.get("currency"));
            return Map.of("lines", List.of(Map.of("date", day, "description", "Practice customer pays", "reference", "INV-1", "amount", "120.50", "currency", currency), Map.of("date", day, "description", "Coffee", "reference", "", "amount", "-3.20", "currency", currency),
                    Map.of("date", day, "description", "Coffee", "reference", "", "amount", "-3.20", "currency", currency)));
        }

        /** One calendar for everybody: a lunch of an hour at noon UTC tomorrow, and whatever was written into it. */
        private static final Map<String, Map<String, Object>> CALENDAR = new java.util.concurrent.ConcurrentHashMap<>();

        private static Map<String, Object> calendar(Call call) {
            switch (call.operation()) {
                case "put" -> {
                    var id = call.data().get("id") != null ? String.valueOf(call.data().get("id")) : UUID.nameUUIDFromBytes(call.reference().getBytes()).toString();
                    CALENDAR.put(id, Map.of("id", id, "from", call.data().get("from"), "to", call.data().get("to")));
                    return Map.of("id", id);
                }
                case "remove" -> {
                    CALENDAR.remove(String.valueOf(call.data().get("id")));
                    return Map.of();
                }
                case "busy" -> {
                    var noon = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(1).atTime(12, 0).atOffset(java.time.ZoneOffset.UTC);
                    var all = new java.util.ArrayList<Map<String, Object>>(CALENDAR.values());
                    all.add(Map.of("id", "lunch", "from", noon.toString(), "to", noon.plusHours(1).toString()));
                    return Map.of("events", all);
                }
                default -> throw new Refused("The practice calendar cannot do this.");
            }
        }

        /** The page is skipped: the customer comes straight back and has paid. With an email that starts with "nopay" they did not, and with "later" the bank needs some days. */
        private static Map<String, Object> pay(String operation, Map<String, Object> data, String reference) {
            var email = String.valueOf(data.get("email"));
            return switch (operation) {
                case "page" -> Map.of("id", "practice_" + (email.startsWith("nopay") ? "ENDED" : email.startsWith("later") ? "PENDING" : "PAID") + "_" + data.get("amount") + "_" + data.get("currency") + "_" + data.get("reference") + (Boolean.TRUE.equals(data.get("save")) ? "_save" : ""), "url", data.get("back"));
                case "look" -> {
                    var part = String.valueOf(data.get("id")).split("_");
                    var answer = new java.util.HashMap<String, Object>(Map.of("state", part[1], "amount", part[2], "currency", part[3], "payment", "practice-" + part[4]));
                    if (part.length > 5) answer.put("payRef", "practice-card");
                    yield answer;
                }
                case "refund" -> Map.of("id", "refund-" + UUID.nameUUIDFromBytes(reference.getBytes()), "status", "done");
                case "payouts" -> Map.of("payouts", List.of());
                default -> throw new Refused("The practice service has no payouts.");
            };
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

        @Override public boolean personal() { return kind == Kind.CALENDAR; }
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
            return kind != Kind.MARKETPLACE && kind != Kind.CALENDAR ? null : new SignIn() {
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
