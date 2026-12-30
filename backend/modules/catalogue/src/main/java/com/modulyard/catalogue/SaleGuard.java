package com.modulyard.catalogue;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;

/** Says what may not simply be sold, such as a medicine that needs a prescription. Any module may provide one as a bean. The till and the online store ask them all. */
public interface SaleGuard {

    enum Where { TILL, STORE }

    /** @param items how many of each, in its own unit; @return why not, for each item that may not be sold like this. Checks no permission. */
    Map<UUID, String> refuse(Map<UUID, BigDecimal> items, Where where);

    static Map<UUID, String> ask(ObjectProvider<SaleGuard> guards, Map<UUID, BigDecimal> items, Where where) {
        var all = new LinkedHashMap<UUID, String>();
        if (!items.isEmpty()) guards.orderedStream().forEach(g -> g.refuse(items, where).forEach(all::putIfAbsent));
        return all;
    }
}
