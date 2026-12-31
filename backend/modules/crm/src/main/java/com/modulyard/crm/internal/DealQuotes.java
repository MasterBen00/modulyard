package com.modulyard.crm.internal;

import static com.modulyard.crm.Crm.DEAL;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.RecordChanged;
import com.modulyard.platform.records.RecordType;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** From a deal to a quote and back, when Sales is there too. It goes through the general records, so this module does not need Sales. */
@Component
class DealQuotes {

    private static final String QUOTE = "sales.quote", ORDER = "sales.order";

    /** @param order the order the quote became, or null */
    record Quote(UUID id, String number, String title, String state, BigDecimal total, UUID order, String orderNumber) {}
    /** @param here whether this company uses Sales and the person may see quotes */
    record View(boolean here, boolean mayMake, List<Quote> quotes) {}

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final ObjectProvider<RecordType> types;
    private final Access access;
    private final Deals deals;

    DealQuotes(DSLContext db, ObjectProvider<Records> records, ObjectProvider<RecordType> types, Access access, Deals deals) {
        this.db = db;
        this.records = records;
        this.types = types;
        this.access = access;
        this.deals = deals;
    }

    private boolean here() {
        return types.stream().anyMatch(t -> t.key().equals(QUOTE)) && db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'sales' = ANY(modules_off) LIMIT 1") != null;
    }

    View view(UUID id) {
        var all = records.getObject();
        var deal = all.get(DEAL, id);
        if (!here() || !Actor.current().can(QUOTE + ".view")) return new View(false, false, List.of());
        var ids = db.fetch("SELECT quote_id FROM crm.deal_quote WHERE deal_id = ?::uuid", id).getValues(0, UUID.class);
        // Quotes that this person may not see are left out here as in the list of quotes.
        var quotes = ids.isEmpty() ? List.<Quote>of() : all.find(QUOTE, Records.Query.all().where("id", "one_of", ids)).rows().stream().map(q -> {
            var order = Actor.current().can(ORDER + ".view") && q.is("state", "ACCEPTED") ? all.find(ORDER, Records.Query.all().where("quoteId", "is", q.id())).rows().stream().findFirst().orElse(null) : null;
            return new Quote(q.id(), q.text("number"), q.text("title"), q.text("state"), q.number("total"), order == null ? null : order.id(), order == null ? null : order.text("number"));
        }).toList();
        return new View(true, deal.is("state", "OPEN") && !deal.archived() && Actor.current().can(QUOTE + ".create") && all.reaches(DEAL, id, ".edit"), quotes);
    }

    /** A draft with the customer and one line for what the deal is about, so nothing is typed twice. */
    UUID make(UUID id) {
        if (!here()) throw Problem.notFound();
        Actor.current().require(QUOTE + ".create");
        var all = records.getObject();
        var deal = all.lock(DEAL, id);
        access.edit(DEAL, deal);
        if (!deal.is("state", "OPEN")) throw Problem.conflict("This deal is closed. Open it again to make a quote.");
        var values = new HashMap<String, Object>(Map.of("contactId", deal.link("contactId"), "title", deal.text("name"),
                "lines", List.of(Map.of("description", deal.text("name"), "quantity", 1, "price", deal.number("value") == null ? BigDecimal.ZERO : deal.number("value")))));
        if (deal.get("ownerId") != null) values.put("ownerId", deal.get("ownerId"));
        var quote = all.make(QUOTE, values);
        db.execute("INSERT INTO crm.deal_quote (company_id, deal_id, quote_id) VALUES (?::uuid, ?::uuid, ?::uuid)", Actor.current().requireCompany(), id, quote);
        return quote;
    }

    /** The customer said yes, here or on their own page: the deal takes the value of the quote and is won. */
    @EventListener
    void changed(RecordChanged change) {
        if (!change.type().equals(QUOTE) || !change.action().startsWith("accepted")) return;
        var row = db.fetchOne("SELECT deal_id FROM crm.deal_quote WHERE quote_id = ?::uuid", change.id());
        if (row == null || db.fetchOne("SELECT 1 FROM platform.company WHERE id = platform.current_company() AND NOT 'crm' = ANY(modules_off) LIMIT 1") == null) return;
        Actor.withModuleRights(() -> {
            Rec quote = records.getObject().get(QUOTE, change.id());
            if (quote.is("state", "ACCEPTED")) deals.accepted(row.get(0, UUID.class), quote.text("number"), quote.number("net"));
            return null;
        });
    }
}
