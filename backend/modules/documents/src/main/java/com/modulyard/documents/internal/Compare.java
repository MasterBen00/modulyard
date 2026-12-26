package com.modulyard.documents.internal;

import java.util.ArrayList;
import java.util.List;

/** Finds the lines that differ between two texts. */
final class Compare {

    /** @param change SAME, ADDED or REMOVED */
    record Line(String change, String text) {}

    private static final int MOST = 2_000;

    private Compare() {}

    /** @return null when the texts differ in too many places to compare */
    static List<Line> lines(String before, String after) {
        var a = before.isEmpty() ? List.<String>of() : before.lines().toList();
        var b = after.isEmpty() ? List.<String>of() : after.lines().toList();
        int start = 0, end = 0, shorter = Math.min(a.size(), b.size());
        while (start < shorter && a.get(start).equals(b.get(start))) start++;
        while (end < shorter - start && a.get(a.size() - 1 - end).equals(b.get(b.size() - 1 - end))) end++;
        int n = a.size() - start - end, m = b.size() - start - end;
        if (n > MOST || m > MOST) return null;
        // How many lines the rest of both have in common.
        var same = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) same[i][j] = a.get(start + i).equals(b.get(start + j)) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
        var out = new ArrayList<Line>();
        // A few lines around the changes are enough to find the place.
        for (int k = Math.max(start - 2, 0); k < start; k++) out.add(new Line("SAME", a.get(k)));
        int i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && a.get(start + i).equals(b.get(start + j))) { out.add(new Line("SAME", a.get(start + i++))); j++; }
            else if (i < n && (j == m || same[i + 1][j] >= same[i][j + 1])) out.add(new Line("REMOVED", a.get(start + i++)));
            else out.add(new Line("ADDED", b.get(start + j++)));
        }
        for (int k = a.size() - end; k < Math.min(a.size() - end + 2, a.size()); k++) out.add(new Line("SAME", a.get(k)));
        return n == 0 && m == 0 ? List.of() : out;
    }
}
