package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.PublicKeyCredentialParameters;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.webauthn4j.server.ServerProperty;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.nio.ByteBuffer;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Signing in with a passkey: a key kept by the phone, computer or password manager, opened with a finger, face or PIN. It is something you
 * have and something you are or know at once, so no code is asked after it. It works only at the address of the app in the settings.
 */
@RestController
class Passkeys {

    record Passkey(UUID id, String name, OffsetDateTime createdAt, OffsetDateTime lastUsedAt) {}
    record Added(String name, JsonNode answer) {}
    record Answer(JsonNode answer) {}
    record Ask(String password) {}

    private static final int MOST = 20;
    private static final List<PublicKeyCredentialParameters> KINDS = java.util.stream.Stream.of(COSEAlgorithmIdentifier.ES256, COSEAlgorithmIdentifier.EdDSA, COSEAlgorithmIdentifier.RS256)
            .map(a -> new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, a)).toList();

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Secrets secrets;
    private final Accounts accounts;
    private final RateLimit limit;
    private final Jobs jobs;
    private final String appName;
    private final Origin origin;
    private final String host;
    private final ObjectConverter converter = new ObjectConverter();
    private final WebAuthnManager checker = WebAuthnManager.createNonStrictWebAuthnManager(converter);
    private final AttestedCredentialDataConverter credentials = new AttestedCredentialDataConverter(converter);

    Passkeys(DSLContext db, TransactionTemplate transaction, Secrets secrets, Accounts accounts, RateLimit limit, Jobs jobs,
            @Value("${spring.application.name}") String appName, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.secrets = secrets;
        this.accounts = accounts;
        this.limit = limit;
        this.jobs = jobs;
        this.appName = appName;
        this.origin = new Origin(webUrl);
        this.host = URI.create(webUrl).getHost();
    }

    private static String text(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static byte[] bytes(UUID id) { return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array(); }

    private String question(UUID user) {
        var challenge = secrets.bytes(32);
        transaction.executeWithoutResult(s -> {
            db.execute("DELETE FROM platform.passkey_question WHERE expires_at < now()");
            db.execute("INSERT INTO platform.passkey_question VALUES (?, ?::uuid, now() + interval '10 minutes')", Secrets.hash(text(challenge)), user);
        });
        return text(challenge);
    }

    /** What the browser says it was asked. It counts only when we asked it, not long ago and not answered yet. */
    private ServerProperty asked(byte[] challenge, UUID user) {
        int found = transaction.execute(s -> db.execute("DELETE FROM platform.passkey_question WHERE hash = ? AND user_id IS NOT DISTINCT FROM ?::uuid AND expires_at > now()", Secrets.hash(text(challenge)), user));
        if (found != 1) throw Problem.invalid("This took too long. Try again.");
        return ServerProperty.builder().origin(origin).rpId(host).challenge(new DefaultChallenge(challenge)).build();
    }

    /** The library says what is wrong in many ways; whoever sends it hears only that it does not count. */
    private static <T> T checked(Supplier<T> work, Supplier<Problem> bad) {
        try {
            return work.get();
        } catch (Problem p) {
            throw p;
        } catch (RuntimeException e) {
            throw bad.get();
        }
    }

    // ---- in the account

    @GetMapping("/api/account/passkeys")
    List<Passkey> mine() {
        return transaction.execute(s -> db.fetch("SELECT id, name, created_at, last_used_at FROM platform.passkey WHERE user_id = ?::uuid ORDER BY id", Actor.current().userId())
                .map(r -> new Passkey(r.get(0, UUID.class), r.get(1, String.class), r.get(2, OffsetDateTime.class), r.get(3, OffsetDateTime.class))));
    }

    @PostMapping("/api/account/passkeys/start")
    Map<String, Object> start(@RequestBody Ask ask) {
        var user = accounts.checkedSelf(ask.password() == null ? "" : ask.password());
        var known = transaction.execute(s -> db.fetch("SELECT credential_id FROM platform.passkey WHERE user_id = ?::uuid", user.id()).getValues(0, byte[].class));
        if (known.size() >= MOST) throw Problem.conflict("You have " + MOST + " passkeys. Remove one first.");
        return Map.of("rp", Map.of("id", host, "name", appName), "user", Map.of("id", text(bytes(user.id())), "name", user.email(), "displayName", user.name()), "challenge", question(user.id()), "attestation", "none",
                "pubKeyCredParams", KINDS.stream().map(k -> Map.of("type", "public-key", "alg", k.getAlg().getValue())).toList(), "timeout", 300_000,
                "excludeCredentials", known.stream().map(k -> Map.of("type", "public-key", "id", text(k))).toList(),
                "authenticatorSelection", Map.of("residentKey", "required", "requireResidentKey", true, "userVerification", "required"));
    }

    @PostMapping("/api/account/passkeys")
    List<Passkey> add(@RequestBody Added sent) {
        var user = accounts.getUser(Actor.current().userId());
        var name = sent.name() == null || sent.name().isBlank() ? "Passkey" : sent.name().strip();
        if (name.length() > 100) throw Problem.invalidField("name", "Use at most 100 characters.");
        var data = checked(() -> {
            var said = checker.parseRegistrationResponseJSON(sent.answer().toString());
            return checker.verify(said, new RegistrationParameters(asked(said.getCollectedClientData().getChallenge().getValue(), user.id()), KINDS, true));
        }, () -> Problem.invalid("This passkey cannot be added. Try again."));
        var credential = data.getAttestationObject().getAuthenticatorData().getAttestedCredentialData();
        transaction.executeWithoutResult(s -> {
            int added = db.execute("INSERT INTO platform.passkey (user_id, credential_id, credential, name, uses) VALUES (?::uuid, ?, ?, ?, ?) ON CONFLICT (credential_id) DO NOTHING",
                    user.id(), credential.getCredentialId(), credentials.convert(credential), name, data.getAttestationObject().getAuthenticatorData().getSignCount());
            if (added != 1) throw Problem.conflict("This passkey is already in use.");
            jobs.add(Email.KIND, new Email(user.email(), "A passkey was added to your account", """
                    The passkey “%s” can now be used to sign in to your account.

                    If you did not do this, remove it under your account, change your password and sign out your other devices.
                    """.formatted(name)));
        });
        return mine();
    }

    @DeleteMapping("/api/account/passkeys/{id}")
    List<Passkey> remove(@PathVariable UUID id) {
        transaction.executeWithoutResult(s -> { if (db.execute("DELETE FROM platform.passkey WHERE id = ?::uuid AND user_id = ?::uuid", id, Actor.current().userId()) != 1) throw Problem.notFound(); });
        return mine();
    }

    // ---- signing in

    @PostMapping("/api/auth/passkey/start")
    Map<String, Object> ask(HttpServletRequest request) {
        limit.use("passkey", request.getRemoteAddr());
        return Map.of("rpId", host, "challenge", question(null), "userVerification", "required", "timeout", 300_000);
    }

    @PostMapping("/api/auth/passkey")
    void signIn(@RequestBody Answer sent, HttpServletRequest request, HttpServletResponse response) {
        limit.use("sign-in", request.getRemoteAddr());
        Supplier<Problem> bad = () -> Problem.notSignedIn("This passkey does not work here. Sign in with your password.");
        var user = checked(() -> {
            var said = checker.parseAuthenticationResponseJSON(sent.answer().toString());
            var asked = asked(said.getCollectedClientData().getChallenge().getValue(), null);
            return transaction.execute(s -> {
                var row = db.fetchOne("SELECT user_id, credential, uses FROM platform.passkey WHERE credential_id = ? FOR UPDATE", (Object) said.getCredentialId());
                if (row == null) throw bad.get();
                var owner = row.get(0, UUID.class);
                if (said.getUserHandle() != null && !Arrays.equals(said.getUserHandle(), bytes(owner))) throw bad.get();
                var known = new CredentialRecordImpl(new NoneAttestationStatement(), true, null, null, row.get(2, Long.class), credentials.convert(row.get(1, byte[].class)), null, null, null, null);
                // A passkey that was copied shows a count that goes back, and is refused.
                var right = checker.verify(said, new AuthenticationParameters(asked, known, null, true));
                db.execute("UPDATE platform.passkey SET uses = ?, last_used_at = now() WHERE credential_id = ?", right.getAuthenticatorData().getSignCount(), said.getCredentialId());
                return owner;
            });
        }, bad);
        accounts.finishSignIn(accounts.getUser(user), request, response);
    }
}
