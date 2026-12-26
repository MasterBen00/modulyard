package com.modulyard.platform;

import java.util.UUID;

/** Fills an empty install with invented companies for local work. */
public interface SampleData {

    /** @return false when the samples were already there */
    boolean load();

    /** Each module adds its own samples. It runs once per sample company, as that company's owner. */
    interface Part {
        /** Lower numbers run first, so contacts can exist before invoices. */
        int order();
        void load(String companyName);
    }

    /** Invented colleagues of the sample owner, for samples that need more than one person. Ask for it in a constructor. */
    interface People {
        /** Gives the same person each time. They sign in as first.last@modulyard.test, with the password of the sample owner. */
        UUID colleague(String name);
    }
}
