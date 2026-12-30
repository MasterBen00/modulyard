package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Card readers of Stripe that hang on the internet by themselves. We tell Stripe what to take, and Stripe tells the reader.
 * As described at {@code docs.stripe.com/terminal/payments/collect-card-payment}, "server-driven", read in December 2026.
 */
@Component
class StripeTerminal implements Connector {

    private static final String KEY = "secretKey";
    /** The names of some fields depend on it, so it does not follow the account. */
    private static final String VERSION = "2026-12-16.endive";
    /** These need an app on a phone beside them. */
    private static final List<String> BY_PHONE = List.of("bbpos_chipper2x", "bbpos_wisepad3", "stripe_m2", "mobile_phone_reader");

    private final Stripe stripe;

    StripeTerminal(Stripe stripe) { this.stripe = stripe; }

    @Override public String key() { return "stripe-terminal"; }
    @Override public String title() { return "Stripe Terminal"; }
    @Override public Kind kind() { return Kind.TERMINAL; }

    @Override
    public String about() {
        return "The till sends the amount to a card reader of Stripe and hears when it is paid. Works with readers that connect to the internet themselves, such as the Stripe Reader S700. Add the reader in your account at stripe.com first. The amount and the name of the till are sent to Stripe, and Stripe takes its fee.";
    }

    @Override public List<Setting> settings() { return List.of(new Setting(KEY, "Secret key, starts with sk_", true)); }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        return settings.get(KEY).matches("(sk|rk)_(test|live)_\\S+") ? Map.of() : Map.of(KEY, "This starts with sk_test_ or sk_live_. The key that starts with pk_ is another one.");
    }

    @Override public String wrongKeys(Map<String, String> settings, boolean live) { return stripe.wrongKeys(settings, live); }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var data = call.data();
        return switch (call.operation()) {
            case TEST -> {
                readers(call);
                yield Map.of("status", "ready");
            }
            case "readers" -> Map.of("readers", readers(call));
            case "prepare" -> prepare(call);
            case "show" -> {
                stripe.post(call, "/v1/terminal/readers/" + Stripe.part(Stripe.text(data, "reader")) + "/process_payment_intent",
                        Map.of("payment_intent", Stripe.part(Stripe.text(data, "id")), "process_config[enable_customer_cancellation]", "true"), call.reference(), VERSION);
                yield Map.of("status", "shown");
            }
            case "look" -> look(call, intent(call));
            case "cancel" -> cancel(call);
            case "refund" -> {
                var form = Map.of("payment_intent", Stripe.text(data, "payment"), "amount", String.valueOf(Stripe.units(new BigDecimal(Stripe.text(data, "amount")), Stripe.text(data, "currency"))), "metadata[reference]", call.reference());
                var made = stripe.post(call, "/v1/refunds", form, call.reference(), VERSION);
                if (List.of("failed", "canceled").contains(String.valueOf(Stripe.string(made, "status")))) throw new Refused("The money could not be sent back.");
                yield Map.of("id", Stripe.need(made, "id"), "status", String.valueOf(Stripe.string(made, "status")));
            }
            default -> throw new Refused("Stripe Terminal cannot do this.");
        };
    }

    private List<Map<String, Object>> readers(Call call) throws IOException {
        var found = new ArrayList<Map<String, Object>>();
        for (var r : stripe.get(call, "/v1/terminal/readers", Map.of("limit", "100"), VERSION).path("data")) {
            if (BY_PHONE.contains(String.valueOf(Stripe.string(r, "device_type")))) continue;
            var name = Stripe.string(r, "label");
            found.add(Map.of("id", Stripe.need(r, "id"), "name", name == null || name.isBlank() ? Stripe.need(r, "id") : name, "online", "online".equals(Stripe.string(r, "status"))));
        }
        return found;
    }

    /** One of these for each payment. When the card is refused, the next card pays the same one, so nobody pays twice. */
    private Map<String, Object> prepare(Call call) throws IOException {
        var data = call.data();
        var currency = Stripe.text(data, "currency").toUpperCase(Locale.ROOT);
        var form = new LinkedHashMap<String, String>();
        form.put("amount", String.valueOf(Stripe.units(new BigDecimal(Stripe.text(data, "amount")), currency)));
        form.put("currency", currency.toLowerCase(Locale.ROOT));
        form.put("capture_method", "automatic");
        form.put("allowed_payment_method_types[0]", "card_present");
        // Debit cards in Canada.
        if (currency.equals("CAD")) form.put("allowed_payment_method_types[1]", "interac_present");
        form.put("description", Stripe.text(data, "text"));
        form.put("metadata[reference]", Stripe.text(data, "reference"));
        return Map.of("id", Stripe.need(stripe.post(call, "/v1/payment_intents", form, Stripe.text(data, "reference"), VERSION), "id"));
    }

    private JsonNode intent(Call call) throws IOException { return stripe.get(call, "/v1/payment_intents/" + Stripe.part(Stripe.text(call.data(), "id")), Map.of(), VERSION); }

    private JsonNode reader(Call call) throws IOException { return stripe.get(call, "/v1/terminal/readers/" + Stripe.part(Stripe.text(call.data(), "reader")), Map.of(), VERSION); }

    private static boolean ours(JsonNode reader, Call call) {
        return Stripe.text(call.data(), "id").equals(Stripe.string(reader.path("action").path("process_payment_intent"), "payment_intent"));
    }

    /** The payment itself says whether money moved. The reader only says why it did not, as it can lose its connection just after the card was read. */
    private Map<String, Object> look(Call call, JsonNode intent) throws IOException {
        var answer = new LinkedHashMap<String, Object>();
        var status = Stripe.need(intent, "status");
        var currency = Stripe.need(intent, "currency").toUpperCase(Locale.ROOT);
        answer.put("currency", currency);
        answer.put("amount", Stripe.amount(intent.path("amount_received").asLong(), currency));
        if (status.equals("succeeded") || status.equals("canceled")) {
            answer.put("state", status.equals("succeeded") ? "PAID" : "CANCELLED");
            return answer;
        }
        answer.put("state", "WAITING");
        if (!status.equals("requires_payment_method")) return answer;
        var reader = reader(call);
        var doing = reader.path("action");
        if (ours(reader, call) && "in_progress".equals(Stripe.string(doing, "status"))) return answer;
        answer.put("state", "FAILED");
        var why = ours(reader, call) ? Stripe.string(doing, "failure_message") : null;
        if (why == null) why = Stripe.string(intent.path("last_payment_error"), "message");
        answer.put("problem", why != null ? why : "online".equals(Stripe.string(reader, "status")) ? "The reader stopped asking for the card." : "The card reader is off or has no internet.");
        return answer;
    }

    private Map<String, Object> cancel(Call call) throws IOException {
        var now = look(call, intent(call));
        if (List.of("PAID", "CANCELLED").contains(now.get("state"))) return now;
        // Only when it still shows ours. Somebody else may be paying there by now.
        if (now.get("state").equals("WAITING") && ours(reader(call), call))
            stripe.post(call, "/v1/terminal/readers/" + Stripe.part(Stripe.text(call.data(), "reader")) + "/cancel_action", Map.of(), call.reference() + " reader", VERSION);
        try {
            stripe.post(call, "/v1/payment_intents/" + Stripe.part(Stripe.text(call.data(), "id")) + "/cancel", Map.of(), call.reference() + " payment", VERSION);
        } catch (KeyRefused e) {
            throw e;
        } catch (Refused paidJustNow) {
            var then = look(call, intent(call));
            if (!List.of("PAID", "CANCELLED").contains(then.get("state"))) throw paidJustNow;
            return then;
        }
        return look(call, intent(call));
    }
}
