package com.modulyard.platform;

import java.time.LocalDate;

/**
 * Work a module does once a day for each company, in the early morning there. Provide it as a bean.
 * It can run again after a crash, so running it twice for the same day must be harmless.
 */
public interface Daily {
    void run(LocalDate today);
}
