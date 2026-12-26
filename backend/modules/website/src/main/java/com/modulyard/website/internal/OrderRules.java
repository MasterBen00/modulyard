package com.modulyard.website.internal;

import static com.modulyard.website.Website.ORDER_RULE;

import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Says which online orders a person should look at first. It never refuses an order: a rule can be wrong about an honest customer. */
@Configuration
class OrderRules {

    private final DSLContext db;

    OrderRules(DSLContext db) { this.db = db; }

    @Bean
    RecordType websiteOrderRule() {
        return RecordType.forSetUp(ORDER_RULE, "Order to check", "Orders to check", "website.order_rule", "name", Field.text("name", "Name").asRequired().searchable(),
                Field.choice("kind", "When", "TOTAL", "The total is at least an amount", "FIRST", "It is the first order and at least an amount", "MANY", "There are many orders in 24 hours from one email or phone", "CANCELLED", "The person did not pay or cancelled before", "EMAIL", "The email address ends with").asRequired(),
                Field.of("amount", "Amount", Kind.MONEY), Field.of("count", "How many", Kind.WHOLE_NUMBER), Field.text("ending", "Ending, such as @mail.example"), Field.of("active", "In use", Kind.YES_NO).startingWith("true")).beforeSave(OrderRules::check);
    }

    private static void check(Draft d) {
        var kind = d.text("kind");
        if (kind == null) return;
        if (d.number("amount") != null && d.number("amount").signum() < 0) d.problem("amount", "This cannot be below zero.");
        if (kind.equals("TOTAL") && d.number("amount") == null) d.problem("amount", "Enter an amount.");
        if (List.of("MANY", "CANCELLED").contains(kind) && !(d.get("count") instanceof Integer n && n >= 1 && n <= 100)) d.problem("count", "Enter 1 to 100.");
        if (kind.equals("EMAIL") && d.text("ending") == null) d.problem("ending", "Enter the end of the address.");
        // What does not belong to this kind would only confuse later.
        if (!List.of("TOTAL", "FIRST").contains(kind)) d.set("amount", null);
        if (!List.of("MANY", "CANCELLED").contains(kind)) d.set("count", null);
        if (!kind.equals("EMAIL")) d.set("ending", null);
    }

    /** @return why somebody should look at it, or null. Ask before the order is written down. */
    String why(String email, String phone, BigDecimal total) {
        var found = new ArrayList<String>();
        var digits = phone == null ? "" : phone.replaceAll("\\D", "");
        for (var r : db.fetch("SELECT kind, amount, count, ending, name FROM website.order_rule WHERE active AND archived_at IS NULL ORDER BY id")) {
            var least = r.get(1, BigDecimal.class);
            int count = r.get(2) == null ? 0 : r.get(2, Integer.class);
            boolean fits = switch (r.get(0, String.class)) {
                case "TOTAL" -> total.compareTo(least) >= 0;
                case "FIRST" -> (least == null || total.compareTo(least) >= 0) && orders(email, digits, "state <> 'EXPIRED'") == 0;
                // This order is one of them.
                case "MANY" -> orders(email, digits, "created_at > now() - interval '24 hours'") + 1 >= count;
                case "CANCELLED" -> orders(email, digits, "state IN ('EXPIRED', 'CANCELLED')") >= count;
                default -> email.toLowerCase(java.util.Locale.ROOT).endsWith(r.get(3, String.class).toLowerCase(java.util.Locale.ROOT));
            };
            if (fits) found.add(r.get(4, String.class));
        }
        return found.isEmpty() ? null : String.join("\n", found);
    }

    private int orders(String email, String digits, String which) {
        return db.fetchSingle("SELECT count(*)::integer FROM website.store_order WHERE (lower(email) = lower(?) OR length(?) >= 7 AND regexp_replace(coalesce(phone, ''), '\\D', '', 'g') = ?) AND " + which, email, digits, digits).get(0, Integer.class);
    }
}
