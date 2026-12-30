package com.modulyard.accounting.internal;

import com.modulyard.platform.Problem;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Statements in the ways that banks everywhere write them: CAMT.052 to 054 (XML), MT940 and OFX. */
final class BankFiles {

    /** @param amount above zero for money that came in */
    record Line(LocalDate date, String description, String reference, BigDecimal amount) {}

    private static final int WORDS = 1000;
    private static final Pattern MT940 = Pattern.compile("(\\d{6})(\\d{4})?(R?[CD])[A-Z]?(\\d[\\d,]*)[A-Z][A-Z0-9]{3}([^\\n]*)");

    private BankFiles() {}

    /** @return the lines, or null when it is another kind of file, such as a table */
    static List<Line> read(byte[] file) {
        var text = words(file);
        var start = text.substring(0, Math.min(text.length(), 4000));
        try {
            if (start.contains("<OFX>") || start.contains("OFXHEADER")) return ofx(text);
            if (start.contains("<") && start.contains("camt.05")) return camt(file);
            if (start.contains(":20:") && text.contains(":60")) return mt940(text);
        } catch (DateTimeException | NumberFormatException e) {
            throw Problem.invalidField("file", "A date or an amount in this file cannot be read.");
        }
        return null;
    }

    private static String words(byte[] file) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString();
        } catch (CharacterCodingException e) {
            text = new String(file, Charset.forName("windows-1252"));
        }
        return (text.startsWith("\uFEFF") ? text.substring(1) : text).replace("\r\n", "\n").replace('\r', '\n');
    }

    private static Line line(LocalDate date, List<String> words, String reference, BigDecimal amount) {
        var parts = new LinkedHashSet<String>();
        for (var w : words) if (w != null && !w.isBlank()) parts.add(w.replaceAll("[\\s\\p{Cntrl}]+", " ").strip());
        var text = String.join(" ", parts);
        var ref = reference == null ? "" : reference.strip();
        return new Line(date, text.isEmpty() ? "No description" : text.substring(0, Math.min(WORDS, text.length())), ref.isEmpty() || ref.equals("NONREF") || ref.equals("NOTPROVIDED") ? null : ref.substring(0, Math.min(200, ref.length())), amount);
    }

    private static void one(java.util.Collection<String> accounts) {
        if (accounts.size() > 1) throw Problem.invalidField("file", "This file has the statements of " + accounts.size() + " accounts. Ask the bank for a file with one account.");
    }

    // ---- XML

    private static List<Line> camt(byte[] file) {
        Element root;
        try {
            var factory = DocumentBuilderFactory.newInstance();
            // A file from outside must not make us open other files or addresses.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setNamespaceAware(true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            root = builder.parse(new ByteArrayInputStream(file)).getDocumentElement();
        } catch (Exception e) {
            throw Problem.invalidField("file", "This XML file cannot be read.");
        }
        var accounts = new LinkedHashSet<String>();
        var lines = new ArrayList<Line>();
        for (var message : children(root)) {
            for (var statement : children(message)) {
                if (!List.of("Stmt", "Rpt", "Ntfctn").contains(statement.getLocalName())) continue;
                accounts.add(first(at(statement, "Acct", "Id", "IBAN"), at(statement, "Acct", "Id", "Othr", "Id"), ""));
                for (var entry : children(statement)) {
                    if (!entry.getLocalName().equals("Ntry")) continue;
                    // Only what is booked. The rest can still change.
                    var state = first(at(entry, "Sts", "Cd"), at(entry, "Sts"), "BOOK");
                    if (!state.equals("BOOK")) continue;
                    boolean in = "CRDT".equals(at(entry, "CdtDbtInd"));
                    var amount = new BigDecimal(first(at(entry, "Amt"), "0")).abs();
                    var words = new ArrayList<String>();
                    String reference = null;
                    var side = in ? "Dbtr" : "Cdtr";
                    for (var details : children(entry)) {
                        if (!details.getLocalName().equals("NtryDtls")) continue;
                        for (var one : children(details)) {
                            if (!one.getLocalName().equals("TxDtls")) continue;
                            words.add(first(at(one, "RltdPties", side, "Pty", "Nm"), at(one, "RltdPties", side, "Nm"), ""));
                            for (var info : children(one)) if (info.getLocalName().equals("RmtInf")) for (var u : children(info)) if (u.getLocalName().equals("Ustrd")) words.add(u.getTextContent());
                            if (reference == null) reference = first(at(one, "RmtInf", "Strd", "CdtrRefInf", "Ref"), at(one, "Refs", "EndToEndId"), null);
                        }
                    }
                    if (words.stream().allMatch(String::isBlank)) words.add(at(entry, "AddtlNtryInf"));
                    if (reference == null || reference.equals("NOTPROVIDED")) reference = first(at(entry, "AcctSvcrRef"), at(entry, "NtryRef"), null);
                    var day = first(at(entry, "BookgDt", "Dt"), at(entry, "BookgDt", "DtTm"), at(entry, "ValDt", "Dt"), at(entry, "ValDt", "DtTm"), "");
                    if (amount.signum() != 0) lines.add(line(LocalDate.parse(day.substring(0, Math.min(10, day.length()))), words, reference, in ? amount : amount.negate()));
                }
            }
        }
        one(accounts);
        return lines;
    }

    private static String first(String... values) {
        for (var v : values) if (v != null && !v.isBlank()) return v.strip();
        return values[values.length - 1];
    }

    private static List<Element> children(Element of) {
        var all = new ArrayList<Element>();
        for (Node n = of.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e) all.add(e);
        return all;
    }

    private static String at(Element from, String... path) {
        var here = from;
        for (var name : path) {
            Element next = null;
            for (var c : children(here)) if (next == null && c.getLocalName().equals(name)) next = c;
            if (next == null) return null;
            here = next;
        }
        return children(here).isEmpty() ? here.getTextContent() : null;
    }

    // ---- MT940

    private static List<Line> mt940(String text) {
        var fields = new ArrayList<String[]>();
        for (var row : text.split("\n")) {
            var tag = Pattern.compile("^:(\\d{2}[A-Z]?):(.*)$").matcher(row);
            if (tag.matches()) fields.add(new String[] {tag.group(1), tag.group(2)});
            else if (row.startsWith("-") || row.startsWith("{") || fields.isEmpty()) fields.add(new String[] {"", ""});
            else fields.getLast()[1] += "\n" + row;
        }
        var accounts = new LinkedHashSet<String>();
        var lines = new ArrayList<Line>();
        for (int i = 0; i < fields.size(); i++) {
            var field = fields.get(i);
            if (field[0].equals("25") || field[0].equals("25P")) accounts.add(field[1].lines().findFirst().orElse("").strip());
            if (!field[0].equals("61")) continue;
            var m = MT940.matcher(field[1]);
            if (!m.lookingAt()) throw Problem.invalidField("file", "A line in this file cannot be read: " + field[1].lines().findFirst().orElse(""));
            var value = LocalDate.parse("20" + m.group(1), DateTimeFormatter.BASIC_ISO_DATE);
            var date = value;
            if (m.group(2) != null) {
                // The booking day has no year. It is the one closest to the value day.
                date = LocalDate.of(value.getYear(), Integer.parseInt(m.group(2).substring(0, 2)), 1);
                if (date.isAfter(value.plusMonths(6))) date = date.minusYears(1);
                if (date.isBefore(value.minusMonths(6))) date = date.plusYears(1);
                date = date.withDayOfMonth(Integer.parseInt(m.group(2).substring(2)));
            }
            var number = m.group(4);
            var amount = new BigDecimal((number.endsWith(",") ? number + "0" : number).replace(',', '.'));
            // C is money in, D is money out, and an R in front takes the other one back.
            boolean in = m.group(3).equals("C") || m.group(3).equals("RD");
            var info = i + 1 < fields.size() && fields.get(i + 1)[0].equals("86") ? fields.get(i + 1)[1] : field[1].contains("\n") ? field[1].substring(field[1].indexOf('\n') + 1) : "";
            if (amount.signum() != 0) lines.add(line(date, info(info), m.group(5).split("//")[0], in ? amount : amount.negate()));
        }
        one(accounts);
        return lines;
    }

    /** Many banks cut the text into numbered parts, such as ?20 for the first words and ?32 for the name. */
    private static List<String> info(String text) {
        if (!text.matches("(?s)\\d{3}\\?.*")) return List.of(text.replace("\n", " "));
        var name = new StringBuilder();
        var words = new StringBuilder();
        for (var part : text.replace("\n", "").substring(4).split("\\?")) {
            if (part.length() < 3) continue;
            var code = part.substring(0, 2);
            if (code.equals("32") || code.equals("33")) name.append(part.substring(2));
            if (code.matches("2\\d|6[0-3]")) words.append(part.substring(2));
        }
        return List.of(name.toString(), words.toString());
    }

    // ---- OFX

    private static List<Line> ofx(String text) {
        var accounts = new LinkedHashSet<String>();
        var account = Pattern.compile("<(?:BANKACCTFROM|CCACCTFROM)>.*?<ACCTID>([^<\\n]+)", Pattern.DOTALL).matcher(text);
        while (account.find()) accounts.add(account.group(1).strip());
        one(accounts);
        var lines = new ArrayList<Line>();
        var entry = Pattern.compile("<STMTTRN>(.*?)</STMTTRN>", Pattern.DOTALL).matcher(text);
        while (entry.find()) {
            var e = entry.group(1);
            var amount = new BigDecimal(tag(e, "TRNAMT").replace(',', '.').replace("+", ""));
            var check = tag(e, "CHECKNUM");
            if (amount.signum() != 0) lines.add(line(LocalDate.parse(tag(e, "DTPOSTED").substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE), List.of(tag(e, "NAME"), tag(e, "MEMO")), check.isEmpty() ? tag(e, "FITID") : check, amount));
        }
        return lines;
    }

    private static String tag(String entry, String name) {
        var m = Pattern.compile("<" + name + ">([^<\\n]*)", Pattern.CASE_INSENSITIVE).matcher(entry);
        var found = m.find() ? m.group(1).strip() : "";
        if (found.isEmpty() && (name.equals("TRNAMT") || name.equals("DTPOSTED"))) throw new NumberFormatException(name.toLowerCase(Locale.ROOT));
        return found.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&");
    }
}
