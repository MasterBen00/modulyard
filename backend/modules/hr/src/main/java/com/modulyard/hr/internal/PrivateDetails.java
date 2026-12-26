package com.modulyard.hr.internal;

import static com.modulyard.hr.Hr.*;

import com.modulyard.hr.internal.People.Person;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.History;
import com.modulyard.platform.Problem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * Salaries, bank, identity and personal details. They are not fields of a record, so lists, search, exports, history and the general
 * API cannot show them. They are encrypted in the database, and each look at one is written down for good.
 */
@Component
class PrivateDetails {

    static final String LOG = "hr.private_log.view";
    private static final String SALARY = "SALARY";
    private static final Map<String, List<String>> FIELDS = Map.of(
            "PERSONAL", List.of("birthDate", "phone", "email", "address", "bloodGroup", "emergencyName", "emergencyRelation", "emergencyPhone"),
            "IDENTITY", List.of("nationalId", "passport", "taxNumber", "other"),
            "BANK", List.of("bank", "branch", "accountName", "accountNumber", "routingNumber", "wallet", "walletNumber"));

    record Wage(BigDecimal amount, String currency) {}
    record Look(String kind, String person, String reason, OffsetDateTime at) {}

    private final DSLContext db;
    private final Vault vault;
    private final History history;
    private final Company.Current companies;

    PrivateDetails(DSLContext db, Vault vault, History history, Company.Current companies) {
        this.db = db;
        this.vault = vault;
        this.history = history;
        this.companies = companies;
    }

    private static String permission(String kind, String what) {
        if (!FIELDS.containsKey(kind)) throw Problem.notFound();
        return "hr." + kind.toLowerCase(java.util.Locale.ROOT) + "." + what;
    }

    private void log(UUID employee, String kind, String reason) {
        if (reason == null || reason.isBlank()) throw Problem.invalid("Say why these details are needed.");
        db.execute("INSERT INTO hr.private_view (company_id, employee_id, kind, user_id, reason) VALUES (?::uuid, ?::uuid, ?, ?::uuid, ?)", Actor.current().requireCompany(), employee, kind, Actor.current().userId(), reason.length() > 200 ? reason.substring(0, 200) : reason);
    }

    /** Checks the permission, then logs, then opens. */
    Map<String, String> see(UUID employee, String kind, String reason) {
        Actor.current().require(permission(kind, "view"));
        return open(employee, kind, reason);
    }

    /** Everybody may see their own. */
    Map<String, String> own(Person me, String kind) {
        permission(kind, "view");
        if (me.userId() == null || !me.userId().equals(Actor.current().userId())) throw Problem.notFound();
        return open(me.id(), kind, "Their own page");
    }

    private Map<String, String> open(UUID employee, String kind, String reason) {
        log(employee, kind, reason);
        var row = db.fetchOne("SELECT sealed FROM hr.private_detail WHERE employee_id = ?::uuid AND kind = ?", employee, kind);
        return row == null ? Map.of() : vault.open(kind, employee, row.get(0, byte[].class));
    }

    /** @param own the person changes their own address, phone and emergency contact; bank and identity go through HR */
    void save(UUID employee, String kind, Map<String, String> values, boolean own) {
        if (!own || !kind.equals("PERSONAL")) {
            Actor.current().require(permission(kind, "view"));
            Actor.current().require(permission(kind, "edit"));
        }
        var clean = new LinkedHashMap<String, String>();
        var problems = new LinkedHashMap<String, String>();
        values.forEach((name, value) -> {
            if (!FIELDS.get(kind).contains(name)) problems.put(name, "This field does not exist.");
            else if (value != null && value.length() > 300) problems.put(name, "Use at most 300 characters.");
            else if (value != null && !value.isBlank()) clean.put(name, value.strip());
        });
        if (clean.containsKey("birthDate")) {
            try {
                if (LocalDate.parse(clean.get("birthDate")).isAfter(companies.get().today())) problems.put("birthDate", "This date is in the future.");
            } catch (java.time.DateTimeException e) {
                problems.put("birthDate", "Enter a date.");
            }
        }
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);
        db.execute("INSERT INTO hr.private_detail (company_id, employee_id, kind, sealed) VALUES (?::uuid, ?::uuid, ?, ?) ON CONFLICT (company_id, employee_id, kind) DO UPDATE SET sealed = excluded.sealed, changed_at = now()",
                Actor.current().requireCompany(), employee, kind, vault.seal(kind, employee, clean));
        // Says that they changed, never what they were.
        history.add(EMPLOYEE, employee, kind.toLowerCase(java.util.Locale.ROOT) + " details changed");
    }

    // ---- wages

    /** @return null when nobody filled it in */
    Wage wage(UUID contract, String reason) {
        Actor.current().require(SEE_SALARY);
        log(employee(contract), SALARY, reason);
        return openWage(contract);
    }

    /** Several contracts of one person at once, with one line in the log. */
    Map<UUID, Wage> wages(UUID employee, List<UUID> contracts, String reason, boolean own) {
        if (!own) Actor.current().require(SEE_SALARY);
        log(employee, SALARY, reason);
        var all = new java.util.HashMap<UUID, Wage>();
        for (var id : contracts) if (employee(id).equals(employee)) all.put(id, openWage(id));
        return all;
    }

    /** A plan shows many people at once, again and again. The log keeps one line a day for each of them. */
    void looked(List<UUID> employees, String reason) {
        Actor.current().require(SEE_SALARY);
        db.execute("INSERT INTO hr.private_view (company_id, employee_id, kind, user_id, reason) SELECT platform.current_company(), e, ?, ?::uuid, left(?, 200) FROM unnest(?::uuid[]) e WHERE NOT EXISTS (SELECT 1 FROM hr.private_view v WHERE v.employee_id = e AND v.kind = ? AND v.user_id = ?::uuid AND v.reason = left(?, 200) AND v.at > now() - interval '1 day')",
                SALARY, Actor.current().userId(), reason, (Object) employees.toArray(UUID[]::new), SALARY, Actor.current().userId(), reason);
    }

    private UUID employee(UUID contract) {
        var row = db.fetchOne("SELECT employee_id FROM hr.contract WHERE id = ?::uuid", contract);
        if (row == null) throw Problem.notFound();
        return row.get(0, UUID.class);
    }

    private Wage openWage(UUID contract) {
        var row = db.fetchOne("SELECT sealed FROM hr.wage WHERE contract_id = ?::uuid", contract);
        if (row == null) return null;
        var values = vault.open("WAGE", contract, row.get(0, byte[].class));
        return new Wage(new BigDecimal(values.get("amount")), values.get("currency"));
    }

    void setWage(UUID contract, BigDecimal amount) {
        Actor.current().require(SEE_SALARY);
        Actor.current().require("hr.salary.edit");
        if (amount == null || amount.signum() <= 0 || amount.precision() - amount.scale() > 12 || amount.stripTrailingZeros().scale() > 4) throw Problem.invalidField("amount", "Enter the wage as a number above 0.");
        employee(contract);
        var currency = companies.get().currencyCode();
        db.execute("INSERT INTO hr.wage (company_id, contract_id, sealed) VALUES (?::uuid, ?::uuid, ?) ON CONFLICT (company_id, contract_id) DO UPDATE SET sealed = excluded.sealed, changed_at = now()",
                Actor.current().requireCompany(), contract, vault.seal("WAGE", contract, Map.of("amount", amount.toPlainString(), "currency", currency)));
        history.add(CONTRACT, contract, "wage changed");
    }

    // ---- who looked

    List<Look> looks(UUID employee) {
        return db.resultQuery("SELECT v.kind, u.name, v.reason, v.at FROM hr.private_view v LEFT JOIN platform.app_user u ON u.id = v.user_id WHERE v.employee_id = ?::uuid ORDER BY v.id DESC LIMIT 100", employee)
                .fetch(r -> new Look(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, OffsetDateTime.class)));
    }
}
