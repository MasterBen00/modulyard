package com.modulyard;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class DocumentsFill implements Fill {

    @Override
    public void fill(IntegrationTest.Browser owner) {
        var desk = new DocumentsDesk(owner);
        Fill.add(owner, "documents.type", Map.of("name", "Contract"));
        Fill.add(owner, "documents.clause", Map.of("name", "Late payment", "key", "late", "text", "Pay in time."));
        Fill.add(owner, "documents.template", Map.of("name", "Letter", "title", "Hello", "text", "Hello {{me.name}}"));
        var folder = desk.folder("Papers", null);
        desk.folderRules(folder, false, DocumentsDesk.everyone(DocumentsDesk.OPEN)).ok();
        var document = desk.add(folder, "a.txt", "text");
        desk.change("documents.document", document, Map.of("expiresOn", LocalDate.now().toString())).ok();
        owner.post("/api/m/documents/" + document + "/links", Map.of("type", "organisation.branch", "id", Fill.add(owner, "organisation.branch", Map.of("name", "Paper office")))).ok();
        owner.post("/api/m/documents/folders/" + folder + "/requests", Map.of("label", "Your papers", "most", 3, "endsOn", LocalDate.now().plusDays(2).toString())).ok();
        owner.post(desk.share(document, LocalDate.now().plusDays(2).toString(), null), Map.of()).ok();
        Fill.add(owner, "documents.contract", Map.of("name", "Office rent", "party", "Landlord", "startsOn", "2026-01-01", "duties", List.of(Map.of("what", "Paint the walls", "whose", "US"))));
        owner.post("/api/records/documents.policy/" + Fill.add(owner, "documents.policy", Map.of("name", "Keep the door shut", "text", "Always.")) + "/actions/publish").ok();
        Fill.add(owner, "documents.page", Map.of("name", "How we open the shop"));
        var signing = Fill.add(owner, "documents.signing", Map.of("name", "Office rent", "documentId", document, "endsOn", LocalDate.now().plusDays(9).toString(), "signers", List.of(Map.of("name", "Ann", "email", "ann-signs@example.test"))));
        try {
            var paper = desk.upload(folder, "a.pdf", DocumentsDesk.pdf("Sign here"), "").ok().body().get("id").asString();
            var draft = Fill.add(owner, "documents.signing", Map.of("name", "Later", "documentId", paper, "endsOn", LocalDate.now().plusDays(9).toString(), "signers", List.of(Map.of("name", "Ann", "email", "ann-signs@example.test"))));
            try (var server = new MailServer("fill" + System.nanoTime() + "@example.com")) { owner.post("/api/mailboxes", server.settings("documents")).ok(); }
            owner.post("/api/m/documents/folders/" + folder + "/mail").ok();
            owner.put("/api/m/documents/signings/" + draft + "/fields", Map.of("fields", List.of(Map.of("email", "ann-signs@example.test", "kind", "DATE", "needed", true, "page", 1, "x", 0.1, "y", 0.1, "width", 0.2, "height", 0.05)))).ok();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        owner.post("/api/records/documents.signing/" + signing + "/actions/send").ok();
        owner.daily();
    }
}
