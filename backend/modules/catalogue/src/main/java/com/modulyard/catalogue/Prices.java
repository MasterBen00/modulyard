package com.modulyard.catalogue;

import com.modulyard.contacts.ContactLookup;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Finds the price of an item and says how it got there. */
@Component
public class Prices {

    /**
     * @param unit null for the item's own unit
     * @param customer null for anyone
     * @param currency null for the company's own
     * @param chosen a price list somebody chose for this place, which goes before the lists for everyone. Null for none
     */
    public record Ask(UUID item, UUID unit, BigDecimal quantity, UUID customer, String currency, LocalDate date, UUID chosen) {
        public Ask(UUID item, UUID unit, BigDecimal quantity, UUID customer, String currency, LocalDate date) { this(item, unit, quantity, customer, currency, date, null); }
    }

    /** @param amount for one of the asked unit */
    public record Price(BigDecimal amount, String currency, UUID priceList, List<String> why) {}

    private record Rule(UUID list, String listName, int audience, int target, BigDecimal minimum, BigDecimal price, BigDecimal discount, LocalDate starts, LocalDate ends, BigDecimal result, BigDecimal before) {}

    private final DSLContext db;
    private final ItemLookup items;
    private final ContactLookup contacts;
    private final Company.Current companies;

    Prices(DSLContext db, ItemLookup items, ContactLookup contacts, Company.Current companies) {
        this.db = db;
        this.items = items;
        this.contacts = contacts;
        this.companies = companies;
    }

    /** A list naming the customer wins over one for their tag, then one for everyone. A rule for the item wins over its category, then a rule for all items. */
    // Having no price is a normal answer, so the caller may go on.
    @Transactional(readOnly = true, noRollbackFor = Problem.class)
    public Price find(Ask ask) {
        var company = companies.get();
        var item = items.get(ask.item());
        if (items.awaitingLaunch(item.id())) throw Problem.invalid("This item has a scheduled release and is not available yet.");
        var pack = items.pack(item, ask.unit());
        var currency = ask.currency() == null ? company.currencyCode() : ask.currency();
        var date = ask.date() == null ? company.today() : ask.date();
        var quantity = (ask.quantity() == null ? BigDecimal.ONE : ask.quantity()).multiply(pack.quantity());
        var customer = ask.customer() == null ? null : contacts.get(ask.customer());
        boolean own = currency.equals(company.currencyCode());
        var why = new ArrayList<String>();

        var rule = db.resultQuery("""
                WITH RECURSIVE up AS (
                    SELECT id, parent_id, 0 AS steps FROM catalogue.category WHERE id = ?::uuid
                    UNION ALL SELECT c.id, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.parent_id WHERE up.steps < 20)
                SELECT l.id, l.name, a.rank, CASE WHEN r.item_id = ?::uuid THEN 0 WHEN r.item_id IS NOT NULL THEN 1 WHEN r.category_id IS NOT NULL THEN 2 ELSE 3 END AS target,
                       r.min_quantity, r.price, r.discount, l.starts_on, l.ends_on,
                       catalogue.rule_price(r.price, r.discount, r.markup, i.sales_price, i.cost, l.round_to, ?::int, CASE WHEN l.keep_margin AND ? THEN catalogue.least_margin(i.category_id) END),
                       catalogue.rule_price(r.price, r.discount, r.markup, i.sales_price, i.cost, l.round_to, ?::int, NULL)
                  FROM catalogue.price_list l JOIN catalogue.price_rule r ON r.parent_id = l.id JOIN catalogue.item i ON i.id = ?::uuid LEFT JOIN up ON up.id = r.category_id
                 CROSS JOIN LATERAL (SELECT CASE WHEN EXISTS (SELECT 1 FROM catalogue.price_list_customer c WHERE c.parent_id = l.id AND c.contact_id = ?::uuid) THEN 0
                                                 WHEN l.customer_tags && ?::text[] THEN 1 WHEN l.id = ?::uuid THEN 2 WHEN l.everyone THEN 3 END AS rank) a
                 WHERE l.archived_at IS NULL AND l.state = 'ACTIVE' AND l.currency_code = ? AND a.rank IS NOT NULL
                   AND coalesce(l.starts_on <= ?::date, true) AND coalesce(l.ends_on >= ?::date, true)
                   AND (r.item_id IS NULL OR r.item_id IN (?::uuid, ?::uuid)) AND (r.category_id IS NULL OR up.id IS NOT NULL)
                   AND r.min_quantity <= ? AND (r.price IS NOT NULL OR ? AND (r.discount IS NOT NULL AND i.sales_price IS NOT NULL OR r.markup IS NOT NULL AND i.cost IS NOT NULL))
                 ORDER BY a.rank, target, up.steps, r.min_quantity DESC, l.starts_on DESC NULLS LAST, l.id DESC, r.position LIMIT 1
                """, item.category(), item.id(), Company.decimals(currency), own, Company.decimals(currency), item.id(), ask.customer(), customer == null ? new String[0] : customer.tags().toArray(String[]::new), ask.chosen(), currency, date, date,
                item.id(), item.variantOf(), quantity, own)
                .fetchOne(r -> new Rule(r.get(0, UUID.class), r.get(1, String.class), r.get(2, Integer.class), r.get(3, Integer.class), r.get(4, BigDecimal.class),
                        r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), r.get(7, LocalDate.class), r.get(8, LocalDate.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class)));

        BigDecimal one;
        if (rule == null) {
            if (!own) throw Problem.invalid("There is no price for " + item.name() + " in " + currency + ". Add one to a price list.");
            if (pack.price() != null) {
                why.add("The item has its own price for this pack: " + company.money(pack.price()));
                return new Price(pack.price(), currency, null, why);
            }
            if (item.salesPrice() == null) throw Problem.invalid(item.name() + " has no sales price yet.");
            why.add("No price list applies, so the item's own sales price is used: " + company.money(item.salesPrice()));
            one = item.salesPrice();
        } else {
            why.add("Price list \"" + rule.listName() + "\", because it " + switch (rule.audience()) {
                case 0 -> "names " + customer.name();
                case 1 -> "is for a tag " + customer.name() + " has";
                case 2 -> "was chosen for this place";
                default -> "is for everyone";
            });
            if (rule.starts() != null || rule.ends() != null) {
                why.add("It applies" + (rule.starts() == null ? "" : " from " + company.date(rule.starts())) + (rule.ends() == null ? "" : " until " + company.date(rule.ends())));
            }
            why.add(switch (rule.target()) {
                case 0 -> "It has a rule for this item";
                case 1 -> "It has a rule for the item this is a variant of";
                case 2 -> "It has a rule for this item's category";
                default -> "It has a rule for all items";
            } + (rule.minimum().compareTo(BigDecimal.ONE) == 0 ? "" : ", from " + company.number(rule.minimum()) + " or more"));
            if (rule.price() != null) {
                why.add("The rule sets the price to " + company.money(rule.before(), currency));
            } else if (rule.discount() != null) {
                why.add("The rule takes " + company.number(rule.discount()) + "% off " + company.money(item.salesPrice()) + ", which gives " + company.money(rule.before()));
            } else {
                // Without figures, as whoever reads this may not be allowed to see the cost.
                why.add("The rule works from the cost of the item, which gives " + company.money(rule.before()));
            }
            one = rule.result();
            if (one.compareTo(rule.before()) != 0) why.add("That is lower than its category allows, so the lowest price allowed is used: " + company.money(one));
        }
        if (pack.quantity().compareTo(BigDecimal.ONE) == 0) return new Price(one, currency, rule == null ? null : rule.list(), why);
        var amount = one.multiply(pack.quantity()).setScale(Company.decimals(currency), RoundingMode.HALF_UP);
        why.add("This pack holds " + company.number(pack.quantity()) + ", which gives " + company.money(amount, currency));
        return new Price(amount, currency, rule == null ? null : rule.list(), why);
    }

    /**
     * What one of each item costs for somebody nobody knows, by the same rules as {@link #find}, for very many items at once.
     * An item without a price is left out.
     */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> forEveryone(java.util.Collection<UUID> items) {
        var company = companies.get();
        var today = company.today();
        int decimals = Company.decimals(company.currencyCode());
        var found = new java.util.HashMap<UUID, BigDecimal>();
        for (var r : db.fetch("""
                WITH RECURSIVE lists AS MATERIALIZED (
                    SELECT l.id, l.round_to, l.keep_margin, l.starts_on FROM catalogue.price_list l
                     WHERE l.archived_at IS NULL AND l.state = 'ACTIVE' AND l.everyone AND l.currency_code = ? AND coalesce(l.starts_on <= ?::date, true) AND coalesce(l.ends_on >= ?::date, true)),
                asked AS MATERIALIZED (SELECT i.id, i.variant_of_id, i.category_id, i.sales_price, i.cost FROM catalogue.item i WHERE i.id = ANY(?::uuid[])),
                up AS (SELECT DISTINCT a.category_id AS start, a.category_id AS id, 0 AS steps FROM asked a WHERE a.category_id IS NOT NULL AND EXISTS (SELECT 1 FROM lists)
                    UNION ALL SELECT up.start, c.parent_id, up.steps + 1 FROM catalogue.category c JOIN up ON c.id = up.id WHERE c.parent_id IS NOT NULL AND up.steps < 20)
                SELECT a.id, coalesce(best.price, a.sales_price) FROM asked a LEFT JOIN LATERAL (
                    SELECT catalogue.rule_price(r.price, r.discount, r.markup, a.sales_price, a.cost, l.round_to, ?::int, CASE WHEN l.keep_margin THEN catalogue.least_margin(a.category_id) END) AS price
                      FROM lists l JOIN catalogue.price_rule r ON r.parent_id = l.id LEFT JOIN up ON up.start = a.category_id AND up.id = r.category_id
                     WHERE (r.item_id IS NULL OR r.item_id IN (a.id, a.variant_of_id)) AND (r.category_id IS NULL OR up.id IS NOT NULL) AND r.min_quantity <= 1
                       AND (r.price IS NOT NULL OR r.discount IS NOT NULL AND a.sales_price IS NOT NULL OR r.markup IS NOT NULL AND a.cost IS NOT NULL)
                     ORDER BY CASE WHEN r.item_id = a.id THEN 0 WHEN r.item_id IS NOT NULL THEN 1 WHEN r.category_id IS NOT NULL THEN 2 ELSE 3 END, up.steps, r.min_quantity DESC, l.starts_on DESC NULLS LAST, l.id DESC, r.position LIMIT 1) best ON true
                """, company.currencyCode(), today, today, items.toArray(UUID[]::new), decimals)) {
            if (r.get(1) != null) found.put(r.get(0, UUID.class), r.get(1, BigDecimal.class));
        }
        return found;
    }
}
