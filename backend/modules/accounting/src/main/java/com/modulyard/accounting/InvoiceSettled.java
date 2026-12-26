package com.modulyard.accounting;

import java.util.UUID;

/** An invoice became fully paid, or is open again. */
public record InvoiceSettled(UUID invoice) {}
