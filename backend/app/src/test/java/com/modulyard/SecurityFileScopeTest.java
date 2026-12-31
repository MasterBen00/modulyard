package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecurityFileScopeTest extends IntegrationTest {

    private static final String BRANCHES = "/api/records/organisation.branch";
    private static final byte[] PDF = "%PDF-1.7 test".getBytes(StandardCharsets.UTF_8);

    @Test
    void editingAttachmentsUsesTheRecordEditScope() {
        var owner = signUp("File scopes");
        owner.post("/api/roles", Map.of("name", "Own attachments", "permissions", Map.of(
                "organisation.branch.view", "ALL", "organisation.branch.edit", "OWN", "organisation.branch.create", "ALL"))).ok();
        var staff = addMember(owner, "Own attachments");
        var ownRecord = branch(staff, "Staff branch");
        var otherRecord = branch(owner, "Owner branch");

        var ownFile = staff.upload(attachments(ownRecord), "plan.pdf", PDF).ok().body().get("id").asString();
        staff.delete("/api/files/" + ownFile).ok();

        var otherFile = owner.upload(attachments(otherRecord), "plan.pdf", PDF).ok().body().get("id").asString();
        var download = staff.download("GET", "/api/files/" + otherFile, null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(PDF);

        staff.upload(attachments(otherRecord), "notes.pdf", PDF).is(404);
        staff.delete("/api/files/" + otherFile).is(404);
        assertThat(owner.get(attachments(otherRecord)).ok().body().size()).isEqualTo(1);
    }

    private static String branch(Browser browser, String name) {
        return browser.post(BRANCHES, Map.of("name", name)).ok().body().get("id").asString();
    }

    private static String attachments(String record) {
        return "/api/files/of/organisation.branch/" + record;
    }
}
