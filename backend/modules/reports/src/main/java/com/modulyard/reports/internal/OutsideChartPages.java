package com.modulyard.reports.internal;

import com.modulyard.platform.ActAs;
import com.modulyard.platform.Actor;
import com.modulyard.platform.OutsideCharts;
import com.modulyard.platform.Problem;
import com.modulyard.platform.Throttle;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Records;
import com.modulyard.platform.reports.Report;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Saved reports on pages outside the app. Each is made with the rights that the person who shared it has now. When it is about one record,
 * such as one customer, only a signed address opens it, so nobody sees another customer by changing the address.
 */
@Component
class OutsideChartPages implements OutsideCharts {

    private static final String CONTACT = "contacts.contact";
    private static final int MOST_ROWS = 200, MINUTES = 5, KEPT = 500;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** @param per a field of the report's records that links to who may see it, or null; @param inPortal customers find it on their own page */
    record New(String title, String per, Boolean inPortal) {}
    /** @param secret signs addresses, only for charts about one record */
    record Chart(UUID id, String title, String address, String secret, String per, boolean inPortal, String madeBy, boolean mine) {}
    record Choice(String field, String title, boolean contact) {}
    record View(String title, String look, Report.Result result, LocalDate from, LocalDate to, OffsetDateTime madeAt) {}
    private record Row(UUID saved, String title, String secret, String per, UUID maker) {}
    private record Kept(Instant until, View view) {}

    private final DSLContext db;
    private final TransactionTemplate transaction;
    private final Records records;
    private final SavedReports saved;
    private final Builder builder;
    private final ActAs people;
    private final String webUrl;
    private final ConcurrentHashMap<String, Kept> kept = new ConcurrentHashMap<>();

    OutsideChartPages(DSLContext db, TransactionTemplate transaction, Records records, SavedReports saved, Builder builder, ActAs people, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.transaction = transaction;
        this.records = records;
        this.saved = saved;
        this.builder = builder;
        this.people = people;
        this.webUrl = webUrl;
    }

    private static String random(UUID first) {
        var bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        var all = first == null ? bytes : ByteBuffer.allocate(40).putLong(first.getMostSignificantBits()).putLong(first.getLeastSignificantBits()).put(bytes).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(all);
    }

    private static UUID company(String code) {
        try {
            var bytes = ByteBuffer.wrap(Base64.getUrlDecoder().decode(code));
            if (bytes.remaining() != 40) throw Problem.notFound();
            return new UUID(bytes.getLong(), bytes.getLong());
        } catch (IllegalArgumentException e) {
            throw Problem.notFound();
        }
    }

    static String sign(String secret, UUID who, long until) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((who + "." + until).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- for the person who shares it

    List<Choice> choices(String source) { return records.fields(source, List.of()).stream().filter(f -> f.kind() == Field.Kind.LINK).map(f -> new Choice(f.name(), f.title(), CONTACT.equals(f.linkTo()))).toList(); }

    List<Chart> of(UUID report) {
        saved.one(report);
        var me = Actor.current().userId();
        return db.fetch("SELECT c.id, c.title, c.code, c.sealed, c.per_field, c.in_portal, u.name, c.made_by FROM reports.outside_chart c JOIN platform.app_user u ON u.id = c.made_by WHERE c.saved_id = ?::uuid ORDER BY c.id", report)
                .map(r -> {
                    boolean mine = r.get(7, UUID.class).equals(me);
                    return new Chart(r.get(0, UUID.class), r.get(1, String.class), webUrl + "/open/chart/" + r.get(2, String.class), mine && r.get(4) != null ? r.get(3, String.class) : null, r.get(4, String.class), r.get(5, Boolean.class), r.get(6, String.class), mine);
                });
    }

    void add(UUID report, New ask) {
        var one = saved.one(report);
        var title = ask.title() == null || ask.title().isBlank() ? one.name() : ask.title().strip();
        if (title.length() > 120) throw Problem.invalidField("title", "Use at most 120 characters.");
        var per = ask.per() == null || ask.per().isBlank() ? null : ask.per();
        var choice = per == null ? null : choices(one.definition().source()).stream().filter(c -> c.field().equals(per)).findFirst().orElseThrow(() -> Problem.invalidField("per", "Choose who sees it."));
        boolean portal = Boolean.TRUE.equals(ask.inPortal());
        if (portal && (choice == null || !choice.contact())) throw Problem.invalidField("per", "To show it to customers, choose the field that says which customer a record belongs to.");
        db.execute("INSERT INTO reports.outside_chart (company_id, saved_id, title, code, sealed, per_field, in_portal, made_by) VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?::uuid)",
                Actor.current().requireCompany(), report, title, random(Actor.current().requireCompany()), random(null), per, portal, Actor.current().userId());
    }

    // ---- outside

    @Override public String module() { return "reports"; }

    @Override
    public List<Shown> charts(UUID contact) {
        long until = Instant.now().plusSeconds(3600).getEpochSecond();
        return db.fetch("SELECT title, code, sealed FROM reports.outside_chart WHERE in_portal ORDER BY id LIMIT 12")
                .map(r -> new Shown(r.get(0, String.class), "/open/chart/" + r.get(1, String.class) + "?for=" + contact + "&until=" + until + "&sign=" + sign(r.get(2, String.class), contact, until)));
    }

    /** Not in a transaction, as reports open their own. */
    View view(String code, UUID who, Long until, String sign) {
        try (var ignored = Actor.enter(Actor.system(company(code)))) {
            var row = transaction.execute(s -> {
                var r = db.fetchOne("SELECT saved_id, title, sealed, per_field, made_by FROM reports.outside_chart WHERE code = ? AND NOT EXISTS (SELECT 1 FROM platform.company WHERE id = platform.current_company() AND 'reports' = ANY(modules_off))", code);
                if (r == null) throw Problem.notFound();
                return new Row(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, UUID.class));
            });
            if (row.per() != null) {
                if (who == null || until == null || sign == null || !MessageDigest.isEqual(sign(row.secret(), who, until).getBytes(StandardCharsets.UTF_8), sign.getBytes(StandardCharsets.UTF_8))) throw Problem.notAllowed("This address is not complete, so the chart cannot be shown.");
                if (Instant.now().getEpochSecond() > until) throw Problem.notAllowed("This address has ended. Load the page it is on again.");
            }
            var key = code + " " + (row.per() == null ? "" : who);
            var now = Instant.now();
            var known = kept.get(key);
            if (known != null && known.until().isAfter(now)) return known.view();
            View view;
            try {
                view = people.member(row.maker(), () -> make(row, who));
            } catch (Problem e) {
                if (e.status() == 503 || e.status() == 429) throw e;
                throw Problem.notFound();
            }
            if (kept.size() >= KEPT) kept.values().removeIf(k -> !k.until().isAfter(now));
            if (kept.size() < KEPT) kept.put(key, new Kept(now.plusSeconds(MINUTES * 60L), view));
            return view;
        }
    }

    private View make(Row row, UUID who) {
        // Whoever may not share any more shares nothing any more.
        Actor.current().require(ReportsModule.SHARE);
        var d = saved.one(row.saved()).definition();
        if (row.per() != null) {
            var filters = new ArrayList<>(d.filters());
            filters.add(new Records.Filter(row.per(), "is", who.toString()));
            d = new Builder.Definition(d.source(), d.columns(), d.by(), d.across(), d.measures(), filters, d.period(), d.compare(), d.sort(), d.look(), d.extra());
        }
        var made = builder.make(d);
        var result = made.result();
        // Addresses of our own records say nothing to people outside.
        var rows = result.rows().stream().limit(MOST_ROWS).map(r -> new Report.Row(r.values(), r.look(), r.indent(), null)).toList();
        return new View(row.title(), d.look() == null ? "TABLE" : d.look(), new Report.Result(result.columns(), rows, result.note(), result.problem()), made.from(), made.to(), made.madeAt());
    }

    @RestController
    static class Web {
        private final OutsideChartPages pages;
        private final DSLContext db;
        private final SavedReports saved;
        private final Throttle throttle;

        Web(OutsideChartPages pages, DSLContext db, SavedReports saved, Throttle throttle) {
            this.pages = pages;
            this.db = db;
            this.saved = saved;
            this.throttle = throttle;
        }

        record Sheet(List<Chart> charts, List<Choice> choices) {}

        @GetMapping("/api/saved-reports/{report}/outside")
        @Transactional(readOnly = true)
        public Sheet all(@PathVariable UUID report) {
            Actor.current().require(ReportsModule.SHARE);
            return new Sheet(pages.of(report), pages.choices(saved.one(report).definition().source()));
        }

        @PostMapping("/api/saved-reports/{report}/outside")
        @Transactional
        public Sheet add(@PathVariable UUID report, @RequestBody New ask) {
            Actor.current().require(ReportsModule.SHARE);
            pages.add(report, ask);
            return all(report);
        }

        /** Anybody who may share can stop it, also when the person who began has left. */
        @DeleteMapping("/api/saved-reports/{report}/outside/{chart}")
        @Transactional
        public Sheet stop(@PathVariable UUID report, @PathVariable UUID chart) {
            Actor.current().require(ReportsModule.SHARE);
            saved.one(report);
            if (db.execute("DELETE FROM reports.outside_chart WHERE id = ?::uuid AND saved_id = ?::uuid", chart, report) == 0) throw Problem.notFound();
            return all(report);
        }

        @GetMapping("/api/open/charts/{code}")
        ResponseEntity<View> view(@PathVariable String code, @RequestParam(name = "for", required = false) UUID who, @RequestParam(required = false) Long until, @RequestParam(required = false) String sign, HttpServletRequest request) {
            throttle.use("chart", request.getRemoteAddr(), 600);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(pages.view(code, who, until, sign));
        }
    }
}
