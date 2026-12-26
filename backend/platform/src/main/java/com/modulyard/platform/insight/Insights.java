package com.modulyard.platform.insight;

import java.util.List;

/**
 * Everything a module adds to the morning summary, the health check, dashboards and the undo page. Provide one as a Spring bean.
 *
 * @param dashboard the module's ready-made dashboard, or null
 */
public record Insights(String module, List<Watch> watches, List<Figure> figures, List<Undo> undos, Dashboard dashboard) {}
