package com.modulyard.catalogue;

import java.util.UUID;

/** Modules that count items provide this as a bean. Once an item is used, its units can no longer change. */
public interface ItemUse {
    boolean used(UUID item);
}
