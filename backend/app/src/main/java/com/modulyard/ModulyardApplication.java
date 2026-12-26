package com.modulyard;

import com.modulyard.platform.SampleData;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;

// Two modules may both have a class called Orders, so parts are known by their full name.
@SpringBootApplication(nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public class ModulyardApplication {

    public static void main(String[] args) {
        var application = new SpringApplication(ModulyardApplication.class);
        if (!List.of(args).contains("sample-data")) {
            application.run(args);
            return;
        }
        application.setWebApplicationType(WebApplicationType.NONE);
        try (var context = application.run(args)) {
            boolean added = context.getBean(SampleData.class).load();
            System.out.println(added ? "Sample companies added." : "The sample companies were already there.");
        }
    }
}
