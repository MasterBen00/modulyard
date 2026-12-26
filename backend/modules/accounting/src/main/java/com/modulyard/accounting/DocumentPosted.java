package com.modulyard.accounting;

import java.util.UUID;

/** Published when an invoice or bill of any kind is posted, inside the same transaction. A failing listener undoes the posting. */
public record DocumentPosted(String type, UUID id) {}
