package com.modulyard.platform;

import java.util.UUID;

/** Published inside the same transaction when everybody approved, or when one person refused. Listeners run with module rights. */
public record ApprovalDecided(String type, UUID id, boolean approved, String note) {}
