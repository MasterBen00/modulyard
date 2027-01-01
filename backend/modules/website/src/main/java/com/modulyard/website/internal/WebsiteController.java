package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import com.modulyard.sales.OrderDesk;
import com.modulyard.website.internal.Blocks.Block;
import com.modulyard.website.internal.Pages.Draft_;
import com.modulyard.website.internal.Sites.Site;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** What the staff use to make the website. */
@RestController
@RequestMapping("/api/website")
class WebsiteController {

    /** @param saved false when this is only a proposal for a new website; @param stock whether the app has a stock module */
    record SettingsView(Site site, String url, boolean saved, boolean stock, boolean pages, boolean ways, List<String> lists, long leftOut) {}
    record PageView(Draft_ page, String url, boolean canEdit) {}
    record Change(int version, List<Block> blocks) {}
    record Preview(String title, List<Block> blocks) {}
    record Html_(String html) {}
    record Picture(UUID id) {}
    record AddItems(List<UUID> items, boolean online) {}
    record Added(int added) {}
    record PictureList(List<UUID> pictures) {}
    record ProductView(List<UUID> pictures, String url, boolean canEdit) {}
    record OrderView(String url, List<OrderDesk.Bought> lines, List<StoreOrders.Invoice> invoices, String returnNote) {}

    private final Records records;
    private final Sites sites;
    private final Pages pages;
    private final Products products;
    private final Pictures pictures;
    private final Starter starter;
    private final StoreOrders orders;
    private final OrderDesk desk;
    private final PublicSite open;
    private final org.jooq.DSLContext db;
    private final boolean stock;
    private final ProductList list;

    WebsiteController(ProductList list, Records records, Sites sites, Pages pages, Products products, Pictures pictures, Starter starter, StoreOrders orders, OrderDesk desk, PublicSite open, org.jooq.DSLContext db, ObjectProvider<com.modulyard.catalogue.Goods> goods) {
        this.list = list;
        this.records = records;
        this.sites = sites;
        this.pages = pages;
        this.products = products;
        this.pictures = pictures;
        this.starter = starter;
        this.orders = orders;
        this.desk = desk;
        this.open = open;
        this.db = db;
        stock = goods.getIfAvailable() != null;
    }

    private boolean any(String table) { return db.fetchOne("SELECT 1 FROM website." + table + " WHERE archived_at IS NULL LIMIT 1") != null; }

    @GetMapping("/settings")
    @Transactional(readOnly = true)
    public SettingsView settings() {
        Actor.current().require(WebsiteTypes.SETTINGS);
        var site = sites.get();
        return new SettingsView(site == null ? sites.start() : site, site == null ? null : sites.url(site), site != null, stock, any("page"), any("delivery_way"), site != null && ProductList.open(site) ? list.addresses(site) : List.of(), site != null && ProductList.open(site) ? list.leftOut() : 0);
    }

    @PutMapping("/settings")
    @Transactional
    public void settings(@RequestBody Site site) {
        Actor.current().require(WebsiteTypes.SETTINGS);
        sites.save(site);
    }

    /** The first page with the look that is on the screen now. Nothing is saved. */
    @PostMapping("/settings/preview")
    @Transactional(readOnly = true)
    public Html_ look(@RequestBody Look look) {
        Actor.current().require(WebsiteTypes.SETTINGS);
        return draw(look);
    }

    @PostMapping("/others/{id}/look/preview")
    @Transactional(readOnly = true)
    public Html_ look(@PathVariable UUID id, @RequestBody Look look) {
        records.get(com.modulyard.website.Website.OTHER_SITE, id);
        try (var here = sites.at(id)) {
            return draw(look);
        }
    }

    @PutMapping("/others/{id}/look")
    @Transactional
    public void change(@PathVariable UUID id, @RequestBody Look look) {
        records.need(com.modulyard.website.Website.OTHER_SITE, id, ".edit");
        records.get(com.modulyard.website.Website.OTHER_SITE, id);
        sites.look(id, look.color(), look.font(), look.corners(), look.look(), look.design(), look.looks());
    }

    private Html_ draw(Look look) {
        var known = sites.get();
        var site = (known == null ? sites.start() : known).looking(look.color(), look.font(), look.corners(), look.look(), look.design(), look.logo(), look.looks());
        var live = open.home(site);
        var shown = "/api/website/pictures/";
        return new Html_(Layout.page(site, open.page(site, "PAGE", "", true, live, open.view(site, shown, "#"), sites.url(site), 0, false, null), open.aisles(site, null), shown, "preview", sites.url(site), open.styleAddress(), ""));
    }

    @PostMapping("/start")
    @Transactional
    public void start() {
        Actor.current().require(WebsiteTypes.SETTINGS);
        starter.make();
    }

    record Look(String color, String font, String corners, String look, String design, UUID logo, Looks looks) {}
    record OtherView(String url, UUID logo, boolean canEdit, Look look) {}
    record Logo(UUID logo) {}

    @GetMapping("/others/{id}")
    @Transactional(readOnly = true)
    public OtherView other(@PathVariable UUID id) {
        records.get(com.modulyard.website.Website.OTHER_SITE, id);
        var site = sites.of(id);
        return new OtherView(site.online() ? sites.url(site) : null, site.logo(), Actor.current().can(com.modulyard.website.Website.OTHER_SITE + ".edit"), new Look(site.color(), site.font(), site.corners(), site.look(), site.design(), site.logo(), site.looks()));
    }

    @PutMapping("/others/{id}/logo")
    @Transactional
    public void logo(@PathVariable UUID id, @RequestBody Logo logo) {
        records.need(com.modulyard.website.Website.OTHER_SITE, id, ".edit");
        records.get(com.modulyard.website.Website.OTHER_SITE, id);
        sites.logo(id, logo.logo());
    }

    // ---- pages

    @GetMapping("/pages/{id}")
    @Transactional(readOnly = true)
    public PageView page(@PathVariable UUID id) {
        var page = pages.draft(id);
        var site = sites.of("website.page", id);
        boolean live = List.of("LIVE", "CHANGED").contains(page.state()) && site != null && site.online();
        var path = page.kind().equals("POST") ? "/blog/" + page.address() : page.address() == null || page.address().isEmpty() ? "" : "/" + page.address();
        return new PageView(page, live ? sites.url(site) + path : null, Actor.current().can(PAGE + ".edit"));
    }

    @PutMapping("/pages/{id}")
    @Transactional
    public void change(@PathVariable UUID id, @RequestBody Change change) {
        Actor.current().require(PAGE + ".edit");
        pages.save(id, change.version(), change.blocks());
    }

    @GetMapping("/pages/{id}/versions")
    @Transactional(readOnly = true)
    public List<Pages.Version> versions(@PathVariable UUID id) { return pages.versions(id); }

    @PostMapping("/pages/{id}/versions/{version}/restore")
    @Transactional
    public void bringBack(@PathVariable UUID id, @PathVariable UUID version) {
        Actor.current().require(PAGE + ".edit");
        pages.bringBack(id, version);
    }

    /** The page as visitors would see it, from what is on the screen now. Nothing is saved. */
    @PostMapping("/pages/{id}/preview")
    @Transactional(readOnly = true)
    public Html_ preview(@PathVariable UUID id, @RequestBody Preview draft) {
        var page = records.get(PAGE, id);
        try (var here = sites.at(page.link("siteId"))) {
        var known = sites.get();
        var site = known == null ? sites.start() : known;
        var live = new Pages.Live(page.text("title"), page.text("summary"), null, null, page.date("date"), Blocks.rough(draft.blocks()));
        var shown = "/api/website/pictures/";
        var view = open.view(site, shown, "#");
        return new Html_(Layout.page(site, open.page(site, page.text("kind"), page.text("address") == null ? "" : page.text("address"), true, live, view, sites.url(site), 0, false, null), open.aisles(site, null), shown, "preview", sites.url(site), open.styleAddress(), ""));
        }
    }

    @PostMapping("/pictures")
    Picture upload(@RequestParam MultipartFile file) throws IOException {
        var who = Actor.current();
        if (!who.can(PAGE + ".edit") && !who.can(PRODUCT + ".edit") && !who.can(WebsiteTypes.SETTINGS)) throw Problem.notAllowed("You cannot add pictures to the website.");
        try (var in = file.getInputStream()) {
            return new Picture(pictures.add(file.getOriginalFilename(), file.getSize(), in));
        }
    }

    @GetMapping("/pictures/{id}")
    ResponseEntity<byte[]> picture(@PathVariable UUID id) {
        var found = pictures.get(id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(found.type())).cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate()).header("Content-Security-Policy", "default-src 'none'").body(found.content());
    }

    // ---- products

    @GetMapping("/products/{id}")
    @Transactional(readOnly = true)
    public ProductView product(@PathVariable UUID id) {
        var product = records.get(PRODUCT, id);
        var site = sites.of(product.link("onlySiteId"));
        return new ProductView(products.pictures(id), product.yes("online") && site != null && site.online() && site.shop() ? sites.url(site) + "/product/" + product.text("address") : null, Actor.current().can(PRODUCT + ".edit"));
    }

    @PutMapping("/products/{id}/pictures")
    @Transactional
    public void pictures(@PathVariable UUID id, @RequestBody PictureList list) {
        Actor.current().require(PRODUCT + ".edit");
        if (list.pictures() == null) throw Problem.invalid("Say which pictures belong to it.");
        products.pictures(id, list.pictures());
    }

    @PostMapping("/products")
    @Transactional
    public Added add(@RequestBody AddItems add) {
        Actor.current().require(PRODUCT + ".edit");
        return new Added(products.addAll(add.items(), add.online()));
    }

    // ---- orders

    @GetMapping("/orders/{id}")
    @Transactional(readOnly = true)
    public OrderView order(@PathVariable UUID id) {
        Rec order = records.get(STORE_ORDER, id);
        return new OrderView(sites.url(sites.of(order.link("siteId"))) + "/order/" + order.text("code"), desk.lines(order.link("orderId")), orders.invoices(order), orders.waitingReturn(order));
    }
}
