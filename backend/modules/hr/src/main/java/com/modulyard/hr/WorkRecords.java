package com.modulyard.hr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Everything pay is worked out from, for one person and a period. Ask for it in a constructor.
 *
 * <p>Call it inside a transaction. Figures are worked out from what is stored at that moment, so keep a copy of what a payslip
 * used: a correction or a holiday that is added later changes the answer for the same days.
 *
 * <p>All minutes are whole minutes of real time, also on the night the clocks change. All days are the employee's working days:
 * a night shift counts in full on the day it starts, in the time zone of the branch the person worked in on that day.
 */
public interface WorkRecords {

    /**
     * One contract. A person has at most one contract on any day.
     *
     * @param startsOn first day it holds; it can lie before the period
     * @param endsOn last day it holds, or null when it is open; it can lie after the period. A raise makes a new contract, so a
     *        period can have two, one after the other
     * @param kind PERMANENT, FIXED, PART_TIME, TRAINEE or CASUAL
     * @param wageKind what {@code amount} is for: one MONTHLY, WEEKLY or DAILY wage, or one hour for HOURLY
     * @param amount the agreed gross wage for one such unit, before anything is added or taken off; null when nobody filled it in
     * @param currency the currency of the amount, or null when there is no amount
     */
    record Contract(UUID id, LocalDate startsOn, LocalDate endsOn, String kind, String wageKind, BigDecimal amount, String currency) {}

    /**
     * One day on which the person was employed.
     *
     * @param shift the planned shift's name, or null when nothing was planned
     * @param plannedMinutes the planned shift from start to end, less its unpaid break, before any leave is taken off; 0 on a day off
     * @param expectedMinutes the planned minutes less approved leave: all of it for a full day, half for a half day
     * @param presentMinutes time between arriving and leaving, added up over the day. Time before the shift starts is left out,
     *        unless the shift says it counts. A time with no arrival or no leaving counts as 0, see {@code incomplete}
     * @param workedMinutes present minutes less the unpaid break. Pauses the person clocked out for are taken off the break, and the
     *        break is only taken off time beyond half of the shift. On a day with no planned shift no break is taken off
     * @param lateMinutes from the start of the shift, or from midday of the shift after leave in its first half, until the first arrival.
     *        0 when that is within the shift's free minutes; otherwise all of it, the free minutes included
     * @param earlyMinutes from the last leaving until the end of the shift, or its midday before leave in the second half, by the same rule
     * @param overtimeMinutes worked minutes above the expected minutes. On a day off or free holiday that is all worked time. 0 when it is
     *        less than the shift's "overtime counts from", and 0 on a day for which the company planned neither work nor a day off
     * @param dayOff the person's week or roster has no work on this day, and it is not a holiday
     * @param holiday the holiday's name, or null. Somebody with a roster line works on a holiday; then {@code shift} is filled in too
     * @param paidLeave approved leave of paid types on this day: 0, 0.5 or 1. Leave that counts all days also falls on days off
     * @param unpaidLeave the same for unpaid types
     * @param absent the part of a planned day that has ended with neither attendance nor leave: 0, 0.5 or 1. An incomplete day is not absent
     * @param incomplete an arrival or leaving is missing. Have it corrected before paying, because its minutes are not counted
     */
    record Day(LocalDate date, String shift, int plannedMinutes, int expectedMinutes, int presentMinutes, int workedMinutes, int lateMinutes, int earlyMinutes,
            int overtimeMinutes, boolean dayOff, String holiday, BigDecimal paidLeave, BigDecimal unpaidLeave, BigDecimal absent, boolean incomplete) {}

    /** Approved leave days of one type that fall in the period, in days and halves. */
    record Leave(UUID leaveTypeId, String name, boolean paid, BigDecimal days) {}

    /**
     * An approved expense claim that was not paid back yet on the moment of asking, whatever day its expenses are from.
     *
     * @param amount what the company owes the person, tax included
     * @param approvedOn on or before the last day of the period
     */
    record Claim(UUID id, String number, LocalDate approvedOn, BigDecimal amount, String currency) {}

    /**
     * A benefit that goes through the wages, for the days it does.
     *
     * @param employeePays the person's part of a whole month
     * @param companyPays the company's part of a whole month
     */
    record Benefit(UUID id, String name, LocalDate from, LocalDate to, BigDecimal employeePays, BigDecimal companyPays) {}

    /**
     * The days added up.
     *
     * @param plannedDays days with a planned shift, before leave
     * @param workedDays days with any present minutes, also days off and holidays. A half day counts as one
     * @param workedMinutes see {@link Day}; includes the overtime
     * @param overtimeMinutes all overtime, including the two below
     * @param dayOffMinutes the part of the worked minutes that fell on days off
     * @param holidayMinutes the part of the worked minutes that fell on holidays, with or without a planned shift
     * @param daysOff days off, without holidays
     * @param holidays holidays, whether they would have been a working day or not
     */
    record Totals(int plannedDays, int workedDays, int plannedMinutes, int expectedMinutes, int workedMinutes, int lateMinutes, int earlyMinutes, int overtimeMinutes,
            int dayOffMinutes, int holidayMinutes, int daysOff, int holidays, BigDecimal paidLeave, BigDecimal unpaidLeave, BigDecimal absentDays, int incompleteDays) {}

    /** @param days only days on which the person was employed, from joining to leaving */
    record Period(UUID employeeId, String code, String name, UUID contactId, LocalDate joinedOn, LocalDate leftOn, List<Contract> contracts, List<Day> days, Totals totals,
            List<Leave> leave, List<Claim> claims, List<Benefit> benefits) {}

    /** Everybody who was employed on at least one day of the period, by name. */
    List<UUID> employed(LocalDate from, LocalDate to);

    /**
     * Needs the permission {@link Hr#SEE_SALARY}, and logs that the person who is acting saw the wage.
     *
     * @param reason shown in that log, such as "Pay run January 2027"
     */
    Period of(UUID employee, LocalDate from, LocalDate to, String reason);

    /** What is left of each kind of leave after this day. A kind may be below zero. */
    List<Leave> leaveLeft(UUID employee, LocalDate on);

    /** The person's bank details as they were typed, or an empty map. Needs {@link Hr#SEE_BANK}, and is logged too. */
    java.util.Map<String, String> bank(UUID employee, String reason);

    /**
     * Marks approved claims as paid back, for example with the wages, and publishes {@link ClaimRepaid} for each. The caller has checked
     * its own permission. Stops with a problem, and changes nothing, when one of them was already paid.
     *
     * @param how BANK, CASH, WALLET or PAYROLL
     */
    void repaid(Collection<UUID> claims, LocalDate on, String how, String reference);
}
