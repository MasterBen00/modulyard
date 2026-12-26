package com.modulyard.platform.internal.modules;

import com.modulyard.platform.ModuleTables;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Updates the core's tables, then each module's, in the order they depend on each other. */
@Configuration
class ModuleMigrations {

    @Bean
    static FlywayMigrationStrategy migrations(List<ModuleTables> modules) {
        return core -> {
            core.migrate();
            for (var module : inOrder(modules)) {
                Flyway.configure().configuration(core.getConfiguration()).locations("classpath:db/migration/" + module.schema())
                        .schemas(module.schema()).defaultSchema(module.schema()).createSchemas(true).load().migrate();
            }
            try (var connection = core.getConfiguration().getDataSource().getConnection(); var statement = connection.createStatement()) {
                statement.execute("SELECT platform.rules_skip_copies()");
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException("The rules of the tables could not be prepared for copies of a company", e);
            }
        };
    }

    static List<ModuleTables> inOrder(List<ModuleTables> modules) {
        var left = new ArrayList<>(modules);
        var ready = new ArrayList<ModuleTables>();
        Set<String> done = new HashSet<>(Set.of("platform"));
        while (!left.isEmpty()) {
            var next = left.stream().filter(m -> done.containsAll(m.after())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("These modules need tables that are missing, or need each other: " + left));
            left.remove(next);
            ready.add(next);
            done.add(next.schema());
        }
        return ready;
    }
}
