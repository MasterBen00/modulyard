package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Discount codes that one module gives out and others accept too, such as the till. */
public interface SharedCodes {

    /** @param least the goods must cost so much before the code; null for any amount */
    record Code(String code, String name, BigDecimal percent, LocalDate startsOn, LocalDate endsOn, BigDecimal least) {}

    /** Codes that take the same percent off everything, for every customer, and have not ended. */
    List<Code> codes(LocalDate today);
}
