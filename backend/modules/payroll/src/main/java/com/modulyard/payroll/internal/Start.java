package com.modulyard.payroll.internal;

import static com.modulyard.payroll.Payroll.*;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;

/**
 * A first pay structure. In Bangladesh it follows the Labour Act 2006 and the income tax rules, as read on 24 December 2026. The sources,
 * and what could not be confirmed, are in docs/modules/07-hr-payroll.md. A professional must review them before anybody is paid by them.
 * Elsewhere it is one line that pays the wage of the contract.
 */
@Component
class Start {

    static final LocalDate READ_ON = LocalDate.of(2026, 12, 24);
    /** The day the last amendment that these figures include was published. */
    private static final LocalDate LAW_SINCE = LocalDate.of(2026, 4, 10);
    private static final LocalDate TAX_SINCE = LocalDate.of(2026, 7, 1);
    private static final String CHECK = " Read on 24 December 2026. Have a professional review this.";
    private static final String RULES = " Read in a copy that is not from the government, so check it.";

    /** @param basicPercent of the wage; the other two are percentages of the basic pay */
    record Wish(LocalDate startsOn, BigDecimal basicPercent, BigDecimal housePercent, BigDecimal medicalPercent) {}
    record About(boolean bangladesh, boolean done, LocalDate readOn, LocalDate earliest) {}

    private final DSLContext db;
    private final Records records;
    private final Company.Current companies;
    private final Settings settings;

    Start(DSLContext db, Records records, Company.Current companies, Settings settings) {
        this.db = db;
        this.records = records;
        this.companies = companies;
        this.settings = settings;
    }

    About about() { return new About(companies.get().countryCode().equals("BD"), db.fetchOne("SELECT 1 FROM payroll.structure LIMIT 1") != null, READ_ON, LAW_SINCE); }

    void start(Wish wish) {
        Actor.current().require(Settings.MANAGE);
        var about = about();
        if (about.done()) throw Problem.conflict("There is a pay structure already. Change that one, or make another.");
        if (wish.startsOn() == null) throw Problem.invalidField("startsOn", "Choose the first day.");
        if (about.bangladesh()) bangladesh(wish);
        else {
            var structure = make(STRUCTURE, "name", "Simple", "lines", List.of(line("Pay", "pay", "EARNING", "wage", true)), "note", "Pays the wage of the contract. Add your own allowances, deductions and employer costs, and the tax rules of your country.");
            make(STRUCTURE_USE, "structureId", structure, "startsOn", wish.startsOn());
        }
        make(INPUT_KIND, "name", "Bonus", "what", "EARNING", "taxable", true);
        make(INPUT_KIND, "name", "Other deduction", "what", "DEDUCTION", "taxable", false);
    }

    private void bangladesh(Wish wish) {
        var problems = new LinkedHashMap<String, String>();
        if (wish.startsOn().isBefore(LAW_SINCE)) problems.put("startsOn", "Choose a day from " + companies.get().date(LAW_SINCE) + " on. These figures are the law since then.");
        var hundred = new BigDecimal(100);
        if (wish.basicPercent() == null || wish.basicPercent().signum() <= 0 || wish.basicPercent().compareTo(hundred) > 0) problems.put("basicPercent", "Enter how much of the wage is basic pay, up to 100.");
        if (wish.housePercent() == null || wish.housePercent().signum() < 0) problems.put("housePercent", "Enter a percent of the basic pay, or 0.");
        if (wish.medicalPercent() == null || wish.medicalPercent().signum() < 0) problems.put("medicalPercent", "Enter a percent of the basic pay, or 0.");
        if (problems.isEmpty() && wish.basicPercent().multiply(hundred.add(wish.housePercent()).add(wish.medicalPercent())).compareTo(new BigDecimal(10_000)) > 0) problems.put("basicPercent", "With house rent and medical this is more than the whole wage.");
        if (!problems.isEmpty()) throw Problem.invalidFields(problems);

        rate("Basic pay, percent of the wage", "basic_percent", wish.startsOn(), wish.basicPercent(), "Chosen by the company.");
        rate("House rent, percent of basic pay", "house_rent_percent", wish.startsOn(), wish.housePercent(), "Chosen by the company.");
        rate("Medical, percent of basic pay", "medical_percent", wish.startsOn(), wish.medicalPercent(), "Chosen by the company.");
        rate("Overtime, times the ordinary rate", "overtime_times", LAW_SINCE, new BigDecimal(2), "Labour Act 2006, section 108: twice the ordinary rate of basic pay and dearness allowance." + CHECK);
        rate("Hours in a month, for overtime", "month_hours", LAW_SINCE, new BigDecimal(208), "Labour Rules 2015, rule 102." + RULES + CHECK);
        rate("Hours in a week, for overtime", "week_hours", LAW_SINCE, new BigDecimal(48), "Labour Rules 2015, rule 102." + RULES + CHECK);
        rate("Hours in a day, for overtime", "day_hours", LAW_SINCE, new BigDecimal(8), "Labour Rules 2015, rule 102." + RULES + CHECK);
        rate("Days in a month, for absence", "absence_days", LAW_SINCE, new BigDecimal(30), "Labour Rules 2015, rule 115: one thirtieth of the basic pay for each day." + RULES + CHECK);
        rate("Months of service before a festival bonus", "festival_months", LAW_SINCE, new BigDecimal(12), "Labour Rules 2015, rule 111: after one year of service, and never more than one month of basic pay." + RULES + CHECK);

        var lines = List.of(
                line("Basic pay of the contract", "full_basic", "STEP", "full_wage * basic_percent / 100", false),
                line("Hours the contract pays for", "contract_hours", "STEP", "if(monthly, month_hours, if(weekly, week_hours, if(daily, day_hours, 1)))", false),
                line("Basic", "basic", "EARNING", "wage * basic_percent / 100", true),
                line("House rent", "house_rent", "EARNING", "basic * house_rent_percent / 100", true),
                line("Medical", "medical", "EARNING", "basic * medical_percent / 100", true),
                line("Other allowances", "other_allowances", "EARNING", "max(0, wage - basic - house_rent - medical)", true),
                line("Overtime", "overtime", "EARNING", "overtime_hours * full_basic / contract_hours * overtime_times", true),
                line("Paid holidays", "holiday_pay", "EARNING", "if(daily, full_wage * holidays, if(hourly, full_wage * day_hours * holidays, 0))", true),
                line("Festival bonus", "festival_bonus", "EARNING", "if(service_months >= festival_months, full_basic / contract_hours * month_hours * min(festival_percent, 100) / 100, 0)", true),
                line("Absence", "absence", "DEDUCTION", "if(monthly or weekly, min(basic, absent_days * full_basic / if(monthly, absence_days, 7)), 0)", true),
                line("Unpaid leave", "unpaid_leave_days", "DEDUCTION", "if(monthly or weekly, wage * min(1, unpaid_leave / days), 0)", true));
        var structure = make(STRUCTURE, "name", "Bangladesh", "lines", lines, "note", "A start from the Labour Act 2006 with the changes up to the amendment of 2026. The rates it uses are under Rates, each with its source. A part month is paid by calendar days, and unpaid leave takes the whole wage of those days: no rule was found for either, so check both." + CHECK);
        make(STRUCTURE_USE, "structureId", structure, "startsOn", wish.startsOn());

        // The names of the law, so everybody finds their own.
        var free = new ArrayList<Map<String, Object>>();
        for (var group : List.of(Map.entry("Everybody else", 400_000), Map.entry("Women, and people of 65 or older", 450_000), Map.entry("People with a disability, and third gender", 525_000), Map.entry("War-wounded freedom fighters", 550_000)))
            free.add(Map.of("groupId", make(TAX_GROUP, "name", group.getKey()), "amount", new BigDecimal(group.getValue())));
        var bands = new ArrayList<Map<String, Object>>();
        for (var band : new int[][] {{300_000, 10}, {400_000, 15}, {500_000, 20}, {2_000_000, 25}}) bands.add(Map.of("width", new BigDecimal(band[0]), "percent", new BigDecimal(band[1])));
        bands.add(Map.of("percent", new BigDecimal(30)));
        make(TAX_RULE, "name", "Income tax 2026-27", "startsOn", TAX_SINCE, "endsOn", LocalDate.of(2027, 6, 30), "yearMonth", 7, "exemptDivisor", new BigDecimal(3), "exemptMost", new BigDecimal(500_000), "free", free, "extraFree", new BigDecimal(50_000), "bands", bands,
                "minimum", new BigDecimal(5_000), "minimumNew", new BigDecimal(1_000), "rebateIncome", new BigDecimal(3), "rebateInvested", new BigDecimal(10), "rebateMost", new BigDecimal(750_000),
                "source", "Income Tax Act 2023 with the Finance Act 2026; slabs from PwC Worldwide Tax Summaries, reviewed 16 December 2026. The schedule of the Finance Act itself could not be read, and the amount for freedom fighters is not confirmed. Not built in: the surcharge on wealth, and the flat rate for foreigners who do not live here." + CHECK);

        leavingRules();

        var s = settings.get();
        // Labour Rules 2015, rule 111: two festival bonuses a year.
        // Labour Rules 2015, rule 117: an instalment is at most one third of the wages. Act, section 123: wages within seven working days.
        settings.set(new Settings.View(s.unusualPercent(), s.attendanceFrom(), s.dailyPays(), s.hourlyPays(), new BigDecimal("33.33"), s.loanLeaves(), s.lookBack(), s.withClaims(), 7, s.smallestGroup(), s.wageAccountId(), 2, s.piecesFrom()));
    }

    void addLeavingRules() {
        Actor.current().require(Settings.MANAGE);
        if (!about().bangladesh()) throw Problem.conflict("There are ready rules only for Bangladesh. Add your own under Leaving rules.");
        if (db.fetchOne("SELECT 1 FROM payroll.leaving_rule WHERE archived_at IS NULL LIMIT 1") != null) throw Problem.conflict("There are leaving rules already.");
        leavingRules();
    }

    /** Labour Act 2006, chapter 2, with the amendment of 2026. Where the law says "or gratuity, whichever is more", a company with gratuity raises the days. */
    private void leavingRules() {
        var annual = db.fetchOne("SELECT id FROM hr.leave_type WHERE name = 'Annual leave' AND archived_at IS NULL ORDER BY id LIMIT 1");
        leaving(annual, "Resigns", "RESIGNED", 60, 60, 0, false, "section 27: 60 days of notice from a permanent worker, or the wages of the days that are missing. For each full year 7 days up to 3 years, 15 days for more than 3 and less than 10 years, 30 days from 10 years. Temporary workers give 30 or 14 days and get no leaving pay", List.of(band(0, false, 7), band(3, true, 15), band(10, false, 30)));
        leaving(annual, "Is let go", "ENDED", 120, 60, 0, false, "section 26: 120 days of notice for a permanent worker paid by the month and 60 for others, or the wages of those days, and 30 days for each full year. Temporary workers get 30 or 14 days of notice and no leaving pay", List.of(band(0, false, 30)));
        leaving(annual, "Is not needed any more", "REDUNDANT", 30, 30, 1, false, "section 20: after one year a month of notice or its wages, and 30 days for each year", List.of(band(1, false, 30)));
        leaving(annual, "Cannot work for health reasons", "HEALTH", 0, 0, 1, false, "section 22: after one year 30 days for each year", List.of(band(1, false, 30)));
        leaving(annual, "Is dismissed for misconduct", "MISCONDUCT", 0, 0, 1, false, "section 23(3): after one year 15 days for each full year", List.of(band(1, false, 15)));
        leaving(annual, "Is dismissed for theft, fraud or violence", "SERIOUS", 0, 0, 0, false, "section 23(3): no leaving pay after misconduct under 23(4)(b) or (g). Everything else that is owed is paid", List.of());
        leaving(annual, "Retires at 60", "RETIRED", 0, 0, 0, false, "section 28(3) with 26(4): 30 days for each full year, unless the company's own rules give more", List.of(band(0, false, 30)));
        leaving(annual, "Dies", "DIED", 0, 0, 1, true, "section 19: after more than one year 30 days for each year, and more than six months count as a year. It is 45 days when it happened at work or by an accident at work, and it comes on top of what they would get when they retire", List.of(band(1, true, 30)));
    }

    private static Map<String, Object> band(int years, boolean longer, int days) { return Map.of("years", new BigDecimal(years), "longer", longer, "days", new BigDecimal(days)); }

    private void leaving(org.jooq.Record annual, String name, String reason, int month, int other, int least, boolean half, String source, List<Map<String, Object>> bands) {
        var values = new java.util.HashMap<String, Object>(Map.of("name", name, "reason", reason, "startsOn", LAW_SINCE, "noticeMonth", month, "noticeOther", other, "leastYears", new BigDecimal(least), "halfCounts", half, "bands", bands,
                "source", "Labour Act 2006, " + source + ". Unused annual leave is paid by section 11. A day is one thirtieth of the last monthly basic pay and allowance for prices (section 14)." + CHECK));
        if (annual != null) values.put("leaveTypeId", annual.get(0));
        records.make(LEAVING_RULE, values);
    }

    private void rate(String name, String code, LocalDate from, BigDecimal value, String source) { make(RATE, "name", name, "code", code, "startsOn", from, "value", value, "source", source); }

    private static Map<String, Object> line(String title, String code, String kind, String formula, boolean taxable) {
        return Map.of("title", title, "code", code, "kind", kind, "how", "FORMULA", "formula", formula, "whole", false, "taxable", taxable);
    }

    private UUID make(String type, Object... pairs) {
        var values = new HashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String) pairs[i], pairs[i + 1]);
        return Actor.withModuleRights(() -> records.create(type, values));
    }
}
