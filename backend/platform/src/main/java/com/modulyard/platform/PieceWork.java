package com.modulyard.platform;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/** Says what people earned by the piece. Provided by the module where the pieces are made, and read by the one that pays. */
public interface PieceWork {

    /** What each person who signs in earned on these days, both included. People who earned nothing are left out. */
    Map<UUID, BigDecimal> earned(LocalDate from, LocalDate to);
}
