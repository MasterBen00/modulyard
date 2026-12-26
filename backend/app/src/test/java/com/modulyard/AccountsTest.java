package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class AccountsTest extends IntegrationTest {

    @Test
    void signUpGivesTheOwnerACompany() {
        var owner = signUp("Tea House");
        var me = owner.me();
        assertThat(me.get("owner").asBoolean()).isTrue();
        assertThat(me.get("company").get("name").asString()).isEqualTo("Tea House");
        assertThat(me.get("company").get("numberFormat").asString()).isEqualTo("south_asian");
        assertThat(me.get("emailConfirmed").asBoolean()).isFalse();
        owner.post("/api/auth/confirm-email", Map.of("token", emailedToken(owner.email))).ok();
        assertThat(owner.me().get("emailConfirmed").asBoolean()).isTrue();
        assertThat(everything().sql("SELECT password_hash FROM platform.app_user WHERE email = ?").param(owner.email)
                .query(String.class).single()).startsWith("$argon2id$");
    }

    @Test
    void requestsNeedASessionAndTheCrossSiteToken() {
        new Browser().get("/api/auth/me").is(401);
        new Browser().get("/api/members").is(401);
        var owner = signUp("Guarded");
        owner.send("POST", "/api/companies", Map.of("companyName", "X", "countryCode", "BD", "currencyCode", "BDT"), () -> "wrong").is(403);
        owner.post("/api/auth/sign-out").ok();
        owner.get("/api/auth/me").is(401);
    }

    @Test
    void weakOrMissingDetailsAreExplainedByField() {
        var answer = new Browser().post("/api/auth/sign-up", Map.of("name", "", "email", "nope", "password", "short",
                "companyName", "C", "countryCode", "BD", "currencyCode", "BDT")).is(422);
        assertThat(answer.body().get("fields").has("name")).isTrue();
        assertThat(answer.body().get("fields").has("email")).isTrue();
    }

    @Test
    void repeatedWrongPasswordsLockTheAccountForAWhile() {
        var owner = signUp("Locked");
        var stranger = new Browser();
        for (int i = 0; i < 5; i++) stranger.post("/api/auth/sign-in", Map.of("email", owner.email, "password", "wrong")).is(401);
        stranger.post("/api/auth/sign-in", Map.of("email", owner.email, "password", PASSWORD)).is(429);
        owner.get("/api/auth/me").ok();
    }

    @Test
    void resettingThePasswordEndsEverySessionAndWorksOnce() {
        var owner = signUp("Forgetful");
        var visitor = new Browser();
        visitor.post("/api/auth/forgot-password", Map.of("email", "nobody@example.test")).ok();
        visitor.post("/api/auth/forgot-password", Map.of("email", owner.email.toUpperCase())).ok();
        var token = emailedToken(owner.email);
        visitor.post("/api/auth/reset-password", Map.of("token", token, "password", "tiny")).is(422);
        visitor.post("/api/auth/reset-password", Map.of("token", token, "password", "another long phrase")).ok();
        owner.get("/api/auth/me").is(401);
        visitor.post("/api/auth/reset-password", Map.of("token", token, "password", "yet another phrase")).is(422);
        visitor.post("/api/auth/sign-in", Map.of("email", owner.email, "password", "another long phrase")).ok();
    }

    @Test
    void twoStepLoginNeedsAFreshCodeEachTime() throws Exception {
        var owner = signUp("Careful two");
        var secret = owner.post("/api/account/two-step", Map.of("password", PASSWORD)).ok().body().get("secret").asString();
        var code = code(secret);
        var recovery = owner.post("/api/account/two-step/confirm", Map.of("code", code)).ok().body().get("recoveryCodes");
        assertThat(recovery).hasSize(10);

        var browser = signIn(owner.email);
        browser.get("/api/auth/me").is(401);
        browser.post("/api/auth/two-step", Map.of("code", code)).is(422);
        browser.post("/api/auth/two-step", Map.of("code", recovery.get(0).asString())).ok();
        browser.get("/api/auth/me").ok();

        var again = signIn(owner.email);
        again.post("/api/auth/two-step", Map.of("code", recovery.get(0).asString())).is(422);
    }

    @Test
    void anInvitedPersonGetsOnlyTheirRole() {
        var owner = signUp("Team");
        var staff = addMember(owner, "Staff");
        assertThat(staff.me().get("owner").asBoolean()).isFalse();
        assertThat(staff.companyId()).isEqualTo(owner.companyId());
        staff.get("/api/members").is(403);
        staff.put("/api/company", settings(owner)).is(403);
        new Browser().post("/api/auth/invitation", Map.of("token", owner.companyId() + ".guess")).is(422);
    }

    @Test
    void aModuleAddedLaterGivesTheReadyMadeRolesTheirUsualRightsOnce(@org.springframework.beans.factory.annotation.Autowired org.springframework.context.ConfigurableApplicationContext app) {
        var owner = signUp("Growing");
        Runnable start = () -> app.publishEvent(new org.springframework.boot.context.event.ApplicationStartedEvent(new org.springframework.boot.SpringApplication(), new String[0], app, java.time.Duration.ZERO));
        var sql = everything();
        java.util.function.LongSupplier rights = () -> sql.sql("SELECT count(*) FROM platform.role_permission WHERE company_id = ?::uuid AND permission LIKE 'contacts.%'").param(owner.companyId()).query(Long.class).single();
        long usual = rights.getAsLong();
        assertThat(usual).isPositive();
        // As if the company was made before the app had contacts.
        sql.sql("DELETE FROM platform.role_permission WHERE company_id = ?::uuid AND permission LIKE 'contacts.%'").param(owner.companyId()).update();
        start.run();
        assertThat(rights.getAsLong()).as("the company took these away itself").isZero();
        sql.sql("UPDATE platform.company SET known_modules = array_remove(known_modules, 'contacts') WHERE id = ?::uuid").param(owner.companyId()).update();
        start.run();
        start.run();
        assertThat(rights.getAsLong()).isEqualTo(usual);
    }

    @Test
    void losingAccessWorksOnTheNextRequest() {
        var owner = signUp("Changing");
        var manager = addMember(owner, "Manager");
        manager.get("/api/members").ok();
        var member = owner.member(manager.email);
        owner.put("/api/members/" + member.get("id").asString(), Map.of("active", true, "roleIds", List.of(owner.roleId("Staff")))).ok();
        manager.get("/api/members").is(403);
        owner.put("/api/members/" + member.get("id").asString(), Map.of("active", false, "roleIds", List.of(owner.roleId("Staff")))).ok();
        assertThat(manager.me().get("companyId").isNull()).isTrue();
    }

    @Test
    void nobodyCanGiveAwayMoreAccessThanTheyHave() {
        var owner = signUp("Ladder");
        owner.post("/api/roles", Map.of("name", "Helper", "permissions",
                Map.of("platform.members.view", "ALL", "platform.members.manage", "ALL", "platform.roles.manage", "ALL"))).ok();
        var helper = addMember(owner, "Helper");
        var self = helper.member(helper.email);
        var path = "/api/members/" + self.get("id").asString();
        helper.put(path, Map.of("active", true, "roleIds", List.of(owner.roleId("Owner")))).is(403);
        helper.post("/api/invitations", Map.of("email", newEmail(), "roleId", owner.roleId("Owner"))).is(403);
        helper.put("/api/roles/" + owner.roleId("Helper"), Map.of("name", "Helper", "permissions", Map.of("platform.company.edit", "ALL"))).is(403);
        helper.delete("/api/members/" + owner.member(owner.email).get("id").asString()).is(403);
    }

    @Test
    void aCompanyKeepsAtLeastOneOwner() {
        var owner = signUp("Alone");
        var path = "/api/members/" + owner.member(owner.email).get("id").asString();
        owner.put(path, Map.of("active", true, "roleIds", List.of(owner.roleId("Staff")))).is(422);
        owner.delete(path).is(422);
        assertThat(owner.me().get("owner").asBoolean()).isTrue();
    }

    @Test
    void onePersonCanSwitchOnlyBetweenTheirOwnCompanies() {
        var owner = signUp("One");
        var one = owner.companyId();
        var other = signUp("Not yours").companyId();
        owner.post("/api/companies", Map.of("companyName", "Two", "countryCode", "GB", "currencyCode", "GBP")).ok();
        assertThat(owner.me().get("company").get("name").asString()).isEqualTo("Two");
        assertThat(owner.me().get("companies")).hasSize(2);
        owner.post("/api/companies/choose", Map.of("companyId", other)).is(404);
        owner.post("/api/companies/choose", Map.of("companyId", one)).ok();
        assertThat(owner.companyId()).isEqualTo(one);
    }

    @Test
    void twoPeopleCannotOverwriteEachOthersSettings() {
        var owner = signUp("Edited");
        var stale = settings(owner);
        owner.put("/api/company", stale).ok();
        owner.put("/api/company", stale).is(409);
    }

    @Test
    void devicesCanBeSignedOut() {
        var owner = signUp("Devices");
        var other = signIn(owner.email);
        assertThat(owner.get("/api/account/devices").ok().body()).hasSize(2);
        owner.post("/api/account/devices/end-others").ok();
        other.get("/api/auth/me").is(401);
        owner.get("/api/auth/me").ok();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> settings(Browser owner) {
        return json.convertValue(owner.me().get("company"), Map.class);
    }

    private static String code(String base32) throws Exception {
        var bits = new StringBuilder();
        for (char c : base32.toCharArray()) bits.append("%5s".formatted(Integer.toBinaryString("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c))).replace(' ', '0'));
        var secret = new byte[bits.length() / 8];
        for (int i = 0; i < secret.length; i++) secret[i] = (byte) Integer.parseInt(bits.substring(i * 8, i * 8 + 8), 2);
        var mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret, "HmacSHA1"));
        var hash = mac.doFinal(ByteBuffer.allocate(8).putLong(System.currentTimeMillis() / 30_000).array());
        int number = ByteBuffer.wrap(hash, hash[19] & 15, 4).getInt() & 0x7fffffff;
        return "%06d".formatted(number % 1_000_000);
    }

    @Test
    void theCrossSiteTokenStaysTheSameSoRequestsCanOverlap() {
        var owner = signUp("Quick clicks");
        var before = owner.token();
        assertThat(before).isNotEmpty();
        owner.get("/api/auth/me").ok();
        owner.post("/api/notifications/read").ok();
        assertThat(owner.token()).isEqualTo(before);
    }
}
