package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import com.modulyard.platform.records.Rec;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/** Structures, rates and tax rules with the days they hold. A {@link Book} is read once for a whole pay run. */
@Component
class Rules {

    record Used(UUID id, String name, LocalDate since, Structure lines) {}
    record Rate(String code, String name, LocalDate since, BigDecimal value, String source) {}
    /** @param free tax-free amount by group, the first one being for everybody without a group */
    record TaxRule(String name, LocalDate since, LocalDate until, int yearMonth, Tax.Rule rule, BigDecimal extraFree, Map<UUID, BigDecimal> free, Map<UUID, String> groups, String source) {
        LocalDate yearFrom(LocalDate day) {
            var first = LocalDate.of(day.getYear(), yearMonth, 1);
            return first.isAfter(day) ? first.minusYears(1) : first;
        }
    }
    record Profile(UUID employee, LocalDate since, UUID group, boolean extra, boolean newTaxpayer, boolean exempt, BigDecimal invested, BigDecimal earnedBefore, BigDecimal withheldBefore) {}

    private record Use(UUID structure, LocalDate from, LocalDate to, UUID employee, UUID department, UUID branch) {
        /** One person comes before a department, a department before a branch, and a branch before everybody. */
        int rank() { return employee != null ? 3 : department != null ? 2 : branch != null ? 1 : 0; }
        boolean fits(Rec person, LocalDate day) {
            return !from.isAfter(day) && (to == null || !to.isBefore(day)) && (employee == null || employee.equals(person.id())) && (department == null || department.equals(person.link("departmentId"))) && (branch == null || branch.equals(person.link("branchId")));
        }
    }

    private final DSLContext db;

    Rules(DSLContext db) { this.db = db; }

    List<Structure.Line> lines(UUID structure) {
        return db.resultQuery("SELECT code, title, kind, how, amount, base, formula, whole, taxable, account_id FROM payroll.structure_line WHERE parent_id = ?::uuid ORDER BY position", structure)
                .fetch(r -> new Structure.Line(r.get(0, String.class), r.get(1, String.class), r.get(2, String.class), r.get(3, String.class), r.get(4, BigDecimal.class), r.get(5, String.class), r.get(6, String.class), r.get(7, Boolean.class), r.get(8, Boolean.class), r.get(9, UUID.class)));
    }

    /** Names of this company's own rates and quantities, with their titles. */
    Map<String, String> ownNames() {
        var all = new LinkedHashMap<String, String>();
        db.fetch("SELECT DISTINCT ON (code) code, name FROM payroll.rate WHERE archived_at IS NULL ORDER BY code, starts_on DESC").forEach(r -> all.put(r.get(0, String.class), r.get(1, String.class)));
        db.fetch("SELECT code, name FROM payroll.input_kind WHERE what = 'QUANTITY' ORDER BY code").forEach(r -> all.put(r.get(0, String.class), r.get(1, String.class)));
        return all;
    }

    List<String> quantities() { return db.fetch("SELECT code FROM payroll.input_kind WHERE what = 'QUANTITY' ORDER BY code").getValues(0, String.class); }

    /** Which lines of any structure use this name. */
    Optional<String> usedBy(String code) {
        for (var r : db.fetch("SELECT l.base, l.formula, s.name FROM payroll.structure_line l JOIN payroll.structure s ON s.id = l.parent_id WHERE s.archived_at IS NULL")) {
            if (code.equals(r.get(0)) || r.get(1) != null && new Formula(r.get(1, String.class)).names().contains(code)) return Optional.of(r.get(2, String.class));
        }
        return Optional.empty();
    }

    final class Book {
        private final Map<UUID, Used> structures = new HashMap<>();
        private final List<Use> uses;
        private final Map<String, List<Rate>> rates = new LinkedHashMap<>();
        private final List<TaxRule> taxRules;
        private final Map<UUID, List<Profile>> profiles = new HashMap<>();
        final List<String> quantities = quantities();

        private Book() {
            uses = db.resultQuery("SELECT structure_id, starts_on, ends_on, employee_id, department_id, branch_id FROM payroll.structure_use WHERE archived_at IS NULL ORDER BY starts_on DESC, id DESC")
                    .fetch(r -> new Use(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, LocalDate.class), r.get(3, UUID.class), r.get(4, UUID.class), r.get(5, UUID.class)));
            db.resultQuery("SELECT code, name, starts_on, value, source FROM payroll.rate WHERE archived_at IS NULL ORDER BY code, starts_on DESC").fetch(r -> new Rate(r.get(0, String.class), r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, BigDecimal.class), r.get(4, String.class)))
                    .forEach(r -> rates.computeIfAbsent(r.code(), c -> new java.util.ArrayList<>()).add(r));
            taxRules = db.fetch("SELECT id, name, starts_on, ends_on, year_month, exempt_divisor, exempt_most, minimum, minimum_new, rebate_income, rebate_invested, rebate_most, extra_free, source FROM payroll.tax_rule WHERE archived_at IS NULL ORDER BY starts_on DESC, id DESC").map(r -> {
                var id = r.get(0, UUID.class);
                var bands = db.resultQuery("SELECT width, percent FROM payroll.tax_band WHERE parent_id = ?::uuid ORDER BY position", id).fetch(b -> new Tax.Band(b.get(0, BigDecimal.class), b.get(1, BigDecimal.class)));
                var free = new LinkedHashMap<UUID, BigDecimal>();
                var groups = new LinkedHashMap<UUID, String>();
                db.fetch("SELECT f.group_id, f.amount, g.name FROM payroll.tax_free f JOIN payroll.tax_group g ON g.id = f.group_id WHERE f.parent_id = ?::uuid ORDER BY f.position", id).forEach(f -> {
                    free.put(f.get(0, UUID.class), f.get(1, BigDecimal.class));
                    groups.put(f.get(0, UUID.class), f.get(2, String.class));
                });
                return new TaxRule(r.get(1, String.class), r.get(2, LocalDate.class), r.get(3, LocalDate.class), r.get(4, Integer.class), new Tax.Rule(r.get(5, BigDecimal.class), r.get(6, BigDecimal.class), bands, r.get(7, BigDecimal.class), r.get(8, BigDecimal.class), r.get(9, BigDecimal.class), r.get(10, BigDecimal.class), r.get(11, BigDecimal.class)),
                        r.get(12, BigDecimal.class), free, groups, r.get(13, String.class));
            });
            db.resultQuery("SELECT employee_id, starts_on, group_id, extra, new_taxpayer, exempt, invested, earned_before, withheld_before FROM payroll.tax_profile WHERE archived_at IS NULL ORDER BY starts_on DESC")
                    .fetch(r -> new Profile(r.get(0, UUID.class), r.get(1, LocalDate.class), r.get(2, UUID.class), r.get(3, Boolean.class), r.get(4, Boolean.class), r.get(5, Boolean.class), r.get(6, BigDecimal.class), r.get(7, BigDecimal.class), r.get(8, BigDecimal.class)))
                    .forEach(p -> profiles.computeIfAbsent(p.employee(), e -> new java.util.ArrayList<>()).add(p));
        }

        /** The structure of a person on a day, or null. {@code since} is the day it was put in use. */
        Used structure(Rec person, LocalDate day) {
            var use = uses.stream().filter(u -> u.fits(person, day)).max(Comparator.comparingInt(Use::rank).thenComparing(Use::from)).orElse(null);
            if (use == null) return null;
            var found = structures.computeIfAbsent(use.structure(), id -> new Used(id, db.fetchSingle("SELECT name FROM payroll.structure WHERE id = ?::uuid", id).get(0, String.class), null, new Structure(lines(id))));
            return new Used(found.id(), found.name(), use.from(), found.lines());
        }

        Map<String, Rate> rates(LocalDate day) {
            var all = new LinkedHashMap<String, Rate>();
            rates.forEach((code, list) -> list.stream().filter(r -> !r.since().isAfter(day)).findFirst().ifPresent(r -> all.put(code, r)));
            return all;
        }

        /** Whether there was a tax rule before this day and none now, as when nobody added the new year. */
        boolean taxEnded(LocalDate day) { return tax(day) == null && taxRules.stream().anyMatch(t -> t.since().isBefore(day)); }

        TaxRule tax(LocalDate day) {
            return taxRules.stream().filter(t -> !t.since().isAfter(day) && (t.until() == null || !t.until().isBefore(day))).findFirst().orElse(null);
        }

        Profile profile(UUID employee, LocalDate day) {
            return profiles.getOrDefault(employee, List.of()).stream().filter(p -> !p.since().isAfter(day)).findFirst().orElse(null);
        }
    }

    Book book() { return new Book(); }
}
