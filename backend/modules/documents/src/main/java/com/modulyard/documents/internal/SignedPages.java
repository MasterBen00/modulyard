package com.modulyard.documents.internal;

import com.modulyard.platform.Problem;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;

/** Draws names, dates and signatures onto the pages of a PDF, and shows its pages as pictures. */
final class SignedPages {

    private static final int DRAWING_BYTES = 400_000, DRAWING_SIDE = 4000;

    private SignedPages() {}

    /** @param text what to write, or null; @param drawing a PNG, or null; @param tick a cross instead of text */
    record Mark(int page, double x, double y, double width, double height, String text, byte[] drawing, boolean tick, boolean slanted) {}

    static int count(byte[] pdf) {
        try (var document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException | RuntimeException e) {
            throw Problem.conflict("The pages of this file cannot be shown, for example because it needs a password.");
        }
    }

    static byte[] picture(byte[] pdf, int page) {
        try (var document = Loader.loadPDF(pdf)) {
            if (page < 1 || page > document.getNumberOfPages()) throw Problem.notFound();
            var box = document.getPage(page - 1).getCropBox();
            // About 1,200 dots for the longer side, however large the page is.
            float scale = Math.min(3, 1200 / Math.max(1, Math.max(box.getWidth(), box.getHeight())));
            var out = new ByteArrayOutputStream();
            ImageIO.write(new PDFRenderer(document).renderImage(page - 1, scale), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw Problem.conflict("This page cannot be shown.");
        }
    }

    /** Takes only small PNG pictures, because it comes from somebody without an account. */
    static byte[] drawing(String base64) {
        if (base64 == null || base64.isBlank()) return null;
        try {
            if (base64.length() > DRAWING_BYTES * 4 / 3 + 4) throw new IOException("too large");
            var bytes = java.util.Base64.getDecoder().decode(base64);
            try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var reader = ImageIO.getImageReadersByFormatName("png").next();
                try {
                    reader.setInput(input);
                    if (reader.getWidth(0) > DRAWING_SIDE || reader.getHeight(0) > DRAWING_SIDE) throw new IOException("too large");
                    reader.read(0);
                } finally {
                    reader.dispose();
                }
            }
            return bytes;
        } catch (IOException | RuntimeException e) {
            throw Problem.invalidField("drawing", "This drawing cannot be read. Clear it and draw again.");
        }
    }

    static byte[] fromPicture(byte[] picture, String name) throws IOException {
        try (var document = new PDDocument()) {
            var image = PDImageXObject.createFromByteArray(document, picture, name);
            var page = new PDPage(image.getWidth() > image.getHeight() ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4);
            document.addPage(page);
            var box = page.getMediaBox();
            float scale = Math.min((box.getWidth() - 40) / image.getWidth(), (box.getHeight() - 40) / image.getHeight()), width = image.getWidth() * scale, height = image.getHeight() * scale;
            try (var stream = new PDPageContentStream(document, page)) {
                stream.drawImage(image, (box.getWidth() - width) / 2, (box.getHeight() - height) / 2, width, height);
            }
            return bytes(document);
        }
    }

    static byte[] mark(byte[] pdf, List<Mark> marks) throws IOException {
        try (var document = Loader.loadPDF(pdf)) {
            for (var m : marks) {
                if (m.page() > document.getNumberOfPages()) continue;
                var page = document.getPage(m.page() - 1);
                var box = page.getCropBox();
                int turn = Math.floorMod(page.getRotation(), 360);
                boolean lying = turn == 90 || turn == 270;
                float shownWidth = lying ? box.getHeight() : box.getWidth(), shownHeight = lying ? box.getWidth() : box.getHeight();
                float left = (float) m.x() * shownWidth, bottom = (float) (m.y() + m.height()) * shownHeight, width = (float) m.width() * shownWidth, height = (float) m.height() * shownHeight;
                // From the page as people see it to the page as it is stored.
                float x = box.getLowerLeftX() + switch (turn) { case 90 -> bottom; case 180 -> box.getWidth() - left; case 270 -> box.getWidth() - bottom; default -> left; };
                float y = box.getLowerLeftY() + switch (turn) { case 90 -> left; case 180 -> bottom; case 270 -> box.getHeight() - left; default -> box.getHeight() - bottom; };
                double angle = Math.toRadians(turn);
                try (var stream = new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
                    stream.transform(new Matrix((float) Math.cos(angle), (float) Math.sin(angle), (float) -Math.sin(angle), (float) Math.cos(angle), x, y));
                    draw(document, stream, m, width, height);
                }
            }
            return bytes(document);
        }
    }

    private static void draw(PDDocument document, PDPageContentStream stream, Mark m, float width, float height) throws IOException {
        if (m.drawing() != null) {
            var image = LosslessFactory.createFromImage(document, clear(ImageIO.read(new ByteArrayInputStream(m.drawing()))));
            float scale = Math.min(width / image.getWidth(), height / image.getHeight());
            stream.drawImage(image, 0, 0, image.getWidth() * scale, image.getHeight() * scale);
        } else if (m.tick()) {
            float side = Math.min(width, height) * 0.8f, gap = Math.min(width, height) * 0.1f;
            stream.setLineWidth(1.5f);
            stream.moveTo(gap, gap);
            stream.lineTo(gap + side, gap + side);
            stream.moveTo(gap, gap + side);
            stream.lineTo(gap + side, gap);
            stream.stroke();
        } else if (m.text() != null && !m.text().isBlank()) {
            var font = new PDType1Font(m.slanted() ? FontName.TIMES_ITALIC : FontName.HELVETICA);
            var shown = Watermark.known(font, m.text());
            float size = Math.max(4, Math.min(Math.min(height * 0.75f, m.slanted() ? 26 : 12), width / Math.max(0.1f, font.getStringWidth(shown) / 1000)));
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(0, (height - size) / 2 + size * 0.2f);
            stream.showText(shown);
            stream.endText();
        }
    }

    /** The paper around the pen strokes must not cover what is printed below. */
    private static BufferedImage clear(BufferedImage from) {
        var to = new BufferedImage(from.getWidth(), from.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < from.getHeight(); y++) for (int x = 0; x < from.getWidth(); x++) {
            int c = from.getRGB(x, y), light = ((c >> 16 & 255) + (c >> 8 & 255) + (c & 255)) / 3, seen = (255 - light) * (c >>> 24) / 255;
            to.setRGB(x, y, seen << 24 | 0x101010);
        }
        return to;
    }

    static byte[] together(byte[] first, byte[] second) throws IOException {
        try (var all = Loader.loadPDF(first); var more = Loader.loadPDF(second)) {
            new PDFMergerUtility().appendDocument(all, more);
            return bytes(all);
        }
    }

    private static byte[] bytes(PDDocument document) throws IOException {
        var out = new ByteArrayOutputStream();
        document.save(out);
        return out.toByteArray();
    }
}
