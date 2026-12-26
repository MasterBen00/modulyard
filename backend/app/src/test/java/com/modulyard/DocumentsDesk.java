package com.modulyard;

import com.modulyard.IntegrationTest.Answer;
import com.modulyard.IntegrationTest.Browser;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import tools.jackson.databind.JsonNode;

/** Short ways to do what people do with documents. */
record DocumentsDesk(Browser who) {

    static final int OPEN = 1, CHANGE = 2, MANAGE = 3;

    DocumentsDesk as(Browser other) { return new DocumentsDesk(other); }

    String folder(String name, String parent) {
        var values = new HashMap<String, Object>(Map.of("name", name));
        if (parent != null) values.put("parentId", parent);
        return Fill.add(who, "documents.folder", values);
    }

    static Map<String, Object> person(Browser person, int level) { return Map.of("personId", person.me().get("userId").asString(), "level", level); }
    static Map<String, Object> role(String role, int level) { return Map.of("roleId", role, "level", level); }
    static Map<String, Object> everyone(int level) { return Map.of("everyone", true, "level", level); }

    @SafeVarargs
    final Answer folderRules(String folder, boolean ownOnly, Map<String, Object>... rules) {
        return who.put("/api/m/documents/folders/" + folder + "/access", Map.of("ownRulesOnly", ownOnly, "rules", List.of(rules)));
    }

    @SafeVarargs
    final Answer rules(String document, Map<String, Object>... rules) {
        return who.put("/api/m/documents/" + document + "/access", Map.of("ownRulesOnly", false, "rules", List.of(rules)));
    }

    Answer upload(String folder, String name, byte[] content, String more) { return who.upload("/api/m/documents/folders/" + folder + "/files?" + more, name, content); }
    String add(String folder, String name, String text) { return upload(folder, name, text.getBytes(StandardCharsets.UTF_8), "").ok().body().get("id").asString(); }
    Answer version(String document, String name, String text) { return who.upload("/api/m/documents/" + document + "/versions?note=" + "More", name, text.getBytes(StandardCharsets.UTF_8)); }

    Answer record(String document) { return who.get("/api/records/documents.document/" + document); }
    JsonNode values(String document) { return record(document).ok().body().get("record").get("values"); }
    Answer about(String document) { return who.get("/api/m/documents/" + document); }
    String version(String document) { return about(document).ok().body().get("versions").get(0).get("id").asString(); }

    Answer change(String type, String id, Map<String, Object> values) {
        return who.put("/api/records/" + type + "/" + id, Map.of("version", who.get("/api/records/" + type + "/" + id).ok().body().get("record").get("version").asInt(), "values", values));
    }

    List<String> found(String text) { return who.post("/api/m/documents/search", Map.of("text", text)).ok().body().findValuesAsString("name"); }
    Answer act(String document, String action) { return who.post("/api/records/documents.document/" + document + "/actions/" + action); }

    /** @return the address people outside call */
    String share(String document, String until, String password) {
        var wish = new HashMap<String, Object>(Map.of("label", "Ada Example", "endsOn", until));
        if (password != null) wish.put("password", password);
        return "/api/open/documents/" + who.post("/api/m/documents/" + document + "/shared", wish).ok().body().get("url").asString().replaceAll("^http://web.test/open/document/", "");
    }

    static byte[] pdf(String... lines) throws Exception {
        try (var file = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage();
            file.addPage(page);
            try (var text = new PDPageContentStream(file, page)) {
                text.beginText();
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                text.setLeading(20);
                text.newLineAtOffset(50, 700);
                for (var line : lines) { text.showText(line); text.newLine(); }
                text.endText();
            }
            file.save(out);
            return out.toByteArray();
        }
    }

    static byte[] zip(String... namesAndParts) throws Exception {
        try (var out = new ByteArrayOutputStream(); var zip = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndParts.length; i += 2) {
                zip.putNextEntry(new ZipEntry(namesAndParts[i]));
                zip.write(namesAndParts[i + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        }
    }

    static byte[] docx(String body, String more) throws Exception {
        return zip("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>",
                "_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" + more + "</Relationships>",
                "word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + body);
    }

    static String words(String text) {
        return "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:body></w:document>";
    }
}
