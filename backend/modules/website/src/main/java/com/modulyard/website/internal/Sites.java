package com.modulyard.website.internal;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** How the website looks and how its store works. One for each company. */
@Component
class Sites {

    record Link(String title, String to) {}

    /** @param trade business customers: NO, ALSO, or ONLY them; @param api the store can be read as data; @param apiSites the websites and apps that may do so; @param changes counts saves, so browsers know when the style is new; @param warehouse where the store's goods are, or null for all of them; @param design how the parts are arranged; @param feed others may read all products as one list */
    record Site(String address, boolean online, boolean shop, String name, String tagline, String description, String color, String font, String corners, UUID logo, List<Link> header, List<Link> footer, String footerText,
            String email, String phone, String place, String hours, boolean taxIncluded, UUID warehouse, boolean payCash, boolean payBank, boolean payTest, String bankText, UUID account, UUID cash,
            int holdHours, int returnDays, boolean invoices, String termsLink, int changes, boolean remind, String trade, boolean api, List<String> apiSites, boolean payCard, String look, String design, boolean feed, Looks looks) {

        Site {
            if (looks == null) looks = Looks.NONE;
        }

        /** The same website with another look. What is not a look stays as it was. */
        Site looking(String color, String font, String corners, String look, String design, UUID logo, Looks looks) {
            // Something half typed is left out here, and said when it is saved.
            return new Site(address, online, shop, name, tagline, description, color != null && color.matches("#[0-9a-fA-F]{6}") ? color.toLowerCase(java.util.Locale.ROOT) : this.color, Looks.LETTERS.contains(String.valueOf(font)) ? font : this.font, corners == null ? this.corners : corners, logo, header, footer, footerText, email, phone, place, hours, taxIncluded, warehouse, payCash, payBank, payTest,
                    bankText, account, cash, holdHours, returnDays, invoices, termsLink, changes, remind, trade, api, apiSites, payCard, look, DESIGNS.contains(String.valueOf(design)) ? design : "CLEAN", feed, looks == null ? Looks.NONE : looks.clean(new HashMap<>()));
        }

        /** In front of every address of the website. */
        String base() { return "/s/" + address; }
        boolean asks() { return trade != null && !trade.equals("NO"); }
        /** Nobody else sees prices or can order. */
        boolean closed() { return "ONLY".equals(trade); }
    }

    private static final TypeReference<List<Link>> LINKS = new TypeReference<>() {};
    static final Set<String> DESIGNS = Set.of("CLEAN", "FASHION", "FOOD", "TECH", "HOME", "PLAY");
    private static final Set<String> TAKEN = Set.of("admin", "api", "app", "assets", "open", "www", "mail");

    /** Another website, one on the developer's own computer, or an app on a phone. */
    private static final String PLACE = "https://[a-z0-9.-]+(:[0-9]{1,5})?|http://(localhost|127\\.0\\.0\\.1)(:[0-9]{1,5})?|(?!(https?|file|data|javascript|blob|ftp|wss?|about|vbscript)://)[a-z][a-z0-9.+-]{1,60}://";

    private final DSLContext db;
    private final JsonMapper json;
    private final Company.Current companies;
    private final ObjectProvider<Goods> goods;
    private final String webUrl;

    Sites(DSLContext db, JsonMapper json, Company.Current companies, ObjectProvider<Goods> goods, @Value("${modulyard.web-url}") String webUrl) {
        this.db = db;
        this.json = json;
        this.companies = companies;
        this.goods = goods;
        this.webUrl = webUrl.replaceAll("/+$", "");
    }

    /** @param other which of the company's other websites this is, or null for its main one */
    record Found(UUID company, UUID other) {}

    /** Which website has this address, or null. Nobody is acting yet, so the database shows this one row only. */
    Found company(String address) {
        db.execute("SELECT set_config('modulyard.site', ?, true)", address);
        var row = db.fetchOne("SELECT company_id, NULL::uuid FROM website.site WHERE address = ? UNION ALL SELECT company_id, id FROM website.other_site WHERE address = ? AND archived_at IS NULL LIMIT 1", address, address);
        return row == null ? null : new Found(row.get(0, UUID.class), row.get(1, UUID.class));
    }

    private static final ThreadLocal<UUID> NOW = new ThreadLocal<>();

    interface On extends AutoCloseable { @Override void close(); }

    /** Until this is closed, everything is about this one of the company's websites. Null is the main one. */
    On at(UUID other) {
        var before = NOW.get();
        NOW.set(other);
        tell();
        return () -> {
            if (before == null) NOW.remove();
            else NOW.set(before);
            tell();
        };
    }

    /** The database chooses pages and products by it. */
    private void tell() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) db.execute("SELECT set_config('modulyard.other_site', ?, true)", NOW.get() == null ? "" : NOW.get().toString());
    }

    UUID now() { return NOW.get(); }

    /** The website of this visit. Null until somebody set the main website up. */
    Site get() {
        tell();
        return of(NOW.get());
    }

    /** The website something began on, so an email leads back there. */
    Site of(String table, UUID id) { return of(db.fetchSingle("SELECT site_id FROM " + table + " WHERE id = ?::uuid", id).get(0, UUID.class)); }

    /** Look, words and address are its own. How people pay, get and return things is the same everywhere. An archived one leads to the main website. */
    Site of(UUID other) {
        var m = main();
        var r = m == null || other == null ? null : db.fetchOne("SELECT address, online, shop, name, tagline, description, color, font, corners, logo_id, footer_text, email, phone, place, hours, version, look, design, looks FROM website.other_site WHERE id = ?::uuid AND archived_at IS NULL", other);
        if (r == null) return m;
        var top = new ArrayList<Link>();
        var bottom = new ArrayList<Link>();
        for (var l : db.fetch("SELECT menu, title, leads_to FROM website.other_site_link WHERE parent_id = ?::uuid ORDER BY position", other)) (l.get(0).equals("TOP") ? top : bottom).add(new Link(l.get(1, String.class), l.get(2, String.class)));
        return new Site(r.get(0, String.class), r.get(1, Boolean.class), m.shop() && r.get(2, Boolean.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class), r.get(9, UUID.class), top, bottom,
                r.get(10, String.class), r.get(11, String.class), r.get(12, String.class), r.get(13, String.class), r.get(14, String.class), m.taxIncluded(), m.warehouse(), m.payCash(), m.payBank(), m.payTest(), m.bankText(), m.account(), m.cash(),
                m.holdHours(), m.returnDays(), m.invoices(), m.termsLink(), r.get(15, Integer.class), m.remind(), m.trade(), m.api(), m.apiSites(), m.payCard(), r.get(16, String.class), r.get(17, String.class), m.feed(), looks(r.get(18, JSONB.class)));
    }

    void check(com.modulyard.platform.records.Draft d) {
        if (d.isNew() && main() == null) throw Problem.conflict("Set up the main website first, under Website settings.");
        var typed = d.text("address") == null ? Words.address(d.text("name")) : d.text("address").strip().toLowerCase(java.util.Locale.ROOT);
        if (!typed.matches("[a-z0-9][a-z0-9-]{1,38}[a-z0-9]") || TAKEN.contains(typed)) d.problem("address", "Use 3 to 40 small letters, digits and dashes.");
        else if ((d.isNew() || !typed.equals(d.before().text("address"))) && (!free(typed) || db.fetchOne("SELECT 1 FROM website.site WHERE address = ? LIMIT 1", typed) != null)) d.problem("address", "This address is taken. Choose another one.");
        d.set("address", typed);
        d.setIfEmpty("color", main() == null ? "#0b6cff" : main().color());
        var color = d.text("color").strip().toLowerCase(java.util.Locale.ROOT);
        if (!color.matches("#[0-9a-f]{6}")) d.problem("color", "Write the colour as # and six digits or letters, such as #0b6cff.");
        d.set("color", color);
        var links = d.lines("links");
        if (links.size() > 40) d.problem("links", "Use at most 40 links.");
        for (int i = 0; i < links.size(); i++) if (links.get(i).get("leadsTo") instanceof String to && Words.link(to) == null) d.problem("links." + i + ".leadsTo", "Enter an address such as /about or https://example.com.");
    }

    void logo(UUID other, UUID picture) {
        if (picture != null && db.fetchOne("SELECT 1 FROM website.picture WHERE id = ?::uuid LIMIT 1", picture) == null) throw Problem.invalidField("logo", "Upload the logo again.");
        if (db.execute("UPDATE website.other_site SET logo_id = ?::uuid, version = version + 1, updated_at = now() WHERE id = ?::uuid", picture, other) == 0) throw Problem.notFound();
    }

    private Looks looks(JSONB saved) { return json.readValue(saved.data(), Looks.class); }

    /** The look of one of the other websites. Its words are changed like any other record. */
    void look(UUID other, String color, String font, String corners, String look, String design, Looks looks) {
        var wrong = new HashMap<String, String>();
        if (color == null || !color.matches("#[0-9a-fA-F]{6}")) wrong.put("color", "Choose a colour.");
        if (!Looks.LETTERS.contains(String.valueOf(font))) wrong.put("font", "Choose the letters.");
        if (!Set.of("SQUARE", "SOFT", "ROUND").contains(String.valueOf(corners))) wrong.put("corners", "Choose the corners.");
        if (!Set.of("LIGHT", "DARK", "DEVICE").contains(String.valueOf(look))) wrong.put("look", "Choose light or dark.");
        if (!DESIGNS.contains(String.valueOf(design))) wrong.put("design", "Choose a design.");
        var clean = (looks == null ? Looks.NONE : looks).clean(wrong);
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        if (db.execute("UPDATE website.other_site SET color = ?, font = ?, corners = ?, look = ?, design = ?, looks = ?::jsonb, version = version + 1, updated_at = now() WHERE id = ?::uuid", color.toLowerCase(java.util.Locale.ROOT), font, corners, look, design, json.writeValueAsString(clean), other) == 0) throw Problem.notFound();
    }

    private Site main() {
        var r = db.fetchOne("""
                SELECT address, online, shop, name, tagline, description, color, font, corners, logo_id, header, footer, footer_text, email, phone, place, hours, tax_included, warehouse_id, pay_cash, pay_bank, pay_test,
                       bank_text, account_id, cash_id, hold_hours, return_days, invoices, terms_link, changes, remind, trade, api, api_sites, pay_card, look, design, feed, looks FROM website.site WHERE company_id = platform.current_company()""");
        if (r == null) return null;
        return new Site(r.get(0, String.class), r.get(1, Boolean.class), r.get(2, Boolean.class), r.get(3, String.class), r.get(4, String.class), r.get(5, String.class), r.get(6, String.class), r.get(7, String.class), r.get(8, String.class),
                r.get(9, UUID.class), json.readValue(r.get(10, JSONB.class).data(), LINKS), json.readValue(r.get(11, JSONB.class).data(), LINKS), r.get(12, String.class), r.get(13, String.class), r.get(14, String.class), r.get(15, String.class),
                r.get(16, String.class), r.get(17, Boolean.class), r.get(18, UUID.class), r.get(19, Boolean.class), r.get(20, Boolean.class), r.get(21, Boolean.class), r.get(22, String.class), r.get(23, UUID.class), r.get(24, UUID.class),
                r.get(25, Integer.class), r.get(26, Integer.class), r.get(27, Boolean.class), r.get(28, String.class), r.get(29, Integer.class), r.get(30, Boolean.class), r.get(31, String.class), r.get(32, Boolean.class), List.of(r.get(33, String[].class)), r.get(34, Boolean.class), r.get(35, String.class), r.get(36, String.class), r.get(37, Boolean.class), looks(r.get(38, JSONB.class)));
    }

    Site need() {
        var site = get();
        if (site == null) throw Problem.conflict("Set up the website first, under Website settings.");
        return site;
    }

    String url(Site site) { return webUrl + site.base(); }

    /** Where the whole app is, such as https://shop.example.com. */
    String origin() {
        var uri = java.net.URI.create(webUrl);
        return uri.getScheme() + "://" + uri.getAuthority();
    }

    /** Where customers and suppliers sign in to see what is theirs. */
    String portal() { return webUrl + "/open/portal/" + Actor.current().requireCompany(); }

    boolean secure() { return webUrl.startsWith("https:"); }

    /** What a new website starts with. */
    Site start() {
        var company = companies.get();
        var address = Words.address(company.name());
        if (address.length() > 40) address = address.substring(0, 40).replaceAll("-+$", "");
        if (address.length() < 3) address = "shop-" + UUID.randomUUID().toString().substring(0, 6);
        return new Site(address, false, false, company.name(), null, null, company.brandColor(), "MODERN", "SOFT", null, List.of(), List.of(), null, null, null, null, null,
                true, null, true, false, false, null, null, null, 48, 14, true, null, 1, false, "NO", false, List.of(), false, "LIGHT", "CLEAN", false, Looks.NONE);
    }

    void save(Site s) {
        var wrong = new HashMap<String, String>();
        var address = s.address() == null ? "" : s.address().strip().toLowerCase(java.util.Locale.ROOT);
        if (!address.matches("[a-z0-9][a-z0-9-]{1,38}[a-z0-9]")) wrong.put("address", "Use 3 to 40 small letters, digits and dashes.");
        else if (TAKEN.contains(address)) wrong.put("address", "Choose another address.");
        var name = Words.line(s.name(), 120);
        if (name == null) wrong.put("name", "Give the website a name.");
        if (s.color() == null || !s.color().matches("#[0-9a-fA-F]{6}")) wrong.put("color", "Choose a colour.");
        if (!Looks.LETTERS.contains(String.valueOf(s.font()))) wrong.put("font", "Choose a font.");
        if (!Set.of("SQUARE", "SOFT", "ROUND").contains(String.valueOf(s.corners()))) wrong.put("corners", "Choose the corners.");
        if (s.look() != null && !Set.of("LIGHT", "DARK", "DEVICE").contains(s.look())) wrong.put("look", "Choose light or dark.");
        if (s.design() != null && !DESIGNS.contains(s.design())) wrong.put("design", "Choose a design.");
        if (s.email() != null && !s.email().isBlank() && !s.email().strip().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) wrong.put("email", "Enter an email address.");
        if (s.holdHours() < 1 || s.holdHours() > 720) wrong.put("holdHours", "Enter between 1 and 720 hours.");
        if (s.returnDays() < 0 || s.returnDays() > 365) wrong.put("returnDays", "Enter between 0 and 365 days.");
        if (s.shop() && !s.payCash() && !s.payBank() && !s.payTest() && !s.payCard()) wrong.put("payCash", "Choose at least one way to pay.");
        if (s.payBank() && Words.text(s.bankText(), 2000) == null) wrong.put("bankText", "Write where customers send the money.");
        if ((s.payBank() || s.payTest()) && s.account() == null) wrong.put("account", "Choose the account this money arrives in.");
        if (s.payCash() && s.shop() && s.cash() == null) wrong.put("cash", "Choose the account for cash.");
        for (var entry : java.util.Arrays.asList(Map.entry("account", java.util.Optional.ofNullable(s.account())), Map.entry("cash", java.util.Optional.ofNullable(s.cash())))) {
            if (entry.getValue().isPresent() && db.fetchOne("SELECT 1 FROM accounting.account WHERE id = ?::uuid AND kind = 'BANK' AND archived_at IS NULL LIMIT 1", entry.getValue().get()) == null) wrong.put(entry.getKey(), "Choose a cash or bank account.");
        }
        if (s.trade() != null && !Set.of("NO", "ALSO", "ONLY").contains(s.trade())) wrong.put("trade", "Choose who can buy.");
        var apiSites = new ArrayList<String>();
        for (var one : s.apiSites() == null ? List.<String>of() : s.apiSites()) {
            var clean = one == null ? "" : one.strip().replaceAll("(?<=[^:/])/+$", "").toLowerCase(java.util.Locale.ROOT);
            if (clean.isEmpty()) continue;
            if (!clean.matches(PLACE)) wrong.put("apiSites", "Write one on each line, such as https://shop.example.com, or myapp:// for a phone app.");
            else if (!apiSites.contains(clean)) apiSites.add(clean);
        }
        if (apiSites.size() > 20) wrong.put("apiSites", "Use at most 20.");
        var terms = s.termsLink() == null || s.termsLink().isBlank() ? null : Words.link(s.termsLink());
        if (terms == null && s.termsLink() != null && !s.termsLink().isBlank()) wrong.put("termsLink", "Enter an address such as /terms.");
        if (s.logo() != null && db.fetchOne("SELECT 1 FROM website.picture WHERE id = ?::uuid LIMIT 1", s.logo()) == null) wrong.put("logo", "Upload the logo again.");
        var looks = s.looks().clean(wrong);
        var header = links(s.header(), "header", wrong);
        var footer = links(s.footer(), "footer", wrong);
        if (!wrong.isEmpty()) throw Problem.invalidFields(wrong);
        // A website somewhere else may have this address already. Which one is not said.
        var known = main();
        if (known == null || !known.address().equals(address)) {
            if (!free(address) || db.fetchOne("SELECT 1 FROM website.other_site WHERE address = ? LIMIT 1", address) != null) throw Problem.invalidField("address", "This address is taken. Choose another one.");
        }
        db.execute("""
                INSERT INTO website.site (company_id, address, online, shop, name, tagline, description, color, font, corners, logo_id, header, footer, footer_text, email, phone, place, hours, tax_included, warehouse_id,
                       pay_cash, pay_bank, pay_test, bank_text, account_id, cash_id, hold_hours, return_days, invoices, terms_link, remind, trade, api, api_sites, pay_card, look, design, feed, looks)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::uuid, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?::uuid, ?, ?, ?, ?, ?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?::text[], ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT (company_id) DO UPDATE SET address = excluded.address, online = excluded.online, shop = excluded.shop, name = excluded.name, tagline = excluded.tagline, description = excluded.description,
                       color = excluded.color, font = excluded.font, corners = excluded.corners, logo_id = excluded.logo_id, header = excluded.header, footer = excluded.footer, footer_text = excluded.footer_text,
                       email = excluded.email, phone = excluded.phone, place = excluded.place, hours = excluded.hours, tax_included = excluded.tax_included, warehouse_id = excluded.warehouse_id, pay_cash = excluded.pay_cash,
                       pay_bank = excluded.pay_bank, pay_test = excluded.pay_test, bank_text = excluded.bank_text, account_id = excluded.account_id, cash_id = excluded.cash_id, hold_hours = excluded.hold_hours,
                       return_days = excluded.return_days, invoices = excluded.invoices, terms_link = excluded.terms_link, remind = excluded.remind, trade = excluded.trade, api = excluded.api, api_sites = excluded.api_sites, pay_card = excluded.pay_card, look = excluded.look, design = excluded.design, feed = excluded.feed, looks = excluded.looks, changes = website.site.changes + 1""",
                Actor.current().requireCompany(), address, s.online(), s.shop(), name, Words.line(s.tagline(), 200), Words.line(s.description(), 320), s.color().toLowerCase(java.util.Locale.ROOT), s.font(), s.corners(), s.logo(),
                json.writeValueAsString(header), json.writeValueAsString(footer), Words.text(s.footerText(), 1000), Words.line(s.email(), 200), Words.line(s.phone(), 60), Words.text(s.place(), 500), Words.text(s.hours(), 500),
                s.taxIncluded(), goods.getIfAvailable() == null ? null : s.warehouse(), s.payCash(), s.payBank(), s.payTest(), Words.text(s.bankText(), 2000), s.account(), s.cash(), s.holdHours(), s.returnDays(), s.invoices(), terms, s.remind(), s.trade() == null ? "NO" : s.trade(), s.api(), (Object) apiSites.toArray(String[]::new), s.payCard(), s.look() == null ? "LIGHT" : s.look(), s.design() == null ? "CLEAN" : s.design(), s.feed(), json.writeValueAsString(looks));
    }

    /** Whether no other company uses this address. */
    boolean free(String address) {
        db.execute("SELECT set_config('modulyard.site', ?, true)", address);
        return db.fetchOne("SELECT 1 FROM website.site WHERE address = ? AND company_id <> platform.current_company() UNION ALL SELECT 1 FROM website.other_site WHERE address = ? AND company_id <> platform.current_company() LIMIT 1", address, address) == null;
    }

    void menu(List<Link> header) {
        var wrong = new HashMap<String, String>();
        db.execute("UPDATE website.site SET header = ?::jsonb, changes = changes + 1 WHERE company_id = platform.current_company()", json.writeValueAsString(links(header, "header", wrong)));
    }

    private static List<Link> links(List<Link> links, String field, Map<String, String> wrong) {
        var clean = new ArrayList<Link>();
        var seen = new HashSet<Link>();
        if (links == null) return clean;
        if (links.size() > 20) wrong.put(field, "Use at most 20 links.");
        for (int i = 0; i < links.size(); i++) {
            var title = Words.line(links.get(i).title(), 60);
            var to = Words.link(links.get(i).to());
            if (title == null) wrong.put(field + "." + i, "Give this link a name.");
            else if (to == null) wrong.put(field + "." + i, "Enter an address such as /about or https://example.com.");
            else if (seen.add(new Link(title, to))) clean.add(new Link(title, to));
        }
        return clean;
    }
}
