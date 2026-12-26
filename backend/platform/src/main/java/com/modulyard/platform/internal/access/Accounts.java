package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import com.modulyard.platform.Problem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Everything a person does with their own account. */
@Component
class Accounts {

    record User(UUID id, String email, String name, String passwordHash, boolean confirmed, byte[] twoStepSecret,
            boolean twoStepOn, long twoStepLastUsed, int failed, OffsetDateTime lockedUntil) {}

    record InvitationView(String company, String email, boolean hasAccount) {}

    private static final String WRONG = "The email or password is not right.";

    private final String appName;
    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final PasswordEncoder passwords;
    private final Secrets secrets;
    private final Sessions sessions;
    private final Companies companies;
    private final Jobs jobs;
    private final String webUrl;
    private final boolean signUpOpen;
    private final String unusedHash;

    Accounts(DSLContext db, TransactionTemplate transaction, PasswordEncoder passwords, Secrets secrets, Sessions sessions,
            Companies companies, Jobs jobs, @Value("${modulyard.web-url}") String webUrl,
            @Value("${spring.application.name}") String appName,
            @Value("${modulyard.sign-up-open}") boolean signUpOpen) {
        this.appName = appName;
        this.db = db;
        this.transaction = transaction;
        this.passwords = passwords;
        this.secrets = secrets;
        this.sessions = sessions;
        this.companies = companies;
        this.jobs = jobs;
        this.webUrl = webUrl;
        this.signUpOpen = signUpOpen;
        this.unusedHash = passwords.encode(secrets.token());
    }

    void signUp(String name, String email, String password, String company, String country, String currency, String timeZone,
            HttpServletRequest request, HttpServletResponse response) {
        if (!signUpOpen) throw Problem.notAllowed("New accounts are by invitation only.");
        var address = clean(email);
        checkPassword(password, address);
        var hash = passwords.encode(password);
        var userId = newId();
        var companyId = createCompany(userId, company, country, currency, timeZone, false,
                () -> insertUser(userId, address, name, hash, false));
        transaction.executeWithoutResult(s -> sendConfirmation(userId, address));
        sessions.start(userId, companyId, false, request, response);
    }

    UUID createCompany(UUID ownerId, String name, String country, String currency, String timeZone, boolean sample, Runnable before) {
        var companyId = newId();
        try (var ignored = Actor.enter(new Actor(ownerId, companyId, null, true, Map.of()))) {
            transaction.executeWithoutResult(s -> {
                before.run();
                companies.create(name, country, currency, timeZone, sample);
            });
        }
        return companyId;
    }

    /** @return true when a code from the authenticator app is still needed */
    boolean signIn(String email, String password, HttpServletRequest request, HttpServletResponse response) {
        var user = findUser(clean(email));
        // The same work is done for an unknown email, so timing does not reveal who has an account.
        boolean matches = passwords.matches(password, user == null ? unusedHash : user.passwordHash());
        if (user == null) throw Problem.notSignedIn(WRONG);
        checkNotLocked(user);
        if (!matches) {
            countFailure(user);
            throw Problem.notSignedIn(WRONG);
        }
        if (!user.twoStepOn()) finishSignIn(user, request, response);
        else sessions.start(user.id(), null, true, request, response);
        return user.twoStepOn();
    }

    void finishTwoStep(String code, HttpServletRequest request, HttpServletResponse response) {
        var pending = sessions.find(request);
        if (pending == null || !pending.needsTwoStep()) throw Problem.notSignedIn("Sign in again to get a new code.");
        var user = getUser(pending.userId());
        checkNotLocked(user);
        if (!useCode(user, code)) {
            countFailure(user);
            throw Problem.invalidField("code", "That code is not right. Codes change every 30 seconds.");
        }
        sessions.delete(pending.id());
        finishSignIn(user, request, response);
    }

    void finishSignIn(User user, HttpServletRequest request, HttpServletResponse response) {
        transaction.executeWithoutResult(s -> db.execute(
                "UPDATE platform.app_user SET failed_sign_ins = 0, locked_until = NULL WHERE id = ?::uuid", user.id()));
        try (var ignored = Actor.enter(Actor.person(user.id()))) {
            var mine = companies.mine();
            sessions.start(user.id(), mine.stream().filter(c -> !c.signIn()).findFirst().map(Companies.Company::id).orElse(null), false, request, response);
        }
    }

    private void checkNotLocked(User user) {
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(OffsetDateTime.now())) {
            throw Problem.tooMany("Too many wrong tries. Wait a few minutes, or reset your password.");
        }
    }

    /** From the fifth wrong try, each one locks for longer: 30 s, 1 min, 2 min, up to 15 min. */
    private void countFailure(User user) {
        transaction.executeWithoutResult(s -> db.execute("""
                UPDATE platform.app_user SET failed_sign_ins = failed_sign_ins + 1,
                       locked_until = CASE WHEN failed_sign_ins >= 4
                           THEN now() + least(interval '15 minutes', interval '30 seconds' * power(2, least(failed_sign_ins - 4, 10)))
                       END
                 WHERE id = ?::uuid""", user.id()));
    }

    /** Accepts an authenticator code or a recovery code. Each one works once. */
    private boolean useCode(User user, String input) {
        var code = input.replaceAll("\\s", "").toLowerCase(Locale.ROOT);
        return transaction.execute(s -> {
            if (code.matches("\\d{6}")) {
                long step = Secrets.matchingStep(secrets.decrypt(user.twoStepSecret()), code,
                        System.currentTimeMillis() / 30_000, user.twoStepLastUsed());
                return step > 0 && db.execute("""
                        UPDATE platform.app_user SET two_step_last_used = ?
                         WHERE id = ?::uuid AND two_step_last_used < ?""", step, user.id(), step) == 1;
            }
            return db.execute("DELETE FROM platform.recovery_code WHERE user_id = ?::uuid AND code_hash = ?",
                    user.id(), Secrets.hash(code)) == 1;
        });
    }

    record TwoStepSetup(String secret, String link) {}

    TwoStepSetup startTwoStep(String password) {
        var user = checkedSelf(password);
        if (user.twoStepOn()) throw Problem.conflict("Two-step login is already on.");
        var secret = secrets.bytes(20);
        transaction.executeWithoutResult(s -> db.execute("""
                UPDATE platform.app_user SET two_step_secret = ? WHERE id = ?::uuid AND two_step_on_at IS NULL
                """, secrets.encrypt(secret), user.id()));
        var text = Secrets.base32(secret);
        var name = java.net.URLEncoder.encode(appName, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return new TwoStepSetup(text, "otpauth://totp/" + name + ":" + java.net.URLEncoder.encode(user.email(),
                java.nio.charset.StandardCharsets.UTF_8) + "?secret=" + text + "&issuer=" + name);
    }

    List<String> confirmTwoStep(String code) {
        var user = getUser(Actor.current().userId());
        if (user.twoStepOn() || user.twoStepSecret() == null) throw Problem.conflict("Start the set-up again.");
        if (!code.replaceAll("\\s", "").matches("\\d{6}") || !useCode(user, code)) {
            throw Problem.invalidField("code", "That code is not right. Codes change every 30 seconds.");
        }
        var codes = new ArrayList<String>();
        for (int i = 0; i < 10; i++) codes.add(secrets.recoveryCode());
        transaction.executeWithoutResult(s -> {
            db.execute("UPDATE platform.app_user SET two_step_on_at = now() WHERE id = ?::uuid", user.id());
            db.execute("DELETE FROM platform.recovery_code WHERE user_id = ?::uuid", user.id());
            for (var c : codes) db.execute("INSERT INTO platform.recovery_code VALUES (?::uuid, ?)", user.id(), Secrets.hash(c));
        });
        sessions.endAll(user.id(), Actor.current().sessionId());
        return codes;
    }

    void stopTwoStep(String password) {
        var user = checkedSelf(password);
        transaction.executeWithoutResult(s -> {
            db.execute("UPDATE platform.app_user SET two_step_on_at = NULL, two_step_secret = NULL WHERE id = ?::uuid", user.id());
            db.execute("DELETE FROM platform.recovery_code WHERE user_id = ?::uuid", user.id());
        });
    }

    void changePassword(String current, String next) {
        var user = checkedSelf(current);
        setPassword(user, next);
        sessions.endAll(user.id(), Actor.current().sessionId());
    }

    User checkedSelf(String password) {
        var user = getUser(Actor.current().userId());
        checkNotLocked(user);
        if (!passwords.matches(password, user.passwordHash())) {
            countFailure(user);
            throw Problem.invalidField("password", "That is not your current password.");
        }
        return user;
    }

    private void setPassword(User user, String next) {
        checkPassword(next, user.email());
        var hash = passwords.encode(next);
        transaction.executeWithoutResult(s -> db.execute("""
                UPDATE platform.app_user SET password_hash = ?, failed_sign_ins = 0, locked_until = NULL
                 WHERE id = ?::uuid""", hash, user.id()));
    }

    /** Always answers the same way, so nobody can test which emails have accounts. */
    void forgotPassword(String email) {
        var user = findUser(clean(email));
        if (user == null) return;
        transaction.executeWithoutResult(s -> jobs.add(Email.KIND, new Email(user.email(), "Reset your password", """
                Hello %s,

                Open this link to choose a new password. It works once, for one hour:
                %s/reset-password#%s

                If you did not ask for this, you can ignore this email.
                """.formatted(user.name(), webUrl, oneTimeToken(user.id(), "reset_password", 1)))));
    }

    void resetPassword(String token, String next) {
        var user = getUser(peekToken(token, "reset_password"));
        checkPassword(next, user.email());
        useToken(token, "reset_password");
        setPassword(user, next);
        transaction.executeWithoutResult(s -> db.execute(
                "UPDATE platform.app_user SET email_confirmed_at = coalesce(email_confirmed_at, now()) WHERE id = ?::uuid", user.id()));
        sessions.endAll(user.id(), null);
    }

    void confirmEmail(String token) {
        var id = useToken(token, "confirm_email");
        transaction.executeWithoutResult(s -> db.execute(
                "UPDATE platform.app_user SET email_confirmed_at = coalesce(email_confirmed_at, now()) WHERE id = ?::uuid", id));
    }

    void sendConfirmationAgain() {
        var user = getUser(Actor.current().userId());
        if (!user.confirmed()) transaction.executeWithoutResult(s -> sendConfirmation(user.id(), user.email()));
    }

    void sendConfirmation(UUID userId, String email) {
        jobs.add(Email.KIND, new Email(email, "Confirm your email", """
                Welcome to %s.

                Open this link to confirm your email. It works for three days:
                %s/confirm-email#%s
                """.formatted(appName, webUrl, oneTimeToken(userId, "confirm_email", 72))));
    }

    private String oneTimeToken(UUID userId, String purpose, int hours) {
        var token = secrets.token();
        db.execute("DELETE FROM platform.one_time_token WHERE user_id = ?::uuid AND purpose = ?", userId, purpose);
        db.execute("""
                INSERT INTO platform.one_time_token VALUES (?, ?::uuid, ?, now() + make_interval(hours => ?))
                """, Secrets.hash(token), userId, purpose, hours);
        return token;
    }

    private UUID peekToken(String token, String purpose) {
        return found(transaction.execute(s -> db.fetchOne("""
                SELECT user_id FROM platform.one_time_token WHERE token_hash = ? AND purpose = ? AND expires_at > now()
                """, Secrets.hash(token), purpose)));
    }

    private UUID useToken(String token, String purpose) {
        return found(transaction.execute(s -> db.fetchOne("""
                DELETE FROM platform.one_time_token WHERE token_hash = ? AND purpose = ? AND expires_at > now()
                RETURNING user_id""", Secrets.hash(token), purpose)));
    }

    private static UUID found(org.jooq.Record row) {
        if (row == null) throw Problem.invalid("This link has expired or was already used. Ask for a new one.");
        return row.get(0, UUID.class);
    }

    // Invitation tokens start with the company id, because the database shows
    // no invitations until it knows which company to look in.

    private record Invitation(UUID companyId, String company, String email, UUID roleId) {}

    InvitationView viewInvitation(String token) {
        var invitation = findInvitation(token);
        return new InvitationView(invitation.company(), invitation.email(), findUser(invitation.email()) != null);
    }

    /** @param name and password are used only when the invited person has no account yet */
    void acceptInvitation(String token, String name, String password, HttpServletRequest request, HttpServletResponse response) {
        var invitation = findInvitation(token);
        var user = findUser(invitation.email());
        // Through a company's own service somebody else could be signed in as this person.
        var signedIn = Actor.find().filter(a -> !sessions.throughCompany(a.sessionId())).map(Actor::userId).orElse(null);
        if (user != null && !user.id().equals(signedIn)) {
            throw Problem.notSignedIn("Sign in as " + invitation.email() + " first, then open the link again.");
        }
        String hash = null;
        if (user == null) {
            if (name == null || name.isBlank()) throw Problem.invalidField("name", "Enter your name.");
            checkPassword(password, invitation.email());
            hash = passwords.encode(password);
        }
        var newHash = hash;
        var userId = user == null ? newId() : user.id();
        try (var ignored = Actor.enter(new Actor(userId, invitation.companyId(), null, true, Map.of()))) {
            transaction.executeWithoutResult(s -> {
                if (db.execute("DELETE FROM platform.invitation WHERE token_hash = ?", Secrets.hash(token)) == 0) {
                    throw Problem.invalid("This invitation was already used.");
                }
                // The link arrived by email, so it also proves the address.
                if (newHash != null) insertUser(userId, invitation.email(), name, newHash, true);
                companies.addMember(userId, invitation.roleId());
            });
        }
        if (user == null) sessions.start(userId, invitation.companyId(), false, request, response);
        else sessions.chooseCompany(Actor.current().sessionId(), invitation.companyId());
    }

    private Invitation findInvitation(String token) {
        var parts = token.split("\\.", 2);
        UUID company;
        try {
            company = UUID.fromString(parts[0]);
        } catch (IllegalArgumentException e) {
            throw Problem.invalid("This invitation link is not complete.");
        }
        try (var ignored = Actor.enter(Actor.system(company))) {
            var found = transaction.execute(s -> db.resultQuery("""
                    SELECT c.id, c.name, i.email, i.role_id FROM platform.invitation i
                      JOIN platform.company c ON c.id = i.company_id
                     WHERE i.token_hash = ? AND i.expires_at > now()
                    """, Secrets.hash(token)).fetchOne(r -> new Invitation(r.get(0, UUID.class),
                            r.get(1, String.class), r.get(2, String.class), r.get(3, UUID.class))));
            if (found == null) throw Problem.invalid("This invitation has expired or was already used.");
            return found;
        }
    }

    UUID insertUser(UUID id, String email, String name, String hash, boolean confirmed) {
        int added = db.execute("""
                INSERT INTO platform.app_user (id, email, name, password_hash, email_confirmed_at)
                VALUES (?::uuid, ?, ?, ?, CASE WHEN ? THEN now() END) ON CONFLICT (email) DO NOTHING
                """, id, email, name.strip(), hash, confirmed);
        if (added == 0) throw Problem.invalidField("email", "An account with this email already exists. Sign in instead.");
        return id;
    }

    User getUser(UUID id) {
        return transaction.execute(s -> db.resultQuery(SELECT_USER + "id = ?::uuid", id).fetchSingle(Accounts::user));
    }

    User findUser(String email) {
        return transaction.execute(s -> db.resultQuery(SELECT_USER + "email = ?", email).fetchOne(Accounts::user));
    }

    private static final String SELECT_USER = """
            SELECT id, email, name, password_hash, email_confirmed_at IS NOT NULL, two_step_secret,
                   two_step_on_at IS NOT NULL, two_step_last_used, failed_sign_ins, locked_until
              FROM platform.app_user WHERE\s""";

    private static User user(org.jooq.Record r) {
        return new User(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class),
                r.get(4, Boolean.class), r.get(5, byte[].class), r.get(6, Boolean.class), r.get(7, Long.class),
                r.get(8, Integer.class), r.get(9, OffsetDateTime.class));
    }

    private UUID newId() {
        return transaction.execute(s -> db.fetchSingle("SELECT uuidv7()").get(0, UUID.class));
    }

    static String clean(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    static void checkPassword(String password, String email) {
        if (password == null || password.length() < 10) {
            throw Problem.invalidField("password", "Use at least 10 characters.");
        }
        if (password.length() > 200) throw Problem.invalidField("password", "Use at most 200 characters.");
        if (password.equalsIgnoreCase(email) || password.chars().distinct().count() < 4) {
            throw Problem.invalidField("password", "This password is too easy to guess.");
        }
    }
}
