package com.modulyard.website.internal;

import com.modulyard.platform.Daily;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Puts pages online on the day somebody chose for them. */
@Component
class PageClock implements Daily {

    private final Pages pages;

    PageClock(Pages pages) { this.pages = pages; }

    @Override
    public void run(LocalDate today) { pages.publishDue(today); }
}
