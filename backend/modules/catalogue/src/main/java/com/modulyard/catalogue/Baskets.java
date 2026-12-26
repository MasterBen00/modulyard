package com.modulyard.catalogue;

/** A bean from a module that sells, so the catalogue can learn what is bought together. */
public interface Baskets {

    /** Selects basket (uuid), item (uuid) and day (date) of everything sold. Row level security keeps it inside the company. */
    String sql();
}
