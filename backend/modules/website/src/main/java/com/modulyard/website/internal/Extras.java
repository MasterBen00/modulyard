package com.modulyard.website.internal;

import static com.modulyard.website.Website.*;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.catalogue.GiftCards;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.FileContents;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordType;
import com.modulyard.sales.OrderDesk;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** What needs no parcel: files to download, and gift cards. Customers get them once the order is paid. */
@Component
class Extras {

    record File(UUID id, String name, long size) {}
    /** @param until or null; @param left how often it can still be loaded, or null without a limit */
    record Offer(File file, LocalDate until, Integer left) {}
    /** @param files and @param cards empty before the order is paid; @param stays the items that cannot be sent back */
    record Given(List<Offer> files, List<GiftCards.Card> cards, Set<UUID> stays) {}
    record Loaded(String name, String type, byte[] content) {}

    private static final String FILES = """
            SELECT f.id, f.name, f.size, d.days, d.most, coalesce((SELECT u.times FROM website.downloaded u WHERE u.order_id = ?::uuid AND u.file_id = f.id), 0), f.content_type
              FROM website.download d JOIN platform.stored_file f ON f.record_type = 'website.download' AND f.record_id = d.id
             WHERE d.archived_at IS NULL AND d.item_id = ANY(?::uuid[]) ORDER BY d.name, f.name, f.id""";

    private final DSLContext db;
    private final ObjectProvider<GiftCards> cards;
    private final ObjectProvider<OrderDesk> desk;
    private final Company.Current companies;
    private final FileContents contents;

    Extras(DSLContext db, ObjectProvider<GiftCards> cards, ObjectProvider<OrderDesk> desk, Company.Current companies, FileContents contents) {
        this.db = db;
        this.cards = cards;
        this.desk = desk;
        this.companies = companies;
        this.contents = contents;
    }

    /** An item together with the product it is a variant of. */
    private UUID[] family(UUID item) { return db.fetch("SELECT unnest(array_remove(ARRAY[id, variant_of_id], NULL)) FROM catalogue.item WHERE id = ?::uuid", item).getValues(0, UUID.class).toArray(UUID[]::new); }

    UUID giftItem() { return cards.getIfAvailable() == null ? null : cards.getObject().item(); }

    boolean gift(UUID item) {
        var card = item == null ? null : giftItem();
        return card != null && List.of(family(item)).contains(card);
    }

    boolean file(UUID item) { return item != null && db.fetchOne("SELECT 1 FROM website.download WHERE archived_at IS NULL AND item_id = ANY(?::uuid[]) LIMIT 1", (Object) family(item)) != null; }

    // ---- paying with a card

    GiftCards.Card look(String code) {
        if (giftItem() == null) throw Problem.invalid("Gift cards cannot be used here.");
        var card = cards.getObject().look(code);
        if (card.balance().signum() == 0) throw Problem.invalid("Nothing is left on this gift card.");
        return card;
    }

    UUID pay(Rec order) { return cards.getObject().pay(order.text("giftCode"), order.number("giftAmount"), order.link("contactId"), STORE_ORDER, order.id(), order.text("number")); }

    // ---- after an order

    private static boolean open(Rec order) { return order.get("paidOn") != null && !order.is("review", "WAITING") && List.of("OPEN", "SENT").contains(order.text("state")); }

    /** Makes the cards that were bought, once. */
    void give(Rec order) {
        if (!open(order) || giftItem() == null || db.fetchOne("SELECT 1 FROM website.order_card WHERE order_id = ?::uuid LIMIT 1", order.id()) != null) return;
        for (var line : desk.getObject().lines(order.link("orderId"))) {
            if (line.price().signum() <= 0 || !gift(line.item())) continue;
            for (int i = 0; i < line.quantity().intValue(); i++) {
                var card = cards.getObject().sell(line.price(), order.link("contactId"), "online order " + order.text("number"));
                db.execute("INSERT INTO website.order_card (company_id, order_id, code, value, expires_on) VALUES (?::uuid, ?::uuid, ?, ?, ?::date)", Actor.current().requireCompany(), order.id(), card.code(), card.balance(), card.expiresOn());
            }
        }
    }

    /** The order is off. */
    void takeBack(Rec order) {
        var source = "online order " + order.text("number") + " is off";
        for (var code : db.fetch("SELECT code FROM website.order_card WHERE order_id = ?::uuid", order.id()).getValues(0, String.class)) cards.getObject().withdraw(code, source);
        if (order.get("giftEntryId") != null && cards.getIfAvailable() != null) cards.getObject().giveBack(order.text("giftCode"), order.number("giftAmount"), order.link("giftEntryId"), source);
    }

    private UUID[] items(List<OrderDesk.Bought> lines) {
        return lines.stream().filter(l -> l.item() != null && l.quantity().compareTo(l.returned()) > 0).flatMap(l -> java.util.Arrays.stream(family(l.item()))).distinct().toArray(UUID[]::new);
    }

    Given given(Rec order, List<OrderDesk.Bought> lines) {
        var stays = new HashSet<UUID>();
        for (var l : lines) if (gift(l.item()) || file(l.item())) stays.add(l.item());
        if (!open(order) || stays.isEmpty()) return new Given(List.of(), List.of(), stays);
        var today = companies.get().today();
        var files = db.resultQuery(FILES, order.id(), (Object) items(lines)).fetch(r -> new Offer(new File(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Long.class)), r.get(3) == null ? null : order.date("paidOn").plusDays(r.get(3, Integer.class)),
                r.get(4) == null ? null : Math.max(0, r.get(4, Integer.class) - r.get(5, Integer.class)))).stream().filter(o -> o.until() == null || !o.until().isBefore(today)).toList();
        var bought = db.resultQuery("SELECT code, value, expires_on FROM website.order_card WHERE order_id = ?::uuid ORDER BY id", order.id()).fetch(r -> new GiftCards.Card(r.get(0, String.class), r.get(1, BigDecimal.class), r.get(2, LocalDate.class)));
        return new Given(files, bought, stays);
    }

    /** Counts it, and stops when it was loaded often enough. */
    Loaded load(Rec order, UUID file) {
        var offer = given(order, desk.getObject().lines(order.link("orderId"))).files().stream().filter(o -> o.file().id().equals(file)).findFirst().orElseThrow(Problem::notFound);
        var most = offer.left() == null ? null : offer.left() + db.fetchSingle("SELECT coalesce(max(times), 0) FROM website.downloaded WHERE order_id = ?::uuid AND file_id = ?::uuid", order.id(), file).get(0, Integer.class);
        if (Integer.valueOf(0).equals(offer.left()) || db.execute("INSERT INTO website.downloaded AS d (company_id, order_id, file_id, times) VALUES (?::uuid, ?::uuid, ?::uuid, 1) ON CONFLICT (company_id, order_id, file_id) DO UPDATE SET times = d.times + 1, last_at = now() WHERE ?::integer IS NULL OR d.times < ?::integer",
                Actor.current().requireCompany(), order.id(), file, most, most) == 0) throw Problem.conflict("You loaded this file as often as agreed. Please contact us if you need it again.");
        try (var in = contents.open(Actor.current().requireCompany(), file)) {
            return new Loaded(offer.file().name(), db.fetchSingle("SELECT content_type FROM platform.stored_file WHERE id = ?::uuid", file).get(0, String.class), in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Configuration
    static class Types {
        @Bean
        RecordType websiteDownload(DSLContext db, ItemLookup items) {
            return RecordType.forSetUp(DOWNLOAD, "Download", "Downloads", "website.download", "name", Field.text("name", "Name").asRequired().searchable(), Field.link("itemId", "Product that gives it", Catalogue.ITEM).asRequired(),
                    Field.of("days", "Can be loaded for so many days. Empty for always", Kind.WHOLE_NUMBER), Field.of("most", "How often each file can be loaded. Empty for no limit", Kind.WHOLE_NUMBER), Field.of("about", "Note for us", Kind.LONG_TEXT).hiddenInList())
                    .beforeSave(d -> {
                        if (d.get("days") instanceof Integer n && (n < 1 || n > 3650)) d.problem("days", "Enter between 1 and 3,650.");
                        if (d.get("most") instanceof Integer n && (n < 1 || n > 1000)) d.problem("most", "Enter between 1 and 1,000.");
                        if (d.link("itemId") != null && items.get(d.link("itemId")).stocked()) d.problem("itemId", "This item is goods that are sent. Choose a service.");
                    });
        }
    }
}
