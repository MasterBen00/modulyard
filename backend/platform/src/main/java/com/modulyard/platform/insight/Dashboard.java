package com.modulyard.platform.insight;

import java.util.List;
import java.util.Map;

/** A page of figures and charts. */
public record Dashboard(String title, List<Widget> widgets) {

    /**
     * @param kind NUMBER, TREND, TARGET or REPORT
     * @param figure the key of a {@link Figure}, for all but REPORT
     * @param report the key of a module's report, or the id of a saved one
     * @param answers for the report's questions
     * @param look LINE or BAR for a trend; TABLE or BAR for a report
     * @param width 1 to 4 columns; @param height 1 to 3 rows
     */
    public record Widget(String kind, String title, String figure, String report, Map<String, String> answers, String look, int width, int height) {
        public static Widget number(String figure) { return new Widget("NUMBER", null, figure, null, Map.of(), null, 1, 1); }
        public static Widget trend(String figure, String look) { return new Widget("TREND", null, figure, null, Map.of(), look, 2, 2); }
        public static Widget target(String figure) { return new Widget("TARGET", null, figure, null, Map.of(), null, 1, 1); }
        public static Widget report(String report, String look, Map<String, String> answers) { return new Widget("REPORT", null, null, report, answers, look, 2, 2); }
    }
}
