package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import static com.modulyard.payroll.internal.Slip.*;

import com.modulyard.hr.Hr;
import com.modulyard.hr.WorkRecords;
import com.modulyard.payroll.internal.Rules.Book;
import com.modulyard.payroll.internal.Structure.Result;
import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.records.Rec;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Works out the pay of one person for one period. It changes nothing. What it reads is copied into the payslip, so the same records
 * and rule dates always give the same payslip.
 */
@Component
class Calculator {

    /** @param level STOP must be put right before approval, LOOK is worth a look */
    record Notice(String level, String code, String text) {
        static Notice stop(String code, String text) { return new Notice("STOP", code, text); }
        static Notice look(String code, String text) { return new Notice("LOOK", code, text); }
    }
    /**
     * @param pays MONTH, WEEK, or EXTRA for a run on one day between two periods
     * @param corrections and claims: whether an extra run pays them. The others always do
     * @param attendance the first day on which attendance counts, or null when it does not
     */
    record Span(UUID run, String name, String pays, LocalDate from, LocalDate to, BigDecimal festival, LocalDate attendance, boolean corrections, boolean claims) {
        boolean extra() { return pays.equals("EXTRA"); }
        int days() { return (int) ChronoUnit.DAYS.between(from, to) + 1; }
    }
    /** A payslip of an earlier, approved run. */
    record Earlier(Span span, Slip slip) {}
    record OpenLoan(UUID id, String number, BigDecimal instalment, BigDecimal balance) {}
    /** @param what EARNING, DEDUCTION or QUANTITY */
    record Extra(UUID id, String kind, String what, String code, LocalDate date, BigDecimal amount, boolean taxable, UUID account) {}
    /**
     * @param past approved runs of the same kind that are checked for corrections, oldest first
     * @param earlier the person's payslips in all approved runs of the last months, oldest first
     */
    record Known(Rec person, List<Span> past, List<Earlier> earlier, List<OpenLoan> loans, List<Extra> extras, boolean mayBank) {}
    record Outcome(Slip slip, List<Notice> notices) {}

    /** Pay cannot be worked out, for a reason a person can put right. */
    private static final class Stop extends RuntimeException {
        final Notice notice;
        Stop(String code, String text) {
            super(text, null, false, false);
            notice = Notice.stop(code, text);
        }
    }
    private record Worked(Part part, List<Result> results, Map<String, Rules.Rate> rates) {}

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);

    private final WorkRecords work;
    private final ObjectProvider<Records> records;
    private final Company.Current companies;
    private final Posting posting;

    Calculator(WorkRecords work, ObjectProvider<Records> records, Company.Current companies, Posting posting) {
        this.posting = posting;
        this.work = work;
        this.records = records;
        this.companies = companies;
    }

    Outcome work(Span span, Known known, Book book, Settings.View settings) {
        var company = companies.get();
        var notices = new ArrayList<Notice>();
        var person = known.person();
        var period = work.of(person.id(), span.from(), span.to(), span.name());
        var lines = new ArrayList<Item>();
        var parts = List.<Worked>of();
        var inputs = new ArrayList<Slip.Input>();
        TaxNote tax;
        boolean main;
        try {
            var quantities = new HashMap<String, BigDecimal>();
            for (var extra : known.extras()) if (extra.what().equals("QUANTITY")) quantities.merge(extra.code(), extra.amount(), BigDecimal::add);
            if (!span.extra()) {
                if (!period.days().isEmpty()) checkContracts(period, span, settings, company, notices);
                parts = parts(span, period, person, book, settings, quantities, company);
            }
            // Extras, loans and claims go with the run that pays the person's contract, or paid it last when there is none any more.
            main = span.extra() || !parts.isEmpty() || period.contracts().isEmpty() && known.earlier().stream().filter(e -> !e.span().extra()).reduce((a, b) -> b).filter(e -> e.span().pays().equals(span.pays())).isPresent();
            lines.addAll(items(parts, PAY));
            if (!parts.isEmpty()) lines.addAll(benefits(span, period, settings, company));
            var full = span.extra() ? full(span, person, book, settings, company) : null;
            if (span.extra() && span.festival() != null && full != null) lines.addAll(festival(full));
            if (span.festival() != null) festivals(span, known, settings, notices);
            corrections(span, known, book, settings, company, lines, notices);
            if (main) for (var extra : known.extras()) {
                // Quantities feed the formulas of the usual run, so they wait for it.
                if (span.extra() && extra.what().equals("QUANTITY")) continue;
                inputs.add(new Slip.Input(extra.id(), extra.kind(), extra.what(), extra.code(), extra.date(), extra.amount()));
                if (!extra.what().equals("QUANTITY")) lines.add(new Item("input", extra.kind(), extra.what(), INPUT, extra.amount(), extra.taxable(), extra.account(), null, false, List.of(new Why(extra.date(), extra.date(), "Entered for this person", Map.of(), extra.amount(), extra.date(), null, List.of()))));
            }
            tax = lines.isEmpty() && span.extra() ? null : tax(span, known, book, period, parts, full, lines, company, notices);
        } catch (Stop e) {
            notices.add(e.notice);
            return new Outcome(null, notices);
        } catch (Formula.Wrong e) {
            notices.add(Notice.stop("formula", "The pay structure does not work out. " + e.getMessage()));
            return new Outcome(null, notices);
        }
        if (tax != null && tax.amount().signum() != 0) lines.add(new Item("income_tax", tax.amount().signum() < 0 ? "Income tax given back" : "Income tax", DEDUCTION, TAX, tax.amount(), false, null, null, false,
                List.of(tax.without() != null ? new Why(span.from(), span.to(), "tax for the year with this pay - without it", inOrder("with", tax.year().tax(), "without", tax.without()), tax.amount(), tax.since(), tax.source(), List.of()) : new Why(span.from(), span.to(), "(tax for the year - withheld before) / pays left in the tax year", inOrder("tax for the year", tax.year().tax(), "withheld before", tax.withheldBefore(), "pays left", BigDecimal.valueOf(tax.paysLeft())), tax.amount(), tax.since(), tax.source(), List.of()))));

        var loans = !main || span.extra() ? List.<Slip.Loan>of() : loans(known, period.leftOn() != null && !period.leftOn().isAfter(span.to()), settings, company, lines, notices);
        var claims = new ArrayList<Slip.Claim>();
        if (main && (span.extra() ? span.claims() : settings.withClaims())) for (var claim : period.claims()) {
            if (!claim.currency().equals(company.currencyCode())) {
                notices.add(Notice.look("claim", "Expense claim " + claim.number() + " is in " + claim.currency() + ", so it is not paid back here."));
                continue;
            }
            claims.add(new Slip.Claim(claim.id(), claim.number(), claim.approvedOn(), claim.amount()));
            lines.add(new Item("claim", "Expenses paid back, " + claim.number(), EARNING, CLAIM, claim.amount(), false, null, null, false, List.of(new Why(claim.approvedOn(), claim.approvedOn(), "Approved expense claim", Map.of(), claim.amount(), claim.approvedOn(), null, List.of()))));
        }

        lines.removeIf(l -> l.amount().signum() == 0 && !l.kind().equals(STEP));
        // Somebody who has left is only here when there is still something to pay or take.
        if (parts.isEmpty() && lines.isEmpty()) return new Outcome(null, notices);
        var slip = new Slip(new Person(period.code(), period.name(), person.labels().get("positionId"), person.labels().get("departmentId"), period.joinedOn(), period.leftOn()), company.currencyCode(), span.from(), span.to(),
                parts.stream().map(Worked::part).toList(), lines, tax, loans, claims, inputs, Slip.add(lines));
        check(span, known, period, slip, settings, company, notices);
        return new Outcome(slip, notices);
    }

    private static Map<String, BigDecimal> inOrder(Object... pairs) {
        var all = new LinkedHashMap<String, BigDecimal>();
        for (int i = 0; i < pairs.length; i += 2) all.put((String) pairs[i], (BigDecimal) pairs[i + 1]);
        return all;
    }

    // ---- contracts and their days

    private static boolean in(WorkRecords.Contract c, LocalDate day) { return !day.isBefore(c.startsOn()) && (c.endsOn() == null || !day.isAfter(c.endsOn())); }

    private static void checkContracts(WorkRecords.Period period, Span span, Settings.View settings, Company company, List<Notice> notices) {
        if (period.contracts().isEmpty()) {
            if (span.pays().equals("MONTH")) throw new Stop("contract", "There is no contract in this period. Add one in HR.");
            return;
        }
        var without = period.days().stream().filter(d -> period.contracts().stream().noneMatch(c -> in(c, d.date()))).map(WorkRecords.Day::date).toList();
        if (!without.isEmpty() && period.contracts().stream().anyMatch(c -> settings.paysFor(c.wageKind()).equals(span.pays())))
            notices.add(Notice.look("contract", without.size() + (without.size() == 1 ? " day has" : " days have") + " no contract and no pay, from " + company.date(without.getFirst()) + "."));
    }

    /** One part for each contract that this kind of run pays: a raise in the middle of a month gives two. */
    private static List<Worked> parts(Span span, WorkRecords.Period period, Rec person, Book book, Settings.View settings, Map<String, BigDecimal> quantities, Company company) {
        var contracts = period.contracts().stream().filter(c -> settings.paysFor(c.wageKind()).equals(span.pays()) && period.days().stream().anyMatch(d -> in(c, d.date()))).toList();
        var all = new ArrayList<Worked>();
        for (var contract : contracts) {
            if (contract.amount() == null) throw new Stop("wage", "The wage of the contract from " + company.date(contract.startsOn()) + " is not filled in.");
            if (!contract.currency().equals(company.currencyCode())) throw new Stop("currency", "The wage is in " + contract.currency() + ", and this company pays in " + company.currencyCode() + ".");
            var days = period.days().stream().filter(d -> in(contract, d.date())).toList();
            boolean last = contract == contracts.getLast();
            all.add(work(span, contract, figures(span, period, contract, days, company), days.getFirst().date(), days.getLast().date(), last, person, book, quantities, company));
        }
        return all;
    }

    private static Worked work(Span span, WorkRecords.Contract contract, Map<String, BigDecimal> values, LocalDate from, LocalDate to, boolean last, Rec person, Book book, Map<String, BigDecimal> quantities, Company company) {
        var structure = book.structure(person, to);
        if (structure == null) throw new Stop("structure", "No pay structure is in use for this person on " + company.date(to) + ". Choose one under Structures in use.");
        var rates = book.rates(to);
        rates.forEach((code, rate) -> values.put(code, rate.value()));
        // What is given once for the whole period belongs to the last part, so it is never paid twice.
        values.put("festival_percent", last && span.festival() != null ? span.festival() : BigDecimal.ZERO);
        for (var code : book.quantities) values.put(code, last ? quantities.getOrDefault(code, BigDecimal.ZERO) : BigDecimal.ZERO);
        var results = structure.lines().work(values, last, Company.decimals(company.currencyCode()));
        return new Worked(new Part(from, to, contract.id(), contract.kind(), contract.wageKind(), contract.amount(), structure.id(), structure.name(), structure.since(), values), results, rates);
    }

    private static Map<String, BigDecimal> figures(Span span, WorkRecords.Period period, WorkRecords.Contract contract, List<WorkRecords.Day> days, Company company) {
        BigDecimal worked = BigDecimal.ZERO, paid = BigDecimal.ZERO, unpaid = BigDecimal.ZERO, absent = BigDecimal.ZERO, paidMinutes = BigDecimal.ZERO;
        int minutes = 0, overtime = 0, late = 0, early = 0, planned = 0, off = 0, holidays = 0;
        for (var d : days) {
            boolean counted = span.attendance() != null && !d.date().isBefore(span.attendance());
            boolean work = d.plannedMinutes() > 0;
            var here = BigDecimal.ONE.subtract(d.paidLeave()).subtract(d.unpaidLeave()).max(BigDecimal.ZERO);
            if (work) planned++;
            if (d.dayOff()) off++;
            if (d.holiday() != null) holidays++;
            paid = paid.add(d.paidLeave());
            unpaid = unpaid.add(d.unpaidLeave());
            if (work) paidMinutes = paidMinutes.add(d.paidLeave().multiply(BigDecimal.valueOf(d.plannedMinutes())));
            if (!counted) {
                if (work) worked = worked.add(here);
                minutes += d.expectedMinutes();
                continue;
            }
            // Work on a day off or a free holiday is all overtime.
            if (d.presentMinutes() > 0 && (work || !d.dayOff() && d.holiday() == null)) worked = worked.add(here);
            minutes += d.workedMinutes() - d.overtimeMinutes();
            overtime += d.overtimeMinutes();
            late += d.lateMinutes();
            early += d.earlyMinutes();
            absent = absent.add(d.absent());
        }
        var normal = BigDecimal.valueOf(minutes);
        var amount = contract.amount();
        var length = BigDecimal.valueOf(span.days());
        var wage = switch (contract.wageKind()) {
            case "DAILY" -> amount.multiply(worked.add(paid));
            case "HOURLY" -> amount.multiply(normal.add(paidMinutes)).divide(SIXTY, Formula.EXACT);
            default -> amount.multiply(BigDecimal.valueOf(days.size())).divide(length, Formula.EXACT);
        };
        var values = new TreeMap<String, BigDecimal>();
        values.put("wage", wage.setScale(Company.decimals(company.currencyCode()), RoundingMode.HALF_UP));
        values.put("full_wage", amount);
        for (var kind : List.of("MONTHLY", "WEEKLY", "DAILY", "HOURLY")) values.put(kind.toLowerCase(java.util.Locale.ROOT), kind.equals(contract.wageKind()) ? BigDecimal.ONE : BigDecimal.ZERO);
        values.put("days", BigDecimal.valueOf(days.size()));
        values.put("period_days", length);
        values.put("planned_days", BigDecimal.valueOf(planned));
        values.put("worked_days", worked);
        values.put("worked_hours", hours(normal));
        values.put("overtime_hours", hours(BigDecimal.valueOf(overtime)));
        values.put("paid_leave", paid);
        values.put("unpaid_leave", unpaid);
        values.put("absent_days", absent);
        values.put("holidays", BigDecimal.valueOf(holidays));
        values.put("days_off", BigDecimal.valueOf(off));
        values.put("late_minutes", BigDecimal.valueOf(late));
        values.put("early_minutes", BigDecimal.valueOf(early));
        values.put("service_months", BigDecimal.valueOf(Math.max(0, ChronoUnit.MONTHS.between(period.joinedOn(), days.getLast().date().plusDays(1)))));
        return values;
    }

    /** Exact enough for any wage: a minute is a sixtieth, which never ends as a decimal. */
    private static BigDecimal hours(BigDecimal minutes) { return minutes.divide(SIXTY, Formula.EXACT); }

    // ---- lines

    /** Adds up the same line of several contracts, and keeps how each part was worked out. */
    private static List<Item> items(List<Worked> parts, String section) {
        var all = new LinkedHashMap<String, Item>();
        for (var worked : parts) for (var result : worked.results()) {
            var line = result.line();
            var rates = result.uses().keySet().stream().filter(worked.rates()::containsKey).map(worked.rates()::get).map(r -> new Slip.Rate(r.name(), r.value(), r.since(), r.source())).toList();
            var why = new Why(worked.part().from(), worked.part().to(), result.formula(), result.uses(), result.amount(), worked.part().since(), null, rates);
            var before = all.get(line.kind() + line.code());
            var reasons = new ArrayList<>(before == null ? List.of() : before.why());
            reasons.add(why);
            all.put(line.kind() + line.code(), new Item(line.code(), line.title(), line.kind(), section, before == null ? result.amount() : before.amount().add(result.amount()), line.taxable(), line.account(), null,
                    line.kind().equals(EARNING) && (result.uses().containsKey("overtime_hours") || before != null && before.overtime()), reasons));
        }
        return new ArrayList<>(all.values());
    }

    /**
     * Works out approved periods again with today's records and pays or takes the difference. What earlier runs already corrected counts
     * as paid, so nothing is corrected twice.
     */
    private void corrections(Span span, Known known, Book book, Settings.View settings, Company company, List<Item> lines, List<Notice> notices) {
        for (var past : known.past()) {
            var there = known.earlier().stream().filter(e -> e.span().run().equals(past.run())).map(Earlier::slip).findFirst().orElse(null);
            var period = work.of(known.person().id(), past.from(), past.to(), span.name() + ", corrections of " + past.name());
            var quantities = new HashMap<String, BigDecimal>();
            if (there != null) for (var input : there.inputs()) if (input.what().equals("QUANTITY")) quantities.merge(input.code(), input.amount(), BigDecimal::add);
            List<Item> now;
            try {
                var before = parts(past, period, known.person(), book, settings, quantities, company);
                now = items(before, PAY);
                if (!before.isEmpty()) now.addAll(benefits(past, period, settings, company));
            } catch (Stop | Formula.Wrong e) {
                notices.add(Notice.look("arrears", past.name() + " could not be checked for corrections. " + e.getMessage()));
                continue;
            }
            if (now.isEmpty() && there != null && !there.parts().isEmpty()) {
                notices.add(Notice.look("arrears", past.name() + " was paid, but its contract is gone now. Nothing was taken back. Check the contract."));
                continue;
            }
            var paid = new LinkedHashMap<String, Item>();
            var amounts = new HashMap<String, BigDecimal>();
            for (var earlier : known.earlier()) for (var line : earlier.slip().lines()) {
                if (line.kind().equals(STEP) || !(line.section().equals(PAY) && earlier.span().run().equals(past.run()) || line.section().equals(ARREARS) && past.run().equals(line.forRun()))) continue;
                paid.putIfAbsent(line.kind() + line.code(), line);
                amounts.merge(line.kind() + line.code(), line.amount(), BigDecimal::add);
            }
            var wanted = new LinkedHashMap<String, Item>();
            now.stream().filter(l -> !l.kind().equals(STEP)).forEach(l -> wanted.put(l.kind() + l.code(), l));
            var keys = new java.util.LinkedHashSet<>(wanted.keySet());
            keys.addAll(paid.keySet());
            for (var key : keys) {
                var should = wanted.containsKey(key) ? wanted.get(key).amount() : BigDecimal.ZERO;
                var was = amounts.getOrDefault(key, BigDecimal.ZERO);
                if (should.compareTo(was) == 0) continue;
                var line = wanted.getOrDefault(key, paid.get(key));
                var title = line.section().equals(ARREARS) ? line.title() : line.title() + ", correction for " + title(past);
                var why = new ArrayList<Why>(List.of(new Why(past.from(), past.to(), "should be - was paid", inOrder("should be", should, "was paid", was), should.subtract(was), null, null, List.of())));
                if (wanted.containsKey(key)) why.addAll(line.why());
                lines.add(new Item(line.code(), title, line.kind(), ARREARS, should.subtract(was), line.taxable(), line.account(), past.run(), line.overtime(), why));
            }
        }
    }

    /** "Pay run January 2027" is "January 2027". */
    private static String title(Span span) { return span.name().replaceFirst("^Pay run ", ""); }

    // ---- income tax

    private TaxNote tax(Span span, Known known, Book book, WorkRecords.Period period, List<Worked> parts, Full full, List<Item> lines, Company company, List<Notice> notices) {
        var rule = book.tax(span.to());
        if (rule == null) {
            if (book.taxEnded(span.to())) notices.add(Notice.look("tax_rule", "The last income tax rule ended before " + company.date(span.to()) + ", so no tax is withheld. Add the rule of the new tax year."));
            return null;
        }
        var profile = book.profile(known.person().id(), span.to());
        int decimals = Company.decimals(company.currencyCode());
        var from = rule.yearFrom(span.to());
        var to = from.plusYears(1).minusDays(1);
        BigDecimal paid = BigDecimal.ZERO, withheld = BigDecimal.ZERO;
        for (var earlier : known.earlier()) if (!earlier.span().to().isBefore(from) && !earlier.span().to().isAfter(to)) {
            paid = paid.add(earlier.slip().sums().taxable());
            withheld = withheld.add(earlier.slip().sums().tax());
        }
        var ownWithheld = withheld;
        boolean first = known.earlier().stream().noneMatch(e -> !e.span().extra() && !e.span().to().isBefore(from) && !e.span().to().isAfter(to));
        if (profile != null && !profile.since().isBefore(from)) {
            if (profile.earnedBefore() != null) paid = paid.add(profile.earnedBefore());
            if (profile.withheldBefore() != null) withheld = withheld.add(profile.withheldBefore());
        }
        var now = Slip.taxable(lines);

        // The rest of the year, as if everything goes on as agreed.
        int left = 1;
        var expected = BigDecimal.ZERO;
        if (!parts.isEmpty()) {
            var last = period.contracts().stream().filter(c -> c.id().equals(parts.getLast().part().contract())).findFirst().orElseThrow();
            var ends = last.endsOn() == null ? period.leftOn() : period.leftOn() == null || last.endsOn().isBefore(period.leftOn()) ? last.endsOn() : period.leftOn();
            var usual = usual(span, last, parts.getLast(), known.person(), book, company);
            var next = next(span.pays(), span.from());
            while (!next[1].isAfter(to) && (ends == null || !next[0].isAfter(ends))) {
                left++;
                var length = ChronoUnit.DAYS.between(next[0], next[1]) + 1;
                var worked = ends == null || !ends.isBefore(next[1]) ? length : ChronoUnit.DAYS.between(next[0], ends) + 1;
                expected = expected.add(usual.multiply(BigDecimal.valueOf(worked)).divide(BigDecimal.valueOf(length), Formula.EXACT));
                next = next(span.pays(), next[0]);
            }
        }
        if (full != null) {
            // The usual runs of this tax year that were not approved yet.
            left = 0;
            var usual = usual(full.span(), full.contract(), full.worked(), known.person(), book, company);
            var ends = full.contract().endsOn() == null ? period.leftOn() : period.leftOn() == null || full.contract().endsOn().isBefore(period.leftOn()) ? full.contract().endsOn() : period.leftOn();
            var done = known.earlier().stream().map(Earlier::span).filter(s -> s.pays().equals(full.span().pays())).map(Span::to).max(LocalDate::compareTo).orElse(null);
            var next = done == null ? new LocalDate[] {full.span().from(), full.span().to()} : next(full.span().pays(), full.span().pays().equals("WEEK") ? done.minusDays(6) : done);
            while (next[1].isBefore(from)) next = next(full.span().pays(), next[0]);
            for (; !next[1].isAfter(to) && (ends == null || !next[0].isAfter(ends)); next = next(full.span().pays(), next[0])) {
                left++;
                var length = ChronoUnit.DAYS.between(next[0], next[1]) + 1;
                expected = expected.add(ends == null || !ends.isBefore(next[1]) ? usual : usual.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(next[0], ends) + 1)).divide(BigDecimal.valueOf(length), Formula.EXACT));
            }
        } else if (span.extra()) left = 0;
        expected = expected.setScale(decimals, RoundingMode.HALF_UP);
        var group = profile == null || profile.group() == null || !rule.free().containsKey(profile.group()) ? rule.free().keySet().iterator().next() : profile.group();
        var free = rule.free().get(group);
        if (profile != null && profile.extra() && rule.extraFree() != null) free = free.add(rule.extraFree());
        var year = Tax.year(rule.rule(), paid.add(now).add(expected), free, profile == null ? null : profile.invested(), profile != null && profile.newTaxpayer(), decimals);
        boolean exempt = profile != null && profile.exempt();
        if (!exempt && first && !span.extra() && (profile == null || profile.earnedBefore() == null || profile.since().isBefore(from)) && period.joinedOn().isBefore(span.from()) && span.from().isAfter(from)) {
            var whole = now.add(expected).multiply(BigDecimal.valueOf(span.pays().equals("WEEK") ? 52 : 12)).divide(BigDecimal.valueOf(left), Formula.EXACT);
            if (Tax.year(rule.rule(), whole, free, null, false, decimals).tax().signum() > 0) notices.add(Notice.look("tax", "What this person earned from " + company.date(from) + " until this run is not known, so too little tax may be withheld. Fill it in on a tax profile."));
        }
        // Only what this company withheld can be given back.
        // An extra pay carries the tax it adds, and the usual runs go on as before. With no usual run left it settles the year.
        var without = span.extra() && left > 0 ? Tax.year(rule.rule(), paid.add(expected), free, profile == null ? null : profile.invested(), profile != null && profile.newTaxpayer(), decimals).tax() : null;
        var amount = exempt ? BigDecimal.ZERO : without != null ? year.tax().subtract(without).max(BigDecimal.ZERO) : Tax.now(year.tax(), withheld, Math.max(1, left), decimals).max(ownWithheld.negate());
        return new TaxNote(rule.name(), rule.since(), rule.source(), rule.groups().get(group), from, to, paid, now, expected, year, withheld, Math.max(1, left), amount, exempt, without);
    }

    /** The contract on the day of an extra run, as if its whole period went as planned. */
    private record Full(Span span, WorkRecords.Contract contract, Worked worked) {}

    private Full full(Span span, Rec person, Book book, Settings.View settings, Company company) {
        var day = span.to();
        var contract = work.of(person.id(), day, day, span.name()).contracts().stream().filter(c -> in(c, day)).findFirst().orElse(null);
        if (contract == null) return null;
        if (contract.amount() == null) throw new Stop("wage", "The wage of the contract from " + company.date(contract.startsOn()) + " is not filled in.");
        if (!contract.currency().equals(company.currencyCode())) throw new Stop("currency", "The wage is in " + contract.currency() + ", and this company pays in " + company.currencyCode() + ".");
        var pays = settings.paysFor(contract.wageKind());
        boolean month = pays.equals("MONTH");
        LocalDate from = month ? day.withDayOfMonth(1) : day, to = month ? from.plusMonths(1).minusDays(1) : day.plusDays(6);
        var whole = new Span(null, span.name(), pays, from, to, span.festival(), null, false, false);
        var period = work.of(person.id(), from, to, span.name());
        var days = period.days().stream().filter(d -> in(contract, d.date())).toList();
        if (days.isEmpty()) return null;
        var values = usualValues(contract, figures(whole, period, contract, days, company));
        // Service counts until the day itself.
        values.put("service_months", BigDecimal.valueOf(Math.max(0, ChronoUnit.MONTHS.between(period.joinedOn(), day.plusDays(1)))));
        return new Full(whole, contract, work(whole, contract, values, from, to, true, person, book, Map.of(), company));
    }

    /** Only the lines that a festival bonus makes. */
    private static List<Item> festival(Full full) {
        var worked = full.worked();
        return items(List.of(new Worked(worked.part(), worked.results().stream().filter(r -> !r.line().kind().equals(STEP) && r.uses().containsKey("festival_percent")).toList(), worked.rates())), PAY);
    }

    private static void festivals(Span span, Known known, Settings.View settings, List<Notice> notices) {
        var before = known.earlier().stream().map(Earlier::span).filter(s -> s.festival() != null && s.festival().signum() > 0 && s.to().getYear() == span.to().getYear()).toList();
        if (settings.festivalMost() != null && before.size() >= settings.festivalMost())
            notices.add(Notice.look("festival", "There were " + before.size() + " runs with a festival bonus for this person in " + span.to().getYear() + " already, and the settings say " + settings.festivalMost() + " a year."));
        else before.stream().filter(s -> ChronoUnit.DAYS.between(s.to(), span.to()) < 32).findFirst().ifPresent(s -> notices.add(Notice.look("festival", "This person got a festival bonus in " + title(s) + " already.")));
    }

    /** The person's part of insurance and the like, and the company's, for the days it holds. A month costs the same whatever its length. */
    private List<Item> benefits(Span span, WorkRecords.Period period, Settings.View settings, Company company) {
        var lines = new ArrayList<Item>();
        for (var benefit : period.benefits()) {
            var days = BigDecimal.valueOf(period.days().stream().filter(d -> !d.date().isBefore(benefit.from()) && !d.date().isAfter(benefit.to())
                    && period.contracts().stream().anyMatch(c -> in(c, d.date()) && settings.paysFor(c.wageKind()).equals(span.pays()))).count());
            var length = BigDecimal.valueOf(span.days());
            for (var own : List.of(true, false)) {
                var month = own ? benefit.employeePays() : benefit.companyPays();
                if (month.signum() == 0 || days.signum() == 0) continue;
                boolean week = span.pays().equals("WEEK");
                var amount = month.multiply(days).multiply(BigDecimal.valueOf(week ? 12 : 1)).divide(length.multiply(BigDecimal.valueOf(week ? 52 : 1)), Company.decimals(company.currencyCode()), RoundingMode.HALF_UP);
                lines.add(new Item("benefit_" + benefit.id(), benefit.name(), own ? DEDUCTION : EMPLOYER, PAY, amount, false, posting.benefits(), null, false,
                        List.of(new Why(benefit.from(), benefit.to(), week ? "a month * 12 / 52 * days / 7" : "a month * days / days of the month", inOrder("a month", month, "days", days, "days of the period", length), amount, null, null, List.of()))));
            }
        }
        return lines;
    }

    private static LocalDate[] next(String pays, LocalDate from) {
        if (pays.equals("WEEK")) return new LocalDate[] {from.plusDays(7), from.plusDays(13)};
        var first = from.withDayOfMonth(1).plusMonths(1);
        return new LocalDate[] {first, first.plusMonths(1).minusDays(1)};
    }

    /** Taxable pay of a whole period in which everything goes as planned. */
    private static BigDecimal usual(Span span, WorkRecords.Contract contract, Worked last, Rec person, Book book, Company company) {
        var results = work(new Span(null, "", span.pays(), span.from(), span.to(), null, null, false, false), contract, usualValues(contract, last.part().values()), last.part().from(), last.part().to(), true, person, book, Map.of(), company);
        return Slip.taxable(items(List.of(results), PAY));
    }

    private static Map<String, BigDecimal> usualValues(WorkRecords.Contract contract, Map<String, BigDecimal> had) {
        var values = new TreeMap<>(had);
        var share = values.get("period_days").divide(values.get("days"), Formula.EXACT);
        for (var name : List.of("overtime_hours", "unpaid_leave", "absent_days", "paid_leave", "late_minutes", "early_minutes")) values.put(name, BigDecimal.ZERO);
        var planned = values.get("planned_days").multiply(share, Formula.EXACT);
        var hours = values.get("full_wage").multiply(planned).multiply(plannedHours(had), Formula.EXACT);
        values.put("wage", switch (contract.wageKind()) { case "DAILY" -> values.get("full_wage").multiply(planned, Formula.EXACT); case "HOURLY" -> hours; default -> values.get("full_wage"); });
        values.put("planned_days", planned);
        values.put("worked_days", planned);
        values.put("days", values.get("period_days"));
        values.put("worked_hours", planned.multiply(plannedHours(had), Formula.EXACT));
        return values;
    }

    /** Hours of one usual day, from the days that were worked; the law's eight when none was. */
    private static BigDecimal plannedHours(Map<String, BigDecimal> values) {
        var days = values.get("worked_days");
        return days.signum() == 0 ? BigDecimal.valueOf(8) : values.get("worked_hours").divide(days, Formula.EXACT);
    }

    // ---- loans

    /** Loans take their instalments, or all that is owed when somebody leaves, in order of age, never more than is owed and never more than the rule allows. */
    private static List<Slip.Loan> loans(Known known, boolean leaving, Settings.View settings, Company company, List<Item> lines, List<Notice> notices) {
        int decimals = Company.decimals(company.currencyCode());
        var left = Slip.add(lines).net();
        var room = left.multiply(settings.loanPercent()).movePointLeft(2).min(left.subtract(settings.loanLeaves())).setScale(decimals, RoundingMode.DOWN).max(BigDecimal.ZERO);
        var allowed = room;
        var taken = new ArrayList<Slip.Loan>();
        for (var loan : known.loans()) {
            var wanted = leaving ? loan.balance() : loan.instalment().min(loan.balance());
            var amount = wanted.min(room);
            if (amount.compareTo(wanted) < 0) notices.add(Notice.look("loan", loan.number() + (leaving ? " is not paid back in full, although this person leaves. Agree with them how they pay the rest." : " takes less than its instalment, because loans must leave this person enough.")));
            if (amount.signum() <= 0) continue;
            room = room.subtract(amount);
            taken.add(new Slip.Loan(loan.id(), loan.number(), loan.balance(), amount));
            lines.add(new Item("loan", "Loan " + loan.number(), DEDUCTION, LOAN, amount, false, null, null, false, List.of(new Why(null, null, leaving ? "what is still owed, or what loans may take" : "the lowest of the instalment, what is still owed, and what loans may take",
                    inOrder("instalment", loan.instalment(), "still owed", loan.balance(), "loans may take", allowed), amount, null, null, List.of()))));
        }
        return taken;
    }

    // ---- a last look

    private void check(Span span, Known known, WorkRecords.Period period, Slip slip, Settings.View settings, Company company, List<Notice> notices) {
        if (slip.sums().net().signum() < 0) notices.add(Notice.stop("below_zero", "Net pay is below zero. Lower a deduction, or leave this person out and say what happens."));
        else if (slip.sums().net().signum() == 0) notices.add(Notice.look("zero", "Net pay is zero."));
        if (span.attendance() != null && !span.extra()) {
            var counted = period.days().stream().filter(d -> !d.date().isBefore(span.attendance()) && d.date().isBefore(company.today())).toList();
            long open = counted.stream().filter(WorkRecords.Day::incomplete).count();
            if (open > 0) notices.add(Notice.look("attendance", "On " + open + (open == 1 ? " day" : " days") + " an arrival or leaving is missing. Those hours are not counted."));
            var planned = counted.stream().filter(d -> d.plannedMinutes() > 0).toList();
            if (planned.size() > 2 && planned.stream().allMatch(d -> d.absent().signum() > 0)) notices.add(Notice.look("attendance", "There is no attendance at all. Is it kept for this person?"));
        }
        var last = span.extra() ? null : known.earlier().stream().filter(e -> e.span().pays().equals(span.pays()) && !e.slip().parts().isEmpty()).reduce((a, b) -> b).orElse(null);
        if (last == null) {
            if (!span.extra() && !known.past().isEmpty()) notices.add(Notice.look("new", "This is the first payslip for this person."));
        } else if (last.slip().sums().net().signum() > 0) {
            var change = slip.sums().net().subtract(last.slip().sums().net()).multiply(BigDecimal.valueOf(100)).divide(last.slip().sums().net(), 0, RoundingMode.HALF_UP);
            if (change.abs().compareTo(settings.unusualPercent()) > 0) notices.add(Notice.look("unusual", "Net pay is " + change.abs().toPlainString() + "% " + (change.signum() > 0 ? "higher" : "lower") + " than in " + title(last.span()) + "."));
        }
        if (known.mayBank()) {
            var bank = work.bank(known.person().id(), span.name() + ", are bank details there?");
            if (bank.get("accountNumber") == null && bank.get("walletNumber") == null) notices.add(Notice.look("bank", "There are no bank details, so the bank file says to pay in cash."));
        }
    }

    /** The employee's card. The permission to see wages was checked. */
    Rec person(UUID employee) { return Actor.withModuleRights(() -> records.getObject().get(Hr.EMPLOYEE, employee)); }
}
