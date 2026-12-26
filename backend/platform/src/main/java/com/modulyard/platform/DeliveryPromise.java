package com.modulyard.platform;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Says when goods can be at an address, from what the company's own drivers can really do. Provided by the module with the drivers. */
public interface DeliveryPromise {

    /**
     * The first day with room, or null when nobody can say.
     *
     * @param weight in kg, or null when it is not known
     */
    LocalDate first(String address, BigDecimal weight, LocalDate earliest);
}
