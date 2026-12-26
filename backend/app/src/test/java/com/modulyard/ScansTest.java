package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Words in pictures, and details suggested from the words of a file. */
class ScansTest extends IntegrationTest {

    @Autowired JobWorker worker;

    @AfterEach
    void away() { PracticeScanner.finds = null; }

    private static byte[] picture() throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static byte[] scannedPdf() throws Exception {
        try (var file = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage();
            file.addPage(page);
            try (var content = new PDPageContentStream(file, page)) { content.drawImage(LosslessFactory.createFromImage(file, new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB)), 0, 0, 500, 700); }
            file.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void wordsInPicturesAreFoundAlsoInOldFiles() throws Exception {
        var d = new DocumentsDesk(signUp("Scans"));
        var folder = d.folder("Post", null);
        var before = d.upload(folder, "before.png", picture(), "").ok().body().get("id").asString();
        worker.runWaiting();
        assertThat(d.about(before).ok().body().get("versions").get(0).get("textState").asString()).isEqualTo("NONE");

        PracticeScanner.finds = "Lease of the harbour hall";
        d.upload(folder, "scan.pdf", scannedPdf(), "").ok();
        d.upload(folder, "real.pdf", DocumentsDesk.pdf("This one has words of its own already"), "").ok();
        d.upload(folder, "photo.png", picture(), "").ok();
        worker.runWaiting();
        assertThat(d.found("harbour hall")).containsExactlyInAnyOrder("scan", "photo");
        d.who().daily();
        worker.runWaiting();
        assertThat(d.found("harbour hall")).containsExactlyInAnyOrder("scan", "photo", "before");
    }

    @Test
    void detailsAreSuggestedAndNothingIsChanged() {
        var d = new DocumentsDesk(signUp("Suggest"));
        Fill.add(d.who(), "documents.type", Map.of("name", "Lease"));
        var id = d.add(d.folder("Post", null), "scan 1.txt", "use describe_document {\"name\":\"Lease of the hall\",\"type\":\"Lease\",\"tags\":[\"hall\"],\"expires\":\"2031-02-28\",\"about\":\"A lease\"}");
        worker.runWaiting();
        var at = "/api/m/documents/" + id + "/suggestions";
        assertThat(d.who().get(at).ok().body().get("ready").asBoolean()).isFalse();
        d.who().post("/api/connections", Map.of("connector", "fake-ai", "settings", Map.of("account", "a", "key", "k", "monthlyLimit", "5"))).ok();
        assertThat(d.who().get(at).ok().body().get("ready").asBoolean()).isTrue();
        var found = d.who().post(at).ok().body();
        assertThat(found.get("typeName").asString()).isEqualTo("Lease");
        assertThat(found.get("expiresOn").asString()).isEqualTo("2031-02-28");
        assertThat(d.values(id).get("name").asString()).isEqualTo("scan 1");
        assertThat(addMember(d.who(), "Staff").post(at).status()).isIn(403, 404);
    }
}
