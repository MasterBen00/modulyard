package com.modulyard.platform;

import java.util.List;
import java.util.UUID;

/** Charts about one customer that the company shows them on their own page. Provide it as a bean. */
public interface OutsideCharts {

    /** @param address works for an hour */
    record Shown(String title, String address) {}

    /** The module it belongs to. Nothing is shown while a company has that module switched off. */
    String module();

    List<Shown> charts(UUID contact);
}
