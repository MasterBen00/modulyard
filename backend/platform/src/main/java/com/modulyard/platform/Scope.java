package com.modulyard.platform;

/** Which records a permission covers, from narrowest to widest. */
public enum Scope {
    OWN, TEAM, BRANCH, ALL;

    public boolean covers(Scope other) {
        return compareTo(other) >= 0;
    }

    static Scope wider(Scope a, Scope b) {
        return a.covers(b) ? a : b;
    }
}
