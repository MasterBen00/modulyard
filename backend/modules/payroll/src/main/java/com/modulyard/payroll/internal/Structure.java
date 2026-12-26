package com.modulyard.payroll.internal;

import com.modulyard.platform.Formula;
import com.modulyard.platform.Formula.Wrong;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The lines of one pay structure, and what they come to for given figures. It reads nothing itself, so the same figures always give the same pay. */
final class Structure {

    /**
     * @param kind EARNING, DEDUCTION, EMPLOYER or STEP, which is only for other lines
     * @param how FIXED, PERCENT of base, or FORMULA
     * @param whole a fixed amount that is not divided in a part month
     */
    record Line(String code, String title, String kind, String how, BigDecimal amount, String base, String formula, boolean whole, boolean taxable, UUID account) {}
    /** @param uses each name the line used, with its value */
    record Result(Line line, BigDecimal amount, String formula, Map<String, BigDecimal> uses) {}

    /** What every formula can use. The order is the order in which people see them. */
    static final Map<String, String> NAMES = names();

    private static Map<String, String> names() {
        var all = new LinkedHashMap<String, String>();
        all.put("wage", "Pay for this part of the period by the contract: a monthly or weekly wage by calendar days, a daily wage by days worked and paid leave, an hourly wage by normal hours and paid leave");
        all.put("full_wage", "The wage in the contract, for a whole month, week, day or hour");
        all.put("monthly", "1 when the wage is for a month, otherwise 0");
        all.put("weekly", "1 when the wage is for a week, otherwise 0");
        all.put("daily", "1 when the wage is for a day, otherwise 0");
        all.put("hourly", "1 when the wage is for an hour, otherwise 0");
        all.put("days", "Calendar days of this contract in the period");
        all.put("period_days", "Calendar days in the period");
        all.put("planned_days", "Days with a planned shift, before leave");
        all.put("worked_days", "Planned days that were worked, in halves");
        all.put("worked_hours", "Hours worked, without overtime");
        all.put("overtime_hours", "Overtime hours");
        all.put("paid_leave", "Days of paid leave");
        all.put("unpaid_leave", "Days of unpaid leave");
        all.put("absent_days", "Planned days with neither work nor leave");
        all.put("holidays", "Holidays");
        all.put("days_off", "Days off");
        all.put("late_minutes", "Minutes late");
        all.put("early_minutes", "Minutes left early");
        all.put("service_months", "Whole months since joining, at the end of the period");
        all.put("festival_percent", "Festival bonus of this pay run, in percent");
        return java.util.Collections.unmodifiableMap(all);
    }

    private record Ready(Line line, Formula formula) {}

    private final Map<String, Ready> lines = new LinkedHashMap<>();

    Structure(List<Line> lines) {
        for (var line : lines) this.lines.put(line.code(), new Ready(line, line.how().equals("FORMULA") ? new Formula(line.formula()) : null));
    }

    /**
     * @param more names of rates and quantities of this company
     * @return what is wrong, by "number of the line.field"
     */
    static Map<String, String> problems(List<Line> lines, Collection<String> more) {
        var problems = new LinkedHashMap<String, String>();
        var codes = new HashMap<String, Integer>();
        var uses = new HashMap<String, java.util.Set<String>>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var code = line.code();
            if (code == null || !code.matches("[a-z][a-z0-9_]{0,39}")) problems.put(i + ".code", "Use small letters, digits and _, and start with a letter.");
            else if (Formula.TAKEN.contains(code) || NAMES.containsKey(code) || more.contains(code)) problems.put(i + ".code", "This name already means something else. Choose another.");
            else if (codes.putIfAbsent(code, i) != null) problems.put(i + ".code", "Another line has this name.");
        }
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var used = new java.util.LinkedHashSet<String>();
            var place = i + (line.how().equals("FORMULA") ? ".formula" : ".base");
            switch (line.how()) {
                case "FORMULA" -> {
                    try {
                        used.addAll(new Formula(line.formula()).names());
                    } catch (Wrong e) {
                        problems.put(place, e.getMessage());
                    }
                }
                case "PERCENT" -> {
                    if (line.base() == null) problems.put(place, "Say of what, such as wage.");
                    else used.add(line.base());
                }
                default -> {}
            }
            if (!line.how().equals("FORMULA") && (line.amount() == null || line.amount().signum() < 0)) problems.put(i + ".amount", line.how().equals("PERCENT") ? "Enter the percent." : "Enter the amount.");
            for (var name : used) if (!NAMES.containsKey(name) && !more.contains(name) && !codes.containsKey(name)) problems.putIfAbsent(place, "There is nothing called " + name + ".");
            if (line.code() != null) uses.putIfAbsent(line.code(), used);
        }
        for (int i = 0; i < lines.size(); i++) if (problems.isEmpty() || !problems.containsKey(i + ".code")) {
            var circle = circle(lines.get(i).code(), uses);
            if (circle != null) problems.putIfAbsent(i + (lines.get(i).how().equals("FORMULA") ? ".formula" : ".base"), "This goes round in a circle: " + circle + ".");
        }
        return problems;
    }

    /** The way back to the line itself, or null. */
    private static String circle(String start, Map<String, java.util.Set<String>> uses) {
        var from = new HashMap<String, String>();
        var open = new ArrayDeque<>(List.of(start));
        while (!open.isEmpty()) {
            var at = open.poll();
            for (var next : uses.getOrDefault(at, java.util.Set.of())) {
                if (next.equals(start)) {
                    var way = new ArrayDeque<>(List.of(start));
                    for (var step = at; !step.equals(start); step = from.get(step)) way.addFirst(step);
                    way.addFirst(start);
                    return String.join(" uses ", way);
                }
                if (uses.containsKey(next) && !next.equals(start) && from.putIfAbsent(next, at) == null) open.add(next);
            }
        }
        return null;
    }

    /**
     * @param given every name with its value for this part of the period
     * @param last whether this is the person's last part of the period, where whole amounts belong
     * @param decimals of the currency; each line is rounded once, steps are not
     * @throws Wrong with the line in the message
     */
    List<Result> work(Map<String, BigDecimal> given, boolean last, int decimals) {
        var done = new HashMap<String, Result>();
        for (var code : lines.keySet()) work(code, given, last, decimals, done, new java.util.HashSet<>());
        return lines.keySet().stream().map(done::get).toList();
    }

    private BigDecimal work(String name, Map<String, BigDecimal> given, boolean last, int decimals, Map<String, Result> done, java.util.Set<String> busy) {
        if (done.containsKey(name)) return done.get(name).amount();
        var ready = lines.get(name);
        if (ready == null) return given.get(name);
        var line = ready.line();
        if (!busy.add(name)) throw new Wrong(line.title() + " goes round in a circle.");
        var uses = new LinkedHashMap<String, BigDecimal>();
        java.util.function.Function<String, BigDecimal> names = n -> {
            var value = work(n, given, last, decimals, done, busy);
            if (value != null) uses.put(n, value);
            return value;
        };
        BigDecimal amount;
        String text;
        try {
            switch (line.how()) {
                case "FIXED" -> {
                    text = plain(line.amount()) + (line.whole() ? "" : " * days / period_days");
                    amount = line.whole() ? last ? line.amount() : BigDecimal.ZERO : line.amount().multiply(names.apply("days")).divide(names.apply("period_days"), Formula.EXACT);
                }
                case "PERCENT" -> {
                    text = plain(line.amount()) + "% of " + line.base();
                    var base = names.apply(line.base());
                    if (base == null) throw new Wrong("There is nothing called " + line.base() + ".");
                    amount = base.multiply(line.amount(), Formula.EXACT).movePointLeft(2);
                }
                default -> {
                    text = ready.formula().text();
                    amount = ready.formula().value(names);
                }
            }
        } catch (Wrong e) {
            throw e.getMessage().startsWith("\u201c") ? e : new Wrong("\u201c" + line.title() + "\u201d: " + e.getMessage());
        }
        if (!line.kind().equals("STEP")) {
            amount = amount.setScale(decimals, RoundingMode.HALF_UP);
            if (amount.signum() < 0) throw new Wrong("\u201c" + line.title() + "\u201d comes to less than zero (" + plain(amount) + ").");
        }
        busy.remove(name);
        done.put(name, new Result(line, amount, text, uses));
        return amount;
    }

    static String plain(BigDecimal n) { return n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString(); }
}
