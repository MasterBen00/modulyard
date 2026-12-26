package com.modulyard.platform;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/** The words of a paper that came as a PDF or as a picture. Pages that are only a picture go through text recognition. */
@Component
public class PaperText {

    private static final int LETTERS_OF_A_PAGE = 20;

    private final ScannedText scanner;

    PaperText(ScannedText scanner) { this.scanner = scanner; }

    /** Reads a file that a person waits for, so only its first pages. */
    public String read(byte[] file, int mostPages) {
        try {
            if (file.length > 4 && file[0] == '%' && file[1] == 'P' && file[2] == 'D' && file[3] == 'F') return pdf(file, mostPages);
            if (!scanner.ready()) throw Problem.conflict("Text recognition is not installed on this server, so only PDF files with text can be read.");
            return scanner.read(file).replace("\u0000", "").strip();
        } catch (IOException | RuntimeException e) {
            if (e instanceof Problem p) throw p;
            throw Problem.invalidField("file", "This file could not be read. Choose a PDF, a JPEG or a PNG.");
        }
    }

    private String pdf(byte[] file, int mostPages) throws IOException {
        try (var pdf = Loader.loadPDF(file)) {
            var stripper = new PDFTextStripper();
            // Keeps the columns of a table in their row.
            stripper.setSortByPosition(true);
            stripper.setEndPage(mostPages);
            var text = stripper.getText(pdf);
            if (scanner.ready()) text += "\n" + scans(pdf, mostPages, 60 * 1_000_000_000L);
            return text.replace("\u0000", "").strip();
        }
    }

    public static boolean hasScans(byte[] pdf, int mostPages) {
        try (var file = Loader.loadPDF(pdf)) {
            return !scannedPages(file, mostPages).isEmpty();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Only the words of pages that are a picture. Stops when the time is over and keeps what it has. */
    public String scans(byte[] pdf, int mostPages, long nanos) throws IOException {
        try (var file = Loader.loadPDF(pdf)) {
            return scans(file, mostPages, nanos);
        } catch (RuntimeException e) {
            throw new IOException("This file could not be read: " + e.getClass().getSimpleName());
        }
    }

    private String scans(PDDocument file, int mostPages, long nanos) throws IOException {
        long until = System.nanoTime() + nanos;
        var all = new StringBuilder();
        var renderer = new PDFRenderer(file);
        for (int i : scannedPages(file, mostPages)) {
            if (System.nanoTime() > until) break;
            var box = file.getPage(i).getCropBox();
            float scale = Math.min(250 / 72f, 4000 / Math.max(1, Math.max(box.getWidth(), box.getHeight())));
            all.append(scanner.read(renderer.renderImage(i, scale, ImageType.GRAY))).append("\n\n");
        }
        return all.toString();
    }

    /** Pages with next to no text that show a picture. */
    private static List<Integer> scannedPages(PDDocument file, int mostPages) throws IOException {
        var found = new ArrayList<Integer>();
        var stripper = new PDFTextStripper();
        for (int i = 0; i < Math.min(file.getNumberOfPages(), mostPages); i++) {
            var parts = file.getPage(i).getResources();
            if (parts == null || !parts.getXObjectNames().iterator().hasNext()) continue;
            stripper.setStartPage(i + 1);
            stripper.setEndPage(i + 1);
            if (stripper.getText(file).strip().length() < LETTERS_OF_A_PAGE) found.add(i);
        }
        return found;
    }
}
