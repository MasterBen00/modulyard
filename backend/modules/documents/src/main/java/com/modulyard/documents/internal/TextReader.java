package com.modulyard.documents.internal;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.web.util.HtmlUtils;

/** Takes the text out of files from people we do not know. Everything has a limit: size after unpacking, number of parts, letters and time. */
final class TextReader {

    static final int MOST_LETTERS = 500_000;
    private static final long MOST_UNPACKED = 200_000_000;
    private static final int MOST_PARTS = 5_000;
    private static final int MOST_PAGES = 2_000;
    private static final int MOST_PLAIN = 5_000_000;
    private static final XMLInputFactory XML = XMLInputFactory.newDefaultFactory();

    static {
        // No outside parts and no abbreviations that unfold into something huge.
        XML.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XML.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
    }

    /** This file is broken, or built to be a burden. Trying again does not help. */
    static final class Unreadable extends IOException {
        Unreadable(String message) { super(message); }
    }

    /** Collects text until there is enough or time is up. */
    private static final class Page extends Writer {
        private static final class Full extends IOException {}
        final StringBuilder text = new StringBuilder();
        final long until;

        Page(long millis) { this.until = System.nanoTime() + millis * 1_000_000; }

        void checkTime() throws IOException { if (System.nanoTime() > until) throw new Unreadable("Reading this file takes too long."); }

        void put(CharSequence more) throws IOException {
            checkTime();
            text.append(more, 0, Math.min(more.length(), MOST_LETTERS - text.length()));
            if (text.length() >= MOST_LETTERS) throw new Full();
        }

        @Override public void write(char[] letters, int from, int length) throws IOException { put(new String(letters, from, length)); }
        @Override public void flush() {}
        @Override public void close() {}
    }

    private TextReader() {}

    static String read(String kind, byte[] content, long millis) throws IOException {
        var page = new Page(millis);
        try {
            if (kind.equals("pdf")) pdf(content, page);
            else if (Kinds.NEW_OFFICE.contains(kind)) office(kind, content, page);
            else page.put(kind.startsWith("htm") ? withoutTags(plain(content)) : plain(content));
        } catch (Page.Full enough) {
            // The first part is kept.
        } catch (StackOverflowError | OutOfMemoryError | RuntimeException e) {
            throw new Unreadable("This file could not be read: " + e.getClass().getSimpleName());
        }
        return tidy(page.text);
    }

    /** No spaces before the end of a line, no more than one empty line, and no zero letters, which the database does not take. Goes through once. */
    private static String tidy(CharSequence text) {
        var out = new StringBuilder();
        int empty = 0;
        for (var line : text.toString().replace("\u0000", "").lines().toList()) {
            var kept = line.stripTrailing();
            empty = kept.isEmpty() ? empty + 1 : 0;
            if (empty < 2) out.append(kept).append('\n');
        }
        return out.toString().strip();
    }

    static String plain(byte[] content) {
        int length = Math.min(content.length, MOST_PLAIN);
        if (length > 1 && (content[0] & 0xff) == 0xff && (content[1] & 0xff) == 0xfe) return new String(content, 2, length - 2, StandardCharsets.UTF_16LE);
        if (length > 1 && (content[0] & 0xff) == 0xfe && (content[1] & 0xff) == 0xff) return new String(content, 2, length - 2, StandardCharsets.UTF_16BE);
        // Cutting a long file may cut a letter in half, so only whole files are checked strictly.
        if (length < content.length) return new String(content, 0, length, StandardCharsets.UTF_8);
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(content, 0, length)).toString();
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            return new String(content, 0, length, Charset.forName("windows-1252"));
        }
    }

    /** Goes through once from start to end, so no file can make it slow. */
    static String withoutTags(String html) {
        var out = new StringBuilder();
        var small = html.toLowerCase(Locale.ROOT);
        // Some letters change length in small letters. Then the places would no longer match.
        if (small.length() != html.length()) small = html;
        int at = 0;
        while (at < html.length()) {
            int open = html.indexOf('<', at);
            if (open < 0) { out.append(html, at, html.length()); break; }
            out.append(html, at, open);
            String hidden = small.startsWith("<script", open) ? "</script" : small.startsWith("<style", open) ? "</style" : small.startsWith("<!--", open) ? "-->" : null;
            int from = open;
            if (hidden != null && (from = small.indexOf(hidden, open)) < 0) break;
            int close = html.indexOf('>', from);
            if (close < 0) break;
            out.append(small.startsWith("<p", open) || small.startsWith("<br", open) || small.startsWith("<li", open) || small.startsWith("<tr", open) || small.startsWith("<h", open) || small.startsWith("<div", open) ? '\n' : ' ');
            at = close + 1;
        }
        return HtmlUtils.htmlUnescape(out.toString());
    }

    // Office files are zip files with XML inside

    private interface Part { void read(String name, InputStream content) throws IOException, XMLStreamException; }

    private static void parts(byte[] zip, Predicate<String> wanted, Part work, Page page) throws IOException {
        long[] unpacked = {0};
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            int parts = 0;
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (++parts > MOST_PARTS) throw new Unreadable("This file has too many parts.");
                var counted = new FilterInputStream(in) {
                    @Override public int read() throws IOException { var one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff; }
                    @Override public int read(byte[] into, int from, int length) throws IOException {
                        page.checkTime();
                        int n = super.read(into, from, length);
                        if (n > 0 && (unpacked[0] += n) > MOST_UNPACKED) throw new Unreadable("This file is too large once it is unpacked.");
                        return n;
                    }
                    @Override public void close() { /* The next part comes from the same file. */ }
                };
                if (wanted.test(entry.getName())) work.read(entry.getName(), counted);
                // Counts what is skipped too.
                var rest = new byte[65_536];
                while (counted.read(rest, 0, rest.length) >= 0) { /* Nothing to keep. */ }
            }
        } catch (XMLStreamException e) {
            // Our own limits come wrapped when they are met while reading XML.
            if (e.getNestedException() instanceof IOException limit) throw limit;
            throw new Unreadable("This file is damaged.");
        }
    }

    private static final Set<String> LINE_ENDS = Set.of("p", "si", "br", "tr", "row");

    private static void office(String kind, byte[] content, Page page) throws IOException {
        Predicate<String> wanted = switch (kind) {
            case "docx" -> n -> n.matches("word/(document|header\\d*|footer\\d*|footnotes|comments)\\.xml");
            case "xlsx" -> n -> n.matches("xl/(sharedStrings|worksheets/[^/]+)\\.xml");
            default -> n -> n.matches("ppt/(slides|notesSlides)/[^/]+\\.xml");
        };
        parts(content, wanted, (name, part) -> {
            var xml = XML.createXMLStreamReader(part);
            boolean text = false;
            while (xml.hasNext()) switch (xml.next()) {
                // Text is in <w:t>, <a:t> and <t>. Numbers of a sheet are in <v>, where a number can also point at shared text, so they are left out.
                case XMLStreamConstants.START_ELEMENT -> { text = xml.getLocalName().equals("t"); if (xml.getLocalName().equals("tab")) page.put(" "); }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> { if (text) page.put(xml.getText()); }
                case XMLStreamConstants.END_ELEMENT -> { text = false; if (LINE_ENDS.contains(xml.getLocalName())) page.put("\n"); }
                default -> { /* Nothing to read. */ }
            }
            page.put("\n");
        }, page);
    }

    /** Pictures and other parts that are fetched from elsewhere while the file is drawn. Ordinary links are fine. */
    static boolean loadsFromOutside(byte[] content, long millis) throws IOException {
        var found = new boolean[1];
        parts(content, name -> name.endsWith(".rels"), (name, part) -> {
            var xml = XML.createXMLStreamReader(part);
            while (xml.hasNext()) if (xml.next() == XMLStreamConstants.START_ELEMENT && "External".equalsIgnoreCase(xml.getAttributeValue(null, "TargetMode")) && !String.valueOf(xml.getAttributeValue(null, "Type")).endsWith("/hyperlink")) found[0] = true;
        }, new Page(millis));
        return found[0];
    }

    // PDF

    private static void pdf(byte[] content, Page page) throws IOException {
        if (find(content, "/Encrypt", 0) >= 0) throw new Unreadable("This PDF is protected, so its text cannot be read.");
        checkPacked(content, page);
        try (var file = Loader.loadPDF(content)) {
            var stripper = new PDFTextStripper() {
                @Override
                protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
                    page.checkTime();
                    super.processOperator(operator, operands);
                }
            };
            stripper.setEndPage(MOST_PAGES);
            stripper.writeText(file, page);
        }
    }

    /** PDFBox unpacks parts in memory without a limit, so they are measured here first. */
    private static void checkPacked(byte[] pdf, Page page) throws IOException {
        long total = 0;
        var buffer = new byte[65_536];
        for (int at = find(pdf, "stream", 0); at >= 0; at = find(pdf, "stream", at)) {
            at += "stream".length();
            while (at < pdf.length && (pdf[at] == '\r' || pdf[at] == '\n')) at++;
            var inflater = new Inflater();
            try {
                inflater.setInput(pdf, at, pdf.length - at);
                for (int n; !inflater.finished() && (n = inflater.inflate(buffer)) > 0; ) {
                    page.checkTime();
                    if ((total += n) > MOST_UNPACKED) throw new Unreadable("This file is too large once it is unpacked.");
                }
                if (inflater.finished()) at += (int) inflater.getBytesRead();
            } catch (DataFormatException e) {
                // Not packed this way.
            } finally {
                inflater.end();
            }
        }
    }

    private static int find(byte[] content, String word, int from) {
        var wanted = word.getBytes(StandardCharsets.US_ASCII);
        for (int i = from; i <= content.length - wanted.length; i++) {
            int same = 0;
            while (same < wanted.length && content[i + same] == wanted[same]) same++;
            if (same == wanted.length) return i;
        }
        return -1;
    }
}
