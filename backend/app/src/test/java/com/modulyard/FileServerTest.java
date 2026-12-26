package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.connections.Connector;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

class FileServerTest extends IntegrationTest {

    @Autowired private List<Connector> connectors;
    @TempDir private Path folder;

    private Map<String, Object> call(Map<String, String> settings, String operation, Map<String, Object> data) throws Exception {
        return connectors.stream().filter(c -> c.key().equals("sftp")).findFirst().orElseThrow().call(new Connector.Call(operation, data, settings, true, "1"));
    }

    private static String base64(String text) { return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)); }

    @Test
    void putsAndPicksUpFilesOnTheRightServerOnly() throws Exception {
        try (var box = new SftpBox(folder)) {
            var s = box.settings();
            call(s, "test", Map.of());
            for (var text : List.of("first", "second")) call(s, "put", Map.of("name", "a.txt", "content", base64(text)));
            assertThat(folder.resolve("out/a.txt")).hasContent("second");
            assertThat(folder.resolve("out/a.txt.part")).doesNotExist();
            Files.writeString(folder.resolve("in/order 1.edi"), "UNA");
            Files.writeString(folder.resolve("in/half.edi.part"), "UN");
            assertThat(call(s, "waiting", Map.of()).get("names")).isEqualTo(List.of("order 1.edi"));
            assertThat(call(s, "get", Map.of("name", "order 1.edi")).get("content")).isEqualTo(base64("UNA"));
            call(s, "done", Map.of("name", "order 1.edi"));
            assertThat(folder.resolve("in/done/order 1.edi")).exists();
            for (var bad : List.of("../x", "a/b", ".hidden", "*", "a\\b")) assertThat(refused(s, "put", Map.of("name", bad, "content", ""))).contains("name");

            // Who has not agreed on a fingerprint learns it, and one that changed stops everything.
            assertThat(refused(box.settings("fingerprint", null), "test", Map.of())).contains(box.fingerprint);
            assertThat(refused(box.settings("fingerprint", "SHA256:" + "A".repeat(43)), "test", Map.of())).contains("another fingerprint");
            assertThat(refused(box.settings("password", "wrong"), "test", Map.of())).contains("does not let us in");
            assertThat(refused(box.settings("in", "nowhere"), "test", Map.of())).contains("not on the server");
        }
    }

    private String refused(Map<String, String> settings, String operation, Map<String, Object> data) throws Exception {
        try {
            call(settings, operation, data);
        } catch (Connector.Refused e) {
            return e.getMessage();
        }
        throw new AssertionError("It was not refused");
    }

    @Test
    void isConnectedLikeAnyOtherService() throws Exception {
        try (var box = new SftpBox(folder)) {
            Files.writeString(folder.resolve("in/people.csv"), "Code,Name\n1,Ada\n");
            var owner = signUp("Files");
            owner.post("/api/connections", Map.of("connector", "sftp", "settings", box.settings("host", "sftp://x"))).is(422);
            owner.post("/api/connections", Map.of("connector", "sftp", "live", true, "settings", box.settings("list", "in/people.csv", "number", "Code"))).ok();
        }
    }
}
