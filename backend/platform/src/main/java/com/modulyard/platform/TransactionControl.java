package com.modulyard.platform;

import java.util.UUID;

/** Optional controls checked before a module commits a supported business action. */
public interface TransactionControl {
    void check(String type, UUID record, String action, boolean applying);
}
