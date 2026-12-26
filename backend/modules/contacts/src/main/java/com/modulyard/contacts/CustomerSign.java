package com.modulyard.contacts;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Something a module knows that says a customer may leave, such as an unpaid invoice. A module offers it as a bean, and the CRM
 * works out how each customer is doing from all of them.
 *
 * @param permission who may read the words. Everybody else only sees that there is something
 */
public record CustomerSign(String permission, Finder finder) {

    /** @param points how much it takes from 100 */
    public record Found(UUID contact, int points, String text) {}

    @FunctionalInterface
    public interface Finder {
        /** @param contact only this one, or null for all */
        List<Found> find(LocalDate today, UUID contact);
    }
}
