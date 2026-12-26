package com.modulyard.sales.internal;

import static com.modulyard.sales.Sales.*;

import com.modulyard.accounting.Totals;
import com.modulyard.catalogue.ItemLookup;
import com.modulyard.catalogue.Prices;
import com.modulyard.contacts.ContactLookup;
import com.modulyard.contacts.Contacts;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Approvals;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** What quotes and orders have in common. */
@Component
class SalesRules {

    record Settings(BigDecimal minMargin, int quoteDays, Integer overdueDays) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Totals totals;
    private final Prices prices;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final Approvals approvals;
    private final Company.Current companies;
    private final Offers offers;

    SalesRules(DSLContext db, ObjectProvider<Records> records, Totals totals, Prices prices, ItemLookup items, ContactLookup contacts, Approvals approvals, Company.Current companies, Offers offers) {
        this.db = db;
        this.records = records;
        this.totals = totals;
        this.prices = prices;
        this.items = items;
        this.contacts = contacts;
        this.approvals = approvals;
        this.companies = companies;
        this.offers = offers;
    }

    Settings settings() {
        var row = db.fetchOne("SELECT min_margin, quote_days, overdue_days FROM sales.settings");
        return row == null ? new Settings(BigDecimal.ZERO, 30, 0) : new Settings(row.get(0, BigDecimal.class), row.get(1, Integer.class), row.get(2, Integer.class));
    }

    static boolean leftOut(Map<String, Object> line) {
        return Boolean.TRUE.equals(line.get("optional")) && !Boolean.TRUE.equals(line.get("chosen"));
    }

    void common(Draft draft) {
        draft.setIfEmpty("number", "Draft");
        draft.setIfEmpty("state", "DRAFT");
        draft.setIfEmpty("versionNumber", 0);
        draft.setIfEmpty("date", companies.get().today());
        draft.setIfEmpty("billing", "DELIVERY");
        var contact = contacts.get(draft.link("contactId"));
        if (contact.blocked()) draft.problem("contactId", "This customer is blocked" + (contact.blockReason() == null ? "." : ": " + contact.blockReason()));
        var percent = draft.number("depositPercent");
        if (percent != null && (percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)) draft.problem("depositPercent", "Use more than 0 and at most 100.");
        if (draft.isNew() && draft.get("teamId") == null && draft.get("ownerId") != null) {
            draft.set("teamId", db.fetch("SELECT t.id FROM sales.team t WHERE t.archived_at IS NULL AND (t.leader_id = ?::uuid OR EXISTS (SELECT 1 FROM sales.team_member m WHERE m.parent_id = t.id AND m.person_id = ?::uuid)) ORDER BY t.id LIMIT 1", draft.get("ownerId"), draft.get("ownerId"))
                    .getValues(0, UUID.class).stream().findFirst().orElse(null));
        }
        if (draft.isNew() && draft.get("areaId") == null && !contact.tags().isEmpty()) {
            draft.set("areaId", db.fetch("SELECT id FROM sales.area WHERE archived_at IS NULL AND tag = ANY(?::text[]) ORDER BY id LIMIT 1", (Object) contact.tags().toArray(String[]::new)).getValues(0, UUID.class).stream().findFirst().orElse(null));
        }
        // Lines that came from an accepted quote keep what was agreed.
        var free = draft.yes("offers") || !draft.isNew() && draft.before().yes("offers") ? offers.remove(draft) : List.<Map<String, Object>>of();
        add(draft);
        if (draft.yes("offers") && draft.problems().isEmpty() && offers.apply(draft, contact.tags(), free)) add(draft);
    }

    void add(Draft draft) {
        totals.apply(draft, true, SalesRules::leftOut, line -> Optional.empty());
    }

    Optional<Prices.Price> list(Map<String, Object> line, UUID contact, LocalDate date) {
        if (line.get("itemId") == null) return Optional.empty();
        try {
            return Optional.of(prices.find(new Prices.Ask((UUID) line.get("itemId"), (UUID) line.get("unitId"), (BigDecimal) line.get("quantity"), contact, null, date)));
        } catch (Problem noPrice) {
            return Optional.empty();
        }
    }

    /** How far a line's real price is below what the price lists say, in percent. A lowered price counts like a discount. */
    BigDecimal discount(Map<String, Object> line, UUID contact, LocalDate date) {
        // An offer was decided for everybody, so nobody has to approve it again.
        boolean offer = line.get("offerId") != null;
        if (offer && ((BigDecimal) line.get("price")).signum() == 0) return BigDecimal.ZERO;
        var typed = offer || line.get("discount") == null ? BigDecimal.ZERO : (BigDecimal) line.get("discount");
        var list = list(line, contact, date).map(Prices.Price::amount).filter(a -> a.signum() > 0).orElse(null);
        if (list == null) return typed;
        var real = ((BigDecimal) line.get("price")).multiply(BigDecimal.valueOf(100).subtract(typed)).movePointLeft(2);
        return list.subtract(real).multiply(BigDecimal.valueOf(100)).divide(list, 2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
    }

    private BigDecimal largestDiscount(Rec doc, Predicate<Map<String, Object>> counts) {
        return doc.lines("lines").stream().filter(counts).map(l -> discount(l, doc.link("contactId"), doc.date("date"))).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
    }

    /** @return the approved figures to store when nobody has to approve, or empty when somebody was asked */
    Optional<Map<String, Object>> approve(Rec doc, String type, String title) {
        var percent = largestDiscount(doc, l -> true);
        var total = doc.number("total");
        // Optional lines count, as the customer may take them all.
        for (var line : doc.lines("lines")) if (leftOut(line)) total = total.add((BigDecimal) line.get("amount")).add(doc.yes("taxIncluded") ? BigDecimal.ZERO : (BigDecimal) line.get("tax"));
        Map<String, Object> approved = Map.of("approvedTotal", total, "approvedPercent", percent);
        if (doc.number("approvedTotal") != null && total.compareTo(doc.number("approvedTotal")) <= 0 && percent.compareTo(doc.number("approvedPercent")) <= 0) return Optional.of(Map.of());
        var categories = new HashSet<UUID>();
        for (var line : doc.lines("lines")) if (line.get("itemId") != null) categories.addAll(items.categoryAndAbove(items.get((UUID) line.get("itemId")).category()));
        var about = title + " for " + doc.labels().get("contactId") + ", " + companies.get().money(total) + (percent.signum() == 0 ? "" : ", up to " + companies.get().number(percent) + "% off");
        return approvals.ask(type, doc.id(), about, new Approvals.Facts(total, percent, null, categories)) ? Optional.of(approved) : Optional.empty();
    }

    /** After somebody approved, the same figures count as agreed. */
    Map<String, Object> approved(Rec doc) {
        var total = doc.number("total");
        for (var line : doc.lines("lines")) if (leftOut(line)) total = total.add((BigDecimal) line.get("amount")).add(doc.yes("taxIncluded") ? BigDecimal.ZERO : (BigDecimal) line.get("tax"));
        return Map.of("approvedTotal", total, "approvedPercent", largestDiscount(doc, l -> true));
    }

    String deliveryAddress(UUID contact) {
        var lines = Actor.withModuleRights(() -> records.getObject().get(Contacts.CONTACT, contact)).lines("addresses");
        if (lines.isEmpty()) return null;
        var chosen = lines.stream().filter(a -> "DELIVERY".equals(a.get("purpose"))).findFirst().orElse(lines.getFirst());
        return Stream.of("line1", "line2", "city", "upazila", "district", "division", "postcode", "countryCode").map(chosen::get).filter(Objects::nonNull).map(Object::toString).collect(Collectors.joining(", "));
    }

    // ---- teams, areas and targets

    void checkTarget(Draft draft) {
        if ((draft.get("teamId") == null) == (draft.get("personId") == null)) {
            draft.problem("teamId", "Choose a team or a person.");
            return;
        }
        if (draft.number("amount") != null && draft.number("amount").signum() <= 0) draft.problem("amount", "Enter an amount above zero.");
        if (draft.date("startsOn") != null && draft.date("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
        if (draft.get("startsOn") == null) return;
        var who = draft.get("teamId") != null ? db.fetchSingle("SELECT name FROM sales.team WHERE id = ?::uuid", draft.get("teamId")) : db.fetchSingle("SELECT name FROM platform.app_user WHERE id = ?::uuid", draft.get("personId"));
        draft.set("name", who.get(0, String.class) + ", from " + companies.get().date(draft.date("startsOn")));
    }

    static List<String> copied() {
        return List.of("section", "itemId", "description", "quantity", "unitId", "price", "discount", "taxGroupId", "offerId");
    }
}
