package com.modulyard.inventory;

import java.util.List;
import java.util.UUID;

/** Stock from an inter-warehouse transfer is available at the destination. */
public record TransferArrived(UUID warehouse, List<UUID> items) {}
