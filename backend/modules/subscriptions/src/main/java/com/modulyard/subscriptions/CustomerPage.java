package com.modulyard.subscriptions;

import java.util.UUID;

/** The private page where a customer sees and pays invoices, and changes, pauses or cancels. For modules of your own that sell with subscriptions. */
public interface CustomerPage {

    /** A new address of the page, for this customer only. Older ones keep working. Inside a transaction; checks no permission. */
    String link(UUID subscription);
}
