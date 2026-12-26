package com.modulyard;

import java.io.ByteArrayOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/** A PDF with one long line of text. */
final class LongPdf {

    private LongPdf() {}

    static byte[] of(String line) throws Exception {
        try (var file = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(8000, 200));
            file.addPage(page);
            try (var text = new PDPageContentStream(file, page)) {
                text.beginText();
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                text.newLineAtOffset(20, 100);
                text.showText(line);
                text.endText();
            }
            file.save(out);
            return out.toByteArray();
        }
    }
}
