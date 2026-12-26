package com.modulyard.catalogue;

import java.util.Map;
import java.util.UUID;

/** How many days it usually takes from ordering an item until it is here. Provide it as a bean when a module knows. */
public interface DeliveryDays {
    Map<UUID, Integer> usual();
}
