package com.modulyard.platform.records;

import java.util.UUID;

/** Puts a file on a record, as if somebody added it there. For files that come by mail or from an outside service. */
public interface RecordFiles {

    /**
     * Checks no access: do that first. The file goes away again when the transaction is not saved.
     *
     * @throws com.modulyard.platform.Problem when this kind of file is not taken, or its contents are something else
     */
    UUID add(String type, UUID record, String name, byte[] content);
}
