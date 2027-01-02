package com.modulyard.platform.internal.access;

import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PlatformModule {

    static final String EDIT_COMPANY = "platform.company.edit";
    static final String VIEW_MEMBERS = "platform.members.view";
    static final String MANAGE_MEMBERS = "platform.members.manage";
    static final String MANAGE_ROLES = "platform.roles.manage";

    static final String MANAGE_KEYS = "platform.api_keys.manage";
    public static final String MANAGE_JOBS = "platform.jobs.manage";
    public static final String MANAGE_AUTOMATIONS = "platform.automations.manage";
    public static final String MANAGE_CONNECTIONS = "platform.connections.manage";

    public static final String USE_HELPER = "platform.helper.use";
    public static final String USE_ASSISTANTS = "platform.assistants.use";

    @Bean
    ModuleManifest platformManifest() {
        return new ModuleManifest("platform", "Company and access", List.of(), List.of(
                new Permission(EDIT_COMPANY, "Change company settings", false),
                new Permission(VIEW_MEMBERS, "See members", false),
                new Permission(MANAGE_MEMBERS, "Invite and manage members", false),
                new Permission(MANAGE_ROLES, "Manage roles", false),
                new Permission(MANAGE_KEYS, "Manage API keys", false),
                new Permission(MANAGE_JOBS, "See background work and try it again", false),
                new Permission(MANAGE_CONNECTIONS, "Manage connections to other services", false),
                new Permission(MANAGE_AUTOMATIONS, "Manage automation rules", false),
                new Permission(USE_HELPER, "Use the AI helper", false),
                new Permission(USE_ASSISTANTS, "Connect an own AI assistant", false)));
    }
}
