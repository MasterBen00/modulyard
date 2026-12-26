package com.modulyard.hr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Published in the same transaction when an expense claim was approved, so the company now owes this money.
 *
 * @param contactId the employee's contact card, or null when none was chosen
 */
public record ClaimApproved(UUID claimId, String number, UUID employeeId, UUID contactId, BigDecimal amount, String currency, LocalDate approvedOn) {}
