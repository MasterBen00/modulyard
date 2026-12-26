package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

class ReportToServerTest extends IntegrationTest {

    @Autowired private JobWorker worker;
    @TempDir private Path folder;

    @Test
    void aReportIsPutOnTheFileServer() throws Exception {
        var owner = signUp("Report files");
        var me = owner.me().get("userId").asString();
        var saved = owner.post("/api/saved-reports", Map.of("name", "Contacts", "shared", true, "definition", Map.of("source", "contacts.contact", "columns", List.of("name"), "filters", List.of(), "by", List.of(), "measures", List.of()))).ok().body().get("id").asString();
        Fill.add(owner, "contacts.contact", Map.of("name", "Zelda", "kind", "PERSON"));
        var wish = new HashMap<String, Object>(Map.of("savedId", saved, "answers", Map.of(), "preset", "LAST_MONTH", "format", "CSV", "every", "DAILY", "receivers", List.of(me), "paused", false, "place", "SERVER"));
        owner.post("/api/report-emails", wish).is(422);
        try (var box = new SftpBox(folder)) {
            owner.post("/api/connections", Map.of("connector", "sftp", "live", true, "settings", box.settings())).ok();
            owner.post("/api/report-emails", wish).ok();
            owner.daily();
            worker.runWaiting();
            try (var files = Files.list(folder.resolve("out"))) {
                var made = files.toList();
                assertThat(made).hasSize(1);
                assertThat(made.getFirst().getFileName().toString()).startsWith("Contacts").endsWith(".csv");
                assertThat(Files.readString(made.getFirst())).contains("Zelda");
            }
            assertThat(owner.get("/api/report-emails").ok().body().get(0).get("problem").isNull()).isTrue();
        }
        // Nobody is told that it worked when the server is away.
        everything().sql("UPDATE reports.schedule SET last_on = NULL WHERE company_id = ?").param(owner.companyId()).update();
        owner.daily();
        worker.runWaiting();
        assertThat(owner.get("/api/report-emails").ok().body().get(0).get("problem").asString()).contains("cannot be reached");
    }
}
