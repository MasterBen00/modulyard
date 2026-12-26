package com.modulyard;

import com.modulyard.platform.Approvable;
import com.modulyard.platform.OpenDocument;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Lets the core's own tests use approvals and open links, whichever modules an app has. */
@Configuration
class CoreTestTypes {

    @Bean Approvable testApprovable() { return new Approvable("organisation.department", "Departments"); }

    @Bean com.modulyard.platform.NumberSeries testNumbers() { return new com.modulyard.platform.NumberSeries("TEST", "Test numbers"); }

    @Bean
    OpenDocument testOpenDocument() {
        return new OpenDocument("organisation.department", r -> List.of(), List.of(new OpenDocument.Answer("yes", "Agree", true, r -> true, given -> {})));
    }
}
