package com.modulyard.accounting;

import com.modulyard.platform.records.Rec;

/** Lets another module stop an invoice or bill from being posted, by throwing a Problem that says why. Provide it as a bean. */
public interface DocumentCheck {
    void beforePosting(String type, Rec document);
}
