package com.modulyard.learning.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Courses made with other tools: SCORM 1.2, SCORM 2004 and xAPI. Learners get them one file at a time out of the zip. */
@Component
class Packages {

    /** @param address the page it starts with, inside the package; @param data what the course wants to be told when it starts; @param activity its name in xAPI */
    record Item(String title, String address, String data, BigDecimal pass, String activity) {}
    record Made(UUID file, String name, String standard, List<Item> items) {}
    /** @param sealed the package runs without an address of its own, so its pages cannot reach each other */
    record Start(String address, boolean sealed) {}
    record Result(String state, BigDecimal score, int seconds) {}
    record Play(UUID id, UUID pack, UUID enrolment, UUID lesson, int before, String standard, UUID file, List<Item> items) {}
    record Asset(Zip.Entry entry, InputStream content) {}

    private static final int HOURS = 12;
    static final int MOST_DATA = 500_000;

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Files files;
    private final Access access;
    private final Progress progress;
    private final JsonMapper json;
    private final String webUrl;
    private final String playUrl;

    Packages(DSLContext db, TransactionTemplate transaction, Files files, Access access, Progress progress, JsonMapper json, @Value("${modulyard.web-url}") String webUrl, @Value("${modulyard.learning.play-url:}") String playUrl) {
        this.db = db;
        this.transaction = transaction;
        this.files = files;
        this.access = access;
        this.progress = progress;
        this.json = json;
        this.webUrl = webUrl;
        this.playUrl = playUrl.isBlank() || host(playUrl).equalsIgnoreCase(host(webUrl)) ? null : playUrl.replaceAll("/+$", "");
    }

    private static String host(String url) { return String.valueOf(URI.create(url).getHost()); }

    /** Whether a request came in under the name that is only for packages, where nobody signs in. */
    boolean apart(String host) { return playUrl != null && host(playUrl).equalsIgnoreCase(host); }

    // ---- taking one in. The storage is slow, so this is not one transaction.

    Made read(UUID course, UUID file) throws IOException {
        var known = transaction.execute(s -> {
            access.edit(com.modulyard.learning.Learning.COURSE, course);
            if (db.fetchOne("SELECT 1 FROM learning.file WHERE id = ?::uuid AND course_id = ?::uuid AND ready AND content_type = 'application/zip' LIMIT 1", file, course) == null) throw Problem.invalidField("file", "Choose the zip file of a course.");
            return made(file);
        });
        if (known != null) return known;
        var copy = java.nio.file.Files.createTempFile("package", ".zip");
        try {
            try (var in = files.whole(file)) { java.nio.file.Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING); }
            try (var zip = new RandomAccessFile(copy.toFile(), "r")) {
                var entries = Zip.list(zip);
                var made = about(file, entries, zip);
                return transaction.execute(s -> {
                    var before = made(file);
                    return before != null ? before : keep(made, entries.values());
                });
            }
        } finally {
            java.nio.file.Files.deleteIfExists(copy);
        }
    }

    private Made made(UUID file) {
        var r = db.fetchOne("SELECT name, standard, items::text FROM learning.package WHERE file_id = ?::uuid", file);
        return r == null ? null : new Made(file, r.get(0, String.class), r.get(1, String.class), items(r.get(2, String.class)));
    }

    private List<Item> items(String text) { return json.readValue(text, new TypeReference<List<Item>>() {}); }

    private Made keep(Made m, java.util.Collection<Zip.Entry> entries) {
        var company = Actor.current().requireCompany();
        var id = db.fetchSingle("INSERT INTO learning.package (company_id, file_id, name, standard, items) VALUES (?::uuid, ?::uuid, ?, ?, ?::jsonb) RETURNING id", company, m.file(), m.name(), m.standard(), json.writeValueAsString(m.items())).get(0, UUID.class);
        db.execute("INSERT INTO learning.package_entry (company_id, package_id, path, starts, packed, size, deflated) SELECT ?::uuid, ?::uuid, * FROM unnest(?::text[], ?::bigint[], ?::bigint[], ?::bigint[], ?::boolean[])", company, id,
                entries.stream().map(Zip.Entry::path).toArray(String[]::new), entries.stream().map(Zip.Entry::starts).toArray(Long[]::new), entries.stream().map(Zip.Entry::packed).toArray(Long[]::new),
                entries.stream().map(Zip.Entry::size).toArray(Long[]::new), entries.stream().map(Zip.Entry::deflated).toArray(Boolean[]::new));
        return m;
    }

    private static Made about(UUID file, Map<String, Zip.Entry> entries, RandomAccessFile zip) throws IOException {
        // Some tools put everything in one folder.
        var list = entries.keySet().stream().filter(p -> p.equals("imsmanifest.xml") || p.endsWith("/imsmanifest.xml") || p.equals("tincan.xml") || p.endsWith("/tincan.xml")).min(java.util.Comparator.comparingInt((String p) -> p.split("/").length).thenComparing(p -> p.endsWith("tincan.xml") ? 0 : 1)).orElse(null);
        if (list == null) throw Problem.invalidField("file", "This is no SCORM or xAPI course: it has no imsmanifest.xml or tincan.xml.");
        var folder = list.contains("/") ? list.substring(0, list.lastIndexOf('/') + 1) : "";
        var xml = xml(content(entries.get(list), zip));
        var made = list.endsWith("tincan.xml") ? tincan(file, xml, folder) : scorm(file, xml, folder);
        var there = made.items().stream().filter(i -> i.address().matches("(?i)https?://.*") || entries.containsKey(plain(i.address()))).toList();
        if (there.isEmpty()) throw Problem.invalidField("file", "The page this course starts with is not in the package.");
        if (there.stream().anyMatch(i -> i.address().matches("(?i)https?://.*"))) throw Problem.invalidField("file", "This package only points to a course on another website. Export the course itself.");
        return new Made(made.file(), made.name(), made.standard(), there);
    }

    /** Without the question part, and as the file is called in the zip. */
    static String plain(String address) { return URLDecoder.decode(address.replaceAll("[?#].*$", "").replace("+", "%2B"), StandardCharsets.UTF_8); }

    private static byte[] content(Zip.Entry e, RandomAccessFile zip) throws IOException {
        if (e.size() > 5_000_000) throw Problem.invalidField("file", "The list of this course is too large.");
        zip.seek(e.starts() + 26);
        int name = Short.reverseBytes(zip.readShort()) & 0xffff, more = Short.reverseBytes(zip.readShort()) & 0xffff;
        var packed = new byte[(int) e.packed()];
        zip.seek(e.starts() + 30 + name + more);
        zip.readFully(packed);
        try (var in = e.deflated() ? new InflaterInputStream(new ByteArrayInputStream(packed), new Inflater(true)) : new ByteArrayInputStream(packed)) { return in.readNBytes(5_000_000); }
    }

    private static Document xml(byte[] text) {
        try {
            var f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            // Nothing outside this file is ever read.
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setExpandEntityReferences(false);
            var b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new ByteArrayInputStream(text));
        } catch (Exception e) {
            throw Problem.invalidField("file", "The list of this course cannot be read. Export the course again.");
        }
    }

    private static List<Element> all(org.w3c.dom.Node in, String name) {
        var found = new ArrayList<Element>();
        var nodes = in instanceof Document d ? d.getElementsByTagNameNS("*", name) : ((Element) in).getElementsByTagNameNS("*", name);
        for (int i = 0; i < nodes.getLength(); i++) found.add((Element) nodes.item(i));
        return found;
    }

    private static Element child(Element of, String name) {
        for (var n = of.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e && name.equals(e.getLocalName())) return e;
        return null;
    }

    private static String text(Element e) { return e == null || e.getTextContent().isBlank() ? null : e.getTextContent().strip(); }
    private static String some(String text, String other, int most) { return Content.line(text == null || text.isBlank() ? other : text, most); }

    private static Made scorm(UUID file, Document xml, String folder) {
        var version = all(xml, "schemaversion").stream().map(Packages::text).filter(java.util.Objects::nonNull).findFirst().orElse("1.2");
        var bases = new HashMap<String, Element>();
        for (var r : all(xml, "resource")) bases.put(r.getAttribute("identifier"), r);
        var organisations = all(xml, "organizations").stream().findFirst().orElse(null);
        var usual = organisations == null ? "" : organisations.getAttribute("default");
        var organisation = all(xml, "organization").stream().filter(o -> usual.isEmpty() || o.getAttribute("identifier").equals(usual)).findFirst().or(() -> all(xml, "organization").stream().findFirst()).orElse(null);
        var name = some(organisation == null ? null : text(child(organisation, "title")), "Course", 200);
        var items = new ArrayList<Item>();
        if (organisation != null) for (var i : all(organisation, "item")) {
            var r = bases.get(i.getAttribute("identifierref"));
            if (r == null || r.getAttribute("href").isBlank()) continue;
            var more = i.getAttribute("parameters");
            var address = address(folder, r, more);
            var pass = all(i, "masteryscore").stream().map(Packages::text).findFirst().orElse(null);
            items.add(new Item(some(text(child(i, "title")), name, 200), address, all(i, "datafromlms").stream().map(Packages::text).findFirst().or(() -> all(i, "dataFromLMS").stream().map(Packages::text).findFirst()).orElse(null), number(pass), null));
        }
        if (items.isEmpty()) bases.values().stream().filter(r -> !r.getAttribute("href").isBlank()).limit(1).forEach(r -> items.add(new Item(name, address(folder, r, ""), null, null, null)));
        if (items.size() > 200) throw Problem.invalidField("file", "This package has more than 200 parts.");
        return new Made(file, name, version.startsWith("1.2") || version.equals("1.1") ? "SCORM_12" : "SCORM_2004", items);
    }

    private static String address(String folder, Element resource, String more) {
        var bases = new StringBuilder(folder);
        var parent = resource.getParentNode() instanceof Element p ? p.getAttributeNS(XMLConstants.XML_NS_URI, "base") : "";
        for (var b : List.of(parent, resource.getAttributeNS(XMLConstants.XML_NS_URI, "base"))) if (!b.isBlank()) bases.append(b.endsWith("/") ? b : b + "/");
        var href = resource.getAttribute("href").strip().replace(" ", "%20");
        var query = more == null || more.isBlank() ? "" : (more.startsWith("?") || more.startsWith("&") ? more.substring(1) : more);
        var full = href.matches("(?i)https?://.*") ? href : bases.toString().replace(" ", "%20") + href.replaceAll("^(\\./)+", "");
        return query.isEmpty() ? full : full + (full.contains("?") ? "&" : "?") + query;
    }

    private static Made tincan(UUID file, Document xml, String folder) {
        var items = new ArrayList<Item>();
        for (var a : all(xml, "activity")) {
            var launch = child(a, "launch");
            if (text(launch) == null) continue;
            var href = text(launch).replace(" ", "%20");
            items.add(new Item(some(text(child(a, "name")), "Course", 200), href.matches("(?i)https?://.*") ? href : folder.replace(" ", "%20") + href.replaceAll("^(\\./)+", ""), null, null, Content.line(a.getAttribute("id"), 1000)));
        }
        if (items.isEmpty() || items.size() > 200) throw Problem.invalidField("file", "This xAPI package does not say which page it starts with.");
        return new Made(file, items.getFirst().title(), "XAPI", items);
    }

    static BigDecimal number(String text) {
        try {
            return text == null || text.length() > 30 ? null : new BigDecimal(text.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---- learning

    /** Needs the lock of the enrolment. */
    Start start(Progress.Enrolment e, Content.Lesson lesson) {
        var block = lesson.blocks().stream().filter(b -> b.type().equals("PACKAGE")).findFirst().orElseThrow(Problem::notFound);
        var pack = db.fetchOne("SELECT id, items::text, standard FROM learning.package WHERE file_id = ?::uuid", block.file());
        if (pack == null) throw Problem.notFound();
        var item = items(pack.get(1, String.class)).stream().filter(i -> i.address().equals(block.url())).findFirst().orElseThrow(Problem::notFound);
        var company = Actor.current().requireCompany();
        db.execute("INSERT INTO learning.package_result (company_id, enrolment_id, lesson) VALUES (?::uuid, ?::uuid, ?::uuid) ON CONFLICT DO NOTHING", company, e.id(), lesson.key());
        var token = Tokens.make();
        db.execute("DELETE FROM learning.play WHERE ends_at < now()");
        db.execute("INSERT INTO learning.play (company_id, package_id, enrolment_id, lesson, token_hash, seconds_before, ends_at) SELECT ?::uuid, ?::uuid, enrolment_id, lesson, ?, seconds, now() + make_interval(hours => ?) FROM learning.package_result WHERE enrolment_id = ?::uuid AND lesson = ?::uuid",
                company, pack.get(0), Tokens.hash(token), HOURS, e.id(), lesson.key());
        var base = (playUrl == null ? "" : playUrl) + "/api/open/learning/play/" + token;
        var address = base + "/x/" + item.address();
        if (pack.get(2).equals("XAPI")) {
            var more = new LinkedHashMap<String, String>();
            more.put("endpoint", (playUrl == null ? webUrl : playUrl) + "/api/open/learning/play/" + token + "/xapi/");
            // The address holds the secret already. Courses expect something here.
            more.put("auth", "Basic bW9kdWx5YXJkOng=");
            more.put("actor", json.writeValueAsString(Map.of("objectType", "Agent", "name", e.learner(), "account", Map.of("homePage", webUrl, "name", e.id().toString()))));
            more.put("registration", e.id().toString());
            if (item.activity() != null) more.put("activity_id", item.activity());
            address += (address.contains("?") ? "&" : "?") + String.join("&", more.entrySet().stream().map(x -> x.getKey() + "=" + java.net.URLEncoder.encode(x.getValue(), StandardCharsets.UTF_8).replace("+", "%20")).toList());
        }
        return new Start(address, playUrl == null);
    }

    Result result(UUID enrolment, UUID lesson) {
        var r = db.fetchOne("SELECT state, score, seconds FROM learning.package_result WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", enrolment, lesson);
        return r == null ? null : new Result(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, Integer.class));
    }

    Play play(String token) {
        var r = db.fetchOne("SELECT p.id, p.package_id, p.enrolment_id, p.lesson, p.seconds_before, k.standard, k.file_id, k.items::text FROM learning.play p JOIN learning.package k ON k.id = p.package_id WHERE p.token_hash = ? AND p.ends_at > now()", Tokens.hash(token));
        if (r == null) throw Problem.notFound();
        return new Play(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, UUID.class), r.get(4, Integer.class), r.get(5, String.class), r.get(6, UUID.class), items(r.get(7, String.class)));
    }

    Zip.Entry entry(Play p, String path) {
        var r = db.fetchOne("SELECT path, starts, packed, size, deflated FROM learning.package_entry WHERE package_id = ?::uuid AND path = ?", p.pack(), path);
        if (r == null) throw Problem.notFound();
        return new Zip.Entry(r.get(0, String.class), r.get(1, Long.class), r.get(2, Long.class), r.get(3, Long.class), r.get(4, Boolean.class));
    }

    /** Not in a transaction, as the storage is slow. */
    InputStream content(Play p, Zip.Entry e) throws IOException {
        var in = files.whole(p.file());
        in.skip(e.starts() + 26);
        int name = in.read() | in.read() << 8, more = in.read() | in.read() << 8;
        in.skip(name + more);
        var part = new Limited(in, e.packed());
        return e.deflated() ? new InflaterInputStream(part, new Inflater(true), 8192) {
            @Override public void close() throws IOException {
                super.close();
                inf.end();
            }
        } : part;
    }

    private static final class Limited extends java.io.FilterInputStream {
        private long left;
        Limited(InputStream in, long left) {
            super(in);
            this.left = left;
        }
        @Override public int read() throws IOException {
            var one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }
        @Override public int read(byte[] into, int from, int length) throws IOException {
            if (left <= 0) return -1;
            int read = super.read(into, from, (int) Math.min(length, left));
            if (read > 0) left -= read;
            return read;
        }
        @Override public long skip(long n) throws IOException {
            long moved = super.skip(Math.min(n, left));
            left -= moved;
            return moved;
        }
        @Override public boolean markSupported() { return false; }
    }

    // ---- what a course says

    private static final Pattern LONG_TIME = Pattern.compile("P(?:(\\d+(?:\\.\\d+)?)D)?(?:T(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?)?"), OLD_TIME = Pattern.compile("(\\d{1,4}):(\\d{1,2}):(\\d{1,2})(?:\\.\\d+)?");

    static int seconds(String time) {
        if (time == null || time.length() > 60) return 0;
        var m = OLD_TIME.matcher(time);
        double all = 0;
        if (m.matches()) all = Integer.parseInt(m.group(1)) * 3600.0 + Integer.parseInt(m.group(2)) * 60 + Integer.parseInt(m.group(3));
        else if ((m = LONG_TIME.matcher(time)).matches()) for (int i = 0; i < 4; i++) if (m.group(i + 1) != null) all += Double.parseDouble(m.group(i + 1)) * new int[] {86_400, 3600, 60, 1}[i];
        return (int) Math.min(all, 86_400);
    }

    private static String clock(int seconds, boolean old) { return old ? String.format(java.util.Locale.ROOT, "%04d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60) : "PT" + seconds / 3600 + "H" + seconds / 60 % 60 + "M" + seconds % 60 + "S"; }

    /** What the package may ask about the learner and about last time. */
    Map<String, Object> values(Play p, String page) {
        boolean old = p.standard().equals("SCORM_12");
        var e = progress.get(p.enrolment());
        var r = db.fetchSingle("SELECT data::text, state, seconds FROM learning.package_result WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", p.enrolment(), p.lesson());
        var values = new LinkedHashMap<String, Object>(json.readValue(r.get(0, String.class), new TypeReference<Map<String, Object>>() {}));
        values.keySet().removeIf(k -> k.startsWith("cmi.interactions") || k.endsWith("session_time"));
        boolean again = !values.isEmpty();
        var start = old ? "cmi.core." : "cmi.";
        var item = p.items().stream().filter(i -> plain(i.address()).equals(page)).findFirst().orElse(p.items().getFirst());
        values.put(start + (old ? "student_id" : "learner_id"), e.id().toString());
        values.put(start + (old ? "student_name" : "learner_name"), e.learner());
        values.put(start + "credit", "credit");
        values.put(start + "entry", again ? "resume" : "ab-initio");
        values.put(start + "total_time", clock(r.get(2, Integer.class), old));
        values.put(old ? "cmi.core.lesson_mode" : "cmi.mode", "normal");
        values.put("cmi.launch_data", item.data() == null ? "" : item.data());
        if (item.pass() != null) values.put(old ? "cmi.student_data.mastery_score" : "cmi.scaled_passing_score", old ? item.pass() : item.pass().movePointLeft(2));
        if (old) values.putIfAbsent("cmi.core.lesson_status", "not attempted");
        else {
            values.putIfAbsent("cmi.completion_status", "unknown");
            values.putIfAbsent("cmi.success_status", "unknown");
        }
        values.replaceAll((k, v) -> String.valueOf(v));
        return values;
    }

    /** One after the other for each learner. What was finished once stays finished. */
    void said(Play p, Map<String, String> v) {
        boolean old = p.standard().equals("SCORM_12");
        String state;
        BigDecimal score;
        if (old) {
            var status = String.valueOf(v.get("cmi.core.lesson_status"));
            score = percent(number(v.get("cmi.core.score.raw")), number(v.get("cmi.core.score.min")), number(v.get("cmi.core.score.max")));
            state = status.equals("completed") || status.equals("passed") ? "DONE" : status.equals("failed") ? "FAILED" : "OPEN";
        } else {
            var scaled = number(v.get("cmi.score.scaled"));
            score = scaled != null ? within(scaled.movePointRight(2)) : percent(number(v.get("cmi.score.raw")), number(v.get("cmi.score.min")), number(v.get("cmi.score.max")));
            var success = String.valueOf(v.get("cmi.success_status"));
            state = success.equals("failed") ? "FAILED" : success.equals("passed") || "completed".equals(v.get("cmi.completion_status")) ? "DONE" : "OPEN";
        }
        var kept = new LinkedHashMap<>(v);
        kept.keySet().removeIf(k -> k.length() > 250 || !k.startsWith("cmi.") && !k.startsWith("adl.") || k.matches("cmi\\.(core\\.)?((student|learner)_(id|name)|total_time|entry|credit)"));
        keep(p, state, score, seconds(v.getOrDefault(old ? "cmi.core.session_time" : "cmi.session_time", "")), json.writeValueAsString(kept));
    }

    private void keep(Play p, String state, BigDecimal score, int seconds, String data) {
        var e = progress.lock(p.enrolment());
        db.execute("""
                UPDATE learning.package_result SET state = CASE WHEN state = 'DONE' THEN state ELSE ? END, score = CASE WHEN ?::numeric IS NULL THEN score ELSE greatest(coalesce(score, 0), ?::numeric) END,
                       seconds = greatest(seconds, ?::integer), data = coalesce(?::jsonb, data), updated_at = now() WHERE enrolment_id = ?::uuid AND lesson = ?::uuid""", state, score, score, p.before() + seconds, data, p.enrolment(), p.lesson());
        if (state.equals("DONE") && e.active() && progress.standing(e).step(p.lesson()).state().equals("OPEN")) progress.done(e, p.lesson());
    }

    private static BigDecimal percent(BigDecimal raw, BigDecimal least, BigDecimal most) {
        if (raw == null) return null;
        var from = least == null ? BigDecimal.ZERO : least;
        var to = most == null ? BigDecimal.valueOf(100) : most;
        return to.compareTo(from) <= 0 ? null : within(raw.subtract(from).multiply(BigDecimal.valueOf(100)).divide(to.subtract(from), 2, RoundingMode.HALF_UP));
    }

    private static BigDecimal within(BigDecimal n) { return n.max(BigDecimal.ZERO).min(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros(); }

    // xAPI

    /** Only what says that the course itself is finished counts. Single questions and slides have an activity of their own. */
    void statement(Play p, tools.jackson.databind.JsonNode s) {
        var verb = s.path("verb").path("id").asString("");
        var about = s.path("object").path("id").asString("");
        if (p.items().stream().noneMatch(i -> i.activity() == null || i.activity().equals(about))) return;
        var result = s.path("result");
        var scaled = result.path("score").path("scaled");
        var score = scaled.isNumber() ? within(scaled.decimalValue().movePointRight(2)) : null;
        var ending = verb.substring(verb.lastIndexOf('/') + 1);
        var failed = ending.equals("failed") || result.path("success").isBoolean() && !result.path("success").asBoolean();
        var state = failed ? "FAILED" : List.of("completed", "passed", "mastered").contains(ending) || result.path("completion").asBoolean(false) ? "DONE" : "OPEN";
        if (state.equals("OPEN") && score == null) return;
        keep(p, state, score, seconds(result.path("duration").asString("")), null);
    }

    String kept(Play p, String key) {
        var r = db.fetchOne("SELECT data ->> ? FROM learning.package_result WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", key, p.enrolment(), p.lesson());
        return r == null ? null : r.get(0, String.class);
    }

    void keep(Play p, String key, String text) {
        progress.lock(p.enrolment());
        db.execute("UPDATE learning.package_result SET data = CASE WHEN ?::text IS NULL THEN data - ? ELSE data || jsonb_build_object(?::text, ?::text) END, updated_at = now() WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", text, key, key, text, p.enrolment(), p.lesson());
        if (db.fetchSingle("SELECT length(data::text) FROM learning.package_result WHERE enrolment_id = ?::uuid AND lesson = ?::uuid", p.enrolment(), p.lesson()).get(0, Integer.class) > 2 * MOST_DATA) throw Problem.invalid("This course keeps too much.");
    }
}
