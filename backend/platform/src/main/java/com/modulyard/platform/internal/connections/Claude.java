package com.modulyard.platform.internal.connections;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.BadRequestException;
import com.anthropic.errors.PaymentRequiredException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive;
import com.anthropic.models.beta.messages.BetaTool;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.core.type.TypeReference;
import com.modulyard.platform.connections.Connector;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Claude by Anthropic, for the AI helper. The app runs the conversation itself: the helper's questions are answered here with the
 * rights of the person who asks, and a change waits for a yes.
 */
@Component
class Claude implements Connector {

    static final String LIMIT = "monthlyLimit";
    private static final String OPUS = "claude-opus-5-6", SONNET = "claude-sonnet-5-6";

    /** US dollars for a million tokens, from platform.claude.com/docs/en/about-claude/pricing (December 2026). Writing to the cache costs a quarter more than reading a question. */
    private record Price(String in, String out, String cached) {
        BigDecimal of(long fresh, long written, long read, long answer) {
            return new BigDecimal(in).multiply(BigDecimal.valueOf(fresh)).add(new BigDecimal(in).multiply(new BigDecimal("1.25")).multiply(BigDecimal.valueOf(written)))
                    .add(new BigDecimal(cached).multiply(BigDecimal.valueOf(read))).add(new BigDecimal(out).multiply(BigDecimal.valueOf(answer))).movePointLeft(6);
        }
    }

    private static final Map<String, Price> PRICES = Map.of(OPUS, new Price("4", "20", "0.20"), SONNET, new Price("2", "10", "0.10"));
    /** When another model answered instead. Rather too much than too little. */
    private static final Price OTHER = new Price("5", "25", "0.50");

    private final String address;

    Claude(@Value("${modulyard.claude-url:}") String address) { this.address = address; }

    @Override public String key() { return "claude"; }
    @Override public String title() { return "Claude"; }
    @Override public Kind kind() { return Kind.AI; }

    @Override
    public String about() {
        return "For the AI helper. Questions, and the records that are needed to answer them, are sent to Anthropic, which keeps them for up to 30 days. Wages, papers of staff, job applications and private fields are never sent. "
                + "You make the key at platform.claude.com, and Anthropic bills you for what is used.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting("apiKey", "API key", true), new Setting(LIMIT, "Most to spend in a month, in US dollars", false),
                new Setting("model", "Model: " + OPUS + " (used when empty) or " + SONNET, false, true));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        var wrong = new LinkedHashMap<String, String>();
        if (!settings.get(LIMIT).matches("\\d{1,6}(\\.\\d{1,2})?")) wrong.put(LIMIT, "Enter an amount, such as 20.");
        if (!PRICES.containsKey(settings.getOrDefault("model", OPUS))) wrong.put("model", "Use " + OPUS + " or " + SONNET + ".");
        return wrong;
    }

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var builder = AnthropicOkHttpClient.builder().apiKey(call.settings().get("apiKey")).timeout(Duration.ofMinutes(4)).maxRetries(2);
        if (!address.isBlank()) builder.baseUrl(address);
        var model = call.settings().getOrDefault("model", OPUS);
        var client = builder.build();
        try {
            if (call.operation().equals(TEST)) return Map.of("id", client.models().retrieve(model).id());
            return talk(client, model, call.data());
        } catch (UnauthorizedException | PermissionDeniedException e) {
            throw new KeyRefused("The key was not accepted. Check it, or make a new one.");
        } catch (PaymentRequiredException e) {
            throw new Refused("There is no credit left at Anthropic.");
        } catch (RateLimitException e) {
            throw new IOException("Too many questions at once. Wait a minute and try again.");
        } catch (BadRequestException e) {
            throw new Refused(String.valueOf(e.getMessage()));
        } catch (AnthropicServiceException e) {
            throw new IOException("It does not work at the moment (" + e.statusCode() + "). Try again later.");
        } catch (AnthropicIoException e) {
            throw new IOException("It could not be reached. Try again later.");
        } finally {
            client.close();
        }
    }

    /** One step of a conversation. What was said before must come back exactly as it was. */
    private static Map<String, Object> talk(AnthropicClient client, String model, Map<String, Object> data) {
        var json = ObjectMappers.jsonMapper();
        var params = MessageCreateParams.builder().model(model).maxTokens(16_000)
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault()
                .thinking(BetaThinkingConfigAdaptive.builder().build())
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM).build())
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                .system((String) data.get("system"))
                .messages(json.convertValue(data.get("turns"), new TypeReference<List<BetaMessageParam>>() {}));
        for (Map<String, Object> tool : json.convertValue(data.get("tools"), new TypeReference<List<Map<String, Object>>>() {})) {
            @SuppressWarnings("unchecked") var required = (List<String>) tool.get("required");
            params.addTool(BetaTool.builder().name((String) tool.get("name")).description((String) tool.get("description")).inputSchema(BetaTool.InputSchema.builder()
                    .properties(json.convertValue(tool.get("properties"), BetaTool.InputSchema.Properties.class)).required(required)
                    .putAdditionalProperty("additionalProperties", JsonValue.from(false)).build()).build());
        }
        var answer = client.beta().messages().create(params.build());
        var use = answer.usage();
        var price = PRICES.getOrDefault(answer.model().asString(), OTHER);
        var result = new LinkedHashMap<String, Object>();
        result.put("turn", json.convertValue(answer.toParam(), new TypeReference<Map<String, Object>>() {}));
        result.put("stop", answer.stopReason().map(r -> r.asString()).orElse(""));
        result.put("cost", price.of(use.inputTokens(), use.cacheCreationInputTokens().orElse(0L), use.cacheReadInputTokens().orElse(0L), use.outputTokens()));
        return result;
    }
}
