package com.modulyard.marketing.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Scope;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Income that followed a campaign. One rule everywhere, which the company chooses: an invoice belongs to the campaign whose link or form this
 * customer used last or first, or it is shared between all of them. Only what happened some days before the invoice counts. Without accounting the won deals of CRM are used instead, never both.
 */
@Component
class Income {

    static final Map<String, String> WAYS = Map.of("LAST", "The last campaign counts.", "FIRST", "The first campaign counts.", "EVEN", "All campaigns share it evenly.", "NEWER", "All campaigns share it, and a week later counts double.");

    /** @param from "invoices" or "deals", or null when there is nothing to see */
    record All(String from, Map<UUID, BigDecimal> amounts, String way, int days) {
        String about() {
            return from == null ? "Income is shown to people who may see all invoices." : (from.equals("invoices") ? "Income is the invoices without tax" : "Income is the value of won deals")
                    + " of people, or the organisation they work at, who pressed a link or filled in a form of the campaign at most " + days + " days before. " + WAYS.get(way);
        }
    }

    private final DSLContext db;
    private final CrmLink link;
    private final Settings settings;
    private final Company.Current companies;

    Income(DSLContext db, CrmLink link, Settings settings, Company.Current companies) {
        this.db = db;
        this.link = link;
        this.settings = settings;
        this.companies = companies;
    }

    /** @param buyers how many of these people bought, or null when invoices cannot be seen */
    record Group(long people, long buyers, BigDecimal amount) {}
    record Compared(UUID campaign, String name, Group with, Group without) {}
    record Contribution(long people, BigDecimal billed, BigDecimal credited, BigDecimal cost, long linesWithoutCost) {
        BigDecimal net() { return billed.subtract(credited); }
        BigDecimal margin() { return cost == null || linesWithoutCost > 0 ? null : net().subtract(cost); }
    }
    record CampaignContribution(UUID campaign, String name, BigDecimal spend, Contribution sent, Contribution holdout) {}

    java.util.List<CampaignContribution> contributions() {
        if (!link.has("accounting.invoice") || Actor.current().scopeOf("accounting.invoice.view").filter(s -> s == Scope.ALL).isEmpty())
            return java.util.List.of();
        boolean costs = link.has("catalogue.item") && Actor.current().scopeOf("catalogue.cost.view").filter(s -> s == Scope.ALL).isPresent();
        var costQuery = costs ? """
                LEFT JOIN LATERAL (
                    SELECT coalesce(sum(l.quantity * coalesce(p.quantity, 1) * i.cost), 0) AS cost,
                           count(*) FILTER (WHERE i.cost IS NULL AND l.amount <> 0) AS missing
                      FROM accounting.invoice_line l LEFT JOIN catalogue.item i ON i.id = l.item_id
                      LEFT JOIN catalogue.item_pack p ON p.parent_id = i.id AND p.unit_id = l.unit_id
                     WHERE l.parent_id = n.id
                ) i ON true
                """ : "LEFT JOIN LATERAL (SELECT NULL::numeric AS cost, 0::bigint AS missing) i ON true";
        return db.fetch("""
                WITH audience AS (
                    SELECT c.id, c.name, c.cost AS spend, c.started_at, (c.started_at AT TIME ZONE ?)::date AS day,
                           s.contact_id, s.reason = 'CONTROL' AS control
                      FROM marketing.campaign c JOIN marketing.selection s ON s.campaign_id = c.id
                     WHERE c.control_share IS NOT NULL AND c.started_at IS NOT NULL AND c.archived_at IS NULL
                       AND (s.reason = 'CONTROL' OR EXISTS (SELECT 1 FROM marketing.message m
                           WHERE m.campaign_id = c.id AND m.contact_id = s.contact_id AND m.sent_at IS NOT NULL))
                ), invoices AS (
                    SELECT a.*, p.billed, p.credited, p.cost, p.missing FROM audience a
                    LEFT JOIN LATERAL (
                        SELECT coalesce(sum(n.net) FILTER (WHERE n.kind <> 'CREDIT'), 0) AS billed,
                               coalesce(sum(n.net) FILTER (WHERE n.kind = 'CREDIT'), 0) AS credited,
                               sum(CASE n.kind WHEN 'CREDIT' THEN -i.cost ELSE i.cost END) AS cost,
                               coalesce(sum(i.missing), 0) AS missing
                          FROM accounting.invoice n %s
                         WHERE n.contact_id = a.contact_id AND n.state IN ('OPEN', 'PAID') AND n.archived_at IS NULL
                           AND n.date BETWEEN a.day AND a.day + 30
                    ) p ON true
                )
                SELECT id, name, spend, count(*) FILTER (WHERE NOT control), count(*) FILTER (WHERE control),
                       coalesce(sum(billed) FILTER (WHERE NOT control), 0), coalesce(sum(billed) FILTER (WHERE control), 0),
                       coalesce(sum(credited) FILTER (WHERE NOT control), 0), coalesce(sum(credited) FILTER (WHERE control), 0),
                       coalesce(sum(cost) FILTER (WHERE NOT control), 0), coalesce(sum(cost) FILTER (WHERE control), 0),
                       coalesce(sum(missing) FILTER (WHERE NOT control), 0), coalesce(sum(missing) FILTER (WHERE control), 0)
                  FROM invoices GROUP BY id, name, spend, started_at ORDER BY started_at DESC, id LIMIT 500
                """.formatted(costQuery), companies.get().timeZone().getId()).map(r -> new CampaignContribution(
                r.get(0, UUID.class), r.get(1, String.class), r.get(2, BigDecimal.class),
                new Contribution(r.get(3, Long.class), r.get(5, BigDecimal.class), r.get(7, BigDecimal.class), costs ? r.get(9, BigDecimal.class) : null, r.get(11, Long.class)),
                new Contribution(r.get(4, Long.class), r.get(6, BigDecimal.class), r.get(8, BigDecimal.class), costs ? r.get(10, BigDecimal.class) : null, r.get(12, Long.class))));
    }

    /** People who got a campaign next to those who were kept apart: invoices in the 30 days after it began. Empty without the right to see all invoices. */
    java.util.List<Compared> compare() {
        if (!link.has("accounting.invoice") || Actor.current().scopeOf("accounting.invoice.view").filter(s -> s == Scope.ALL).isEmpty()) return java.util.List.of();
        return db.resultQuery("""
                WITH who AS (SELECT c.id, c.name, c.started_at, (c.started_at AT TIME ZONE ?)::date AS day, s.contact_id, s.reason = 'CONTROL' AS apart FROM marketing.campaign c JOIN marketing.selection s ON s.campaign_id = c.id
                       WHERE c.control_share IS NOT NULL AND c.started_at IS NOT NULL AND c.archived_at IS NULL AND (s.reason = 'CONTROL' OR EXISTS (SELECT 1 FROM marketing.message m WHERE m.campaign_id = c.id AND m.contact_id = s.contact_id AND m.sent_at IS NOT NULL))),
                 bought AS (SELECT w.*, (SELECT sum(CASE i.kind WHEN 'CREDIT' THEN -i.net ELSE i.net END) FROM accounting.invoice i WHERE i.contact_id = w.contact_id AND i.state <> 'DRAFT' AND i.archived_at IS NULL AND i.date BETWEEN w.day AND w.day + 30) AS amount FROM who w)
                SELECT id, name, count(*) FILTER (WHERE NOT apart), count(*) FILTER (WHERE NOT apart AND amount > 0), coalesce(sum(amount) FILTER (WHERE NOT apart), 0), count(*) FILTER (WHERE apart), count(*) FILTER (WHERE apart AND amount > 0), coalesce(sum(amount) FILTER (WHERE apart), 0)
                  FROM bought GROUP BY id, name, started_at ORDER BY started_at DESC, id LIMIT 500""", companies.get().timeZone().getId())
                .fetch(r -> new Compared(r.get(0, UUID.class), r.get(1, String.class), new Group(r.get(2, Long.class), r.get(3, Long.class), r.get(4, BigDecimal.class)), new Group(r.get(5, Long.class), r.get(6, Long.class), r.get(7, BigDecimal.class))));
    }

    All all() { return all(settings.get().credit()); }

    All all(String way) {
        int days = settings.get().creditDays();
        var kind = link.has("accounting.invoice") ? "accounting.invoice" : link.has("crm.deal") ? "crm.deal" : null;
        if (kind == null || Actor.current().scopeOf(kind + ".view").filter(s -> s == Scope.ALL).isEmpty()) return new All(null, Map.of(), way, days);
        boolean invoices = kind.equals("accounting.invoice");
        var paid = invoices ? "SELECT id, contact_id, date AS day, CASE kind WHEN 'CREDIT' THEN -net ELSE net END AS amount FROM accounting.invoice WHERE state <> 'DRAFT' AND archived_at IS NULL"
                : "SELECT id, contact_id, closed_on AS day, value AS amount FROM crm.deal WHERE state = 'WON' AND archived_at IS NULL AND value IS NOT NULL";
        var amounts = new HashMap<UUID, BigDecimal>();
        db.fetch("WITH paid AS (" + paid + ")," + """
                 touch AS (
                  SELECT campaign_id, contact_id, clicked_at AS at FROM marketing.message WHERE clicked_at IS NOT NULL
                  UNION ALL SELECT campaign_id, contact_id, created_at FROM marketing.entry WHERE campaign_id IS NOT NULL AND archived_at IS NULL),
                 who AS (SELECT t.campaign_id, (t.at AT TIME ZONE ?)::date AS day, t.at, t.contact_id AS customer FROM touch t
                  UNION ALL SELECT t.campaign_id, (t.at AT TIME ZONE ?)::date, t.at, c.organisation_id FROM touch t JOIN contacts.contact c ON c.id = t.contact_id WHERE c.organisation_id IS NOT NULL),
                 used AS (SELECT p.id, p.amount, w.campaign_id, p.day - max(w.day) AS ago, row_number() OVER (PARTITION BY p.id ORDER BY max(w.at) DESC, w.campaign_id) AS last, row_number() OVER (PARTITION BY p.id ORDER BY min(w.at), w.campaign_id) AS first
                            FROM paid p JOIN who w ON w.customer = p.contact_id AND w.day BETWEEN p.day - ?::int AND p.day GROUP BY p.id, p.amount, p.day, w.campaign_id),
                 weighed AS (SELECT id, amount, campaign_id, CASE ?::text WHEN 'LAST' THEN (last = 1)::int WHEN 'FIRST' THEN (first = 1)::int WHEN 'EVEN' THEN 1 ELSE power(0.5::numeric, ago / 7.0) END AS weight FROM used)
                SELECT campaign_id, round(sum(amount * weight / whole), ?::int) FROM (SELECT *, sum(weight) OVER (PARTITION BY id) AS whole FROM weighed) x GROUP BY 1 HAVING sum(weight) > 0""",
                companies.get().timeZone().getId(), companies.get().timeZone().getId(), days, way, Company.decimals(companies.get().currencyCode())).forEach(r -> amounts.put(r.get(0, UUID.class), r.get(1, BigDecimal.class)));
        return new All(invoices ? "invoices" : "deals", amounts, way, days);
    }
}
