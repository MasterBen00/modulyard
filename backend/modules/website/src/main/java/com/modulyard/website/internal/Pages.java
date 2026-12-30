package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.Blocks.Block;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Pages and blog posts: the rules for their records, what is in them, and the change from draft to live. */
@Component
class Pages {

    /** The words around the blocks are published together with them. */
    record Live(String title, String summary, String searchTitle, String searchText, LocalDate date, List<Block> blocks) {}
    record Shown(UUID id, String kind, String address, boolean hidden, Live live) {}
    record Post(String address, String title, String summary, LocalDate date) {}
    record Draft_(UUID id, int version, String title, String kind, String address, String state, List<Block> blocks) {}

    /** Addresses the website itself uses. */
    private static final Set<String> TAKEN = Set.of("shop", "product", "sell", "seller", "basket", "checkout", "order", "account", "blog", "picture", "message", "sitemap", "search");
    private static final TypeReference<List<Block>> BLOCKS = new TypeReference<>() {};

    private final DSLContext db;
    private final JsonMapper json;
    private final Company.Current companies;
    private final History history;
    private final ObjectProvider<Records> records;

    Pages(DSLContext db, JsonMapper json, Company.Current companies, History history, ObjectProvider<Records> records) {
        this.db = db;
        this.json = json;
        this.companies = companies;
        this.history = history;
        this.records = records;
    }

    private static String path(String kind, String address) { return kind.equals("POST") ? "/blog/" + address : "/" + address; }

    void check(Draft d) {
        d.setIfEmpty("kind", "PAGE");
        d.setIfEmpty("state", "DRAFT");
        d.setIfEmpty("date", companies.get().today());
        boolean post = "POST".equals(d.text("kind"));
        if (d.date("publishOn") != null) {
            boolean same = !d.isNew() && d.date("publishOn").equals(d.before().date("publishOn"));
            // Who may not publish cannot do it by choosing a day, or by changing what waits for its day.
            if (!Actor.current().can(WebsiteTypes.PUBLISH)) {
                if (same) d.set("publishOn", null);
                else d.problem("publishOn", "You may not publish.");
            } else if (!same && !d.date("publishOn").isAfter(companies.get().today())) d.problem("publishOn", "Choose a day after today, or publish it now.");
        }
        if (!d.isNew() && !d.before().is("kind", d.text("kind"))) d.problem("kind", "Make a new one instead.");
        if (!d.isNew() && !java.util.Objects.equals(d.before().link("siteId"), d.link("siteId"))) d.problem("siteId", "Make a new one for the other website instead.");
        var typed = d.text("address");
        // "/" is the first page of the website. It is stored as no address.
        var address = typed == null ? Words.address(d.text("title")) : typed.strip().equals("/") ? "" : Words.address(typed);
        if (address.isEmpty() && (post || typed == null || !typed.strip().equals("/"))) {
            d.problem("address", post ? "Give this an address, such as our-new-shop." : "Give this an address, such as about. Use / for the first page.");
            return;
        }
        if (!post && TAKEN.contains(address)) d.problem("address", "The website uses this address itself. Choose another one.");
        if (db.fetchOne("SELECT 1 FROM website.page WHERE kind = ? AND address = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND site_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", d.text("kind"), address, d.isNew() ? null : d.before().id(), d.link("siteId")) != null) {
            d.problem("address", address.isEmpty() ? "There is a first page already." : "Another page has this address.");
        }
        d.set("address", address);
        if (!d.isNew()) {
            var before = d.before();
            if (before.is("state", "LIVE") && List.of("title", "summary", "searchTitle", "searchText", "date").stream().anyMatch(f -> !java.util.Objects.equals(before.get(f), d.get(f)))) d.set("state", "CHANGED");
            var old = before.text("address") == null ? "" : before.text("address");
            if (List.of("LIVE", "CHANGED").contains(before.text("state")) && !old.equals(address)) moved(path(d.text("kind"), old), path(d.text("kind"), address), d.link("siteId"));
        }
    }

    /** People who saved the old address still arrive. */
    void moved(String from, String to, UUID site) {
        // Only the newest way counts, and an address that is used again leads to itself.
        db.execute("UPDATE website.redirect SET archived_at = now() WHERE archived_at IS NULL AND from_path IN (?, ?) AND site_id IS NOT DISTINCT FROM ?::uuid", from, to, site);
        db.execute("UPDATE website.redirect SET to_path = ? WHERE archived_at IS NULL AND to_path = ? AND site_id IS NOT DISTINCT FROM ?::uuid", to, from, site);
        if (from.equals("/")) return;
        var values = new java.util.HashMap<String, Object>(Map.of("fromPath", from, "toPath", to));
        values.put("siteId", site);
        Actor.withModuleRights(() -> records.getObject().make(REDIRECT, values));
    }

    void checkRedirect(Draft d) {
        var from = Words.line(d.text("fromPath"), 500);
        if (from != null) {
            from = "/" + from.replaceAll("^/+|/+$", "");
            if (!from.matches("/[^ ?#]+")) d.problem("fromPath", "Enter the old address on this website, such as /old-page.");
            else if (db.fetchOne("SELECT 1 FROM website.redirect WHERE from_path = ? AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND site_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", from, d.isNew() ? null : d.before().id(), d.link("siteId")) != null) d.problem("fromPath", "There is a rule for this address already.");
            d.set("fromPath", from);
        }
        var to = Words.link(d.text("toPath"));
        if (to == null && d.text("toPath") != null) d.problem("toPath", "Enter an address such as /new-page or https://example.com.");
        else if (to != null && to.equals(from)) d.problem("toPath", "This is the same address.");
        else d.set("toPath", to);
    }

    String redirect(String path) {
        var row = db.fetchOne("SELECT to_path FROM website.redirect WHERE from_path = ? AND archived_at IS NULL AND site_id IS NOT DISTINCT FROM website.this_site()", path);
        return row == null ? null : row.get(0, String.class);
    }

    // ---- editing

    private List<Block> blocks(JSONB data) { return data == null ? List.of() : json.readValue(data.data(), BLOCKS); }

    Draft_ draft(UUID id) {
        var page = records.getObject().get(PAGE, id);
        return new Draft_(id, page.version(), page.text("title"), page.text("kind"), page.text("address"), page.text("state"), blocks(db.fetchSingle("SELECT draft FROM website.page WHERE id = ?::uuid", id).get(0, JSONB.class)));
    }

    /** @param version what the person started from, so two people never overwrite each other */
    void save(UUID id, int version, List<Block> blocks) {
        var page = records.getObject().lock(PAGE, id);
        if (page.version() != version) throw Problem.conflict("Somebody else changed this page meanwhile. Open it again to see their changes.");
        var clean = Blocks.clean(blocks);
        db.execute("UPDATE website.page SET draft = ?::jsonb, publish_on = CASE WHEN ?::boolean THEN publish_on END, version = version + 1, updated_at = now(), state = CASE state WHEN 'LIVE' THEN 'CHANGED' ELSE state END WHERE id = ?::uuid", json.writeValueAsString(clean), Actor.current().can(WebsiteTypes.PUBLISH), id);
        history.add(PAGE, id, "content changed");
    }

    /** The page as it would be online after publishing. */
    Live draftAsLive(Rec page) {
        var blocks = blocks(db.fetchSingle("SELECT draft FROM website.page WHERE id = ?::uuid", page.id()).get(0, JSONB.class));
        return new Live(page.text("title"), page.text("summary"), page.text("searchTitle"), page.text("searchText"), page.date("date"), blocks);
    }

    /** A test compares with what is online, so it ends when that changes. */
    private void endTest(UUID page) { db.execute("UPDATE website.page_test SET state = 'ENDED', ended_at = now() WHERE page_id = ?::uuid AND state = 'RUNNING'", page); }

    void publish(Rec page) {
        var live = draftAsLive(page);
        if (live.blocks().isEmpty()) throw Problem.conflict("This page is still empty. Add something to it first.");
        endTest(page.id());
        db.execute("UPDATE website.page SET live = ?::jsonb WHERE id = ?::uuid", json.writeValueAsString(live), page.id());
        db.execute("INSERT INTO website.page_version (company_id, page_id, live, user_id) VALUES (?::uuid, ?::uuid, ?::jsonb, ?::uuid)", Actor.current().requireCompany(), page.id(), json.writeValueAsString(live), Actor.current().userId());
        db.execute("DELETE FROM website.page_version WHERE page_id = ?::uuid AND id NOT IN (SELECT id FROM website.page_version WHERE page_id = ?::uuid ORDER BY id DESC LIMIT 50)", page.id(), page.id());
        var values = new java.util.HashMap<String, Object>(Map.of("state", "LIVE", "publishedAt", java.time.OffsetDateTime.now()));
        values.put("publishOn", null);
        records.getObject().set(PAGE, page.id(), values, "published");
    }

    record Version(UUID id, java.time.OffsetDateTime at, String by, String title) {}

    List<Version> versions(UUID page) {
        records.getObject().get(PAGE, page);
        return db.resultQuery("SELECT v.id, v.made_at, u.name, v.live->>'title' FROM website.page_version v LEFT JOIN platform.app_user u ON u.id = v.user_id WHERE v.page_id = ?::uuid ORDER BY v.made_at DESC, v.id DESC", page)
                .fetch(r -> new Version(r.get(0, UUID.class), r.get(1, java.time.OffsetDateTime.class), r.get(2, String.class), r.get(3, String.class)));
    }

    /** An earlier state becomes the draft. Visitors see it after publishing. */
    void bringBack(UUID id, UUID version) {
        var page = records.getObject().lock(PAGE, id);
        var row = db.fetchOne("SELECT live FROM website.page_version WHERE id = ?::uuid AND page_id = ?::uuid", version, id);
        if (row == null) throw Problem.notFound();
        bringBack(page, json.readValue(row.get(0, JSONB.class).data(), Live.class));
    }

    /** Puts exactly this online, whatever the draft says by now. */
    void use(Rec page, Live live) {
        bringBack(page, live);
        publish(records.getObject().lock(PAGE, page.id()));
    }

    private void bringBack(Rec page, Live old) {
        db.execute("UPDATE website.page SET draft = ?::jsonb WHERE id = ?::uuid", json.writeValueAsString(old.blocks()), page.id());
        var values = new java.util.HashMap<String, Object>(Map.of("title", old.title(), "date", old.date(), "state", page.is("state", "LIVE") ? "CHANGED" : page.text("state")));
        values.put("summary", old.summary());
        values.put("searchTitle", old.searchTitle());
        values.put("searchText", old.searchText());
        records.getObject().set(PAGE, page.id(), values, "another version brought back");
    }

    /** Pages whose day has come. An empty one waits until something is on it. */
    void publishDue(LocalDate today) {
        for (var id : db.fetch("SELECT id FROM website.page WHERE archived_at IS NULL AND publish_on <= ?::date AND draft <> '[]' ORDER BY publish_on, id", today).getValues(0, UUID.class)) publish(records.getObject().lock(PAGE, id));
    }

    /** Back to what visitors see now. */
    void drop(Rec page) {
        var live = live(page.id());
        db.execute("UPDATE website.page SET draft = ?::jsonb WHERE id = ?::uuid", json.writeValueAsString(live.blocks()), page.id());
        var values = new java.util.HashMap<String, Object>(Map.of("title", live.title(), "date", live.date(), "state", "LIVE"));
        values.put("summary", live.summary());
        values.put("searchTitle", live.searchTitle());
        values.put("searchText", live.searchText());
        records.getObject().set(PAGE, page.id(), values, "changes thrown away");
    }

    private Live live(UUID id) { return json.readValue(db.fetchSingle("SELECT live FROM website.page WHERE id = ?::uuid", id).get(0, JSONB.class).data(), Live.class); }

    void offline(Rec page) {
        endTest(page.id());
        records.getObject().set(PAGE, page.id(), Map.of("state", "OFFLINE"), "taken offline");
    }

    // ---- what visitors see

    private static final String LIVE = " FROM website.page WHERE state IN ('LIVE', 'CHANGED') AND archived_at IS NULL AND site_id IS NOT DISTINCT FROM website.this_site() AND kind = ? ";

    Shown shown(String kind, String address) {
        return db.resultQuery("SELECT id, address, hidden, live" + LIVE + "AND address = ?" + (kind.equals("POST") ? " AND (live->>'date')::date <= ?::date" : " AND ?::date IS NOT NULL"), kind, address, companies.get().today())
                .fetchOne(r -> new Shown(r.get(0, UUID.class), kind, r.get(1, String.class), r.get(2, Boolean.class), json.readValue(r.get(3, JSONB.class).data(), Live.class)));
    }

    List<Post> posts(int page, int size) {
        return db.resultQuery("SELECT address, live->>'title', live->>'summary', (live->>'date')::date" + LIVE + "AND NOT hidden AND (live->>'date')::date <= ?::date ORDER BY (live->>'date')::date DESC, id DESC LIMIT ? OFFSET ?", "POST", companies.get().today(), size, page * size)
                .fetch(r -> new Post(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, LocalDate.class)));
    }

    /** @return each path search engines should know, and when it changed */
    Map<String, LocalDate> known() {
        var found = new java.util.LinkedHashMap<String, LocalDate>();
        for (var kind : List.of("PAGE", "POST")) for (var r : db.fetch("SELECT address, published_at::date" + LIVE + "AND NOT hidden AND (kind = 'PAGE' OR (live->>'date')::date <= ?::date) ORDER BY address LIMIT 20000", kind, companies.get().today())) {
            found.put(r.get(0, String.class).isEmpty() ? "" : path(kind, r.get(0, String.class)), r.get(1, LocalDate.class));
        }
        return found;
    }
}
