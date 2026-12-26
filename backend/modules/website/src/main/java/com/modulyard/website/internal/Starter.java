package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.Blocks.Block;
import com.modulyard.website.internal.Blocks.Item;
import com.modulyard.website.internal.Sites.Link;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Makes a first version, so nobody starts from an empty page. */
@Component
class Starter {

    private final DSLContext db;
    private final Records records;
    private final Pages pages;
    private final Sites sites;

    Starter(DSLContext db, Records records, Pages pages, Sites sites) {
        this.db = db;
        this.records = records;
        this.pages = pages;
        this.sites = sites;
    }

    static Block block(String kind, String title, String text, String button, String to, String look, Item... items) { return new Block(kind, title, text, null, null, button, to, look, null, null, List.of(items)); }
    static Item item(String title, String text) { return new Item(title, text, null, null, null); }

    UUID page(String title, String kind, String address, String summary, List<Block> blocks) {
        var values = new java.util.HashMap<String, Object>(Map.of("title", title, "kind", kind, "address", address));
        values.put("summary", summary);
        values.put("siteId", sites.now());
        var id = records.create(PAGE, values);
        pages.save(id, records.get(PAGE, id).version(), blocks);
        return id;
    }

    /** The pages are drafts. Somebody reads them before the world does. */
    void make() { make(null); }

    void make(UUID other) {
        try (var here = sites.at(other)) { write(other); }
    }

    private void write(UUID other) {
        var site = sites.need();
        if (db.fetchOne("SELECT 1 FROM website.page WHERE archived_at IS NULL AND site_id IS NOT DISTINCT FROM ?::uuid LIMIT 1", other) != null) throw Problem.conflict("There are pages already.");
        var home = new ArrayList<Block>();
        home.add(block("HERO", "Welcome to " + site.name(), site.tagline() == null ? "Say in one or two sentences what you do, and for whom." : site.tagline(), site.shop() ? "See our products" : "Contact us", site.shop() ? "/shop" : "/contact", "CENTER"));
        if (site.shop()) home.add(block("CATEGORIES", "Shop by category", null, null, null, null));
        if (site.shop()) home.add(block("PRODUCTS", "Popular now", null, "See all", "/shop", "FEATURED"));
        home.add(block("COLUMNS", "Why people choose us", null, null, null, "CARDS", item("Good work", "Tell what you are good at."), item("Fair prices", "Tell what people get for their money."), item("Close to you", "Tell where you work and when you are open.")));
        home.add(block("BUTTON", null, null, "Write to us", "/contact", "CENTER"));
        page("Home", "PAGE", "/", null, home);
        page("About us", "PAGE", "about", null, List.of(block("TEXT", "About " + site.name(), "Tell your story here: how you started, who works with you, and what matters to you.\n\nPeople like to know who they buy from.", null, null, "LEFT")));
        page("Contact", "PAGE", "contact", null, List.of(block("CONTACT", "Contact", null, null, null, null), block("FORM", "Write to us", "We answer as soon as we can.", "Send", null, null)));
        if (!site.header().isEmpty()) return;
        var menu = new ArrayList<Link>();
        if (site.shop()) menu.add(new Link("Shop", "/shop"));
        menu.add(new Link("About us", "/about"));
        menu.add(new Link("Contact", "/contact"));
        if (other == null) sites.menu(menu);
        else records.set(com.modulyard.website.Website.OTHER_SITE, other, Map.of("links", menu.stream().map(l -> Map.<String, Object>of("menu", "TOP", "title", l.title(), "leadsTo", l.to())).toList()), "first menu");
    }
}
