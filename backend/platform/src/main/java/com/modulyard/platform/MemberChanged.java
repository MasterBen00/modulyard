package com.modulyard.platform;

import java.util.UUID;

/**
 * Sent after somebody's access to the company was changed, suspended or removed, in the same transaction. For modules that keep something open
 * for a person, such as a live connection. Requests need nothing: access is read again for each one.
 */
public record MemberChanged(UUID userId) {}
