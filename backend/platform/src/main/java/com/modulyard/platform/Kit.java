package com.modulyard.platform;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a starter kit adds to an app, read from kit.json. An app made without a kit has none of it.
 *
 * @param samples the sample companies that suit this kind of business; empty means all of them
 * @param roles added to each new company, next to Owner, Manager and Staff
 */
public record Kit(String title, List<String> samples, List<Role> roles) {

    public static final Kit NONE = new Kit(null, List.of(), List.of());

    /** @param permissions patterns such as "sales.*.view" to OWN, TEAM, BRANCH, ALL or NONE. The last pattern that fits a permission counts. */
    public record Role(String name, Map<String, String> permissions) {

        public Map<String, Scope> choose(List<ModuleManifest> modules) {
            var chosen = new LinkedHashMap<String, Scope>();
            for (var module : modules) for (var permission : module.permissions()) {
                String scope = null;
                for (var rule : permissions.entrySet()) if (fits(rule.getKey(), permission.key())) scope = rule.getValue();
                if (scope != null && !scope.equals("NONE")) chosen.put(permission.key(), permission.scoped() ? Scope.valueOf(scope) : Scope.ALL);
            }
            return chosen;
        }

        public static boolean fits(String pattern, String permission) {
            return permission.matches(java.util.Arrays.stream(pattern.split("[*]", -1)).map(java.util.regex.Pattern::quote).collect(java.util.stream.Collectors.joining(".*")));
        }
    }
}
