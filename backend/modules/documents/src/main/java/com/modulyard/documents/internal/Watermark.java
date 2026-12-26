package com.modulyard.documents.internal;

import com.modulyard.platform.Problem;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;

/** Writes who a copy is for across every page. It shows where a copy came from, and does not stop anybody from copying. */
final class Watermark {

    /** Pictures larger than this need too much memory to draw on. */
    private static final long MOST_PIXELS = 40_000_000;
    static final Set<String> PICTURES = Set.of("png", "jpg", "jpeg");

    private Watermark() {}

    static boolean can(String kind) { return kind.equals("pdf") || PICTURES.contains(kind) || Kinds.NEW_OFFICE.contains(kind); }

    /** @param kind pdf, or one of the pictures */
    static byte[] on(InputStream content, String kind, String text) {
        try (content) {
            var bytes = content.readAllBytes();
            return kind.equals("pdf") ? pdf(bytes, text) : picture(bytes, kind, text);
        } catch (IOException | RuntimeException e) {
            // Such as a PDF that is closed with a password. Without the mark it is not given out.
            if (e instanceof Problem p) throw p;
            throw Problem.conflict("This file cannot be marked, so it cannot be shown here. Ask the person who sent the link.");
        }
    }

    private static byte[] pdf(byte[] bytes, String text) throws IOException {
        try (var document = Loader.loadPDF(bytes)) {
            var font = new PDType1Font(FontName.HELVETICA_BOLD);
            var shown = known(font, text);
            var light = new PDExtendedGraphicsState();
            light.setNonStrokingAlphaConstant(0.18f);
            for (var page : document.getPages()) {
                var box = page.getCropBox();
                float width = box.getWidth(), height = box.getHeight();
                double angle = Math.atan2(height, width) + Math.toRadians(page.getRotation());
                float size = Math.clamp((float) (Math.hypot(width, height) * 0.7 / (font.getStringWidth(shown) / 1000)), 8, 60);
                float length = font.getStringWidth(shown) / 1000 * size;
                try (var stream = new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
                    stream.setGraphicsStateParameters(light);
                    stream.setNonStrokingColor(Color.DARK_GRAY);
                    stream.beginText();
                    stream.setFont(font, size);
                    stream.setTextMatrix(new Matrix((float) Math.cos(angle), (float) Math.sin(angle), (float) -Math.sin(angle), (float) Math.cos(angle),
                            box.getLowerLeftX() + width / 2 - (float) Math.cos(angle) * length / 2, box.getLowerLeftY() + height / 2 - (float) Math.sin(angle) * length / 2));
                    stream.showText(shown);
                    stream.endText();
                }
            }
            var out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** The built-in letters of PDF files know only Western scripts. */
    static String known(PDType1Font font, String text) {
        var shown = new StringBuilder();
        text.codePoints().forEach(c -> {
            var letter = Character.toString(c);
            try {
                font.encode(letter);
                shown.append(letter);
            } catch (IOException | IllegalArgumentException e) {
                shown.append('?');
            }
        });
        return shown.toString();
    }

    private static byte[] picture(byte[] bytes, String kind, String text) throws IOException {
        try (var input = ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("unknown picture");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MOST_PIXELS) throw new IOException("too large");
                var from = reader.read(0);
                boolean png = kind.equals("png");
                var image = new BufferedImage(from.getWidth(), from.getHeight(), png ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                var g = image.createGraphics();
                g.drawImage(from, 0, 0, null);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 100));
                double size = Math.max(10, Math.hypot(image.getWidth(), image.getHeight()) * 0.7 * 100 / g.getFontMetrics().stringWidth(text));
                g.setFont(g.getFont().deriveFont((float) Math.min(size, image.getHeight() / 6.0 + 10)));
                g.rotate(-Math.atan2(image.getHeight(), image.getWidth()), image.getWidth() / 2.0, image.getHeight() / 2.0);
                float x = (image.getWidth() - g.getFontMetrics().stringWidth(text)) / 2f, y = image.getHeight() / 2f;
                // Dark and light together can be read on any picture.
                g.setColor(Color.BLACK);
                g.drawString(text, x + 2, y + 2);
                g.setColor(Color.WHITE);
                g.drawString(text, x, y);
                g.dispose();
                var out = new ByteArrayOutputStream();
                if (!ImageIO.write(image, png ? "png" : "jpg", out)) throw new IOException("cannot be written");
                return out.toByteArray();
            } finally {
                reader.dispose();
            }
        }
    }
}
