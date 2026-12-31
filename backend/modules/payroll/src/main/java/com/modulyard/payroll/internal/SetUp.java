package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import static com.modulyard.payroll.Payroll.*;

import com.modulyard.hr.Hr;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Draft;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Checks everything that pay is worked out from, before it is saved. */
@Component
class SetUp {

    private final DSLContext db;
    private final ObjectProvider<Records> records;
    private final Rules rules;
    private final Posting posting;
    private final Company.Current companies;

    SetUp(DSLContext db, ObjectProvider<Records> records, Rules rules, Posting posting, Company.Current companies) {
        this.db = db;
        this.records = records;
        this.rules = rules;
        this.posting = posting;
        this.companies = companies;
    }

    private Rec get(String type, UUID id) { return Actor.withModuleRights(() -> records.getObject().get(type, id)); }
    private int decimals() { return Company.decimals(companies.get().currencyCode()); }
    private static String small(Object text) { return text == null ? null : String.valueOf(text).strip().toLowerCase(Locale.ROOT); }

    // ---- structures

    static List<Structure.Line> lines(List<Map<String, Object>> lines) {
        return lines.stream().map(l -> new Structure.Line(small(l.get("code")), (String) l.get("title"), (String) l.get("kind"), (String) l.get("how"), (BigDecimal) l.get("amount"), small(l.get("base")), (String) l.get("formula"),
                Boolean.TRUE.equals(l.get("whole")), Boolean.TRUE.equals(l.get("taxable")), (UUID) l.get("accountId"))).toList();
    }

    void structure(Draft draft) {
        var lines = draft.lines("lines");
        if (lines.isEmpty()) draft.problem("lines", "Add at least one line.");
        if (lines.size() > 100) draft.problem("lines", "Use at most 100 lines.");
        for (var line : lines) {
            line.put("code", small(line.get("code")));
            line.put("base", "PERCENT".equals(line.get("how")) ? small(line.get("base")) : null);
            if (!"FORMULA".equals(line.get("how"))) line.put("formula", null);
            else line.put("amount", null);
            if (!"FIXED".equals(line.get("how"))) line.put("whole", false);
            // Only what a person earns, or what lowers it, is taxed.
            if ("STEP".equals(line.get("kind")) || "EMPLOYER".equals(line.get("kind"))) line.put("taxable", false);
            if ("STEP".equals(line.get("kind"))) line.put("accountId", null);
        }
        if (lines.stream().anyMatch(l -> l.get("kind") == null || l.get("how") == null)) return;
        Structure.problems(lines(lines), rules.ownNames().keySet()).forEach((place, text) -> draft.problem("lines." + place, text));
        for (int i = 0; i < lines.size(); i++) posting.checkAccount((UUID) lines.get(i).get("accountId"), "lines." + i + ".accountId", draft);
    }

    /** The page of a structure asks this outside a transaction, where the database shows no company's rows. */
    @Transactional(readOnly = true)
    Optional<String> structureLocked(Rec structure) {
        return db.fetchOne("SELECT 1 FROM payroll.structure WHERE id = ?::uuid AND used_in_id IS NOT NULL LIMIT 1", structure.id()) == null ? Optional.empty()
                : Optional.of("An approved pay run used this structure, so it stays as it is. Copy it, change the copy, and put that in use from a date.");
    }

    void structureGone(Rec structure) {
        if (db.fetchOne("SELECT 1 FROM payroll.structure_use WHERE structure_id = ?::uuid AND archived_at IS NULL LIMIT 1", structure.id()) != null) throw Problem.conflict("This structure is in use. End its use first.");
    }

    UUID copy(Rec structure) {
        var name = structure.text("name") + " (copy)";
        var values = new java.util.HashMap<String, Object>(Map.of("name", name.length() > 200 ? name.substring(0, 200) : name, "lines", structure.lines("lines").stream().map(l -> {
            var line = new java.util.HashMap<>(l);
            line.keySet().removeIf(k -> k.equals("id") || k.endsWith("Label"));
            return (Map<String, Object>) line;
        }).toList()));
        if (structure.get("note") != null) values.put("note", structure.get("note"));
        return records.getObject().create(STRUCTURE, values);
    }

    void use(Draft draft) {
        between(draft);
        var narrow = List.of("employeeId", "departmentId", "branchId").stream().filter(f -> draft.get(f) != null).toList();
        if (narrow.size() > 1) draft.problem(narrow.get(1), "Choose only one: a person, a department or a branch.");
        if (draft.get("structureId") == null) return;
        var structure = get(STRUCTURE, draft.link("structureId"));
        if (structure.archived()) draft.problem("structureId", "This structure is archived.");
        var where = narrow.isEmpty() ? "everybody" : switch (narrow.getFirst()) { case "employeeId" -> get(Hr.EMPLOYEE, draft.link("employeeId")).text("name"); case "departmentId" -> get("organisation.department", draft.link("departmentId")).text("name"); default -> get("organisation.branch", draft.link("branchId")).text("name"); };
        draft.set("name", structure.text("name") + ", " + where);
        if (draft.get("startsOn") != null && db.fetchOne("""
                SELECT 1 FROM payroll.structure_use WHERE archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_on = ?::date AND employee_id IS NOT DISTINCT FROM ?::uuid AND department_id IS NOT DISTINCT FROM ?::uuid AND branch_id IS NOT DISTINCT FROM ?::uuid LIMIT 1""",
                draft.isNew() ? null : draft.before().id(), draft.get("startsOn"), draft.get("employeeId"), draft.get("departmentId"), draft.get("branchId")) != null) draft.problem("startsOn", "Another structure already starts on this day for the same people.");
    }

    private static void between(Draft draft) {
        if (draft.get("startsOn") != null && draft.get("endsOn") != null && draft.date("endsOn").isBefore(draft.date("startsOn"))) draft.problem("endsOn", "This is before the first day.");
    }

    // ---- names for formulas

    private boolean badName(Draft draft, String field) {
        var code = draft.text(field);
        if (!code.matches("[a-z][a-z0-9_]{0,39}")) draft.problem(field, "Use small letters, digits and _, and start with a letter, such as sales_visits.");
        else if (Formula.TAKEN.contains(code) || Structure.NAMES.containsKey(code)) draft.problem(field, "This name already means something else. Choose another.");
        else return false;
        return true;
    }

    private boolean line(String code) { return db.fetchOne("SELECT 1 FROM payroll.structure_line l JOIN payroll.structure s ON s.id = l.parent_id WHERE l.code = ? LIMIT 1", code) != null; }

    void rate(Draft draft) {
        draft.set("code", small(draft.get("code")));
        if (draft.get("code") == null || badName(draft, "code")) return;
        var code = draft.text("code");
        if (line(code) || db.fetchOne("SELECT 1 FROM payroll.input_kind WHERE code = ? LIMIT 1", code) != null) draft.problem("code", "A line or a quantity already has this name.");
        if (db.fetchOne("SELECT 1 FROM payroll.rate WHERE code = ? AND starts_on = ?::date AND archived_at IS NULL AND id IS DISTINCT FROM ?::uuid LIMIT 1", code, draft.get("startsOn"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("startsOn", "This rate already has a value from that day.");
        if (!draft.isNew() && !code.equals(draft.before().text("code"))) last(draft.before()).ifPresent(reason -> draft.problem("code", reason));
    }

    void rateGone(Rec rate) { last(rate).ifPresent(reason -> { throw Problem.conflict(reason); }); }

    private Optional<String> last(Rec rate) {
        if (db.fetchOne("SELECT 1 FROM payroll.rate WHERE code = ? AND id <> ?::uuid AND archived_at IS NULL LIMIT 1", rate.get("code"), rate.id()) != null) return Optional.empty();
        return rules.usedBy(rate.text("code")).map(name -> "The structure \"" + name + "\" uses this rate.");
    }

    // ---- inputs

    void kind(Draft draft) {
        if (draft.get("what") == null) return;
        boolean quantity = "QUANTITY".equals(draft.get("what"));
        draft.set("code", quantity ? small(draft.get("code")) : null);
        if (quantity) {
            draft.set("taxable", false);
            draft.set("accountId", null);
            if (draft.get("code") == null) draft.problem("code", "Give it a name for formulas, such as sales_visits.");
            else if (!badName(draft, "code")) {
                if (line(draft.text("code")) || db.fetchOne("SELECT 1 FROM payroll.rate WHERE code = ? LIMIT 1", draft.get("code")) != null) draft.problem("code", "A line or a rate already has this name.");
                if (db.fetchOne("SELECT 1 FROM payroll.input_kind WHERE code = ? AND id IS DISTINCT FROM ?::uuid LIMIT 1", draft.get("code"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("code", "Another quantity has this name.");
            }
        }
        posting.checkAccount(draft.link("accountId"), "accountId", draft);
        if (!draft.isNew() && db.fetchOne("SELECT 1 FROM payroll.input WHERE kind_id = ?::uuid LIMIT 1", draft.before().id()) != null)
            for (var field : List.of("what", "code")) if (!java.util.Objects.equals(draft.get(field), draft.before().get(field))) draft.problem(field, "This kind was used already, so this stays. Make a new kind.");
    }

    void kindGone(Rec kind) { if (kind.get("code") != null) rules.usedBy(kind.text("code")).ifPresent(name -> { throw Problem.conflict("The structure \"" + name + "\" uses this quantity."); }); }

    void input(Draft draft) {
        if (draft.get("employeeId") == null || draft.get("kindId") == null || draft.get("amount") == null) return;
        var kind = get(INPUT_KIND, draft.link("kindId"));
        var person = get(Hr.EMPLOYEE, draft.link("employeeId"));
        if (kind.archived()) draft.problem("kindId", "This kind is archived.");
        if (person.archived()) draft.problem("employeeId", "This person is archived.");
        amount(draft, "amount", kind.is("what", "QUANTITY") ? 6 : decimals(), true);
        draft.set("name", kind.text("name") + ", " + person.text("name"));
    }

    static Optional<String> inputLocked(Rec input) { return input.get("runId") == null ? Optional.empty() : Optional.of("An approved pay run used this, so it stays. Add another line to correct it."); }

    private static void amount(Draft draft, String field, int decimals, boolean aboveZero) {
        var n = draft.number(field);
        if (n == null) return;
        if (n.signum() < 0 || aboveZero && n.signum() == 0 || n.precision() - n.scale() > 12 || n.stripTrailingZeros().scale() > decimals) draft.problem(field, "Enter an amount" + (aboveZero ? " above 0" : "") + ", with at most " + decimals + " decimals.");
    }

    // ---- income tax

    void taxRule(Draft draft) {
        between(draft);
        draft.setIfEmpty("yearMonth", 1);
        var month = (Integer) draft.get("yearMonth");
        if (month < 1 || month > 12) draft.problem("yearMonth", "Use a month from 1 to 12.");
        if (draft.number("exemptDivisor") != null && draft.number("exemptDivisor").compareTo(BigDecimal.ONE) < 0) draft.problem("exemptDivisor", "Use 1 or more. 3 means one third.");
        for (var field : List.of("rebateIncome", "rebateInvested")) percent(draft, field, draft.number(field));
        for (var field : List.of("exemptMost", "extraFree", "minimum", "minimumNew", "rebateMost")) if (draft.number(field) != null && draft.number(field).signum() < 0) draft.problem(field, "Use 0 or more.");
        var bands = draft.lines("bands");
        if (bands.isEmpty()) draft.problem("bands", "Add the bands of tax, the lowest first.");
        for (int i = 0; i < bands.size(); i++) {
            var width = (BigDecimal) bands.get(i).get("width");
            if (width == null && i < bands.size() - 1) draft.problem("bands." + i + ".width", "Only the last band has no end.");
            if (width != null && (width.signum() <= 0 || i == bands.size() - 1)) draft.problem("bands." + i + ".width", i == bands.size() - 1 ? "Leave the last band empty, so it holds all the rest." : "Use an amount above 0.");
            percent(draft, "bands." + i + ".percent", (BigDecimal) bands.get(i).get("percent"));
        }
        var free = draft.lines("free");
        if (free.isEmpty()) draft.problem("free", "Add at least one group. The first is for everybody without a tax profile.");
        var seen = new HashSet<Object>();
        for (int i = 0; i < free.size(); i++) {
            if (!seen.add(free.get(i).get("groupId"))) draft.problem("free." + i + ".groupId", "This group is there twice.");
            var amount = (BigDecimal) free.get(i).get("amount");
            if (amount != null && amount.signum() < 0) draft.problem("free." + i + ".amount", "Use 0 or more.");
        }
        if (draft.get("startsOn") != null && db.fetchOne("SELECT 1 FROM payroll.tax_rule WHERE archived_at IS NULL AND id IS DISTINCT FROM ?::uuid AND starts_on = ?::date LIMIT 1", draft.isNew() ? null : draft.before().id(), draft.get("startsOn")) != null) draft.problem("startsOn", "Another tax rule starts on this day.");
    }

    private static void percent(Draft draft, String field, BigDecimal n) { if (n != null && (n.signum() < 0 || n.compareTo(new BigDecimal(100)) > 0)) draft.problem(field, "Use between 0 and 100."); }

    void taxProfile(Draft draft) {
        if (draft.get("employeeId") == null) return;
        var person = get(Hr.EMPLOYEE, draft.link("employeeId"));
        draft.set("name", "Tax profile of " + person.text("name"));
        for (var field : List.of("invested", "earnedBefore", "withheldBefore")) amount(draft, field, decimals(), false);
        if (draft.get("startsOn") != null && db.fetchOne("SELECT 1 FROM payroll.tax_profile WHERE archived_at IS NULL AND employee_id = ?::uuid AND starts_on = ?::date AND id IS DISTINCT FROM ?::uuid LIMIT 1", person.id(), draft.get("startsOn"), draft.isNew() ? null : draft.before().id()) != null) draft.problem("startsOn", "This person has a profile from that day already.");
    }

    // ---- trying a structure

    record Try(List<Map<String, Object>> lines, Map<String, BigDecimal> values, LocalDate on) {}
    record Tried(String code, BigDecimal amount, String formula, Map<String, BigDecimal> uses) {}
    record Answer(List<Tried> lines, BigDecimal earnings, BigDecimal deductions, BigDecimal employer, BigDecimal net, Map<String, String> problems, String problem) {}

    /** What the lines come to for figures that somebody typed. It uses nobody's real pay. */
    Answer tryOut(Try wish) {
        Actor.current().require(STRUCTURE + ".view");
        if (wish.lines() == null || wish.lines().size() > 100) throw Problem.invalid("Use at most 100 lines.");
        var lines = new ArrayList<Structure.Line>();
        for (var l : wish.lines()) lines.add(new Structure.Line(small(l.get("code")), l.get("title") == null ? String.valueOf(l.get("code")) : String.valueOf(l.get("title")), String.valueOf(l.get("kind")), String.valueOf(l.get("how")), number(l.get("amount")), small(l.get("base")), l.get("formula") == null ? null : String.valueOf(l.get("formula")), Boolean.TRUE.equals(l.get("whole")), false, null));
        for (var line : lines) if (!List.of("EARNING", "DEDUCTION", "EMPLOYER", "STEP").contains(line.kind()) || !List.of("FIXED", "PERCENT", "FORMULA").contains(line.how())) return new Answer(List.of(), null, null, null, null, Map.of(), "Choose a kind and a way for each line.");
        var own = rules.ownNames().keySet();
        var problems = Structure.problems(lines, own);
        if (!problems.isEmpty()) return new Answer(List.of(), null, null, null, null, problems, null);
        var values = new java.util.HashMap<String, BigDecimal>();
        Structure.NAMES.keySet().forEach(n -> values.put(n, BigDecimal.ZERO));
        own.forEach(n -> values.put(n, BigDecimal.ZERO));
        rules.book().rates(wish.on() == null ? companies.get().today() : wish.on()).forEach((code, rate) -> values.put(code, rate.value()));
        if (wish.values() != null) wish.values().forEach((n, v) -> { if (v != null && values.containsKey(n) && v.precision() - v.scale() <= 15 && v.scale() <= 20) values.put(n, v); });
        try {
            var results = new Structure(lines).work(values, true, decimals());
            java.util.function.Function<String, BigDecimal> sum = kind -> results.stream().filter(r -> r.line().kind().equals(kind)).map(Structure.Result::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            return new Answer(results.stream().map(r -> new Tried(r.line().code(), r.amount(), r.formula(), r.uses())).toList(), sum.apply("EARNING"), sum.apply("DEDUCTION"), sum.apply("EMPLOYER"), sum.apply("EARNING").subtract(sum.apply("DEDUCTION")), Map.of(), null);
        } catch (Formula.Wrong e) {
            return new Answer(List.of(), null, null, null, null, Map.of(), e.getMessage());
        }
    }

    private static BigDecimal number(Object value) {
        if (value == null || value.toString().isBlank()) return null;
        try {
            var n = new BigDecimal(value.toString().strip());
            return n.precision() - n.scale() > 15 || n.scale() > 20 ? null : n;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
