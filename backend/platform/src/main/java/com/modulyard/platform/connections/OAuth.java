package com.modulyard.platform.connections;

import com.modulyard.platform.connections.Connector.KeyRefused;
import com.modulyard.platform.connections.Connector.Tokens;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signing in with OAuth 2 and PKCE. The settings of the connector must include "clientId" and "clientSecret".
 *
 * @param more extra parts of the sign-in address that some services want, such as access_type=offline
 */
public record OAuth(URI signInPage, URI tokens, String scopes, Map<String, String> more) implements Connector.SignIn {

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final JsonMapper JSON = JsonMapper.shared();

    @Override
    public URI start(Map<String, String> settings, boolean live, String state, String challenge, URI back) {
        var parts = new LinkedHashMap<>(more);
        parts.putAll(Map.of("response_type", "code", "client_id", settings.get("clientId"), "redirect_uri", back.toString(), "scope", scopes,
                "state", state, "code_challenge", challenge, "code_challenge_method", "S256"));
        return URI.create(signInPage + (signInPage.getQuery() == null ? "?" : "&") + form(parts));
    }

    @Override
    public Tokens finish(Map<String, String> settings, boolean live, String code, String verifier, URI back) throws Exception {
        return ask(settings, Map.of("grant_type", "authorization_code", "code", code, "code_verifier", verifier, "redirect_uri", back.toString()));
    }

    @Override
    public Tokens renew(Map<String, String> settings, boolean live, String renewal) throws Exception {
        return ask(settings, Map.of("grant_type", "refresh_token", "refresh_token", renewal));
    }

    private Tokens ask(Map<String, String> settings, Map<String, String> given) throws Exception {
        var parts = new LinkedHashMap<>(given);
        parts.put("client_id", settings.get("clientId"));
        parts.put("client_secret", settings.get("clientSecret"));
        var answer = HTTP.send(HttpRequest.newBuilder(tokens).timeout(Duration.ofSeconds(15)).header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString(form(parts))).build(), HttpResponse.BodyHandlers.ofString());
        if (answer.statusCode() == 400 || answer.statusCode() == 401) throw new KeyRefused("The service does not accept the sign-in any more. Sign in again.");
        if (answer.statusCode() != 200) throw new IOException("The service answered " + answer.statusCode());
        var body = JSON.readTree(answer.body());
        if (!body.hasNonNull("access_token")) throw new IOException("The service sent no key");
        return new Tokens(body.get("access_token").asString(), body.hasNonNull("refresh_token") ? body.get("refresh_token").asString() : null,
                body.hasNonNull("expires_in") ? Duration.ofSeconds(body.get("expires_in").asLong()) : null);
    }

    private static String form(Map<String, String> parts) {
        return parts.entrySet().stream().map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }
}
