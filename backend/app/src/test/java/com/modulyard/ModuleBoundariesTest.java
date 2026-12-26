package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModuleBoundariesTest {

    @Test
    void modulesUseOnlyEachOthersPublicCode() {
        var modules = ApplicationModules.of(ModulyardApplication.class);

        // Without this, the check would also pass if it found no modules at all.
        assertThat(modules.getModuleByName("platform")).isPresent();
        modules.verify();
    }
}
