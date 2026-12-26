package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.platform.Company;
import com.modulyard.platform.SampleData;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.Blocks.Block;
import com.modulyard.website.internal.Sites.Link;
import com.modulyard.website.internal.Sites.Site;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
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
    private final Basket basket;
    private final Shop shop;
    private final StoreOrders orders;

    SampleWebsite(DSLContext db, Records records, Company.Current companies, Sites sites, Starter starter, Pictures pictures, Products products, Basket basket, Shop shop, StoreOrders orders) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.sites = sites;
        this.starter = starter;
        this.pictures = pictures;
        this.products = products;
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
        sites.save(new Site(address, true, money != null, start.name(), wholesale ? "Snacks and drinks for every shop" : "Design and print from a small studio", wholesale ? "Order snacks and drinks for your shop online. We bring them to your door." : "Posters, cards and design work, made with care and sent to your door.",
                start.color(), wholesale ? "MODERN" : "FRIENDLY", wholesale ? "SOFT" : "ROUND", null, List.of(new Link("Shop", "/shop"), new Link("About us", "/about"), new Link("Blog", "/blog"), new Link("Contact", "/contact")), List.of(new Link("Terms", "/terms")),
                "Made with Modulyard. This is a sample store: nothing is really sold.", null, wholesale ? "+880 1700 000000" : "+44 113 496 0000", wholesale ? "12 Harbour Road, Chattogram" : "4 Mill Lane, Leeds", "Monday to Friday, 9:00 to 17:30",
                true, null, true, money != null, true, wholesale ? "Harbour Wholesale\nSample Bank, account 000-0000" : "Bright Studio\nSample Bank, account 0000 0000", money, money, 48, 14, true, "/terms", 1, true, wholesale ? "ALSO" : "NO", false, List.of()));

        var hero = pictures.add("welcome.png", drawing(1200, 640, start.color(), 7));
        live(starter.page("Home", "PAGE", "/", null, List.of(new Block("HERO", wholesale ? "Fill your shelves today" : "Good design for your street", wholesale ? "Order before noon and we load your goods tomorrow." : "Posters, cards and signs that make people stop and look.", hero, "", "See our products", "/shop", "SIDE", null, null, List.of()),
                new Block("PRODUCTS", "Popular now", null, null, null, null, null, "FEATURED", null, 4, List.of()),
                Starter.block("COLUMNS", "Why people choose us", null, null, null, "CARDS", Starter.item("Fair prices", "The price you see is the price you pay, tax and all."), Starter.item("Quick answers", "Write to us and a real person answers the same day."), Starter.item("Easy returns", "Not right? Send it back within 14 days.")))));
        live(starter.page("About us", "PAGE", "about", null, List.of(Starter.block("TEXT", "About " + start.name(), wholesale ? "We started with one van in 2009. Today **more than 200 shops** order from us every week.\n\nOur people know your street, and they load your order themselves."
                : "We are two designers and a printer in Leeds.\n\nMost of our work is for shops and cafes near us, and **we still pack every order by hand**.", null, null, "LEFT"))));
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

        var made = new ArrayList<UUID>();
        int n = 0;
        for (var item : db.fetch("SELECT i.id, i.name FROM catalogue.item i WHERE i.archived_at IS NULL AND i.state = 'ACTIVE' AND i.variant_of_id IS NULL AND i.sales_price > 0 ORDER BY i.kind, i.created_at, i.id LIMIT 12")) {
            var id = records.create(PRODUCT, Map.of("itemId", item.get(0, UUID.class), "online", true, "featured", n < 4, "summary", wholesale ? "Fresh from the maker, packed for shops." : "Made in our studio and checked by hand.",
                    "about", wholesale ? "Packed in boxes that are easy to stack.\n\n- Keep it dry and cool\n- The best-before date is on every box" : "Tell us what you need and we make it for you.\n\n- Real people check every piece\n- We send a proof before we print"));
            products.pictures(id, List.of(pictures.add(item.get(1, String.class) + ".png", drawing(720, 720, start.color(), n++))));
            made.add(item.get(0, UUID.class));
        }
        if (money == null) return;
        order(made, 2, wholesale ? "Karim Traders" : "Oak and Ash Cafe", "BANK", wholesale);
        order(made, 1, wholesale ? "Rokeya Begum" : "Hannah Moss", "CASH", wholesale);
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

    /** A simple picture made here, so the sample needs nobody else's photos. */
    private static byte[] drawing(int width, int height, String color, int n) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        var hsb = Color.RGBtoHSB(Integer.parseInt(color.substring(1, 3), 16), Integer.parseInt(color.substring(3, 5), 16), Integer.parseInt(color.substring(5, 7), 16), null);
        float hue = (hsb[0] + n * 0.09f) % 1;
        g.setPaint(new GradientPaint(0, 0, Color.getHSBColor(hue, 0.10f, 0.99f), width, height, Color.getHSBColor(hue, 0.28f, 0.95f)));
        g.fillRect(0, 0, width, height);
        double s = Math.min(width, height) / 100.0, x = width / 2.0, y = height / 2.0;
        g.setColor(Color.getHSBColor(hue, 0.35f, 0.80f));
        g.fill(new Ellipse2D.Double(x - 30 * s, y + 28 * s, 60 * s, 7 * s));
        var strong = Color.getHSBColor(hue, 0.62f, 0.82f);
        var light = Color.getHSBColor(hue, 0.18f, 1f);
        g.setStroke(new BasicStroke((float) (2 * s)));
        switch (n % 4) {
            case 0 -> {
                g.setPaint(strong);
                g.fill(new RoundRectangle2D.Double(x - 24 * s, y - 22 * s, 48 * s, 53 * s, 6 * s, 6 * s));
                g.setPaint(light);
                g.fill(new RoundRectangle2D.Double(x - 16 * s, y - 8 * s, 32 * s, 20 * s, 3 * s, 3 * s));
            }
            case 1 -> {
                g.setPaint(strong);
                g.fill(new RoundRectangle2D.Double(x - 12 * s, y - 18 * s, 24 * s, 50 * s, 8 * s, 8 * s));
                g.fill(new RoundRectangle2D.Double(x - 5 * s, y - 32 * s, 10 * s, 18 * s, 3 * s, 3 * s));
                g.setPaint(light);
                g.fill(new RoundRectangle2D.Double(x - 12 * s, y - 2 * s, 24 * s, 16 * s, 0, 0));
            }
            case 2 -> {
                g.setPaint(light);
                g.fill(new RoundRectangle2D.Double(x - 26 * s, y - 14 * s, 44 * s, 44 * s, 3 * s, 3 * s));
                g.setPaint(strong);
                g.fill(new RoundRectangle2D.Double(x - 16 * s, y - 26 * s, 44 * s, 44 * s, 3 * s, 3 * s));
                g.setPaint(light);
                g.fill(new Ellipse2D.Double(x - 4 * s, y - 14 * s, 20 * s, 20 * s));
            }
            default -> {
                g.setPaint(strong);
                g.fill(new Ellipse2D.Double(x - 27 * s, y - 24 * s, 54 * s, 54 * s));
                g.setPaint(light);
                g.draw(new Ellipse2D.Double(x - 18 * s, y - 15 * s, 36 * s, 36 * s));
                g.fill(new Ellipse2D.Double(x - 7 * s, y - 4 * s, 14 * s, 14 * s));
            }
        }
        g.dispose();
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
