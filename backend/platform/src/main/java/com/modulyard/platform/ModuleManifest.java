package com.modulyard.platform;

import java.util.List;

/**
 * What a module tells the core about itself. Each module provides one as a Spring bean.
 *
 * @param restricted true when most employees should not see this, such as the accounts. The Staff role then starts without it.
 */
public record ModuleManifest(String key, String title, List<String> needs, List<Permission> permissions, boolean restricted) {

    public ModuleManifest(String key, String title, List<String> needs, List<Permission> permissions) {
        this(key, title, needs, permissions, false);
    }

    /**
     * @param scoped true when the permission can be limited to own, team or branch records
     * @param staff what the ready-made Staff role gets
     */
    public record Permission(String key, String title, boolean scoped, Staff staff) {
        public Permission(String key, String title, boolean scoped) {
            this(key, title, scoped, Staff.USUAL);
        }

        public Permission forStaff(Staff staff) {
            return new Permission(key, title, scoped, staff);
        }
    }

    /**
     * USUAL: see and add all records, and change your own. OWN: only your own, such as hours. NOTHING: until a role allows it, such as how the company works.
     * SECRET: the ready-made Manager role does not get it either, such as salaries. Only the owner starts with it.
     */
    public enum Staff { USUAL, OWN, NOTHING, SECRET }
}
