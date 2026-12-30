package com.modulyard.storerooms.internal;

import static com.modulyard.storerooms.Storerooms.CONTRACT;

import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import com.modulyard.storerooms.internal.StorageContracts.Contract;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Reminder, no access, last warning. The steps after that differ in every country, so a person takes them and writes down the proof. */
@Component
class LatePayers {

    record Step(String step, LocalDate on, String proof, String invoice) {}
    record Late(UUID contract, String number, String customer, String phone, String invoice, LocalDate due, int days, BigDecimal open, String step) {}

    static final List<String> STEPS = List.of("REMINDER", "BLOCK", "WARNING", "LIEN", "CLEAR");
    /** Of a contract that is called c. Paying what was blocked opens the gate again, without anybody doing something. */
    static final String BLOCKED = "EXISTS (SELECT 1 FROM storerooms.debt_step x JOIN accounting.invoice i ON i.id = x.invoice_id WHERE x.contract_id = c.id AND x.step = 'BLOCK' AND i.state = 'OPEN' AND i.balance > 0 AND i.archived_at IS NULL)";
    private static final String BILLS = """
            SELECT i.id, i.number, i.due_on, i.balance, bool_and(l.charge_key LIKE 'late:%') FROM accounting.invoice i JOIN accounting.running_charge l ON l.invoice_id = i.id JOIN accounting.running_bill b ON b.id = l.bill_id
             WHERE b.record_type = 'storerooms.contract' AND b.record_id = ?::uuid AND i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.balance > 0 AND i.archived_at IS NULL AND i.due_on < ?::date
             GROUP BY i.id ORDER BY i.due_on, i.id""";

    private final DSLContext db;
    private final StorageContracts contracts;
    private final StorageMoney money;
    private final Company.Current companies;
    private final History history;

    LatePayers(DSLContext db, StorageContracts contracts, StorageMoney money, Company.Current companies, History history) {
        this.db = db;
        this.contracts = contracts;
        this.money = money;
        this.companies = companies;
        this.history = history;
    }

    boolean blocked(UUID contract) { return db.fetchSingle("SELECT " + BLOCKED + " FROM storerooms.contract c WHERE c.id = ?::uuid", contract).get(0, Boolean.class); }

    void daily() {
        var today = contracts.today();
        for (var id : db.fetch("""
                SELECT DISTINCT b.record_id FROM accounting.running_bill b JOIN accounting.running_charge l ON l.bill_id = b.id JOIN accounting.invoice i ON i.id = l.invoice_id JOIN storerooms.contract c ON c.id = b.record_id
                 WHERE b.record_type = 'storerooms.contract' AND c.state = 'ACTIVE' AND i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.balance > 0 AND i.archived_at IS NULL AND i.due_on < ?::date ORDER BY 1""", today).getValues(0, UUID.class)) one(contracts.get(id, true), today);
    }

    private void one(Contract c, LocalDate today) {
        var house = contracts.house(c.house());
        boolean fees = false;
        for (var i : db.fetch(BILLS, c.id(), today)) {
            var invoice = i.get(0, UUID.class);
            int days = (int) ChronoUnit.DAYS.between(i.get(2, LocalDate.class), today);
            var fee = house.get("late_fee", BigDecimal.class);
            if (fee.signum() > 0 && days >= house.get("late_days", Integer.class) && !i.get(4, Boolean.class)) {
                money.charge(c, "late:" + invoice, "Late fee for " + i.get(1), fee, null);
                fees = true;
            }
            var amount = companies.get().money(i.get(3, BigDecimal.class));
            for (var step : List.of("REMINDER", "BLOCK", "WARNING")) {
                if (days < house.get(step.toLowerCase(java.util.Locale.ROOT) + "_days", Integer.class) || !note(c, invoice, step, today, null)) continue;
                history.add(CONTRACT, c.id(), switch (step) { case "REMINDER" -> "reminded of a late bill"; case "BLOCK" -> "access blocked"; default -> "last warning sent"; });
                contracts.mail(c.email(), switch (step) { case "REMINDER" -> "Your storage bill is late"; case "BLOCK" -> "Your storage access is blocked"; default -> "Last warning about your storage"; },
                        "Bill " + i.get(1) + " of " + c.number() + " was due on " + companies.get().date(i.get(2, LocalDate.class)) + ". " + amount + " is still open.\n\n"
                                + switch (step) { case "REMINDER" -> "Please pay it soon."; case "BLOCK" -> "Your access codes do not work until it is paid. They work again as soon as we have the money."; default -> "Please pay now or call us. After this we may have to clear the room, as the law here allows."; }
                                + "\n\n" + contracts.renterPage(c));
            }
        }
        if (fees) money.bill(c.id());
    }

    private boolean note(Contract c, UUID invoice, String step, LocalDate on, String proof) {
        return db.execute("INSERT INTO storerooms.debt_step (company_id, contract_id, invoice_id, step, on_date, proof) VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?::date, ?) ON CONFLICT DO NOTHING", contracts.company(), c.id(), invoice, step, on, proof) == 1;
    }

    /** LIEN: the goods are kept as security. CLEAR: the room may be emptied. Each needs the step before it, on the same bill, and a proof that the customer was told. */
    void act(Contract c, String step, LocalDate on, String proof) {
        contracts.active(c);
        if (!List.of("LIEN", "CLEAR").contains(step == null ? "" : step)) throw Problem.invalidField("step", "Choose a step.");
        var words = StorageContracts.required(proof, "proof", 2000);
        if (on == null || on.isAfter(contracts.today())) throw Problem.invalidField("on", "Choose the day on which the customer was told.");
        var before = STEPS.get(STEPS.indexOf(step) - 1);
        var row = db.fetchOne("SELECT x.invoice_id, x.on_date FROM storerooms.debt_step x JOIN accounting.invoice i ON i.id = x.invoice_id WHERE x.contract_id = ?::uuid AND x.step = ? AND i.state = 'OPEN' AND i.balance > 0 ORDER BY x.on_date, x.id LIMIT 1", c.id(), before);
        if (row == null) throw Problem.conflict(step.equals("LIEN") ? "The last warning about an open bill has to come first." : "Write down first that the goods are kept as security.");
        if (on.isBefore(row.get(1, LocalDate.class))) throw Problem.invalidField("on", "This is before the step that comes first.");
        if (!note(c, row.get(0, UUID.class), step, on, words)) throw Problem.conflict("This step was written down already.");
        history.add(CONTRACT, c.id(), step.equals("LIEN") ? "goods kept as security" : "room may be cleared");
        if (step.equals("CLEAR")) contracts.clear(c);
    }

    List<Step> steps(UUID contract) {
        return db.fetch("SELECT x.step, x.on_date, x.proof, i.number FROM storerooms.debt_step x JOIN accounting.invoice i ON i.id = x.invoice_id WHERE x.contract_id = ?::uuid ORDER BY x.on_date DESC, x.id DESC LIMIT 100", contract)
                .map(r -> new Step(r.get(0, String.class), r.get(1, LocalDate.class), r.get(2, String.class), r.get(3, String.class)));
    }

    List<Late> list(String limit, List<Object> values) {
        var today = contracts.today();
        var all = new java.util.ArrayList<Object>(List.of(today, today));
        all.addAll(values);
        return db.fetch("""
                SELECT DISTINCT ON (t.id) t.id, t.name, k.name, k.phone, i.number, i.due_on, (?::date - i.due_on)::int,
                       (SELECT sum(o.balance) FROM accounting.invoice o WHERE o.state = 'OPEN' AND o.kind <> 'CREDIT' AND o.archived_at IS NULL AND o.id IN (SELECT m.invoice_id FROM accounting.running_charge m WHERE m.bill_id = b.id)),
                       (SELECT x.step FROM storerooms.debt_step x WHERE x.contract_id = t.id AND x.invoice_id = i.id ORDER BY array_position(ARRAY['REMINDER','BLOCK','WARNING','LIEN','CLEAR'], x.step) DESC LIMIT 1)
                  FROM storerooms.contract t JOIN contacts.contact k ON k.id = t.contact_id JOIN accounting.running_bill b ON b.record_type = 'storerooms.contract' AND b.record_id = t.id
                  JOIN accounting.running_charge l ON l.bill_id = b.id JOIN accounting.invoice i ON i.id = l.invoice_id
                 WHERE i.state = 'OPEN' AND i.kind <> 'CREDIT' AND i.balance > 0 AND i.archived_at IS NULL AND i.due_on < ?::date""" + limit + " ORDER BY t.id, i.due_on", all.toArray())
                .map(r -> new Late(r.get(0, UUID.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, String.class), r.get(5, LocalDate.class), r.get(6, Integer.class), r.get(7, BigDecimal.class), r.get(8, String.class)))
                .stream().sorted(java.util.Comparator.comparingInt(Late::days).reversed()).toList();
    }
}
