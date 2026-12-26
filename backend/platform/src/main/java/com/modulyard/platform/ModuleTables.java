package com.modulyard.platform;

import java.util.List;

/**
 * Says that a module has tables. Provide it from a static bean method.
 * Its changes are read from db/migration/ plus the schema name, and numbered separately from other modules.
 *
 * @param after schemas whose tables this module refers to
 */
public record ModuleTables(String schema, List<String> after) {}
