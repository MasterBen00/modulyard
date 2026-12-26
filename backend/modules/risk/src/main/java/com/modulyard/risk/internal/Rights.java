package com.modulyard.risk.internal;

import static com.modulyard.platform.reports.Report.sheet;
import static com.modulyard.platform.reports.Report.text;

import com.modulyard.platform.reports.Report;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Shows who can do two things that should be done by two people. */
@Configuration
class Rights {

    /** @param danger what one person could do with both */
    record Pair(String one, String oneTitle, String other, String otherTitle, String danger) {}

    /** Names of rights in any module. A pair whose module is not in the app finds nobody. */
    static final List<Pair> PAIRS = List.of(
            new Pair("contacts.contact.edit", "change suppliers", "accounting.payment_run.approve", "approve payments", "Pay a supplier who does not exist."),
            new Pair("purchasing.order.place", "place orders", "accounting.bill.post", "post bills", "Order something and let the company pay for it."),
            new Pair("accounting.bill.post", "post bills", "accounting.supplier_payment.post", "pay suppliers", "Make up a bill and pay it."),
            new Pair("accounting.payment_run.create", "prepare payments", "accounting.payment_run.approve", "approve payments", "Pay without a second look."),
            new Pair("accounting.invoice.post", "post invoices and credit notes", "accounting.receipt.post", "record money from customers", "Keep a payment and take the invoice back."),
            new Pair("accounting.entry.post", "post to the books", "accounting.bank.match", "match the bank", "Hide a difference with the bank."),
            new Pair("inventory.adjustment.post", "correct stock", "inventory.stock_count.approve", "approve stock counts", "Hide goods that are gone."),
            new Pair("hr.employee.create", "add employees", "payroll.run.approve", "approve payroll", "Pay somebody who does not work here."),
            new Pair("hr.bank.edit", "change bank details of employees", "payroll.run.pay", "pay wages", "Send wages to another account."),
            new Pair("sales.order.confirm", "confirm orders", "sales.commission.approve", "approve commission", "Approve commission on their own sales."),
            new Pair("pos.sell", "sell at a till", "pos.cash_move.edit", "correct cash of a till", "Hide cash that is gone."));

    @Bean
    Report riskRights(DSLContext db) {
        return new Report("risk.rights", "Rights that should not be together", "People who can do two things that two people should do. One person with both can make a mistake, or worse, that nobody sees. Owners can do everything and are named at the end.",
                RiskTypes.REPORTS, List.of(), a -> {
            var sheet = sheet(text("Person"), text("Can do this"), text("From role"), text("And this"), text("From role"), text("What could go wrong"));
            var off = Set.copyOf(List.of(db.fetchSingle("SELECT modules_off FROM platform.company WHERE id = platform.current_company()").get(0, String[].class)));
            var people = new HashSet<UUID>();
            for (var p : PAIRS) {
                if (off.contains(module(p.one())) || off.contains(module(p.other()))) continue;
                for (var r : db.fetch("""
                        SELECT u.id, u.name, string_agg(DISTINCT r.name, ', ') FILTER (WHERE x.permission = ?), string_agg(DISTINCT r.name, ', ') FILTER (WHERE x.permission = ?)
                          FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id JOIN platform.membership_role k ON k.membership_id = m.id JOIN platform.role r ON r.id = k.role_id JOIN platform.role_permission x ON x.role_id = r.id
                         WHERE m.company_id = platform.current_company() AND m.active AND x.permission IN (?, ?) AND NOT EXISTS (SELECT 1 FROM platform.membership_role o JOIN platform.role w ON w.id = o.role_id WHERE o.membership_id = m.id AND w.owner)
                         GROUP BY u.id, u.name HAVING count(DISTINCT x.permission) = 2 ORDER BY u.name, u.id""", p.one(), p.other(), p.one(), p.other())) {
                    sheet.row(0, null, r.get(1), p.oneTitle(), r.get(2), p.otherTitle(), r.get(3), p.danger());
                    people.add(r.get(0, UUID.class));
                }
            }
            var owners = new TreeSet<>(db.fetch("SELECT u.name FROM platform.membership m JOIN platform.app_user u ON u.id = m.user_id JOIN platform.membership_role k ON k.membership_id = m.id JOIN platform.role r ON r.id = k.role_id WHERE m.company_id = platform.current_company() AND m.active AND r.owner")
                    .getValues(0, String.class));
            return sheet.note((people.isEmpty() ? "Nobody has two such rights. " : people.size() + (people.size() == 1 ? " person has" : " people have") + " such rights. Change a role, or let somebody else look at their work. ") + "Owners: " + String.join(", ", owners) + ".").done();
        });
    }

    private static String module(String permission) { return permission.substring(0, permission.indexOf('.')); }
}
