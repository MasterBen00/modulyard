package com.modulyard.construction.internal;

import static com.modulyard.construction.Construction.*;
import static com.modulyard.construction.internal.Pages.blank;

import com.modulyard.contacts.Visitors;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The page of an estimate, a question, a variation or a defect, for somebody who has its address. Nobody signs in here. */
@RestController
@RequestMapping("/api/open/construction/{company}/{key}")
class OpenBuild {

    record Line(UUID id, String code, String name, String unit, String quantity, String price, String amount, boolean optional, boolean chosen, BigDecimal value) {}
    record Part(String name, List<Line> lines, String total) {}
    record Drawing(String code, String name, String revision, boolean file, boolean pdf, BigDecimal x, BigDecimal y) {}
    /** @param kind ESTIMATE, QUESTION, VARIATION or DEFECT; @param asks we wait for an answer; @param over the price is not valid any more; @param decimals and currency are for adding up extras on the page */
    record Page(String kind, String company, String project, String number, String name, String state, boolean asks, String text, String address, List<Part> parts, String total, BigDecimal value, String currency, int decimals, LocalDate until, boolean over, Integer days, String terms, String answer, String answeredBy, String place, boolean urgent, Drawing drawing, boolean photo, boolean fixedPhoto) {}
    record Yes(String name, boolean agreed, List<UUID> chosen) {}
    record No(String name, String why) {}
    record Answer(String name, String text, Integer extraDays, boolean changesCost) {}
    private record Found(String type, Rec record) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Company.Current companies;
    private final Records records;
    private final Throttle throttle;
    private final Prices prices;
    private final Talks talks;
    private final Pages pages;
    private final BuildController inside;
    private final FileContents files;

    OpenBuild(DSLContext db, TransactionTemplate transaction, Company.Current companies, Records records, Throttle throttle, Prices prices, Talks talks, Pages pages, BuildController inside, FileContents files) {
        this.db = db;
        this.transaction = transaction;
        this.companies = companies;
        this.records = records;
        this.throttle = throttle;
        this.prices = prices;
        this.talks = talks;
        this.pages = pages;
        this.inside = inside;
        this.files = files;
    }

    private <T> T work(UUID company, HttpServletRequest request, Supplier<T> work) {
        throttle.use("building page", request.getRemoteAddr(), 600);
        try (var ignored = Actor.enter(Actor.system(company))) {
            return transaction.execute(s -> {
                if (db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'construction' = ANY(modules_off) LIMIT 1") == null) throw Problem.notFound();
                return work.get();
            });
        }
    }
    private Found find(UUID key) {
        var k = db.fetchOne("SELECT record_type, record_id FROM construction.page_key WHERE key = ?::uuid", key);
        if (k == null) throw Problem.notFound();
        var type = k.get(0, String.class);
        var record = records.get(type, k.get(1, UUID.class));
        // Nothing is shown before it was sent.
        if (record.archived() || record.get(type.equals(DEFECT) ? "toldAt" : "sentAt") == null) throw Problem.notFound();
        return new Found(type, record);
    }
    private Rec asked(UUID key, String type) {
        var found = find(key);
        if (!found.type().equals(type)) throw Problem.notFound();
        return talks.hold(type, found.record().id());
    }
    private static String name(String name) {
        var text = blank(Visitors.text(name, 200));
        if (text == null) throw Problem.invalidField("name", "Write your name.");
        return text;
    }
    private String project(Rec r) { return r.link("projectId") == null ? null : db.fetchSingle("SELECT name FROM projects.project WHERE id = ?::uuid", r.link("projectId")).get(0, String.class); }
    private static String plain(Object n) { return ((BigDecimal) n).stripTrailingZeros().toPlainString(); }
    private boolean over(Rec e) { return e.date("validUntil") != null && e.date("validUntil").isBefore(companies.get().today()); }
    private List<Part> parts(Rec r) {
        var parts = new LinkedHashMap<String, List<Line>>();
        for (var l : r.lines("lines")) {
            var amount = pages.round(((BigDecimal) l.get("quantity")).multiply((BigDecimal) l.get("price")));
            parts.computeIfAbsent(l.get("section") == null ? "" : (String) l.get("section"), k -> new ArrayList<>()).add(new Line((UUID) l.get("id"), (String) l.get("code"), (String) l.get("name"), (String) l.get("unit"), plain(l.get("quantity")), companies.get().money((BigDecimal) l.get("price")), companies.get().money(amount), Boolean.TRUE.equals(l.get("optional")), Boolean.TRUE.equals(l.get("chosen")), amount));
        }
        return parts.entrySet().stream().map(e -> new Part(e.getKey(), e.getValue(), companies.get().money(e.getValue().stream().filter(l -> !l.optional() || l.chosen()).map(Line::value).reduce(BigDecimal.ZERO, BigDecimal::add)))).toList();
    }
    private Drawing drawing(Rec r) {
        if (r.link("drawingId") == null) return null;
        var d = db.fetchSingle("SELECT d.code, d.name, d.revision, f.content_type FROM construction.drawing d LEFT JOIN platform.stored_file f ON f.id = d.file WHERE d.id = ?::uuid", r.link("drawingId"));
        return new Drawing(d.get(0, String.class), d.get(1, String.class), d.get(2, String.class), d.get(3) != null, "application/pdf".equals(d.get(3)), r.values().get("x") instanceof BigDecimal x ? x : null, r.values().get("y") instanceof BigDecimal y ? y : null);
    }

    @GetMapping
    ResponseEntity<Page> page(@PathVariable UUID company, @PathVariable UUID key, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(work(company, request, () -> {
            var found = find(key);
            var r = found.record();
            db.execute("UPDATE construction.page_key SET seen_at = now() WHERE key = ?::uuid AND seen_at IS NULL", key);
            var c = companies.get();
            int decimals = Company.decimals(c.currencyCode());
            var state = r.text("state");
            return switch (found.type()) {
                // While we change it, the client sees no half finished price.
                case ESTIMATE -> state.equals("DRAFT") ? new Page("ESTIMATE", c.name(), null, r.text("number"), r.text("name"), state, false, null, null, List.of(), null, null, c.currencyCode(), decimals, null, false, null, null, null, null, null, false, null, false, false)
                        : new Page("ESTIMATE", c.name(), null, r.text("number"), r.text("name"), state, state.equals("SENT") && !over(r), r.text("intro"), r.text("address"), parts(r), pages.money(r.number("total")), r.number("total"), c.currencyCode(), decimals, r.date("validUntil"), state.equals("SENT") && over(r), null, r.text("terms"), r.text("lostWhy"), r.text("answeredBy"), null, false, null, false, false);
                case VARIATION -> state.equals("DRAFT") ? new Page("VARIATION", c.name(), project(r), r.text("number"), r.text("name"), state, false, null, null, List.of(), null, null, c.currencyCode(), decimals, null, false, null, null, null, null, null, false, null, false, false)
                        : new Page("VARIATION", c.name(), project(r), r.text("number"), r.text("name"), state, state.equals("SENT"), r.text("text"), null, parts(r), pages.money(r.number("total")), r.number("total"), c.currencyCode(), decimals, null, false, (Integer) r.get("days"), null, r.text("refusedWhy"), r.text("answeredBy"), null, false, null, false, false);
                case QUESTION -> new Page("QUESTION", c.name(), project(r), r.text("number"), r.text("name"), state, state.equals("SENT"), r.text("text"), null, List.of(), null, null, null, 0, r.date("neededBy"), false, (Integer) r.get("extraDays"), null, r.text("answer"), r.text("answeredBy"), null, false, drawing(r), false, false);
                default -> new Page("DEFECT", c.name(), project(r), r.text("number"), r.text("name"), state, state.equals("OPEN"), r.text("note"), null, List.of(), null, null, null, 0, r.date("dueOn"), r.date("dueOn") != null && state.equals("OPEN") && r.date("dueOn").isBefore(c.today()), null, null, r.text("fixedNote"), null, r.text("place"), r.yes("urgent"), drawing(r), r.get("photo") != null, r.get("fixedPhoto") != null);
            };
        }));
    }

    @GetMapping("/file/{which}")
    ResponseEntity<InputStreamResource> file(@PathVariable UUID company, @PathVariable UUID key, @PathVariable String which, HttpServletRequest request) {
        var file = work(company, request, () -> {
            var found = find(key);
            var r = found.record();
            boolean defect = found.type().equals(DEFECT);
            var id = switch (which) {
                case "photo" -> defect ? Pages.file(r, "photo") : null;
                case "fixed" -> defect ? Pages.file(r, "fixedPhoto") : null;
                case "drawing" -> (defect || found.type().equals(QUESTION)) && r.link("drawingId") != null ? db.fetchSingle("SELECT file FROM construction.drawing WHERE id = ?::uuid", r.link("drawingId")).get(0, UUID.class) : null;
                default -> null;
            };
            var f = id == null ? null : db.fetchOne("SELECT id, content_type FROM platform.stored_file WHERE id = ?::uuid", id);
            if (f == null || !List.of("image/jpeg", "image/png", "image/webp", "image/gif", "application/pdf").contains(f.get(1, String.class))) throw Problem.notFound();
            return f;
        });
        boolean pdf = "application/pdf".equals(file.get(1));
        var answer = ResponseEntity.ok().contentType(MediaType.parseMediaType(file.get(1, String.class))).cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate()).header("X-Content-Type-Options", "nosniff").header("Content-Security-Policy", "default-src 'none'");
        if (pdf) answer.header("Content-Disposition", "attachment; filename=\"drawing.pdf\"");
        return answer.body(new InputStreamResource(files.open(company, file.get(0, UUID.class))));
    }

    @PostMapping("/yes")
    void yes(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Yes y, HttpServletRequest request) {
        work(company, request, () -> {
            var name = name(y.name());
            if (!y.agreed()) throw Problem.invalidField("agreed", "Please confirm this.");
            if (find(key).type().equals(VARIATION)) {
                var v = asked(key, VARIATION);
                if (!v.is("state", "SENT")) throw Problem.conflict("This was answered already. Reload the page.");
                talks.agree(v, name);
                return null;
            }
            var e = asked(key, ESTIMATE);
            if (!e.is("state", "SENT")) throw Problem.conflict("This was answered already. Reload the page.");
            if (over(e)) throw Problem.conflict("This price is not valid any more. Please ask us for a new one.");
            prices.yes(e, name, y.chosen() == null ? List.of() : y.chosen());
            return null;
        });
    }
    @PostMapping("/no")
    void no(@PathVariable UUID company, @PathVariable UUID key, @RequestBody No n, HttpServletRequest request) {
        work(company, request, () -> {
            var name = name(n.name());
            var why = Visitors.text(n.why(), 2000);
            var r = asked(key, find(key).type().equals(VARIATION) ? VARIATION : ESTIMATE);
            if (!r.is("state", "SENT")) throw Problem.conflict("This was answered already. Reload the page.");
            if (r.values().containsKey("reason")) talks.refuse(r, name, why); else prices.no(r, name, why);
            return null;
        });
    }
    @PostMapping("/answer")
    void answer(@PathVariable UUID company, @PathVariable UUID key, @RequestBody Answer a, HttpServletRequest request) {
        throttle.use("building answer", request.getRemoteAddr(), 30);
        work(company, request, () -> {
            var q = asked(key, QUESTION);
            if (!q.is("state", "SENT")) throw Problem.conflict("This was answered already. Reload the page.");
            talks.answer(q, Visitors.text(a.text(), 10_000), name(a.name()), a.extraDays(), a.changesCost());
            return null;
        });
    }
    @PostMapping("/fixed")
    void fixed(@PathVariable UUID company, @PathVariable UUID key, @RequestParam(required = false) MultipartFile file, @RequestParam String name, @RequestParam(required = false) String note, HttpServletRequest request) {
        throttle.use("building fixed", request.getRemoteAddr(), 60);
        work(company, request, () -> {
            var f = asked(key, DEFECT);
            if (!f.is("state", "OPEN")) throw Problem.conflict("We know this already. Reload the page.");
            talks.fixed(f, Visitors.text(note, 4000), name(name), file == null ? null : inside.picture(DEFECT, f.id(), file, false));
            return null;
        });
    }
}
