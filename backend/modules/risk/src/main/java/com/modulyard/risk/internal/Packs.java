package com.modulyard.risk.internal;

import static com.modulyard.risk.Risk.DUTY;
import static com.modulyard.risk.Risk.REQUIREMENT;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sets of requirements as files, so an expert writes and checks them once and many companies use them. A newer version changes only words
 * that nobody here changed, and what it changes has to be looked at again.
 */
@RestController
@RequestMapping("/api/risk/packs")
class Packs {

    static final String FORMAT = "modulyard-requirements/1";
    private static final Set<String> SOURCES = Set.of("LAW", "BUYER", "STANDARD", "COMPANY"), UNITS = Set.of("DAY", "WEEK", "MONTH", "YEAR");

    record PackDuty(String key, String name, Integer every, String everyUnit, String instructions) {}
    record Rule(String key, String name, String source, String reference, String url, String detail, List<PackDuty> duties) {}
    /** @param reviewedBy the expert who checked it, as the writer says. We cannot prove it. */
    record Pack(String format, String code, String name, String publisher, String country, Integer version, String reviewedBy, LocalDate reviewedOn, String about, List<Rule> rules) {}
    /** @param here the version that is in use, or null; @param offered the pack itself, when the app brings a version that is not in use yet */
    record Shown(String code, String name, String publisher, String country, String about, String reviewedBy, LocalDate reviewedOn, int rules, Integer here, OffsetDateTime since, Pack offered) {}
    /** @param state NEW, CHANGED, SAME or GONE */
    record Step(String key, String name, String detail, String reference, String state, int duties) {}
    record Look(Pack pack, Integer here, List<Step> steps) {}
    record Install(Pack pack, UUID assigneeId, Boolean duties) {}
    record Done(int added, int changed, int gone, int duties) {}
    record Make(String name, String publisher, String country, Integer version, String reviewedBy, LocalDate reviewedOn, String about, List<UUID> requirements) {}
    private record Here(UUID id, Pack pack, Map<String, UUID> rules, OffsetDateTime since) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final JsonMapper json;
    private final List<Pack> own;

    Packs(DSLContext db, Records records, Company.Current companies, JsonMapper json) throws IOException {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.json = json;
        var found = new ArrayList<Pack>();
        for (var file : new PathMatchingResourcePatternResolver(getClass().getClassLoader()).getResources("classpath*:risk/packs/*.json")) try (var in = file.getInputStream()) { found.add(clean(json.readValue(in, Pack.class))); }
        this.own = List.copyOf(found);
    }

    private static void allowed() {
        Actor.current().require(RiskTypes.SETTINGS);
        Actor.current().require(REQUIREMENT + ".edit");
    }

    // ---- reading

    private static String line(String text, int most, String what, boolean needed) {
        var clean = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        if (clean.isEmpty() && needed) throw Problem.invalidField("pack", "This set has no " + what + ".");
        if (clean.length() > most) throw Problem.invalidField("pack", "A text in this set is too long: " + what + ".");
        return clean.isEmpty() ? null : clean;
    }

    private static String key(String key, Set<String> seen) {
        if (key == null || !key.matches("[a-z0-9][a-z0-9._-]{0,79}") || !seen.add(key)) throw Problem.invalidField("pack", "Each rule and duty of a set needs a key of its own, made of small letters, digits and dashes.");
        return key;
    }

    /** A file comes from anywhere, so only what we know gets in. */
    static Pack clean(Pack p) {
        if (p == null || !FORMAT.equals(p.format())) throw Problem.invalidField("pack", "This is no set of requirements for this app.");
        if (p.version() == null || p.version() < 1) throw Problem.invalidField("pack", "This set has no version.");
        if (p.rules() == null || p.rules().isEmpty() || p.rules().size() > 1000) throw Problem.invalidField("pack", "A set has between 1 and 1,000 requirements.");
        var keys = new HashSet<String>();
        var rules = new ArrayList<Rule>();
        for (var r : p.rules()) {
            if (r == null || !SOURCES.contains(String.valueOf(r.source()))) throw Problem.invalidField("pack", "A requirement does not say who asks it.");
            var url = line(r.url(), 1000, "address", false);
            if (url != null && !url.matches("(?i)https?://\\S+")) throw Problem.invalidField("pack", "An address in this set does not start with https://.");
            var detail = r.detail() == null || r.detail().isBlank() ? null : r.detail().strip();
            if (detail != null && detail.length() > 10_000) throw Problem.invalidField("pack", "A text in this set is too long.");
            var duties = new ArrayList<PackDuty>();
            for (var d : r.duties() == null ? List.<PackDuty>of() : r.duties()) {
                if (d == null || d.every() == null || d.every() < 1 || d.every() > 1000 || !UNITS.contains(String.valueOf(d.everyUnit()))) throw Problem.invalidField("pack", "A duty does not say how often it is due.");
                duties.add(new PackDuty(key(d.key(), keys), line(d.name(), 200, "name of a duty", true), d.every(), d.everyUnit(), d.instructions() == null || d.instructions().isBlank() ? null : d.instructions().strip()));
            }
            if (duties.size() > 20) throw Problem.invalidField("pack", "A requirement can have up to 20 duties.");
            rules.add(new Rule(key(r.key(), keys), line(r.name(), 200, "name of a requirement", true), r.source(), line(r.reference(), 500, "place where it is written", false), url, detail, duties));
        }
        var code = line(p.code(), 80, "code", true);
        if (!code.matches("[a-z0-9][a-z0-9._-]*")) throw Problem.invalidField("pack", "The code of this set may hold only small letters, digits and dashes.");
        return new Pack(FORMAT, code, line(p.name(), 200, "name", true), line(p.publisher(), 200, "publisher", true), line(p.country(), 100, "country", false), p.version(), line(p.reviewedBy(), 200, "expert", false), p.reviewedOn(), line(p.about(), 1000, "description", false), rules);
    }

    private Here here(String code) {
        var r = db.fetchOne("SELECT id, content::text, installed_at FROM risk.pack WHERE code = ? FOR UPDATE", code);
        if (r == null) return null;
        var id = r.get(0, UUID.class);
        var rules = new HashMap<String, UUID>();
        db.fetch("SELECT key, requirement_id FROM risk.pack_rule WHERE pack_id = ?::uuid", id).forEach(x -> rules.put(x.get(0, String.class), x.get(1, UUID.class)));
        return new Here(id, json.readValue(r.get(1, String.class), Pack.class), rules, r.get(2, OffsetDateTime.class));
    }

    private static Rule rule(Pack p, String key) { return p.rules().stream().filter(r -> r.key().equals(key)).findFirst().orElse(null); }
    private static boolean same(Rule a, Rule b) { return a != null && Objects.equals(a.name(), b.name()) && a.source().equals(b.source()) && Objects.equals(a.reference(), b.reference()) && Objects.equals(a.url(), b.url()) && Objects.equals(a.detail(), b.detail()); }

    private static Shown shown(Pack p, Here here, Pack offered) {
        return new Shown(p.code(), p.name(), p.publisher(), p.country(), p.about(), p.reviewedBy(), p.reviewedOn(), p.rules().size(), here == null ? null : here.pack().version(), here == null ? null : here.since(), offered);
    }

    @GetMapping
    @Transactional
    public List<Shown> all() {
        allowed();
        var all = new ArrayList<Shown>();
        var codes = new HashSet<String>();
        for (var p : own) {
            codes.add(p.code());
            var here = here(p.code());
            boolean newer = here == null || p.version() > here.pack().version();
            all.add(shown(newer ? p : here.pack(), here, newer ? p : null));
        }
        for (var code : db.fetch("SELECT code FROM risk.pack ORDER BY code")) if (codes.add(code.get(0, String.class))) {
            var here = here(code.get(0, String.class));
            all.add(shown(here.pack(), here, null));
        }
        return all;
    }

    @PostMapping("/look")
    @Transactional
    public Look look(@RequestBody Pack sent) {
        allowed();
        var p = clean(sent);
        var here = here(p.code());
        if (here != null && here.pack().version() > p.version()) throw Problem.conflict("You already use version " + here.pack().version() + " of this set, which is newer.");
        var steps = new ArrayList<Step>();
        for (var r : p.rules()) steps.add(new Step(r.key(), r.name(), r.detail(), r.reference(), here == null || rule(here.pack(), r.key()) == null ? "NEW" : same(rule(here.pack(), r.key()), r) ? "SAME" : "CHANGED", r.duties().size()));
        if (here != null) for (var r : here.pack().rules()) if (rule(p, r.key()) == null) steps.add(new Step(r.key(), r.name(), r.detail(), r.reference(), "GONE", 0));
        return new Look(p, here == null ? null : here.pack().version(), steps);
    }

    // ---- taking it in

    private static Map<String, Object> values(Rule r) {
        var v = new HashMap<String, Object>();
        v.put("name", r.name());
        v.put("source", r.source());
        v.put("reference", r.reference());
        v.put("url", r.url());
        v.put("detail", r.detail());
        return v;
    }

    @PostMapping("/install")
    @Transactional
    public Done install(@RequestBody Install ask) {
        allowed();
        var look = look(ask.pack());
        var p = look.pack();
        var here = here(p.code());
        var company = Actor.current().requireCompany();
        boolean withDuties = Boolean.TRUE.equals(ask.duties());
        var who = ask.assigneeId() == null ? Actor.current().userId() : ask.assigneeId();
        if (withDuties) Actor.current().require(DUTY + ".edit");
        var pack = db.fetchSingle("""
                INSERT INTO risk.pack (company_id, code, version, content, installed_by) VALUES (?::uuid, ?, ?, ?::jsonb, ?::uuid)
                ON CONFLICT (company_id, code) DO UPDATE SET version = excluded.version, content = excluded.content, installed_by = excluded.installed_by, installed_at = now() RETURNING id""",
                company, p.code(), p.version(), json.writeValueAsString(p), Actor.current().userId()).get(0, UUID.class);
        int added = 0, changed = 0, gone = 0, duties = 0;
        var today = companies.get().today();
        for (var r : p.rules()) {
            var old = here == null ? null : rule(here.pack(), r.key());
            var id = here == null ? null : here.rules().get(r.key());
            if (id == null) {
                var v = values(r);
                v.put("state", "UNKNOWN");
                v.put("assigneeId", ask.assigneeId());
                id = records.create(REQUIREMENT, v);
                db.execute("INSERT INTO risk.pack_rule (company_id, pack_id, key, requirement_id) VALUES (?::uuid, ?::uuid, ?, ?::uuid)", company, pack, r.key(), id);
                added++;
            } else if (old != null && !same(old, r)) {
                var now = records.get(REQUIREMENT, id);
                var before = values(old);
                var next = values(r);
                // Words that somebody here changed stay theirs.
                next.entrySet().removeIf(e -> !Objects.equals(now.get(e.getKey()), before.get(e.getKey())) || Objects.equals(e.getValue(), before.get(e.getKey())));
                next.put("state", "UNKNOWN");
                records.set(REQUIREMENT, id, next, "Changed in version " + p.version() + " of “" + p.name() + "”. Check again whether we meet it.");
                changed++;
            }
            if (withDuties) for (var d : r.duties()) if (old == null || old.duties().stream().noneMatch(x -> x.key().equals(d.key()))) {
                var v = new HashMap<String, Object>(Map.of("name", d.name(), "requirementId", id, "assigneeId", who, "every", d.every(), "everyUnit", d.everyUnit(), "startOn", today.plusMonths(1), "daysBefore", 7, "countFrom", "FIXED", "proofNeeded", true));
                v.put("instructions", d.instructions());
                records.create(DUTY, v);
                duties++;
            }
        }
        // Nothing is thrown away: only the company knows whether it still wants the rule.
        if (here != null) for (var r : here.pack().rules()) if (rule(p, r.key()) == null && here.rules().get(r.key()) != null) {
            records.set(REQUIREMENT, here.rules().get(r.key()), Map.of("state", "UNKNOWN"), "Not in version " + p.version() + " of “" + p.name() + "” any more. Archive it when you do not need it.");
            db.execute("DELETE FROM risk.pack_rule WHERE pack_id = ?::uuid AND key = ?", pack, r.key());
            gone++;
        }
        return new Done(added, changed, gone, duties);
    }

    // ---- writing one, for experts

    @PostMapping("/make")
    @Transactional(readOnly = true)
    public Pack make(@RequestBody Make ask) {
        allowed();
        if (ask.name() == null || ask.name().isBlank()) throw Problem.invalidField("name", "Enter a name.");
        if (ask.publisher() == null || ask.publisher().isBlank()) throw Problem.invalidField("publisher", "Enter who writes this set.");
        var rules = new ArrayList<Rule>();
        var ids = ask.requirements() == null || ask.requirements().isEmpty() ? db.fetch("SELECT id FROM risk.requirement WHERE archived_at IS NULL ORDER BY id LIMIT 1000").getValues(0, UUID.class) : ask.requirements();
        if (ids.isEmpty()) throw Problem.invalid("Write some requirements first.");
        for (var id : ids) {
            var r = records.get(REQUIREMENT, id);
            var duties = new ArrayList<PackDuty>();
            // The id stays the same, so the next version of the set knows what is what.
            db.fetch("SELECT id, name, every, every_unit, instructions FROM risk.duty WHERE requirement_id = ?::uuid AND archived_at IS NULL ORDER BY id LIMIT 20", id)
                    .forEach(d -> duties.add(new PackDuty("d-" + d.get(0, UUID.class), d.get(1, String.class), d.get(2, Integer.class), d.get(3, String.class), d.get(4, String.class))));
            rules.add(new Rule("r-" + id, r.text("name"), r.text("source"), r.text("reference"), r.text("url"), r.text("detail"), duties));
        }
        var code = (ask.publisher() + " " + ask.name()).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (code.isEmpty()) code = "set-" + Actor.current().requireCompany();
        return clean(new Pack(FORMAT, code.length() > 80 ? code.substring(0, 80) : code, ask.name(), ask.publisher(), ask.country(), ask.version() == null ? 1 : ask.version(), ask.reviewedBy(), ask.reviewedOn(), ask.about(), rules));
    }
}
