package com.modulyard;

import static com.modulyard.DocumentsDesk.*;
import static com.modulyard.Fill.add;
import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

class DocumentsTest extends IntegrationTest {

    private static final GenericContainer<?> PDF = new GenericContainer<>("gotenberg/gotenberg:9.16.0").withExposedPorts(3000).waitingFor(Wait.forHttp("/health").forPort(3000));
    private static final LocalDate TODAY = LocalDate.now();

    @Autowired JobWorker worker;
    @Autowired org.springframework.beans.factory.ObjectProvider<com.modulyard.platform.SampleData.Part> samples;

    @DynamicPropertySource
    static void pdfService(DynamicPropertyRegistry registry) {
        PDF.start();
        registry.add("modulyard.pdf-url", () -> "http://" + PDF.getHost() + ":" + PDF.getMappedPort(3000));
    }

    private static String text(HttpResponse<byte[]> answer) { return new String(answer.body(), StandardCharsets.UTF_8); }

    /** Every road to a document that a person could try. Each has to be closed at the same time. */
    private void seesNothing(DocumentsDesk desk, String folder, String document, String version, String word) {
        var who = desk.who();
        desk.record(document).is(404);
        desk.about(document).is(404);
        for (var road : List.of("/history", "/linked", "/comments", "/tasks", "/more", "/versions/1", "/follow")) assertThat(who.get("/api/records/documents.document/" + document + road).status()).as(road).isEqualTo(404);
        for (var road : List.of("/access", "/links", "/compare?from=1&to=1")) assertThat(who.get("/api/m/documents/" + document + road).status()).as(road).isEqualTo(404);
        for (var road : List.of("/file", "/preview", "/text")) assertThat(who.get("/api/m/documents/versions/" + version + road).status()).as(road).isEqualTo(404);
        who.get("/api/files/of/documents.document/" + document).is(404);
        who.get("/api/m/documents/" + document + "/shared").body();
        assertThat(who.get("/api/m/documents/" + document + "/shared").status()).isIn(403, 404);
        assertThat(who.post("/api/m/documents/" + document + "/shared", Map.of("label", "x", "endsOn", TODAY.toString())).status()).isIn(403, 404);
        assertThat(who.post("/api/records/documents.document/" + document + "/comments", Map.of("text", "x", "mentions", List.of())).status()).isEqualTo(404);
        assertThat(who.upload("/api/m/documents/" + document + "/versions", "a.txt", "x".getBytes()).status()).isIn(403, 404);
        assertThat(who.post("/api/m/documents/" + document + "/versions/1/restore").status()).isIn(403, 404);
        assertThat(who.put("/api/records/documents.document/" + document, Map.of("version", 1, "values", Map.of("name", "Taken"))).status()).isIn(403, 404);
        assertThat(who.post("/api/records/documents.document/" + document + "/archive").status()).isIn(403, 404);
        assertThat(who.delete("/api/m/documents/" + document).status()).isIn(403, 404);
        assertThat(desk.rules(document, person(who, MANAGE)).status()).isIn(403, 404);
        assertThat(who.post("/api/records/documents.document/find", Map.of("filters", List.of())).ok().body().get("total").asInt()).isZero();
        assertThat(who.post("/api/records/documents.document/groups", Map.of("query", Map.of(), "field", "folderId")).ok().body()).isEmpty();
        assertThat(who.get("/api/records/documents.document/options?search=").ok().body()).isEmpty();
        assertThat(who.post("/api/search", Map.of("text", "Secret")).ok().body()).isEmpty();
        assertThat(desk.found(word)).isEmpty();
        assertThat(desk.found("Secret")).isEmpty();
        assertThat(who.get("/api/m/documents/tags").ok().body()).isEmpty();
        assertThat(who.get("/api/m/documents/loose").ok().body()).isEmpty();
        who.get("/api/records/documents.folder/" + folder).is(404);
        assertThat(who.get("/api/m/documents/folders/" + folder + "/access").status()).isEqualTo(404);
        assertThat(who.get("/api/m/documents/folders").ok().body().findValuesAsString("id")).doesNotContain(folder);
        assertThat(desk.upload(folder, "b.txt", "x".getBytes(), "").status()).isIn(403, 404);
        var export = who.download("POST", "/api/records/documents.document/export", Map.of("format", "csv", "query", Map.of()));
        assertThat(export.statusCode() == 403 || !text(export).contains("Secret")).as("export").isTrue();
    }

    @Test
    void whoeverHasNoAccessIsStoppedOnEveryRoad() {
        var owner = new DocumentsDesk(signUp("Closed"));
        var folder = owner.folder("Secret folder", null);
        var document = owner.add(folder, "Secret plan.txt", "The word is pomegranate");
        owner.change("documents.document", document, Map.of("tags", List.of("Secret tag"))).ok();
        worker.runWaiting();
        assertThat(owner.found("pomegranate")).containsExactly("Secret plan");
        // A manager has every permission of the module, but no rule for this folder.
        for (var role : List.of("Manager", "Staff")) seesNothing(owner.as(addMember(owner.who(), role)), folder, document, owner.version(document), "pomegranate");
        seesNothing(new DocumentsDesk(signUp("Another company")), folder, document, owner.version(document), "pomegranate");
        assertThat(everything().sql("SELECT count(*) FROM documents.version WHERE document_id = ?::uuid").param(document).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void rulesArePerPersonRoleAndEveryoneAndComeDownFromFoldersAbove() {
        var owner = new DocumentsDesk(signUp("Rules"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var staff = owner.as(addMember(owner.who(), "Staff"));
        var top = owner.folder("Top", null);
        var middle = owner.folder("Middle", top);
        var deep = owner.folder("Deep", middle);
        var document = owner.add(deep, "plan.txt", "words");
        owner.folderRules(top, false, person(manager.who(), OPEN), role(owner.who().roleId("Staff"), OPEN)).ok();
        manager.record(document).ok();
        staff.record(document).ok();
        assertThat(manager.about(document).body().get("level").asInt()).isEqualTo(OPEN);
        manager.version(document, "b.txt", "x").is(403);
        manager.change("documents.document", document, Map.of("name", "New")).is(404);
        assertThat(manager.record(document).body().get("lockReason").asString()).contains("but not change it");
        manager.upload(deep, "b.txt", "x".getBytes(), "").is(403);

        // A stronger rule nearer to the document counts, and only there.
        owner.folderRules(middle, false, person(manager.who(), CHANGE)).ok();
        manager.change("documents.document", document, Map.of("name", "New")).ok();
        manager.add(deep, "b.txt", "x");
        manager.upload(top, "c.txt", "x".getBytes(), "").is(403);
        manager.folderRules(deep, false, person(manager.who(), MANAGE)).is(403);

        // Own rules only: what is above no longer counts.
        owner.folderRules(deep, true, everyone(OPEN)).ok();
        assertThat(manager.about(document).body().get("level").asInt()).isEqualTo(OPEN);
        owner.folderRules(deep, true).ok();
        manager.record(document).is(404);
        staff.record(document).is(404);
        manager.who().get("/api/records/documents.folder/" + middle).ok();

        // One document alone. Its folder stays closed, and it is listed apart.
        owner.rules(document, person(staff.who(), OPEN)).ok();
        staff.record(document).ok();
        staff.who().get("/api/records/documents.folder/" + deep).is(404);
        assertThat(staff.who().get("/api/m/documents/loose").ok().body().findValuesAsString("name")).containsExactly("New");
        assertThat(staff.values(document).get("folderId").asString()).isEqualTo(deep);
        assertThat(staff.record(document).body().get("record").get("labels").has("folderId") && !staff.record(document).body().get("record").get("labels").get("folderId").isNull()).as("name of a closed folder").isFalse();
    }

    @Test
    void aRoleWithoutThePermissionGetsNothingFromARule() {
        var owner = new DocumentsDesk(signUp("Permission"));
        var folder = owner.folder("Open to all", null);
        owner.folderRules(folder, false, everyone(MANAGE)).ok();
        var document = owner.add(folder, "a.txt", "words");
        owner.who().post("/api/roles", Map.of("name", "Nothing", "permissions", Map.of("contacts.contact.view", "ALL"))).ok();
        owner.who().post("/api/roles", Map.of("name", "Reader", "permissions", Map.of("documents.document.view", "ALL", "documents.folder.view", "ALL"))).ok();
        owner.who().post("/api/roles", Map.of("name", "Own", "permissions", Map.of("documents.document.view", "OWN", "documents.document.create", "ALL", "documents.folder.view", "ALL"))).ok();
        var nothing = owner.as(addMember(owner.who(), "Nothing"));
        nothing.record(document).is(403);
        nothing.about(document).is(403);
        for (var road : List.of("folders", "tags", "loose", "versions/" + owner.version(document) + "/file", "versions/" + owner.version(document) + "/preview", "versions/" + owner.version(document) + "/text")) nothing.who().get("/api/m/documents/" + road).is(403);
        nothing.who().post("/api/m/documents/search", Map.of("text", "words")).is(403);

        var reader = owner.as(addMember(owner.who(), "Reader"));
        reader.about(document).ok();
        reader.version(document, "a.txt", "x").is(403);
        reader.upload(folder, "b.txt", "x".getBytes(), "").is(403);
        reader.rules(document).is(403);
        reader.folderRules(folder, false).is(403);
        reader.who().post("/api/records/documents.folder", Map.of("name", "Mine")).is(403);
        reader.who().post("/api/records/documents.document/" + document + "/archive").is(403);
        reader.who().delete("/api/m/documents/" + document).is(403);
        reader.who().get("/api/m/documents/" + document + "/shared").is(403);
        reader.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", true)).is(403);
        reader.who().post("/api/m/documents/" + document + "/links", Map.of("type", "contacts.contact", "id", UUID.randomUUID())).is(403);
        reader.act(document, "review").is(403);
        reader.who().post("/api/records/documents.type", Map.of("name", "New")).is(403);
        reader.who().post("/api/records/documents.template", Map.of("name", "New")).is(403);

        // A role that sees only its own documents keeps that limit in search too.
        var own = owner.as(addMember(owner.who(), "Own"));
        own.record(document).is(404);
        assertThat(own.found("a.txt")).isEmpty();
        var mine = own.add(folder, "mine.txt", "words");
        assertThat(own.found("mine")).containsExactly("mine");
        own.about(mine).ok();
        // Staff change only their own documents, even where the rule would allow more.
        var staff = owner.as(addMember(owner.who(), "Staff"));
        staff.version(document, "a.txt", "x").is(403);
        staff.version(staff.add(folder, "theirs.txt", "x"), "theirs.txt", "y").ok();
    }

    @Test
    void aDocumentSaysWhoCanOpenItAndWhichRuleGaveAccess() {
        var owner = new DocumentsDesk(signUp("Explain"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        addMember(owner.who(), "Staff");
        owner.who().post("/api/roles", Map.of("name", "Nothing", "permissions", Map.of("contacts.contact.view", "ALL"))).ok();
        addMember(owner.who(), "Nothing");
        var top = owner.folder("Contracts", null);
        var below = owner.folder("Signed", top);
        owner.folderRules(top, false, person(manager.who(), CHANGE), role(owner.who().roleId("Nothing"), OPEN)).ok();
        var document = owner.add(below, "a.txt", "words");
        owner.rules(document, role(owner.who().roleId("Staff"), OPEN)).ok();
        var view = owner.who().get("/api/m/documents/" + document + "/access").ok().body();
        assertThat(view.get("people").toString()).contains("Owner of the company").contains("Owner of this document").contains("Owner of the folder Contracts")
                .contains("Rule for this person on the folder Contracts").contains("Rule for the role Staff on this document").doesNotContain("Nothing person");
        assertThat(view.get("people")).hasSize(3);
        assertThat(view.get("rules")).hasSize(3);

        // The explanation and the real thing agree, also when nothing is given any more.
        owner.folderRules(below, true).ok();
        var after = owner.who().get("/api/m/documents/" + document + "/access").ok().body();
        assertThat(after.get("people").toString()).doesNotContain("Manager person").contains("Staff person");
        manager.record(document).is(404);
        assertThat(owner.who().get("/api/records/documents.folder/" + top + "/history").ok().body().toString()).contains("access changed").contains("Manager person can change");
    }

    @Test
    void nobodyLocksThemselvesOutOrPutsAFolderInItself() {
        var owner = new DocumentsDesk(signUp("Tree"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var a = manager.folder("A", null);
        var b = manager.folder("B", a);
        manager.change("documents.folder", a, Map.of("parentId", b)).is(422);
        manager.change("documents.folder", a, Map.of("parentId", a)).is(422);
        manager.who().post("/api/records/documents.folder", Map.of("name", "b", "parentId", a)).is(422);
        var staff = owner.as(addMember(owner.who(), "Staff"));
        staff.who().post("/api/records/documents.folder", Map.of("name", "Sneaky", "parentId", a)).is(422);
        // Giving it away would leave the manager with nothing.
        var ownerId = owner.who().me().get("userId").asString();
        manager.change("documents.folder", a, Map.of("ownerId", ownerId)).is(422);
        var document = manager.add(b, "a.txt", "x");
        manager.change("documents.document", document, Map.of("ownerId", ownerId)).ok();
        manager.folderRules(a, false, person(manager.who(), CHANGE)).ok();
        manager.change("documents.folder", a, Map.of("ownerId", ownerId)).ok();
        manager.record(document).ok();
        // Not empty yet.
        owner.who().post("/api/records/documents.folder/" + b + "/archive").is(422);
        for (int i = 0; i < 18; i++) b = owner.folder("Level " + i, b);
        owner.who().post("/api/records/documents.folder", Map.of("name", "Too deep", "parentId", b)).is(422);
    }

    @Test
    void anApiKeyHasTheAccessOfItsRoleAndNotOfWhoeverMadeIt() throws Exception {
        var owner = new DocumentsDesk(signUp("Key"));
        var closed = owner.folder("Closed", null);
        var open = owner.folder("Open", null);
        owner.folderRules(open, false, role(owner.who().roleId("Staff"), OPEN)).ok();
        var hidden = owner.add(closed, "hidden.txt", "x");
        var shown = owner.add(open, "shown.txt", "x");
        var key = owner.who().post("/api/api-keys", Map.of("name", "Robot", "roleId", owner.who().roleId("Staff"))).ok().body().get("key").asString();
        assertThat(withKey(key, "/api/records/documents.document/" + shown).statusCode()).isEqualTo(200);
        assertThat(withKey(key, "/api/records/documents.document/" + hidden).statusCode()).isEqualTo(404);
        assertThat(withKey(key, "/api/m/documents/versions/" + owner.version(hidden) + "/file").statusCode()).isEqualTo(404);
        assertThat(withKey(key, "/api/m/documents/versions/" + owner.version(shown) + "/file").body()).isEqualTo("x");
        assertThat(withKey(key, "/api/m/documents/folders").body()).contains("Open").doesNotContain("Closed");
    }

    private HttpResponse<String> withKey(String key, String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization", "Bearer " + key).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void sampleFilesAreReadable() {
        var owner = new DocumentsDesk(signUp("Harbour Wholesale"));
        try (var ignored = com.modulyard.platform.Actor.enter(new com.modulyard.platform.Actor(UUID.fromString(owner.who().me().get("userId").asString()), owner.who().companyId(), null, true, Map.of()))) {
            dailyTransaction.executeWithoutResult(s -> samples.stream().sorted(java.util.Comparator.comparingInt(com.modulyard.platform.SampleData.Part::order)).filter(p -> p.order() == 90).forEach(p -> p.load("Harbour Wholesale")));
        }
        worker.runWaiting();
        assertThat(owner.found("three months of notice")).containsExactly("Office lease");
        assertThat(owner.found("invented licence")).containsExactly("Trade licence");
        assertThat(everything().sql("SELECT count(*) FROM documents.version WHERE company_id = ? AND (text_state IN ('WAITING', 'FAILED') OR preview_state IN ('WAITING', 'FAILED'))").param(owner.who().companyId()).query(Integer.class).single()).isZero();
        owner.who().daily();
        assertThat(told(owner)).anyMatch(t -> t.startsWith("Trade licence expires on"));
    }

    @Test
    void uploadsAreCheckedAndSentBackSafely() {
        var owner = new DocumentsDesk(signUp("Upload"));
        var folder = owner.folder("Files", null);
        owner.upload(folder, "run.exe", "MZ".getBytes(), "").is(422);
        owner.upload(folder, "noending", "x".getBytes(), "").is(422);
        owner.upload(folder, "empty.txt", new byte[0], "").is(422);
        owner.upload(folder, "fake.pdf", "<script>".getBytes(), "").is(422);
        owner.who().post("/api/records/documents.document", Map.of("name", "No file", "folderId", folder)).is(403);
        var page = owner.add(folder, "page.html", "<h1>Hello</h1><script>alert('bad')</script>");
        var picture = owner.add(folder, "drawing.svg", "<svg onload=\"alert(1)\"/>");
        for (var document : List.of(page, picture)) {
            var file = owner.who().download("GET", "/api/m/documents/versions/" + owner.version(document) + "/file", null);
            assertThat(file.headers().firstValue("Content-Type")).contains("application/octet-stream");
            assertThat(file.headers().firstValue("Content-Disposition").orElse("")).startsWith("attachment");
            assertThat(file.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
            assertThat(file.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'none'");
            owner.who().get("/api/m/documents/versions/" + owner.version(document) + "/preview").is(404);
        }
        // Dropping the same file again can add a version instead of a second document.
        assertThat(owner.upload(folder, "page.html", "<p>New</p>".getBytes(), "sameName=true").ok().body().get("id").asString()).isEqualTo(page);
        assertThat(owner.values(page).get("versionNumber").asInt()).isEqualTo(2);
        assertThat(owner.upload(folder, "page.html", "<p>New</p>".getBytes(), "").ok().body().get("id").asString()).isNotEqualTo(page);
    }

    @Test
    void versionsAreKeptComparedAndRestored() {
        var owner = new DocumentsDesk(signUp("Versions"));
        var folder = owner.folder("Files", null);
        var document = owner.add(folder, "terms.txt", "One\nTwo\nThree\nFour");
        owner.version(document, "terms.txt", "One\nTwo\n3\nFour\nFive").ok();
        worker.runWaiting();
        var compared = owner.who().get("/api/m/documents/" + document + "/compare?from=1&to=2").ok().body();
        assertThat(compared.get("lines").findValuesAsString("change")).containsExactly("SAME", "SAME", "REMOVED", "ADDED", "SAME", "ADDED");
        assertThat(compared.get("to").get("note").asString()).isEqualTo("More");
        assertThat(owner.found("Five")).containsExactly("terms");
        owner.who().post("/api/m/documents/" + document + "/versions/2/restore").is(422);
        owner.who().post("/api/m/documents/" + document + "/versions/9/restore").is(404);
        owner.who().post("/api/m/documents/" + document + "/versions/1/restore").ok();
        var versions = owner.about(document).ok().body().get("versions");
        assertThat(versions.findValuesAsString("number")).containsExactly("3", "2", "1");
        assertThat(text(owner.who().download("GET", "/api/m/documents/versions/" + versions.get(0).get("id").asString() + "/file", null))).isEqualTo("One\nTwo\nThree\nFour");
        assertThat(text(owner.who().download("GET", "/api/m/documents/versions/" + versions.get(1).get("id").asString() + "/file", null))).endsWith("Five");
        // Search looks at the newest version only.
        assertThat(owner.found("Five")).isEmpty();
        assertThat(owner.found("Three")).containsExactly("terms");
        assertThat(owner.who().get("/api/records/documents.document/" + document + "/history").ok().body().toString()).contains("version 2 added").contains("version 1 restored");
        owner.who().post("/api/records/documents.document/" + document + "/comments", Map.of("text", "Looks good", "mentions", List.of())).ok();
        assertThat(everything().sql("SELECT has_column_privilege('modulyard_app', 'documents.version', 'sha256', 'UPDATE')").query(Boolean.class).single()).isFalse();
    }

    @Test
    void textIsFoundInsideEveryKindOfFile() throws Exception {
        var owner = new DocumentsDesk(signUp("Text"));
        var folder = owner.folder("Files", null);
        owner.add(folder, "a.txt", "apricot in plain text");
        owner.add(folder, "b.csv", "Fruit,Price\napricot,3");
        owner.add(folder, "c.md", "# apricot");
        owner.add(folder, "d.html", "<p>apricot</p><script>var hidden = 'walnut'</script>");
        owner.upload(folder, "e.pdf", pdf("apricot on paper"), "").ok();
        owner.upload(folder, "f.docx", docx(words("apricot &amp; plum"), ""), "").ok();
        owner.upload(folder, "g.xlsx", zip("xl/sharedStrings.xml", "<sst><si><t>apricot</t></si></sst>"), "").ok();
        owner.upload(folder, "h.pptx", zip("ppt/slides/slide1.xml", "<p:sld xmlns:p=\"p\" xmlns:a=\"a\"><a:p><a:r><a:t>apri</a:t></a:r><a:r><a:t>cot</a:t></a:r></a:p></p:sld>"), "").ok();
        worker.runWaiting();
        assertThat(owner.found("APRICOT")).containsExactly("a", "b", "c", "d", "e", "f", "g", "h");
        assertThat(owner.found("walnut")).isEmpty();
        assertThat(owner.found("100%")).isEmpty();
        assertThat(owner.who().post("/api/m/documents/search", Map.of("text", "plum")).ok().body().get(0).get("snippet").asString()).isEqualTo("apricot & plum");
        owner.who().post("/api/m/documents/search", Map.of("text", "a")).is(422);

        owner.change("documents.document", owner.who().post("/api/m/documents/search", Map.of("text", "plum")).body().get(0).get("id").asString(), Map.of("tags", List.of("Orchard"))).ok();
        assertThat(owner.found("orchard")).containsExactly("f");
        assertThat(owner.who().post("/api/m/documents/search", Map.of("tag", "Orchard")).ok().body().findValuesAsString("name")).containsExactly("f");
    }

    @Test
    void filesBuiltToDoHarmAreGivenUpOn() throws Exception {
        var owner = new DocumentsDesk(signUp("Harm"));
        var folder = owner.folder("Files", null);
        var outside = owner.upload(folder, "entity.docx", docx("<!DOCTYPE w [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" + words("&x;"), ""), "").ok().body().get("id").asString();
        var huge = owner.upload(folder, "bomb.xlsx", zip("xl/media/picture.png", " ".repeat(210_000_000)), "").ok().body().get("id").asString();
        var spaces = owner.upload(folder, "spaces.docx", docx(words("begin" + " ".repeat(20_000_000) + "end"), ""), "").ok().body().get("id").asString();
        var broken = owner.upload(folder, "broken.pdf", "%PDF-1.7 nothing here".getBytes(), "").ok().body().get("id").asString();
        var fetching = owner.upload(folder, "fetch.docx", docx(words("fine"), "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"http://example.test/a.png\" TargetMode=\"External\"/>"), "").ok().body().get("id").asString();
        worker.runWaiting();
        for (var document : List.of(outside, huge, broken)) assertThat(owner.about(document).body().get("versions").get(0).get("textState").asString()).isEqualTo("FAILED");
        // Only the first part of a very long text is kept, and quickly.
        assertThat(owner.about(spaces).body().get("versions").get(0).get("textState").asString()).isEqualTo("READY");
        assertThat(owner.found("begin")).containsExactly("spaces");
        assertThat(owner.about(fetching).body().get("versions").get(0).get("previewState").asString()).isEqualTo("FAILED");
        assertThat(owner.about(fetching).body().get("versions").get(0).get("textState").asString()).isEqualTo("READY");
    }

    @Test
    void officeFilesAndPicturesHaveAPreview() throws Exception {
        var owner = new DocumentsDesk(signUp("Preview"));
        var folder = owner.folder("Files", null);
        var office = owner.upload(folder, "a.docx", docx(words("Hello preview"), ""), "").ok().body().get("id").asString();
        owner.who().get("/api/m/documents/versions/" + owner.version(office) + "/preview").is(404);
        worker.runWaiting();
        assertThat(owner.about(office).body().get("versions").get(0).get("previewState").asString()).isEqualTo("READY");
        var preview = owner.who().download("GET", "/api/m/documents/versions/" + owner.version(office) + "/preview", null);
        assertThat(preview.headers().firstValue("Content-Type")).contains("application/pdf");
        assertThat(text(preview)).startsWith("%PDF-");
        var paper = owner.upload(folder, "b.pdf", pdf("Hello"), "").ok().body().get("id").asString();
        assertThat(owner.who().download("GET", "/api/m/documents/versions/" + owner.version(paper) + "/preview", null).headers().firstValue("Content-Disposition").orElse("")).startsWith("inline");
    }

    @Test
    void sharedLinksStopAtExpiryWhenStoppedAndWhenAccessIsRemoved() {
        var owner = new DocumentsDesk(signUp("Share"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var folder = owner.folder("Files", null);
        owner.folderRules(folder, false, person(manager.who(), CHANGE)).ok();
        var document = owner.add(folder, "Offer.txt", "Our offer");
        var outside = new Browser();
        owner.who().post("/api/m/documents/" + document + "/shared", Map.of("label", "x", "endsOn", TODAY.minusDays(2).toString())).is(422);
        owner.who().post("/api/m/documents/" + document + "/shared", Map.of("label", "x", "endsOn", TODAY.plusYears(2).toString())).is(422);

        var link = manager.share(document, TODAY.plusDays(5).toString(), null);
        assertThat(outside.post(link).ok().body().get("fileName").asString()).isEqualTo("Offer.txt");
        assertThat(text(outside.download("POST", link + "/file", Map.of()))).isEqualTo("Our offer");
        outside.post(link.substring(0, link.length() - 1) + (link.endsWith("A") ? "B" : "A")).is(404);
        outside.post("/api/open/documents/nonsense").is(404);
        assertThat(everything().sql("SELECT count(*) FROM documents.shared_link WHERE token_hash = convert_to(?, 'UTF8')").param(link).query(Integer.class).single()).isZero();
        var id = owner.who().get("/api/m/documents/" + document + "/shared").ok().body().get(0).get("id").asString();
        assertThat(owner.who().get("/api/m/documents/shared/" + id + "/visits").ok().body().findValuesAsString("what")).containsExactly("DOWNLOADED", "OPENED");

        // The person who made it loses the folder. The link follows, and says so in the list.
        owner.folderRules(folder, false).ok();
        outside.post(link).is(404);
        outside.post(link + "/file").is(404);
        assertThat(owner.who().get("/api/m/documents/" + document + "/shared").ok().body().get(0).get("works").asBoolean()).isFalse();
        owner.folderRules(folder, false, person(manager.who(), CHANGE)).ok();
        outside.post(link).ok();
        // The person is no longer active.
        everything().sql("UPDATE platform.membership SET active = false WHERE user_id = ?::uuid").param(manager.who().me().get("userId").asString()).update();
        outside.post(link).is(404);

        var second = owner.share(document, TODAY.plusDays(5).toString(), null);
        outside.post(second).ok();
        owner.who().post("/api/records/documents.document/" + document + "/archive").ok();
        outside.post(second).is(404);
        owner.who().post("/api/records/documents.document/" + document + "/restore").ok();
        outside.post(second).ok();
        everything().sql("UPDATE platform.company SET modules_off = '{documents}' WHERE id = ?").param(owner.who().companyId()).update();
        outside.post(second).is(404);
        everything().sql("UPDATE platform.company SET modules_off = '{}' WHERE id = ?").param(owner.who().companyId()).update();
        everything().sql("UPDATE documents.shared_link SET ends_at = now() - interval '1 second' WHERE document_id = ?::uuid").param(document).update();
        outside.post(second).is(404);
        outside.post(second + "/file").is(404);

        var third = owner.share(document, TODAY.plusDays(5).toString(), null);
        owner.who().post("/api/m/documents/shared/" + owner.who().get("/api/m/documents/" + document + "/shared").body().get(0).get("id").asString() + "/stop").ok();
        outside.post(third).is(404);
    }

    @Test
    void aLinkCanHaveAPasswordThatCannotBeGuessedForever() {
        var owner = new DocumentsDesk(signUp("Password"));
        var document = owner.add(owner.folder("Files", null), "Offer.txt", "Our offer");
        owner.who().post("/api/m/documents/" + document + "/shared", Map.of("label", "x", "endsOn", TODAY.plusDays(2).toString(), "password", "short")).is(422);
        var link = owner.share(document, TODAY.plusDays(2).toString(), "made up phrase");
        var outside = new Browser();
        var asked = outside.post(link).ok().body();
        assertThat(asked.get("needsPassword").asBoolean()).isTrue();
        assertThat(asked.toString()).doesNotContain("Offer");
        outside.post(link + "/file").is(422);
        outside.post(link, Map.of("password", "made up phrase")).ok();
        assertThat(text(outside.download("POST", link + "/file", Map.of("password", "made up phrase")))).isEqualTo("Our offer");
        assertThat(everything().sql("SELECT password_hash FROM documents.shared_link WHERE document_id = ?::uuid").param(document).query(String.class).single()).doesNotContain("made up phrase");
        for (int i = 0; i < 9; i++) outside.post(link, Map.of("password", "wrong " + i)).is(422);
        outside.post(link, Map.of("password", "wrong again")).is(429);
        // Then the right one has to wait as well.
        outside.post(link, Map.of("password", "made up phrase")).is(429);
        var id = owner.who().get("/api/m/documents/" + document + "/shared").body().get(0).get("id").asString();
        assertThat(owner.who().get("/api/m/documents/shared/" + id + "/visits").ok().body().findValuesAsString("what")).contains("WRONG_PASSWORD", "OPENED", "DOWNLOADED");
    }

    @Test
    void documentsAreTiedToRecordsWithoutGivingAccess() {
        var owner = new DocumentsDesk(signUp("Links"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        owner.who().post("/api/roles", Map.of("name", "Papers only", "permissions", Map.of("documents.document.view", "ALL", "documents.folder.view", "ALL"))).ok();
        var papers = owner.as(addMember(owner.who(), "Papers only"));
        var contact = add(owner.who(), "contacts.contact", Map.of("name", "Ada Example", "kind", "PERSON"));
        var folder = owner.folder("Files", null);
        var document = owner.add(folder, "Contract.txt", "x");
        owner.who().post("/api/m/documents/" + document + "/links", Map.of("type", "contacts.contact", "id", contact)).ok();
        owner.who().post("/api/m/documents/" + document + "/links", Map.of("type", "contacts.contact", "id", contact)).ok();
        owner.who().post("/api/m/documents/" + document + "/links", Map.of("type", "contacts.contact", "id", UUID.randomUUID())).is(404);
        owner.who().post("/api/m/documents/" + document + "/links", Map.of("type", "platform.user", "id", contact)).is(422);
        var links = owner.who().get("/api/m/documents/" + document + "/links").ok().body();
        assertThat(links).hasSize(1);
        assertThat(links.get(0).get("name").asString()).isEqualTo("Ada Example");

        // The manager may see the contact but not the folder. The other may see the document but no contacts.
        assertThat(manager.who().get("/api/m/documents/of/contacts.contact/" + contact).ok().body()).isEmpty();
        owner.folderRules(folder, false, person(papers.who(), OPEN)).ok();
        assertThat(papers.who().get("/api/m/documents/" + document + "/links").ok().body()).isEmpty();
        papers.who().get("/api/m/documents/of/contacts.contact/" + contact).is(403);
        assertThat(papers.who().get("/api/records/documents.document/" + document + "/history").ok().body().toString()).doesNotContain("Ada Example");
        assertThat(owner.who().get("/api/m/documents/of/contacts.contact/" + contact).ok().body().findValuesAsString("name")).containsExactly("Contract");
        owner.who().delete("/api/m/documents/" + document + "/links/" + links.get(0).get("id").asString()).ok();
        assertThat(owner.who().get("/api/m/documents/of/contacts.contact/" + contact).ok().body()).isEmpty();
    }

    @Test
    void ownersAreRemindedOnceBeforeAndOnceAfterTheEnd() {
        var owner = new DocumentsDesk(signUp("Expiry"));
        var folder = owner.folder("Files", null);
        var type = add(owner.who(), "documents.type", Map.of("name", "Licence", "remindDays", 10));
        owner.who().post("/api/records/documents.type", Map.of("name", "Wrong", "remindDays", 1000)).is(422);
        var soon = owner.add(folder, "Soon.txt", "x");
        var later = owner.add(folder, "Later.txt", "x");
        var past = owner.add(folder, "Past.txt", "x");
        var gone = owner.add(folder, "Gone.txt", "x");
        owner.change("documents.document", soon, Map.of("typeId", type, "expiresOn", TODAY.plusDays(9).toString())).ok();
        owner.change("documents.document", later, Map.of("typeId", type, "expiresOn", TODAY.plusDays(20).toString())).ok();
        owner.change("documents.document", past, Map.of("expiresOn", TODAY.minusDays(3).toString())).ok();
        owner.change("documents.document", gone, Map.of("expiresOn", TODAY.toString())).ok();
        owner.who().post("/api/records/documents.document/" + gone + "/archive").ok();
        owner.who().daily();
        owner.who().daily();
        assertThat(told(owner)).hasSize(2).anyMatch(t -> t.startsWith("Soon expires on")).anyMatch(t -> t.startsWith("Past expired on"));
        // Its own number of days is stronger than that of the type. A new date is told about again.
        owner.change("documents.document", later, Map.of("remindDays", 25)).ok();
        owner.change("documents.document", soon, Map.of("expiresOn", TODAY.plusDays(8).toString())).ok();
        owner.who().daily();
        assertThat(told(owner)).hasSize(4);
    }

    private List<String> told(DocumentsDesk desk) {
        return everything().sql("SELECT text FROM platform.notification WHERE company_id = ? AND record_type = 'documents.document'").param(desk.who().companyId()).query(String.class).list();
    }

    @Test
    void templatesAreFilledAndKeptAsPdf() {
        var owner = new DocumentsDesk(signUp("Templates"));
        var folder = owner.folder("Letters", null);
        owner.who().post("/api/records/documents.template", Map.of("name", "Bad", "title", "x", "text", "Hello {{nobody}}")).is(422);
        owner.who().post("/api/records/documents.template", Map.of("name", "Bad", "title", "x", "text", "Hello {{record.name")).is(422);
        var contact = add(owner.who(), "contacts.contact", Map.of("name", "Ada <b>Example</b>", "kind", "PERSON", "email", "ada@example.test"));
        var template = add(owner.who(), "documents.template", Map.of("name", "Welcome", "title", "Welcome {{record.name}}", "text", "# Dear {{ record.name }}\n\n- {{record.email}}\n\nFrom **{{company.name}}**"));
        Map<String, Object> wish = Map.of("template", template, "record", Map.of("type", "contacts.contact", "id", contact), "folder", folder);
        var filled = owner.who().post("/api/m/documents/templates/fill", wish).ok().body();
        assertThat(filled.get("title").asString()).isEqualTo("Welcome Ada <b>Example</b>");
        assertThat(filled.get("text").asString()).contains("- ada@example.test").contains("From **Templates**");
        assertThat(owner.who().get("/api/m/documents/templates/gaps?type=contacts.contact").ok().body().findValuesAsString("key")).contains("record.email", "today");
        var made = owner.who().post("/api/m/documents/templates/make", wish).ok().body().get("id").asString();
        assertThat(owner.values(made).get("kind").asString()).isEqualTo("pdf");
        worker.runWaiting();
        // Letters of the name are text on the paper, not part of the page.
        var text = owner.who().get("/api/m/documents/versions/" + owner.version(made) + "/text").ok().body().get("text").asString();
        assertThat(text).contains("Dear Ada <b>Example</b>").contains("ada@example.test").contains("From Templates");
        assertThat(owner.who().get("/api/m/documents/of/contacts.contact/" + contact).ok().body()).hasSize(1);

        // Without a record there is nothing to fill in, and a gap is never left on paper.
        assertThat(owner.who().post("/api/m/documents/templates/fill", Map.of("template", template)).ok().body().get("unknown")).hasSize(2);
        owner.who().post("/api/m/documents/templates/make", Map.of("template", template, "folder", folder)).is(422);
        // A person who may not see the contact cannot read it through a template.
        owner.who().post("/api/roles", Map.of("name", "Writer", "permissions", Map.of("documents.document.view", "ALL", "documents.document.create", "ALL", "documents.folder.view", "ALL", "documents.template.view", "ALL"))).ok();
        var writer = owner.as(addMember(owner.who(), "Writer"));
        writer.who().post("/api/m/documents/templates/fill", wish).is(403);
        writer.who().post("/api/m/documents/templates/make", wish).is(404);
    }

    @Test
    void linesOfARecordBecomeATable() {
        var owner = new DocumentsDesk(signUp("Lines"));
        var folder = owner.folder("Letters", null);
        var member = owner.who().me().get("userId").asString();
        var rule = add(owner.who(), "crm.assign_rule", Map.of("name", "South", "how", "TURN", "people", List.of(Map.of("personId", member))));
        var template = add(owner.who(), "documents.template", Map.of("name", "People", "title", "People", "text", "These people:\n{{record.people}}\nEnd"));
        var made = owner.who().post("/api/m/documents/templates/make", Map.of("template", template, "record", Map.of("type", "crm.assign_rule", "id", rule), "folder", folder)).ok().body().get("id").asString();
        worker.runWaiting();
        assertThat(owner.who().get("/api/m/documents/versions/" + owner.version(made) + "/text").ok().body().get("text").asString()).contains("Person").contains(owner.who().me().get("name").asString()).doesNotContain("|");
    }

    @Test
    void withoutARuleSomebodyElseWithThePermissionDecides() {
        var owner = new DocumentsDesk(signUp("Review"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var staff = owner.as(addMember(owner.who(), "Staff"));
        var folder = owner.folder("Files", null);
        owner.folderRules(folder, false, everyone(CHANGE)).ok();
        var document = manager.add(folder, "Policy.txt", "x");
        manager.act(document, "review").ok();
        assertThat(told(owner)).contains("Waits for review: Policy");
        manager.version(document, "Policy.txt", "y").is(409);
        manager.change("documents.document", document, Map.of("name", "Other")).is(422);
        manager.who().post("/api/records/documents.document/" + document + "/archive").is(409);
        assertThat(manager.about(document).body().get("mayDecide").asBoolean()).isFalse();
        manager.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", true)).is(403);
        staff.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", true)).is(403);
        assertThat(owner.about(document).body().get("mayDecide").asBoolean()).isTrue();
        owner.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", false)).is(422);
        owner.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", false, "note", "Add a date")).ok();
        assertThat(manager.values(document).get("state").asString()).isEqualTo("CHANGES");
        manager.version(document, "Policy.txt", "y").ok();
        manager.act(document, "review").ok();
        manager.act(document, "takeBack").ok();
        manager.act(document, "review").ok();
        owner.who().post("/api/m/documents/" + document + "/decide", Map.of("approved", true)).ok();
        assertThat(manager.values(document).get("state").asString()).isEqualTo("APPROVED");
        // Somebody who may only open the document can still be the one who decides.
        var reader = owner.as(addMember(owner.who(), "Manager"));
        var other = owner.folder("Read only", null);
        owner.folderRules(other, false, person(reader.who(), OPEN)).ok();
        var second = owner.add(other, "Rules.txt", "x");
        owner.act(second, "review").ok();
        reader.who().post("/api/m/documents/" + second + "/decide", Map.of("approved", true)).ok();
        assertThat(owner.values(second).get("state").asString()).isEqualTo("APPROVED");
        // A new file was not looked at yet.
        manager.version(document, "Policy.txt", "z").ok();
        assertThat(manager.values(document).get("state").asString()).isEqualTo("DRAFT");
    }

    @Test
    void approvalRulesAskPeopleWhoCanOpenItOnlyWhileTheyAreAsked() {
        var owner = new DocumentsDesk(signUp("Approval"));
        var approver = owner.as(addMember(owner.who(), "Manager"));
        var folder = owner.folder("Files", null);
        var document = owner.add(folder, "Budget.txt", "x");
        add(owner.who(), "organisation.approval_rule", Map.of("name", "All papers", "appliesTo", "documents.document", "approverId", approver.who().me().get("userId").asString()));
        approver.record(document).is(404);
        owner.act(document, "review").ok();
        approver.record(document).ok();
        assertThat(owner.who().get("/api/m/documents/" + document + "/access").ok().body().get("people").toString()).contains("Was asked to approve this document");
        assertThat(owner.about(document).body().get("mayDecide").asBoolean()).isFalse();
        var question = everything().sql("SELECT id::text FROM platform.approval WHERE record_id = ?::uuid AND state = 'WAITING'").param(document).query(String.class).single();
        approver.who().post("/api/approvals/" + question, Map.of("approve", true)).ok();
        assertThat(owner.values(document).get("state").asString()).isEqualTo("APPROVED");
        approver.record(document).is(404);
    }

    @Test
    void theRecycleBinGivesBackAndDeletesForGood() {
        var owner = new DocumentsDesk(signUp("Bin"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var folder = owner.folder("Files", null);
        owner.folderRules(folder, false, person(manager.who(), CHANGE)).ok();
        var document = owner.add(folder, "Old.txt", "findable");
        worker.runWaiting();
        owner.share(document, TODAY.plusDays(1).toString(), null);
        owner.who().post("/api/m/documents/" + document + "/links", Map.of("type", "contacts.contact", "id", add(owner.who(), "contacts.contact", Map.of("name", "Ada", "kind", "PERSON")))).ok();
        owner.rules(document, everyone(OPEN)).ok();
        owner.who().delete("/api/m/documents/" + document).is(409);
        manager.who().post("/api/records/documents.document/" + document + "/archive").ok();
        assertThat(owner.found("findable")).isEmpty();
        assertThat(owner.who().post("/api/records/documents.document/find", Map.of("archived", true)).ok().body().get("total").asInt()).isEqualTo(1);
        owner.version(document, "Old.txt", "x").is(409);

        // The folder can go too, and has to come back first.
        owner.who().post("/api/records/documents.folder/" + folder + "/archive").ok();
        owner.who().post("/api/records/documents.document/" + document + "/restore").is(422);
        owner.who().post("/api/records/documents.folder/" + folder + "/restore").ok();
        owner.who().post("/api/records/documents.document/" + document + "/restore").ok();
        assertThat(owner.found("findable")).containsExactly("Old");

        owner.who().post("/api/records/documents.document/" + document + "/archive").ok();
        manager.who().delete("/api/m/documents/" + document).is(403);
        var file = everything().sql("SELECT file_id FROM documents.version WHERE document_id = ?::uuid").param(document).query(UUID.class).single();
        owner.who().delete("/api/m/documents/" + document).ok();
        owner.record(document).is(404);
        for (var table : List.of("version", "shared_link", "record_link", "access_rule")) assertThat(everything().sql("SELECT count(*) FROM documents." + table + " WHERE document_id = ?::uuid").param(document).query(Integer.class).single()).as(table).isZero();
        worker.runWaiting();
        assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE kind = 'documents_remove' AND payload::text LIKE ? AND status <> 'done'").param("%" + file + "%").query(Integer.class).single()).isZero();
        assertThat(everything().sql("SELECT count(*) FROM platform.record_history WHERE record_id = ?::uuid AND action = 'deleted for good'").param(document).query(Integer.class).single()).isEqualTo(1);
        owner.who().delete("/api/m/documents/folders/" + folder).is(409);
        owner.who().post("/api/records/documents.folder/" + folder + "/archive").ok();
        owner.who().delete("/api/m/documents/folders/" + folder).ok();
    }

    @Test
    void peopleOutsideSendFilesThatWereAskedFor() {
        var owner = new DocumentsDesk(signUp("Asking for files"));
        var manager = owner.as(addMember(owner.who(), "Manager"));
        var folder = owner.folder("Inbox", null);
        owner.folderRules(folder, false, person(manager.who(), CHANGE)).ok();
        var road = "/api/m/documents/folders/" + folder + "/requests";
        manager.who().post(road, Map.of("label", "Papers", "most", 0, "endsOn", TODAY.toString())).is(422);
        manager.who().post(road, Map.of("label", "Papers", "most", 2, "endsOn", TODAY.minusDays(2).toString())).is(422);
        var url = manager.who().post(road, Map.of("label", "Papers for your loan", "message", "Both sides, please.", "most", 2, "endsOn", TODAY.plusDays(3).toString())).ok().body().get("url").asString();
        var link = "/api/open/files/" + url.substring(url.lastIndexOf('/') + 1);
        var outside = new Browser();
        var asked = outside.get(link).ok().body();
        assertThat(asked.get("label").asString()).isEqualTo("Papers for your loan");
        assertThat(asked.get("left").asInt()).isEqualTo(2);
        assertThat(asked.toString()).doesNotContain("Inbox");
        outside.upload(link + "?name=", "id.txt", "one".getBytes()).is(422);
        outside.upload(link + "?name=Lena", "run.exe", "MZ".getBytes()).is(422);
        outside.upload(link + "?name=Lena", "id.txt", "one".getBytes()).ok();
        var sent = owner.found("id").stream().toList();
        assertThat(sent).contains("id");
        assertThat(manager.who().get("/api/notifications").ok().body().toString()).contains("Lena sent id.txt");
        assertThat(owner.who().get(road).ok().body().get(0).get("received").asInt()).isEqualTo(1);

        // Without the folder of the person who asked, the link ends too.
        owner.folderRules(folder, false).ok();
        outside.get(link).is(404);
        outside.upload(link + "?name=Lena", "two.txt", "two".getBytes()).is(404);
        owner.folderRules(folder, false, person(manager.who(), CHANGE)).ok();
        outside.upload(link + "?name=Lena", "two.txt", "two".getBytes()).ok();
        outside.upload(link + "?name=Lena", "three.txt", "three".getBytes()).is(409);
        manager.who().post("/api/m/documents/requests/" + owner.who().get(road).ok().body().get(0).get("id").asString() + "/stop").ok();
        outside.get(link).is(404);
        new DocumentsDesk(signUp("Other files")).who().get(road).is(404);
    }

    @Test
    void documentsAreKeptAsLongAsTheirTypeSaysAndAHoldStopsEverything() {
        var owner = new DocumentsDesk(signUp("Keeping"));
        var staff = addMember(owner.who(), "Staff");
        var folder = owner.folder("Files", null);
        owner.who().post("/api/records/documents.type", Map.of("name", "Wrong", "keepMonths", 0)).is(422);
        var type = Fill.add(owner.who(), "documents.type", Map.of("name", "Tax papers", "keepMonths", 12, "afterKeeping", "BIN"));
        var paper = owner.add(folder, "tax.txt", "Tax");
        owner.change("documents.document", paper, Map.of("typeId", type)).ok();
        var road = "/api/m/documents/" + paper;
        owner.who().post("/api/records/documents.document/" + paper + "/archive").ok();
        owner.who().delete(road).is(409);
        owner.who().post("/api/records/documents.document/" + paper + "/restore").ok();

        staff.put(road + "/hold", Map.of("reason", "x")).is(403);
        owner.who().put(road + "/hold", Map.of("reason", "Court case 12")).ok();
        owner.who().post("/api/records/documents.document/" + paper + "/archive").is(409);
        assertThat(owner.who().get(road + "/keeping").ok().body().get("heldBecause").asString()).isEqualTo("Court case 12");

        // Long after its time the hold still keeps it. Without the hold the next morning moves it to the bin.
        everything().sql("UPDATE documents.document SET created_at = now() - interval '2 years' WHERE id = ?::uuid").param(paper).update();
        owner.who().daily();
        assertThat(owner.record(paper).ok().body().get("record").get("archived").asBoolean()).isFalse();
        owner.who().put(road + "/hold", Map.of()).ok();
        owner.who().put(road + "/hold", Map.of()).is(409);
        owner.who().daily();
        assertThat(owner.record(paper).ok().body().get("record").get("archived").asBoolean()).isTrue();
        owner.who().delete(road).ok();
    }

    @Test
    void theWikiIsATreeThatSomeoneLooksAfter() {
        var owner = signUp("Wiki");
        var top = owner.post("/api/documents/wiki", Map.of("name", "Shop")).ok().body().get("id").asString();
        var below = owner.post("/api/documents/wiki", Map.of("name", "Opening", "parentId", top)).ok().body().get("id").asString();
        var branch = Fill.add(owner, "organisation.branch", Map.of("name", "North"));
        var about = owner.post("/api/documents/wiki", Map.of("name", "The north branch", "aboutType", "organisation.branch", "aboutId", branch)).ok().body().get("id").asString();
        assertThat(owner.get("/api/documents/wiki").ok().body().size()).isEqualTo(3);
        var found = owner.get("/api/documents/wiki?aboutType=organisation.branch&aboutId=" + branch).ok().body();
        assertThat(found.size()).isEqualTo(1);
        assertThat(found.get(0).get("id").asString()).isEqualTo(about);
        // No page can be below itself, and none is lost with the one above it.
        var path = "/api/records/documents.page/";
        owner.put(path + top, Map.of("version", 1, "values", Map.of("parentId", below))).is(422);
        owner.post(path + top + "/archive").is(409);
        owner.put(path + below, Map.of("version", 1, "values", Map.of("checkMonths", 3, "text", "# Morning\n- Lights on"))).ok();
        everything().sql("UPDATE documents.page SET check_on = current_date - 5 WHERE id = ?::uuid").param(below).update();
        assertThat(java.util.stream.StreamSupport.stream(owner.get("/api/documents/wiki").ok().body().spliterator(), false).filter(p -> p.get("old").asBoolean()).count()).isEqualTo(1);
        owner.post(path + below + "/actions/checked").ok();
        assertThat(owner.get("/api/documents/wiki").ok().body().toString()).doesNotContain("true");
        owner.post(path + top + "/actions/checked").is(409);
        // Everybody in the company reads it, and nobody else.
        var staff = addMember(owner, "Staff");
        assertThat(staff.get("/api/documents/wiki").ok().body().size()).isEqualTo(3);
        staff.put(path + top, Map.of("version", 1, "values", Map.of("name", "Mine"))).is(404);
        var stranger = signUp("Other");
        assertThat(stranger.get("/api/documents/wiki").ok().body().size()).isZero();
        stranger.get("/api/documents/wiki?aboutType=organisation.branch&aboutId=" + branch).is(404);
        stranger.post("/api/documents/wiki", Map.of("name", "Spy", "parentId", top)).is(422);
    }

    @Test
    void aClauseIsWrittenOnceAndUsedInManyTemplates() {
        var owner = signUp("Clauses");
        var clause = add(owner, "documents.clause", Map.of("name", "Late payment", "key", "late_payment", "text", "Pay {{company.name}} within **30 days**."));
        owner.post("/api/records/documents.clause", Map.of("name", "Twice", "key", "late_payment", "text", "x")).is(422);
        owner.post("/api/records/documents.clause", Map.of("name", "Nested", "key", "nested", "text", "{{clause.late_payment}}")).is(422);
        owner.post("/api/records/documents.template", Map.of("name", "Bad", "title", "x", "text", "{{clause.nobody}}")).is(422);
        var template = add(owner, "documents.template", Map.of("name", "Contract", "title", "Contract", "text", "First. {{ clause.late_payment }}"));
        assertThat(owner.post("/api/m/documents/templates/fill", Map.of("template", template)).ok().body().get("text").asString()).isEqualTo("First. Pay Clauses within **30 days**.");
        assertThat(owner.post("/api/records/documents.clause/" + clause + "/archive").is(409).body().toString()).contains("Contract");
        owner.put("/api/records/documents.clause/" + clause, Map.of("version", 1, "values", Map.of("key", "other"))).is(422);
    }

    @Test
    void severalPeopleSignOneVersionInOrder() {
        var owner = signUp("Signers");
        var desk = new DocumentsDesk(owner);
        var document = desk.add(desk.folder("Deals", null), "deal.txt", "We agree");
        String ann = newEmail(), ben = newEmail();
        var values = new java.util.HashMap<String, Object>(Map.of("name", "The deal", "documentId", document, "endsOn", java.time.LocalDate.now().plusDays(20).toString(), "inOrder", true, "signers", List.of(Map.of("name", "Ann", "email", ann), Map.of("name", "Ben", "email", ben))));
        var signing = Fill.add(owner, "documents.signing", values);
        owner.post("/api/records/documents.signing/" + signing + "/actions/send").ok();
        java.util.function.Function<String, List<String>> addresses = to -> everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id").param(to).query(String.class).list().stream().map(t -> "/api/open/sign/" + t.replaceAll("(?s).*/open/sign/([A-Za-z0-9_-]+).*", "$1")).toList();
        assertThat(addresses.apply(ben)).isEmpty();
        // A newer version of the document changes nothing for them.
        desk.version(document, "deal.txt", "We agree to something else").ok();
        var outside = new Browser();
        var first = addresses.apply(ann).getFirst();
        assertThat(new String(outside.download("GET", first + "/file", null).body())).isEqualTo("We agree");
        outside.post(first + "/sign", Map.of("name", "Ann Example", "agree", false)).is(422);
        outside.post(first + "/sign", Map.of("name", "Ann Example", "agree", true)).ok();
        outside.post(first + "/sign", Map.of("name", "Ann Example", "agree", true)).is(409);
        var second = addresses.apply(ben).getFirst();
        everything().sql("UPDATE documents.signer SET asked_at = now() - interval '4 days' WHERE email = ?").param(ben).update();
        owner.daily();
        owner.daily();
        assertThat(addresses.apply(ben)).hasSize(2);
        // An older email works as well as the newest one.
        outside.get(second).ok();
        outside.post(addresses.apply(ben).getLast() + "/sign", Map.of("name", "Ben Example", "agree", true)).ok();
        assertThat(owner.get("/api/records/documents.signing/" + signing).ok().body().get("record").get("values").get("state").asString()).isEqualTo("SIGNED");
        assertThat(outside.get(addresses.apply(ann).getLast()).ok().body().get("request").asString()).isEqualTo("SIGNED");
        owner.post("/api/records/documents.document/" + document + "/archive").ok();
        owner.delete("/api/m/documents/" + document).is(409);
        // One refusal ends it for everybody.
        values.put("inOrder", false);
        owner.post("/api/records/documents.document/" + document + "/restore").ok();
        var other = Fill.add(owner, "documents.signing", values);
        owner.post("/api/records/documents.signing/" + other + "/actions/send").ok();
        outside.post(addresses.apply(ann).getLast() + "/decline", Map.of("reason", "")).is(422);
        outside.post(addresses.apply(ann).getLast() + "/decline", Map.of("reason", "Too late for me")).ok();
        outside.get(addresses.apply(ben).getLast()).is(404);
        assertThat(owner.get("/api/m/documents/signings/" + other).ok().body().get("people").get(0).get("reason").asString()).isEqualTo("Too late for me");
    }

    @Test
    void aSharedLinkCanMarkTheFileAndLimitDownloads() throws Exception {
        var owner = new DocumentsDesk(signUp("Marked"));
        var folder = owner.folder("Plans", null);
        var made = owner.upload(folder, "Plan.pdf", DocumentsDesk.pdf("Secret plan"), "").ok().body().get("id").asString();
        var plain = owner.add(folder, "Notes.txt", "Notes");
        var road = "/api/m/documents/" + plain + "/shared";
        owner.who().post(road, Map.of("label", "x", "endsOn", TODAY.toString(), "marked", true)).is(422);
        owner.who().post(road, Map.of("label", "x", "endsOn", TODAY.toString(), "mostDownloads", 0)).is(422);
        java.util.function.Function<Map<String, Object>, String> share = wish -> "/api/open/documents/" + owner.who().post("/api/m/documents/" + made + "/shared", wish).ok().body().get("url").asString().replaceAll(".*/open/document/", "");
        var outside = new Browser();

        var once = share.apply(Map.of("label", "Zoë of Example Ltd", "endsOn", TODAY.toString(), "marked", true, "mostDownloads", 1));
        assertThat(outside.post(once).ok().body().get("mayDownload").asBoolean()).isTrue();
        try (var file = org.apache.pdfbox.Loader.loadPDF(outside.download("POST", once + "/file", Map.of()).body())) {
            var stripper = new org.apache.pdfbox.text.PDFTextStripper();
            assertThat(stripper.getText(file).replaceAll("\\s", "")).contains("Secretplan", "ForZoëofExampleLtd");
        }
        assertThat(outside.post(once).ok().body().get("mayDownload").asBoolean()).isFalse();
        outside.post(once + "/file", Map.of()).is(409);
        var row = owner.who().get("/api/m/documents/" + made + "/shared").ok().body().get(0);
        assertThat(row.get("downloads").asInt()).isEqualTo(1);

        var look = share.apply(Map.of("label", "Only look", "endsOn", TODAY.toString(), "mostDownloads", 0));
        outside.post(look + "/file", Map.of()).is(409);
        assertThat(outside.download("POST", look + "/file", Map.of("preview", true)).body()).isNotEmpty();

        // A small picture, too.
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(300, 200, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        var picture = owner.upload(folder, "Room.png", out.toByteArray(), "").ok().body().get("id").asString();
        var marked = outside.download("POST", "/api/open/documents/" + owner.who().post("/api/m/documents/" + picture + "/shared", Map.of("label", "Ada", "endsOn", TODAY.toString(), "marked", true)).ok().body().get("url").asString().replaceAll(".*/open/document/", "") + "/file", Map.of()).body();
        assertThat(marked).isNotEqualTo(out.toByteArray());
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(marked)).getWidth()).isEqualTo(300);
    }

    @Test
    void signaturesAreDrawnOnThePagesAndTheCopyCanBeChecked() throws Exception {
        var owner = signUp("Sealed");
        var desk = new DocumentsDesk(owner);
        var document = desk.upload(desk.folder("Deals", null), "Deal.pdf", DocumentsDesk.pdf("We agree"), "").ok().body().get("id").asString();
        String ann = newEmail(), ben = newEmail();
        var signing = Fill.add(owner, "documents.signing", Map.of("name", "The deal", "documentId", document, "endsOn", java.time.LocalDate.now().plusDays(20).toString(), "signers",
                List.of(Map.of("name", "Ann", "email", ann, "code", "4711"), Map.of("name", "Ben", "email", ben))));
        var road = "/api/m/documents/signings/" + signing;
        assertThat(owner.get(road + "/fields").ok().body().get("pages").asInt()).isEqualTo(1);
        assertThat(owner.download("GET", road + "/pages/1", null).body()).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        var box = Map.<String, Object>of("email", ann, "kind", "SIGNATURE", "needed", true, "page", 1, "x", 0.1, "y", 0.5, "width", 0.3, "height", 0.06);
        var title = Map.<String, Object>of("email", ann, "kind", "TEXT", "label", "Job title", "needed", true, "page", 1, "x", 0.1, "y", 0.6, "width", 0.3, "height", 0.03);
        var far = new java.util.HashMap<>(box);
        far.put("x", 0.9);
        owner.put(road + "/fields", Map.of("fields", List.of(far))).is(422);
        var stranger = new java.util.HashMap<>(box);
        stranger.put("email", "nobody@example.com");
        owner.put(road + "/fields", Map.of("fields", List.of(stranger))).is(422);
        owner.put(road + "/fields", Map.of("fields", List.of(box, title))).ok();
        owner.post("/api/records/documents.signing/" + signing + "/actions/send").ok();
        owner.put(road + "/fields", Map.of("fields", List.of())).is(409);
        java.util.function.Function<String, String> address = to -> "/api/open/sign/" + everything().sql("SELECT payload->>'text' FROM platform.job WHERE payload->>'to' = ? ORDER BY id DESC LIMIT 1").param(to).query(String.class).single().replaceAll("(?s).*/open/sign/([\\w-]+).*", "$1");

        // Without the code there is only the title.
        var outside = new Browser();
        var closed = address.apply(ann);
        assertThat(outside.get(closed).ok().body().get("locked").asBoolean()).isTrue();
        outside.get(closed + "/file").is(403);
        outside.post(closed + "/sign", Map.of("name", "Ann Example", "agree", true)).is(403);
        outside.post(closed + "/code", Map.of("code", "1234")).is(422);
        assertThat(everything().sql("SELECT tries FROM documents.signer WHERE email = ?").param(ann).query(Integer.class).single()).isEqualTo(1);
        var opened = "/api/open/sign/" + outside.post(closed + "/code", Map.of("code", "4711")).ok().body().get("token").asString();
        var asks = outside.get(opened).ok().body().get("asks");
        assertThat(asks).hasSize(2);
        assertThat(outside.download("GET", opened + "/pages/1", null).statusCode()).isEqualTo(200);
        outside.post(opened + "/sign", Map.of("name", "Ann Example", "agree", true)).is(422);
        var drawing = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(300, 100, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", drawing);
        var answers = Map.of(asks.get(1).get("id").asString(), "Director of tests");
        outside.post(opened + "/sign", Map.of("name", "Ann Example", "agree", true, "answers", answers, "drawing", "nonsense")).is(422);
        outside.post(opened + "/sign", Map.of("name", "Ann Example", "agree", true, "answers", answers, "drawing", java.util.Base64.getEncoder().encodeToString(drawing.toByteArray()))).ok();
        owner.get(road + "/sealed").is(409);
        outside.post(address.apply(ben) + "/sign", Map.of("name", "Ben Example", "agree", true)).ok();
        worker.runWaiting();

        assertThat(outside.get(opened).ok().body().get("sealed").asBoolean()).isTrue();
        var copy = outside.download("GET", opened + "/sealed", null).body();
        assertThat(copy).isEqualTo(owner.download("GET", road + "/sealed", null).body());
        String text;
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(copy)) {
            assertThat(pdf.getNumberOfPages()).isGreaterThan(1);
            text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
        }
        assertThat(text).contains("We agree", "Director of tests", "Ann Example", "Ben Example");
        var check = everything().sql("SELECT sealed_check FROM documents.signing WHERE id = ?::uuid").param(signing).query(String.class).single();
        var proof = outside.get("/api/open/signed/" + check).ok().body();
        assertThat(proof.get("sealed").asString()).isEqualTo(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(copy)));
        assertThat(proof.get("people")).hasSize(2);
        assertThat(proof.toString()).doesNotContain(ann);
        outside.get("/api/open/signed/" + check.substring(0, check.length() - 2) + "AA").is(404);
    }

    @Test
    void blackedOutTextIsGoneFromTheCopy() throws Exception {
        var desk = new DocumentsDesk(signUp("Black"));
        var made = desk.upload(desk.folder("Files", null), "Salary.pdf", DocumentsDesk.pdf("Hidden number 4711"), "").ok().body().get("id").asString();
        var road = "/api/m/documents/versions/" + desk.version(made);
        assertThat(desk.who().get(road + "/pages").ok().body().get("pages").asInt()).isEqualTo(1);
        desk.who().post(road + "/black", Map.of("boxes", List.of())).is(422);
        desk.who().post(road + "/black", Map.of("boxes", List.of(Map.of("page", 2, "x", 0, "y", 0, "width", 0.5, "height", 0.5)))).is(422);
        var copy = desk.who().post(road + "/black", Map.of("boxes", List.of(Map.of("page", 1, "x", 0, "y", 0, "width", 1, "height", 0.5)))).ok().body().get("id").asString();
        var bytes = desk.who().download("GET", "/api/m/documents/versions/" + desk.version(copy) + "/file", null).body();
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(pdf).strip()).isEmpty();
            var picture = new org.apache.pdfbox.rendering.PDFRenderer(pdf).renderImage(0);
            assertThat(picture.getRGB(picture.getWidth() / 2, picture.getHeight() / 4) & 0xffffff).isLessThan(0x202020);
            assertThat(picture.getRGB(picture.getWidth() / 2, picture.getHeight() * 3 / 4) & 0xff).isGreaterThan(200);
        }
        signUp("Other").post(road + "/black", Map.of("boxes", List.of(Map.of("page", 1, "x", 0, "y", 0, "width", 1, "height", 0.5)))).is(404);
    }
}
