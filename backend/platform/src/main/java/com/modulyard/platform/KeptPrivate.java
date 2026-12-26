package com.modulyard.platform;

import java.util.Set;

/**
 * What the AI helper never reads, even for people who may see it: everything it reads leaves the app. Provide it as a bean.
 *
 * @param keys keys of record types and reports; one that ends with a dot closes everything that starts with it
 */
public record KeptPrivate(Set<String> keys) {
    public boolean holds(String key) { return keys.stream().anyMatch(k -> k.endsWith(".") ? key.startsWith(k) : k.equals(key)); }
}
