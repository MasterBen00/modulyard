package com.modulyard.reports.internal;

import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleManifest.Staff;
import com.modulyard.platform.ModuleTables;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class ReportsModule {

    /** Everybody can make reports and dashboards for themselves. These are for what others see. */
    static final String SHARE = "reports.share";
    static final String UNUSUAL = "reports.unusual.view";
    static final String TARGETS = "reports.targets.edit";

    @Bean
    static ModuleTables reportTables() {
        return new ModuleTables("reports", List.of());
    }

    @Bean
    ModuleManifest reportsManifest() {
        return new ModuleManifest("reports", "Reports", List.of(), List.of(
                new Permission(SHARE, "Share reports and dashboards, and send reports to others", false).forStaff(Staff.NOTHING),
                new Permission(UNUSUAL, "Hear about figures that are far from usual", false).forStaff(Staff.NOTHING),
                new Permission(TARGETS, "Set targets", false).forStaff(Staff.NOTHING)));
    }
}
