package com.modulyard;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class SecurityMemberScopeTest extends IntegrationTest {

    private static final String BRANCHES = "/api/records/organisation.branch";

    @Test
    void managingMembersDoesNotLetPeopleChangeWhichBranchTheyCanRead() {
        var owner = signUp("Member scopes");
        owner.post("/api/roles", Map.of("name", "Branch member manager", "permissions", Map.of(
                "platform.members.manage", "ALL", "organisation.branch.view", "BRANCH"))).ok();
        var staff = addMember(owner, "Branch member manager");
        var staffMember = owner.member(staff.email);
        var ownerMember = owner.member(owner.email);
        var first = branch(owner, "First branch");
        var second = branch(owner, "Second branch");

        owner.put(member(staffMember), placement(staffMember, first)).ok();
        owner.put(member(ownerMember), placement(ownerMember, second)).ok();
        staff.get(BRANCHES + "/" + second).is(404);

        staff.put(member(staffMember), placement(staffMember, second)).is(403);
        staff.get(BRANCHES + "/" + second).is(404);

        owner.put(member(staffMember), placement(staffMember, second)).ok();
        staff.get(BRANCHES + "/" + second).ok();
    }

    @Test
    void bringingBackAMemberCountsAsGivingThemTheirRoles() {
        var owner = signUp("Members who come back");
        owner.post("/api/roles", Map.of("name", "Member manager", "permissions", Map.of("platform.members.manage", "ALL"))).ok();
        owner.post("/api/roles", Map.of("name", "Settings manager", "permissions", Map.of("platform.company.edit", "ALL"))).ok();
        var manager = addMember(owner, "Member manager");
        var strong = owner.member(addMember(owner, "Settings manager").email);
        var equal = owner.member(addMember(owner, "Member manager").email);

        for (var each : List.of(strong, equal)) manager.put(member(each), Map.of("active", false, "roleIds", each.get("roleIds"))).ok();
        manager.put(member(strong), Map.of("active", true, "roleIds", strong.get("roleIds"))).is(403);
        manager.put(member(equal), Map.of("active", true, "roleIds", equal.get("roleIds"))).ok();
        owner.put(member(strong), Map.of("active", true, "roleIds", strong.get("roleIds"))).ok();
    }

    private static String branch(Browser browser, String name) {
        return browser.post(BRANCHES, Map.of("name", name)).ok().body().get("id").asString();
    }

    private static String member(JsonNode member) {
        return "/api/members/" + member.get("id").asString();
    }

    private static Map<String, Object> placement(JsonNode member, String branch) {
        return Map.of("active", true, "roleIds", member.get("roleIds"), "branchId", branch);
    }
}
