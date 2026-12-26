package com.modulyard.documents.internal;

import static com.modulyard.documents.Documents.DOCUMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Makes a copy with parts of the pages covered in black. Every page of the copy is a picture, so nothing that was covered, and no notes,
 * hidden text or attachments of the file, can be found in it any more. The document itself stays as it is.
 */
@RestController
class BlackOut {

    private static final int MOST_PAGES = 100, MOST_BOXES = 500;

    /** Parts of the page as it is shown, from its top left corner. */
    record Box(int page, double x, double y, double width, double height) {
        boolean fits() { return page > 0 && x >= 0 && y >= 0 && width > 0 && height > 0 && x + width <= 1.0001 && y + height <= 1.0001; }
    }
    record Wish(List<Box> boxes) {}
    record Pages(int pages) {}
    private record Source(Contents.Stored version, UUID folder, UUID type) {}

    private final Contents contents;
    private final Records records;
    private final TransactionTemplate transaction;
    private final History history;

    BlackOut(Contents contents, Records records, TransactionTemplate transaction, History history) {
        this.contents = contents;
        this.records = records;
        this.transaction = transaction;
        this.history = history;
    }

    private byte[] pdf(Contents.Stored version) {
        var file = version.kind().equals("pdf") ? version.file() : version.preview();
        if (file == null) throw Problem.conflict("This works with PDF files, and with office files once their preview is ready.");
        try (var in = contents.open(file)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @GetMapping("/api/m/documents/versions/{version}/pages")
    Pages pages(@PathVariable UUID version) { return new Pages(SignedPages.count(pdf(transaction.execute(t -> contents.version(version))))); }

    @GetMapping("/api/m/documents/versions/{version}/pages/{page}")
    ResponseEntity<byte[]> page(@PathVariable UUID version, @PathVariable int page) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore()).body(SignedPages.picture(pdf(transaction.execute(t -> contents.version(version))), page));
    }

    @PostMapping("/api/m/documents/versions/{version}/black")
    Contents.Added black(@PathVariable UUID version, @RequestBody Wish wish) {
        Actor.current().require(DOCUMENT + ".create");
        if (wish.boxes() == null || wish.boxes().isEmpty()) throw Problem.invalid("Mark at least one part first.");
        if (wish.boxes().size() > MOST_BOXES || !wish.boxes().stream().allMatch(Box::fits)) throw Problem.invalid("A marked part lies outside its page.");
        var source = transaction.execute(t -> {
            var found = contents.version(version);
            var document = records.get(DOCUMENT, found.document());
            return new Source(found, document.link("folderId"), document.link("typeId"));
        });
        var made = cover(pdf(source.version()), wish.boxes());
        var name = source.version().fileName().replaceFirst("\\.[^.]{1,5}$", "");
        var added = contents.add(Kinds.check((name.length() > 150 ? name.substring(0, 150) : name) + " blacked out.pdf", made), new Contents.New(source.folder(), null, source.type(), null, "Copy with parts blacked out", false, null));
        transaction.executeWithoutResult(t -> history.add(DOCUMENT, source.version().document(), "a copy with parts blacked out was made"));
        return added;
    }

    static byte[] cover(byte[] pdf, List<Box> boxes) {
        try (var from = Loader.loadPDF(pdf); var to = new PDDocument()) {
            int count = from.getNumberOfPages();
            if (count > MOST_PAGES) throw Problem.conflict("This works for files of up to " + MOST_PAGES + " pages.");
            if (boxes.stream().anyMatch(b -> b.page() > count)) throw Problem.invalid("A marked part lies outside its page.");
            var renderer = new PDFRenderer(from);
            for (int i = 0; i < count; i++) {
                var box = from.getPage(i).getCropBox();
                // 150 dots an inch, less for very large pages.
                float scale = Math.min(150 / 72f, 4000 / Math.max(1, Math.max(box.getWidth(), box.getHeight())));
                var image = renderer.renderImage(i, scale, ImageType.RGB);
                var g = image.createGraphics();
                g.setColor(Color.BLACK);
                for (var b : boxes) if (b.page() == i + 1) {
                    // Rounded outwards, so no edge of a letter stays.
                    int x = (int) Math.floor(b.x() * image.getWidth()), y = (int) Math.floor(b.y() * image.getHeight());
                    g.fillRect(x, y, (int) Math.ceil((b.x() + b.width()) * image.getWidth()) - x, (int) Math.ceil((b.y() + b.height()) * image.getHeight()) - y);
                }
                g.dispose();
                var page = new PDPage(new PDRectangle(image.getWidth() / scale, image.getHeight() / scale));
                to.addPage(page);
                try (var stream = new PDPageContentStream(to, page)) {
                    stream.drawImage(JPEGFactory.createFromImage(to, image, 0.8f), 0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
                }
            }
            var out = new ByteArrayOutputStream();
            to.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw Problem.conflict("The pages of this file cannot be read, for example because it needs a password.");
        }
    }
}
