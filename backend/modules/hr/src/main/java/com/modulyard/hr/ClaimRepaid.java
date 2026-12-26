package com.modulyard.hr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Published in the same transaction when an approved expense claim was marked as paid back. It happens once for each claim.
 *
 * @param contactId the employee's contact card, or null when none was chosen
 * @param how BANK, CASH, WALLET or PAYROLL
 */
public record ClaimRepaid(UUID claimId, String number, UUID employeeId, UUID contactId, BigDecimal amount, String currency, LocalDate paidOn, String how, String reference) {}
