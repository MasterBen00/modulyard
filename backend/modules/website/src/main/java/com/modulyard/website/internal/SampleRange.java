package com.modulyard.website.internal;

import static com.modulyard.catalogue.Catalogue.*;
import static com.modulyard.website.Website.PRODUCT;

import com.modulyard.catalogue.Goods;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Records;
import com.modulyard.website.internal.SamplePictures.Thing;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What the sample stores sell: enough to see categories, brands, sizes, filters, a sale and reviews at work. */
@Component
class SampleRange {

    /** @param place the category, and the one it is inside; @param left how many there are; @param sizes other prices for other sizes, such as "Small=12", or empty */
    private record Row(String place, String brand, String name, double price, int left, Thing thing, String color, String material, String summary, String... sizes) {}

    private static Row row(String place, String brand, String name, double price, int left, String drawn, String shade, String color, String material, String summary, String... sizes) {
        return new Row(place, brand, name, price, left, new Thing(drawn, shade), color, material, summary, sizes);
    }

    private static final List<Row> HOME = List.of(
            row("Lighting/Table lamps", "Northlight", "Pebble table lamp", 48, 32, "LAMP", "#c8553d", "Red", "Ceramic", "A round clay base and a linen shade. Warm light for a small table."),
            row("Living/Cushions", "Loom and Co", "Harbour stripe cushion", 24, 60, "CUSHION", "#2f6f8f", "Blue", "Cotton", "Woven stripes, a hidden zip and a filling that keeps its shape.", "45 x 45 cm=24", "60 x 60 cm=34"),
            row("Kitchen/Mugs and bowls", "Fern Street", "Everyday mug", 12, 140, "MUG", "#d9a441", "Yellow", "Stoneware", "Holds 350 ml and goes in the dishwasher. Each one is glazed by hand."),
            row("Decoration/Plants and vases", "Fern Street", "Tall bud vase", 29, 4, "VASE", "#7a8f6a", "Green", "Ceramic", "A narrow neck, so even three stems look like a bunch."),
            row("Furniture/Chairs", "Northlight", "Alder dining chair", 135, 18, "CHAIR", "#4f7f86", "Green", "Oak", "A curved back you can sit against all evening. Carries up to 130 kg."),
            row("Decoration/Clocks", "Northlight", "Quiet wall clock", 39, 25, "CLOCK", "#3f4b57", "Grey", "Steel", "A hand that glides, so you never hear it tick. 30 cm across."),
            row("Living/Blankets", "Loom and Co", "Fjord wool blanket", 85, 22, "BLANKET", "#8c4a5a", "Red", "Wool", "Soft lambswool, large enough for two on the sofa. 140 by 200 cm."),
            row("Kitchen/Kettles", "Fern Street", "Morning kettle", 54, 14, "KETTLE", "#3b6ea5", "Blue", "Steel", "Boils 1.6 litres on any hob, and tells you when it is ready."),
            row("Lighting/Floor lamps", "Northlight", "Reading floor lamp", 119, 9, "FLOOR_LAMP", "#d9a441", "Yellow", "Steel", "Turns to where you sit. The switch is on the cord, near your hand."),
            row("Furniture/Tables", "Northlight", "Round oak table", 320, 5, "TABLE", "#c8553d", "Brown", "Oak", "Room for four, small enough for a flat. 110 cm across."),
            row("Living/Cushions", "Loom and Co", "Rust velvet cushion", 28, 48, "CUSHION", "#b5573a", "Red", "Velvet", "Deep colour that changes with the light.", "45 x 45 cm=28", "60 x 60 cm=39"),
            row("Kitchen/Mugs and bowls", "Fern Street", "Deep noodle bowl", 18, 75, "BOWL", "#4f7f86", "Green", "Stoneware", "Holds 900 ml, for soup, noodles or a very good salad."),
            row("Decoration/Candles", "Bright Studio", "Cedar candle", 16, 90, "CANDLE", "#7a8f6a", "Green", "Glass", "Burns for about 40 hours. Smells of wood, not of perfume."),
            row("Decoration/Prints", "Bright Studio", "Evening hills print", 18, 200, "PRINT", "#d07a4a", "Orange", "Paper", "Printed in our studio on heavy paper. The frame is not included.", "A4=12", "A3=18", "A2=26"),
            row("Decoration/Prints", "Bright Studio", "Blue bay print", 18, 200, "PRINT", "#3b6ea5", "Blue", "Paper", "Printed in our studio on heavy paper. The frame is not included.", "A4=12", "A3=18", "A2=26"),
            row("Lighting/Table lamps", "Northlight", "Lagoon table lamp", 52, 0, "LAMP", "#2f6f8f", "Blue", "Ceramic", "The larger sister of the Pebble, glazed in sea blue."),
            row("Furniture/Chairs", "Northlight", "Juniper dining chair", 135, 3, "CHAIR", "#b5573a", "Red", "Oak", "The same good back as the Alder, in a warmer colour."),
            row("Decoration/Plants and vases", "Fern Street", "Clay plant pot", 15, 110, "PLANT", "#b5673f", "Brown", "Clay", "With a hole for water and a plate below it.", "14 cm=15", "20 cm=22"),
            row("Bags and paper/Notebooks", "Bright Studio", "Lined notebook", 9, 160, "NOTEBOOK", "#8c4a5a", "Red", "Paper", "160 pages that lie flat. The paper takes ink without showing it on the back."),
            row("Bags and paper/Notebooks", "Bright Studio", "Dotted notebook", 9, 130, "NOTEBOOK", "#3f6b5c", "Green", "Paper", "160 dotted pages for lists, plans and small drawings."),
            row("Bags and paper/Bags", "Loom and Co", "Market tote bag", 14, 85, "BAG", "#c9a26b", "Brown", "Cotton", "Heavy cotton that carries a week of shopping. Washes at 40 degrees."),
            row("Bags and paper/Bags", "Loom and Co", "Harbour tote bag", 14, 70, "BAG", "#2f6f8f", "Blue", "Cotton", "Heavy cotton with an inside pocket for your keys."),
            row("Living/Blankets", "Loom and Co", "Meadow cotton blanket", 58, 26, "BLANKET", "#7a8f6a", "Green", "Cotton", "Light enough for summer evenings. 130 by 180 cm."),
            row("Kitchen/Mugs and bowls", "Fern Street", "Espresso cup", 9, 95, "MUG", "#3f4b57", "Grey", "Stoneware", "Thick walls keep a small coffee hot."));

    private static final List<Row> FOOD = List.of(
            row("Food/Biscuits", "Padma Foods", "Milk biscuits, box of 24", 480, 260, "BOX", "#2f6f8f", null, null, "Twenty-four packs that sell well beside the till."),
            row("Food/Biscuits", "Padma Foods", "Ginger biscuits, box of 24", 520, 180, "BOX", "#b5573a", null, null, "Crisp, with real ginger. Keeps for nine months."),
            row("Food/Rice and grains", "Green Delta", "Chinigura rice", 3100, 90, "SACK", "#3f6b5c", null, null, "Fragrant short rice for weddings and Fridays.", "25 kg=3100", "50 kg=6050"),
            row("Food/Rice and grains", "Green Delta", "Red lentils 25 kg", 2900, 75, "SACK", "#c8553d", null, null, "Clean and even, ready for the shelf."),
            row("Food/Spreads", "Sundar Honey", "Forest honey, 12 jars", 4200, 40, "JAR", "#d08a2e", null, null, "From the Sundarbans. Twelve jars of 500 g."),
            row("Food/Spreads", "Padma Foods", "Mango chutney, 12 jars", 2160, 55, "JAR", "#c8553d", null, null, "Sweet first, then hot. Twelve jars of 350 g."),
            row("Drinks/Juice", "Meghna Drinks", "Guava juice, 24 bottles", 700, 210, "BOTTLE", "#d8788a", null, null, "Twenty-four bottles of 250 ml."),
            row("Drinks/Juice", "Meghna Drinks", "Orange juice, 24 bottles", 700, 150, "BOTTLE", "#e39b35", null, null, "Twenty-four bottles of 250 ml."),
            row("Drinks/Water", "Meghna Drinks", "Spring water, 24 bottles", 340, 480, "BOTTLE", "#4a90b8", null, null, "Twenty-four bottles of 500 ml."),
            row("Drinks/Tea", "Hill Garden", "Sylhet tea, box of 10", 1450, 120, "BOX", "#7a5a3a", null, null, "Ten packs of 400 g. Strong and red."));

    private final DSLContext db;
    private final Records records;
    private final Pictures pictures;
    private final Products products;
    private final Company.Current companies;
    private final ObjectProvider<Goods> goods;

    SampleRange(DSLContext db, Records records, Pictures pictures, Products products, Company.Current companies, ObjectProvider<Goods> goods) {
        this.db = db;
        this.records = records;
        this.pictures = pictures;
        this.products = products;
        this.companies = companies;
        this.goods = goods;
    }

    /** @return the items that can be ordered, the first ones of the range first */
    List<UUID> load(boolean wholesale) {
        var rows = wholesale ? FOOD : HOME;
        var piece = db.fetchSingle("SELECT id FROM catalogue.unit WHERE symbol = 'pc' AND archived_at IS NULL ORDER BY id LIMIT 1").get(0, UUID.class);
        var places = new HashMap<String, UUID>();
        var brands = new HashMap<String, UUID>();
        for (var c : db.fetch("SELECT name, id FROM catalogue.category WHERE archived_at IS NULL AND parent_id IS NULL")) places.put(c.get(0, String.class), c.get(1, UUID.class));
        var arriving = new ArrayList<Goods.Line>();
        var ready = new ArrayList<UUID>();
        var made = new LinkedHashMap<Row, UUID>();
        var items = new HashMap<Row, UUID>();
        int n = 0;
        for (var r : rows) {
            var way = r.place().split("/");
            var top = places.computeIfAbsent(way[0], name -> records.create(CATEGORY, Map.of("name", name)));
            var category = places.computeIfAbsent(r.place(), name -> records.create(CATEGORY, Map.of("name", way[1], "parentId", top)));
            var brand = brands.computeIfAbsent(r.brand(), name -> records.create(BRAND, Map.of("name", name)));
            var code = (wholesale ? "HW-" : "BS-") + (101 + n);
            var values = new HashMap<String, Object>(Map.of("name", r.name(), "code", code, "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "categoryId", category, "brandId", brand, "salesPrice", r.price(), "cost", cost(r.price())));
            var title = wholesale ? "Weight" : r.thing().what().equals("PRINT") ? "Paper size" : "Size";
            if (r.sizes().length > 0) values.put("options", List.of(Map.of("name", title, "choices", java.util.Arrays.stream(r.sizes()).map(s -> s.split("=")[0]).toList())));
            var item = records.create(ITEM, values);
            items.put(r, item);
            if (r.sizes().length == 0) {
                if (r.left() > 0) arriving.add(new Goods.Line(item, piece, BigDecimal.valueOf(r.left()), cost(r.price())));
                if (r.left() > 5) ready.add(item);
            }
            for (var size : r.sizes()) {
                var part = size.split("=");
                double price = Double.parseDouble(part[1]);
                var one = records.create(ITEM, Map.of("name", r.name() + ", " + part[0], "code", code + "-" + part[0].toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]+", "-"), "kind", "GOODS", "state", "ACTIVE", "unitId", piece, "categoryId", category, "brandId", brand, "salesPrice", price, "cost", cost(price)));
                records.set(ITEM, one, Map.of("variantOfId", item, "variant", part[0]), "added as a variant");
                arriving.add(new Goods.Line(one, piece, BigDecimal.valueOf(Math.max(1, r.left() / r.sizes().length)), cost(price)));
            }
            var facts = new ArrayList<Map<String, Object>>();
            if (r.color() != null) facts.add(Map.of("name", "Colour", "value", r.color()));
            if (r.material() != null) facts.add(Map.of("name", "Material", "value", r.material()));
            var product = records.create(PRODUCT, Map.of("itemId", item, "online", true, "featured", n < 8, "summary", r.summary(), "facts", facts, "about", wholesale
                    ? "Packed in boxes that are easy to stack.\n\n- Keep it dry and cool\n- The best-before date is on every box\n- Order before noon and it comes the next day"
                    : r.summary() + "\n\nWe choose every maker ourselves and visit them once a year.\n\n- Packed without plastic\n- Spare parts and repairs for ten years\n- Not right? Send it back and we pay the post"));
            var shown = new ArrayList<UUID>();
            shown.add(pictures.add(r.name() + ".png", SamplePictures.product(r.thing(), 0)));
            if (!wholesale) shown.add(pictures.add(r.name() + " closer.png", SamplePictures.product(r.thing(), 1)));
            products.pictures(product, shown);
            made.put(r, product);
            n++;
        }
        if (goods.getIfAvailable() != null) receive(arriving);
        if (!wholesale) records.create(PRICE_LIST, Map.of("name", "Winter sale", "everyone", true, "rules", rows.stream().filter(r -> List.of("Fjord wool blanket", "Pebble table lamp", "Morning kettle").contains(r.name())).map(r -> Map.<String, Object>of("itemId", items.get(r), "discount", r.price() > 80 ? 25 : 15)).toList()));
        reviews(made, wholesale);
        return ready;
    }

    private static BigDecimal cost(double price) { return BigDecimal.valueOf(Math.round(price * 45), 2); }

    private void receive(List<Goods.Line> lines) {
        var supplier = db.fetchOne("SELECT id FROM contacts.contact WHERE supplier AND archived_at IS NULL ORDER BY created_at, id LIMIT 1");
        if (supplier == null) return;
        var order = new Goods.Order(Goods.Way.RECEIVE, supplier.get(0, UUID.class), companies.get().today(), null, "Opening stock of the store", null, null, false, lines);
        var started = goods.getObject().start(order);
        goods.getObject().finish(started.type(), started.id());
    }

    private void reviews(Map<Row, UUID> made, boolean wholesale) {
        var people = List.of("Hannah", "Omar", "Priya", "Tom", "Leila", "Jack", "Nadia");
        var words = wholesale ? List.of("Sells itself. We order it every week.", "Came the next day, nothing was damaged.", "Good margin for a small shop.")
                : List.of("Even nicer than in the picture.", "Well made, and it came in two days.", "I bought a second one for my sister.", "Good quality for this price.", "Exactly what the room needed.");
        int n = 0;
        for (var product : made.values()) {
            // Real stores have products nobody wrote about.
            for (int i = 0; i < (n * 5 + 3) % 6; i++) {
                int stars = (n + i) % 4 == 0 ? 4 : 5;
                var name = people.get((n + i) % people.size());
                db.execute("INSERT INTO website.review (company_id, title, product_id, stars, state, date, name, email, text) VALUES (?::uuid, ?, ?::uuid, ?, 'SHOWN', ?::date, ?, ?, ?)", Actor.current().requireCompany(), name + ", " + stars + " stars", product, stars,
                        companies.get().today().minusDays(3L + n + i * 9L), name, name.toLowerCase(java.util.Locale.ROOT) + "@people.example", words.get((n + i) % words.size()));
            }
            n++;
        }
    }
}
