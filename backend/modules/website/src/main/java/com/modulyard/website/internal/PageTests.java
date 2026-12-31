package com.modulyard.website.internal;

import static com.modulyard.website.Website.PAGE;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Daily;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** Shows two versions of a page, one to each half of the visitors. Works without cookies: a visitor keeps a version for one day, and the goal counts on the same day. */
@Component
class PageTests implements Daily {

    private final DSLContext db;
    private final JsonMapper json;
    private final Company.Current companies;

    PageTests(DSLContext db, JsonMapper json, Company.Current companies) {
        this.db = db;
        this.json = json;
        this.companies = companies;
    }

    /** @param word null for programs, which always see the usual page */
    Pages.Shown choose(Pages.Shown page, byte[] word) {
        if (page == null || word == null) return page;
        var test = db.fetchOne("SELECT id, other FROM website.page_test WHERE page_id = ?::uuid AND state = 'RUNNING'", page.id());
        if (test == null) return page;
        // The last byte of a fingerprint is even as often as odd, and the test's own id keeps two tests apart.
        var hash = Tokens.hash(test.get(0) + java.util.HexFormat.of().formatHex(word));
        var version = (hash[hash.length - 1] & 1) == 0 ? "A" : "B";
        var known = db.fetchOne("SELECT version FROM website.page_test_visitor WHERE test_id = ?::uuid AND word = ?", test.get(0), word);
        if (known != null) version = known.get(0, String.class);
        else if (db.execute("INSERT INTO website.page_test_visitor (company_id, test_id, day, word, version) VALUES (?::uuid, ?::uuid, ?::date, ?, ?) ON CONFLICT DO NOTHING", Actor.current().requireCompany(), test.get(0), companies.get().today(), word, version) > 0)
            db.execute(version.equals("A") ? "UPDATE website.page_test SET seen_a = seen_a + 1 WHERE id = ?::uuid" : "UPDATE website.page_test SET seen_b = seen_b + 1 WHERE id = ?::uuid", test.get(0));
        return version.equals("A") ? page : new Pages.Shown(page.id(), page.kind(), page.address(), page.hidden(), json.readValue(test.get(1, JSONB.class).data(), Pages.Live.class));
    }

    /** @param path only for the goal PAGE */
    void reached(String goal, String path, byte[] word) {
        if (word == null) return;
        for (var hit : db.fetch("""
                UPDATE website.page_test_visitor v SET done = true FROM website.page_test t WHERE t.id = v.test_id AND t.state = 'RUNNING' AND v.word = ? AND NOT v.done AND t.goal = ? AND t.goal_path IS NOT DISTINCT FROM ? RETURNING t.id, v.version""", word, goal, path))
            db.execute(hit.get(1, String.class).equals("A") ? "UPDATE website.page_test SET done_a = done_a + 1 WHERE id = ?::uuid" : "UPDATE website.page_test SET done_b = done_b + 1 WHERE id = ?::uuid", hit.get(0));
    }

    @Override
    public void run(LocalDate today) { db.execute("DELETE FROM website.page_test_visitor WHERE day < ?::date", today); }

    /** How sure we are that the two halves really differ, from 0 to 1. Compares two shares, as is usual for such tests. */
    static double sure(int seenA, int doneA, int seenB, int doneB) {
        if (seenA == 0 || seenB == 0) return 0;
        double all = (double) (doneA + doneB) / (seenA + seenB), spread = Math.sqrt(all * (1 - all) * (1.0 / seenA + 1.0 / seenB));
        if (spread == 0) return 0;
        double z = Math.abs((double) doneA / seenA - (double) doneB / seenB) / spread;
        // Abramowitz and Stegun 7.1.26 for the error function; exact to about 0.0000002.
        double x = z / Math.sqrt(2), t = 1 / (1 + 0.3275911 * x);
        return 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x);
    }

    @RestController
    @RequestMapping("/api/website/pages/{page}/tests")
    static class Web {

        /** @param verdict EARLY, EQUAL, A or B */
        record Test(UUID id, String state, String goal, String path, String used, OffsetDateTime startedAt, OffsetDateTime endedAt, int seenA, int seenB, int doneA, int doneB, String verdict, int sure) {}
        record Start(String goal, String path) {}
        record End(String use) {}

        private final DSLContext db;
        private final Pages pages;
        private final JsonMapper json;
        private final Records records;
        private final History history;

        Web(DSLContext db, Pages pages, JsonMapper json, Records records, History history) {
            this.db = db;
            this.pages = pages;
            this.json = json;
            this.records = records;
            this.history = history;
        }

        @GetMapping
        @Transactional(readOnly = true)
        public List<Test> all(@PathVariable UUID page) {
            records.get(PAGE, page);
            return db.fetch("SELECT id, state, goal, goal_path, used, started_at, ended_at, seen_a, seen_b, done_a, done_b FROM website.page_test WHERE page_id = ?::uuid ORDER BY id DESC LIMIT 20", page).map(r -> {
                int seenA = r.get(7, Integer.class), seenB = r.get(8, Integer.class), doneA = r.get(9, Integer.class), doneB = r.get(10, Integer.class);
                double sure = sure(seenA, doneA, seenB, doneB);
                // With a handful of people on each side even a large difference means nothing.
                boolean early = Math.min(seenA, seenB) < 100 || doneA + doneB < 20;
                var verdict = early ? "EARLY" : sure < 0.95 ? "EQUAL" : (double) doneA / seenA > (double) doneB / seenB ? "A" : "B";
                return new Test(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, OffsetDateTime.class), r.get(6, OffsetDateTime.class), seenA, seenB, doneA, doneB, verdict, (int) Math.floor(sure * 100));
            });
        }

        @PostMapping
        @Transactional
        public void start(@PathVariable UUID page, @RequestBody Start ask) {
            Actor.current().require(WebsiteTypes.PUBLISH);
            var one = records.lock(PAGE, page);
            if (!one.is("state", "CHANGED")) throw Problem.conflict("Change the page first, but do not publish it. The test then compares your changes with the page that is online.");
            if (db.fetchOne("SELECT 1 FROM website.page_test WHERE page_id = ?::uuid AND state = 'RUNNING' LIMIT 1", page) != null) throw Problem.conflict("A test of this page is running already.");
            if (ask.goal() == null || !List.of("ORDER", "MESSAGE", "PAGE").contains(ask.goal())) throw Problem.invalidField("goal", "Choose what should happen more often.");
            String path = null;
            if (ask.goal().equals("PAGE")) {
                path = ask.path() == null || ask.path().isBlank() ? null : "/" + ask.path().strip().replaceAll("^/+|/+$", "");
                if (path == null || path.length() > 300 || !path.matches("/[^ ?#]*")) throw Problem.invalidField("path", "Enter an address on this website, such as /contact.");
            }
            var other = pages.draftAsLive(one);
            db.execute("INSERT INTO website.page_test (company_id, page_id, other, goal, goal_path) VALUES (?::uuid, ?::uuid, ?::jsonb, ?, ?)", Actor.current().requireCompany(), page, json.writeValueAsString(other), ask.goal(), path);
            history.add(PAGE, page, "started a test of two versions");
        }

        @PostMapping("/{id}/end")
        @Transactional
        public void end(@PathVariable UUID page, @PathVariable UUID id, @RequestBody End ask) {
            Actor.current().require(WebsiteTypes.PUBLISH);
            var one = records.lock(PAGE, page);
            var row = db.fetchOne("SELECT other FROM website.page_test WHERE id = ?::uuid AND page_id = ?::uuid AND state = 'RUNNING' FOR UPDATE", id, page);
            if (row == null) throw Problem.conflict("This test has ended already.");
            if (!"A".equals(ask.use()) && !"B".equals(ask.use())) throw Problem.invalid("Choose which version stays online.");
            db.execute("UPDATE website.page_test SET state = 'ENDED', ended_at = now(), used = ? WHERE id = ?::uuid", ask.use(), id);
            history.add(PAGE, page, "ended the test, " + (ask.use().equals("A") ? "the page stays as it was" : "the new version goes online"));
            if (ask.use().equals("B")) pages.use(one, json.readValue(row.get(0, JSONB.class).data(), Pages.Live.class));
        }
    }
}
