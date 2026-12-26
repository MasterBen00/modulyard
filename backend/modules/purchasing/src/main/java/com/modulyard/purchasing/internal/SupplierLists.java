package com.modulyard.purchasing.internal;

import static com.modulyard.purchasing.Purchasing.SUPPLIER_PRICE;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.TableFile;
import com.modulyard.platform.records.Records;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Reads a supplier's own price list, finds our items in it, and shows what changes before anything is kept. */
@RestController
class SupplierLists {

    /** @param guess which column holds what, by the words in the heading */
    record Sheet(List<String> headings, Map<String, Integer> guess, List<List<String>> rows) {}
    record Row(String code, String barcode, String name, String price, String minQuantity, String days) {}
    record Ask(UUID contactId, LocalDate startsOn, List<Row> rows) {}
    /** @param was what this supplier takes now; @param other the lowest price of anybody else, for the same unit; @param problem why the line cannot be used */
    record Match(int row, UUID item, String itemName, UUID unit, String unitName, BigDecimal price, BigDecimal minQuantity, Integer days, BigDecimal was, BigDecimal other, String otherName, String problem) {}
    record Missing(UUID item, String name, BigDecimal price) {}
    record Compared(List<Match> rows, List<Missing> missing) {}
    record Taken(UUID item, UUID unit, String code, BigDecimal price, BigDecimal minQuantity, Integer days) {}
    /** @param gone items this supplier no longer has, whose prices end the day before */
    record Take(UUID contactId, LocalDate startsOn, List<Taken> rows, List<UUID> gone) {}
    record Done(int changed, int same, int ended) {}
    record Offer(UUID id, UUID contact, String supplier, BigDecimal price, String unit, BigDecimal minQuantity, BigDecimal each, Integer days, LocalDate startsOn, LocalDate endsOn, boolean best) {}

    private record Known(UUID item, UUID unit) {}
    private record Old(UUID id, UUID item, UUID unit, BigDecimal least, BigDecimal price, LocalDate starts) {}

    private static final int MOST = 3000;
    private static final Map<String, List<String>> WORDS = new LinkedHashMap<>();

    static {
        WORDS.put("barcode", List.of("barcode", "ean", "gtin", "upc"));
        WORDS.put("minQuantity", List.of("min", "from quantity", "moq", "qty", "quantity"));
        WORDS.put("days", List.of("days", "lead time", "delivery"));
        WORDS.put("price", List.of("price", "cost", "rate"));
        WORDS.put("code", List.of("code", "sku", "article", "part no", "item no", "number", "ref"));
        WORDS.put("name", List.of("name", "description", "product", "item"));
    }

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;

    SupplierLists(DSLContext db, Records records, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.companies = companies;
    }

    @PostMapping("/api/purchasing/supplier-list/read")
    public Sheet read(@RequestParam MultipartFile file) throws IOException {
        Actor.current().require(SUPPLIER_PRICE + ".create");
        var rows = TableFile.read(String.valueOf(file.getOriginalFilename()), file.getBytes());
        if (rows.size() < 2) throw Problem.invalidField("file", "The file needs a heading row and at least one more row.");
        if (rows.size() > MOST + 1) throw Problem.invalidField("file", "Use up to 3,000 rows at a time.");
        var headings = rows.getFirst().stream().map(String::strip).toList();
        var guess = new HashMap<String, Integer>();
        WORDS.forEach((field, words) -> {
            for (var word : words) for (int i = 0; i < headings.size(); i++) {
                if (!guess.containsKey(field) && !guess.containsValue(i) && headings.get(i).toLowerCase(Locale.ROOT).contains(word)) guess.put(field, i);
            }
        });
        return new Sheet(headings, guess, rows.subList(1, rows.size()));
    }

    /** "1,234.50", "1.234,50", "12,5" and "Tk 90" all mean what a person would read. Null for anything else. */
    static BigDecimal number(String text) {
        if (text == null) return null;
        var t = text.replaceAll("[^0-9.,-]", "").replaceAll("^[.,]+|[.,]+$", "");
        int dot = t.lastIndexOf('.'), comma = t.lastIndexOf(',');
        if (dot >= 0 && comma >= 0) t = dot > comma ? t.replace(",", "") : t.replace(".", "").replace(',', '.');
        else if (comma >= 0) t = t.matches("-?\\d{1,3}(,\\d{2,3})*,\\d{3}") ? t.replace(",", "") : t.replace(',', '.');
        try {
            return t.isEmpty() || t.length() > 18 ? null : new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String key(String text) { return text == null || text.isBlank() ? null : text.strip().toLowerCase(Locale.ROOT); }

    private Map<String, Known> known(String sql, List<String> keys, Object... first) {
        var values = new ArrayList<Object>(List.of(first));
        values.add((Object) keys.stream().filter(Objects::nonNull).distinct().toArray(String[]::new));
        var found = new HashMap<String, Known>();
        for (var r : db.fetch(sql, values.toArray())) found.putIfAbsent(r.get(0, String.class), new Known(r.get(1, UUID.class), r.get(2, UUID.class)));
        return found;
    }

    /** What this supplier takes at the given day, the newest price for each item, unit and quantity. */
    private List<Old> old(UUID contact, LocalDate day) {
        return db.fetch("""
                SELECT DISTINCT ON (item_id, unit_id, min_quantity) id, item_id, unit_id, min_quantity, price, starts_on FROM purchasing.supplier_price
                 WHERE contact_id = ?::uuid AND archived_at IS NULL AND starts_on <= ?::date AND (ends_on IS NULL OR ends_on >= ?::date) ORDER BY item_id, unit_id, min_quantity, starts_on DESC, id DESC""", contact, day, day)
                .map(r -> new Old(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, UUID.class), r.get(3, BigDecimal.class), r.get(4, BigDecimal.class), r.get(5, LocalDate.class)));
    }

    private static String same(UUID item, UUID unit, BigDecimal least) { return item + " " + unit + " " + least.stripTrailingZeros().toPlainString(); }

    @PostMapping("/api/purchasing/supplier-list/compare")
    @Transactional(readOnly = true)
    public Compared compare(@RequestBody Ask ask) {
        Actor.current().require(SUPPLIER_PRICE + ".create");
        if (ask.contactId() == null) throw Problem.invalidField("contactId", "Choose the supplier.");
        if (ask.rows() == null || ask.rows().isEmpty() || ask.rows().size() > MOST) throw Problem.invalid("Use up to 3,000 rows at a time.");
        records.get(Contacts.CONTACT, ask.contactId());
        var day = ask.startsOn() == null ? companies.get().today() : ask.startsOn();
        var theirs = known("""
                SELECT lower(p.code), p.item_id, p.unit_id FROM purchasing.supplier_price p JOIN catalogue.item i ON i.id = p.item_id
                 WHERE p.contact_id = ?::uuid AND p.archived_at IS NULL AND i.archived_at IS NULL AND lower(p.code) = ANY(?::text[]) ORDER BY p.starts_on DESC, p.id DESC""", ask.rows().stream().map(r -> key(r.code())).toList(), ask.contactId());
        var bars = known("SELECT lower(b.code), i.id, coalesce(b.unit_id, i.unit_id) FROM catalogue.barcode b JOIN catalogue.item i ON i.id = b.item_id WHERE i.archived_at IS NULL AND lower(b.code) = ANY(?::text[])", ask.rows().stream().map(r -> key(r.barcode())).toList());
        var ours = known("SELECT lower(code), id, unit_id FROM catalogue.item WHERE archived_at IS NULL AND lower(code) = ANY(?::text[])", ask.rows().stream().map(r -> key(r.code())).toList());

        var found = new ArrayList<Known>();
        for (var r : ask.rows()) {
            var hit = theirs.get(key(r.code()));
            if (hit == null) hit = bars.get(key(r.barcode()));
            found.add(hit == null ? ours.get(key(r.code())) : hit);
        }
        Object items = found.stream().filter(Objects::nonNull).map(Known::item).distinct().toArray(UUID[]::new);
        var names = db.fetch("SELECT id, name FROM catalogue.item WHERE id = ANY(?::uuid[])", items).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var units = db.fetch("SELECT id, name FROM catalogue.unit").intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        var sizes = new HashMap<String, BigDecimal>();
        for (var r : db.fetch("SELECT parent_id, unit_id, quantity FROM catalogue.item_pack WHERE parent_id = ANY(?::uuid[])", items)) sizes.put(r.get(0) + " " + r.get(1), r.get(2, BigDecimal.class));
        // The lowest price of anybody else for one of the item's own unit, bought in the smallest quantity.
        var others = db.fetch("""
                SELECT DISTINCT ON (item_id) item_id, each, name FROM (
                    SELECT DISTINCT ON (p.item_id, p.contact_id) p.item_id, p.price / coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = p.item_id AND k.unit_id = p.unit_id), 1) AS each, c.name
                      FROM purchasing.supplier_price p JOIN contacts.contact c ON c.id = p.contact_id
                     WHERE p.item_id = ANY(?::uuid[]) AND p.contact_id <> ?::uuid AND p.archived_at IS NULL AND NOT c.blocked AND p.starts_on <= ?::date AND (p.ends_on IS NULL OR p.ends_on >= ?::date)
                     ORDER BY p.item_id, p.contact_id, p.min_quantity, p.starts_on DESC) o ORDER BY item_id, each""", items, ask.contactId(), day, day)
                .intoMap(r -> r.get(0, UUID.class), r -> r);
        var old = old(ask.contactId(), day);
        var now = new HashMap<String, BigDecimal>();
        for (var o : old) now.put(same(o.item(), o.unit(), o.least()), o.price());

        var seen = new HashSet<String>();
        var rows = new ArrayList<Match>();
        for (int i = 0; i < ask.rows().size(); i++) {
            var r = ask.rows().get(i);
            var hit = found.get(i);
            var price = number(r.price());
            var least = r.minQuantity() == null || r.minQuantity().isBlank() ? BigDecimal.ZERO : number(r.minQuantity());
            var days = number(r.days());
            String problem = price == null || price.signum() < 0 ? "No price" : least == null || least.signum() < 0 ? "The quantity is not a number" : null;
            if (hit == null) {
                rows.add(new Match(i, null, null, null, null, price, least, whole(days), null, null, null, problem));
                continue;
            }
            if (problem == null && !seen.add(same(hit.item(), hit.unit(), least))) problem = "This item is in the file twice";
            var other = others.get(hit.item());
            var size = sizes.getOrDefault(hit.item() + " " + hit.unit(), BigDecimal.ONE);
            rows.add(new Match(i, hit.item(), names.get(hit.item()), hit.unit(), units.get(hit.unit()), price, least, whole(days), least == null ? null : now.get(same(hit.item(), hit.unit(), least)),
                    other == null ? null : other.get(1, BigDecimal.class).multiply(size).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros(), other == null ? null : other.get(2, String.class), problem));
        }
        var inFile = new HashSet<UUID>();
        for (var k : found) if (k != null) inFile.add(k.item());
        var gone = new LinkedHashMap<UUID, Old>();
        for (var o : old) if (!inFile.contains(o.item())) gone.putIfAbsent(o.item(), o);
        var goneNames = db.fetch("SELECT id, name FROM catalogue.item WHERE id = ANY(?::uuid[])", (Object) gone.keySet().toArray(UUID[]::new)).intoMap(r -> r.get(0, UUID.class), r -> r.get(1, String.class));
        return new Compared(rows, gone.values().stream().map(o -> new Missing(o.item(), goneNames.get(o.item()), o.price())).sorted(java.util.Comparator.comparing(Missing::name)).toList());
    }

    private static Integer whole(BigDecimal n) { return n == null || n.signum() < 0 || n.compareTo(BigDecimal.valueOf(3650)) > 0 ? null : n.setScale(0, RoundingMode.CEILING).intValue(); }

    @PostMapping("/api/purchasing/supplier-list")
    @Transactional
    public Done take(@RequestBody Take take) {
        var actor = Actor.current();
        actor.require(SUPPLIER_PRICE + ".create");
        actor.require(SUPPLIER_PRICE + ".edit");
        if (take.contactId() == null) throw Problem.invalidField("contactId", "Choose the supplier.");
        var rows = take.rows() == null ? List.<Taken>of() : take.rows();
        var gone = take.gone() == null ? List.<UUID>of() : take.gone();
        if (rows.isEmpty() && gone.isEmpty()) throw Problem.invalid("Choose at least one price.");
        if (rows.size() > MOST || gone.size() > MOST * 10) throw Problem.invalid("Use up to 3,000 rows at a time.");
        var day = take.startsOn() == null ? companies.get().today() : take.startsOn();
        var old = new HashMap<String, Old>();
        for (var o : old(take.contactId(), day)) old.put(same(o.item(), o.unit(), o.least()), o);
        int changed = 0, same = 0, ended = 0;
        for (var r : rows) {
            if (r.item() == null || r.price() == null) throw Problem.invalid("A chosen line has no item or no price.");
            var least = r.minQuantity() == null ? BigDecimal.ZERO : r.minQuantity();
            var values = new HashMap<String, Object>(Map.of("contactId", take.contactId(), "itemId", r.item(), "price", r.price(), "minQuantity", least, "startsOn", day));
            if (r.unit() != null) values.put("unitId", r.unit());
            if (r.days() != null) values.put("days", r.days());
            if (r.code() != null && !r.code().isBlank()) values.put("code", r.code().strip());
            var before = r.unit() == null ? null : old.get(same(r.item(), r.unit(), least));
            if (before != null && before.price().compareTo(r.price()) == 0) {
                same++;
                continue;
            }
            if (before != null) end(before, day);
            records.create(SUPPLIER_PRICE, values);
            changed++;
        }
        for (var o : old.values()) if (gone.contains(o.item())) {
            end(o, day);
            ended++;
        }
        return new Done(changed, same, ended);
    }

    /** The old price stays readable. One that would only start on the same day is put away instead. */
    private void end(Old old, LocalDate day) {
        if (old.starts().isBefore(day)) records.set(SUPPLIER_PRICE, old.id(), Map.of("endsOn", day.minusDays(1)), "ended by a new price list");
        else records.archive(SUPPLIER_PRICE, old.id(), true);
    }

    /** Everybody we can buy an item from, the cheapest for one of its own unit first. */
    @GetMapping("/api/purchasing/items/{id}/prices")
    @Transactional(readOnly = true)
    public List<Offer> offers(@PathVariable UUID id) {
        Actor.current().require(SUPPLIER_PRICE + ".view");
        var today = companies.get().today();
        var least = new BigDecimal[1];
        return db.fetch("""
                SELECT id, contact_id, supplier, price, unit, min_quantity, round(price / size, 4), days, starts_on, ends_on FROM (
                    SELECT p.*, c.name AS supplier, u.name AS unit, coalesce((SELECT k.quantity FROM catalogue.item_pack k WHERE k.parent_id = p.item_id AND k.unit_id = p.unit_id), 1) AS size
                      FROM purchasing.supplier_price p JOIN contacts.contact c ON c.id = p.contact_id JOIN catalogue.unit u ON u.id = p.unit_id
                     WHERE p.item_id = ?::uuid AND p.archived_at IS NULL AND NOT c.blocked AND (p.ends_on IS NULL OR p.ends_on >= ?::date)) p
                 ORDER BY starts_on > ?::date, price / size, min_quantity LIMIT 50""", id, today, today).map(r -> {
            var each = r.get(6, BigDecimal.class);
            boolean now = !r.get(8, LocalDate.class).isAfter(today);
            if (now && least[0] == null) least[0] = each;
            return new Offer(r.get(0, UUID.class), r.get(1, UUID.class), r.get(2, String.class), r.get(3, BigDecimal.class), r.get(4, String.class), r.get(5, BigDecimal.class), each, r.get(7, Integer.class), r.get(8, LocalDate.class), r.get(9, LocalDate.class),
                    now && each.compareTo(least[0]) == 0);
        });
    }
}
