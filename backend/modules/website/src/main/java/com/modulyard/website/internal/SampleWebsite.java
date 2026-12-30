package com.modulyard.website.internal;

import static com.modulyard.catalogue.Catalogue.ITEM;
import static com.modulyard.website.Website.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.Blocks.Block;
import com.modulyard.website.internal.SamplePictures.Thing;
import com.modulyard.website.internal.Sites.Link;
import com.modulyard.website.internal.Sites.Site;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** A small store with a few pages, products and orders. */
@Component
class SampleWebsite implements SampleData.Part {

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final Sites sites;
    private final Starter starter;
    private final Pictures pictures;
    private final Products products;
    private final SampleRange range;
    private final Basket basket;
    private final Shop shop;
    private final StoreOrders orders;

    SampleWebsite(DSLContext db, Records records, Company.Current companies, Sites sites, Starter starter, Pictures pictures, Products products, SampleRange range, Basket basket, Shop shop, StoreOrders orders) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.sites = sites;
        this.starter = starter;
        this.pictures = pictures;
        this.products = products;
        this.range = range;
        this.basket = basket;
        this.shop = shop;
        this.orders = orders;
    }

    @Override public int order() { return 99; }

    @Override
    public void load(String company) {
        if (sites.get() != null) return;
        boolean wholesale = company.startsWith("Harbour");
        var cash = db.fetchOne("SELECT id FROM accounting.account WHERE kind = 'BANK' AND archived_at IS NULL ORDER BY code LIMIT 1");
        var start = sites.start();
        // Two copies of the sample on one server must not ask for the same address.
        var address = start.address() + (sites.free(start.address()) ? "" : "-" + UUID.randomUUID().toString().substring(0, 6));
        UUID money = cash == null ? null : cash.get(0, UUID.class);
        sites.save(new Site(address, true, money != null, start.name(), wholesale ? "Snacks and drinks for every shop" : "Good things for your home", wholesale ? "Order snacks and drinks for your shop online. We bring them to your door." : "Lamps, cushions, mugs and prints from makers we know, sent to your door.",
                start.color(), wholesale ? "MODERN" : "MODERN", "SOFT", null, List.of(new Link("Shop", "/shop"), new Link("Best sellers", "/shop?sort=sold"), new Link("New", "/shop?sort=new"), new Link("About us", "/about"), new Link("Blog", "/blog"), new Link("Contact", "/contact")), List.of(new Link("Terms", "/terms")),
                "Made with Modulyard. This is a sample store: nothing is really sold.", null, wholesale ? "+880 1700 000000" : "+44 113 496 0000", wholesale ? "12 Harbour Road, Chattogram" : "4 Mill Lane, Leeds", "Monday to Friday, 9:00 to 17:30",
                true, null, true, money != null, true, wholesale ? "Harbour Wholesale\nSample Bank, account 000-0000" : "Bright Studio\nSample Bank, account 0000 0000", money, money, 48, 14, true, "/terms", 1, true, wholesale ? "ALSO" : "NO", false, List.of(), false, "LIGHT", wholesale ? "CLEAN" : "HOME", false, wholesale ? Looks.NONE : new Looks("WARM", null, null, null, null, null, null, null, null, null, null, null, false, false, "Free delivery from GBP 60", "/shop")));

        var hero = pictures.add("welcome.png", wholesale ? SamplePictures.scene(List.of(new Thing("SACK", "#3f6b5c"), new Thing("BOX", "#2f6f8f"), new Thing("JAR", "#d08a2e"), new Thing("BOTTLE", "#d8788a"), new Thing("BOX", "#b5573a")), "#2f6f8f")
                : SamplePictures.scene(List.of(new Thing("PLANT", "#b5673f"), new Thing("LAMP", "#c8553d"), new Thing("MUG", "#d9a441"), new Thing("VASE", "#2f6f8f"), new Thing("KETTLE", "#7a8f6a")), "#d9a441"));
        live(starter.page("Home", "PAGE", "/", null, List.of(new Block("HERO", wholesale ? "Fill your shelves today" : "Make it feel like home", wholesale ? "Order before noon and we load your goods tomorrow." : "Lamps, cushions, mugs and prints from makers we know by name. Free delivery from GBP 60.", hero, "", "See our products", "/shop", "SIDE", null, null, List.of(), null),
                Starter.block("CATEGORIES", "Shop by category", null, null, null, null),
                new Block("PRODUCTS", "Popular now", null, null, null, "See all", "/shop", "FEATURED", null, 8, List.of(), null),
                Starter.block("COLUMNS", "Why people choose us", null, null, null, "CARDS", Starter.item("Fair prices", "The price you see is the price you pay, tax and all."), Starter.item("Quick answers", "Write to us and a real person answers the same day."), Starter.item("Easy returns", "Not right? Send it back within 14 days.")))));
        live(starter.page("About us", "PAGE", "about", null, List.of(Starter.block("TEXT", "About " + start.name(), wholesale ? "We started with one van in 2009. Today **more than 200 shops** order from us every week.\n\nOur people know your street, and they load your order themselves."
                : "We are two designers and a printer in Leeds.\n\nWe began with posters. Then people asked where our lamps and mugs came from, so now we sell those too, and **we still pack every order by hand**.", null, null, "LEFT"))));
        live(starter.page("Contact", "PAGE", "contact", null, List.of(Starter.block("CONTACT", "Contact", null, null, null, null), Starter.block("FORM", "Write to us", "We answer the same day.", "Send", null, null))));
        live(starter.page("Terms", "PAGE", "terms", null, List.of(Starter.block("TEXT", "Terms", "This is a sample text. Ask somebody who knows the law where you sell to write yours.\n\n- You can send things back within 14 days.\n- Prices are with tax.", null, null, "LEFT"))));
        live(starter.page(wholesale ? "Our new online store is open" : "How we pick paper", "POST", wholesale ? "store-open" : "how-we-pick-paper", wholesale ? "Order at night, unload in the morning." : "Why the same poster can look warm or cold.",
                List.of(Starter.block("TEXT", null, wholesale ? "You can now order whenever it suits you. Your own prices show once you sign in with your email address." : "Paper has a colour, even when it is white. Hold two sheets next to each other by the window and you see it.\n\nFor food we take warm paper. For anything with a lot of blue, we take cold paper.", null, null, "LEFT"))));

        if (wholesale) {
            records.create(DELIVERY_WAY, Map.of("name", "Our van in the city", "kind", "DELIVER", "charge", 120, "freeFrom", 5000, "places", List.of("Chattogram"), "takes", "The next working day", "sort", 1));
            records.create(DELIVERY_WAY, Map.of("name", "Courier", "kind", "DELIVER", "charge", 300, "takes", "2 to 4 days", "sort", 2));
            records.create(DELIVERY_WAY, Map.of("name", "At the warehouse", "kind", "COLLECT", "place", "12 Harbour Road, Chattogram, gate 2", "takes", "Ready within 4 hours", "sort", 3));
        } else {
            records.create(DELIVERY_WAY, Map.of("name", "By post", "kind", "DELIVER", "charge", 4, "freeFrom", 60, "takes", "2 to 3 days", "sort", 1));
            records.create(DELIVERY_WAY, Map.of("name", "At the studio", "kind", "COLLECT", "place", "4 Mill Lane, Leeds", "takes", "Ready the next day", "sort", 2));
        }
        records.create(COUPON, Map.of("code", "WELCOME10", "kind", "PERCENT", "value", 10, "once", true));
        records.create(COUPON, Map.of("code", "FREEPOST", "kind", "DELIVERY", "least", wholesale ? 2000 : 20));

        var made = range.load(wholesale);
        old(wholesale);
        if (money == null) return;
        order(made, 2, wholesale ? "Karim Traders" : "Oak and Ash Cafe", "BANK", wholesale);
        order(made, 1, wholesale ? "Rokeya Begum" : "Hannah Moss", "CASH", wholesale);
    }

    /** What the company sold before it had a store. */
    private void old(boolean wholesale) {
        for (var item : db.fetch("SELECT id, name, code FROM catalogue.item WHERE code IN ('BIS-100', 'JUI-250', 'POSTER-A2') AND archived_at IS NULL ORDER BY code")) {
            var code = item.get(2, String.class);
            if (!wholesale) db.fetch("SELECT id FROM catalogue.category WHERE name = 'Prints'").forEach(c -> records.set(ITEM, item.get(0, UUID.class), Map.of("categoryId", c.get(0, UUID.class)), "sold in the store"));
            var id = records.create(PRODUCT, Map.of("itemId", item.get(0, UUID.class), "online", true, "summary", wholesale ? "Sold by the piece, so you can try it first." : "Your own drawing or photo, printed large on heavy paper."));
            products.pictures(id, List.of(pictures.add(item.get(1, String.class) + ".png", SamplePictures.product(switch (code) { case "BIS-100" -> new Thing("BOX", "#d9a441"); case "JUI-250" -> new Thing("BOTTLE", "#e39b35"); default -> new Thing("PRINT", "#8c4a5a"); }, 0))));
        }
    }

    private void live(UUID page) { records.act(PAGE, page, "publish"); }

    /** Orders something that is there, exactly as a customer would. */
    private void order(List<UUID> items, int most, String name, String pay, boolean wholesale) {
        var site = sites.need();
        var token = Tokens.make();
        var cart = basket.start(token);
        db.execute("UPDATE website.cart SET kind = 'DELIVER', name = ?, email = ?, line1 = ?, city = ? WHERE id = ?::uuid", name, name.toLowerCase(java.util.Locale.ROOT).replace(' ', '.') + "@people.example", wholesale ? "8 Station Road" : "21 Park Row", wholesale ? "Chattogram" : "Leeds", cart.id());
        for (var item : items) {
            if (basket.count(cart) >= most) break;
            // Something with variants is not sold itself.
            if (shop.sold(item) == null) continue;
            basket.add(cart, item, BigDecimal.ONE);
            if (!basket.sum(basket.open(token), site, null, false).ok()) basket.set(cart, item, null);
        }
        var sum = basket.sum(basket.open(token), site, null, false);
        if (!sum.ok()) return;
        db.execute("UPDATE website.cart SET way_id = ?::uuid WHERE id = ?::uuid", sum.ways().getFirst().id(), cart.id());
        orders.place(token, site, null, pay, basket.sum(basket.open(token), site, null, false).total().toPlainString());
    }
}
