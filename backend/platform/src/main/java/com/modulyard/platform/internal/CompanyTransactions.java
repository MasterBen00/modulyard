package com.modulyard.platform.internal;

import com.modulyard.platform.Actor;
import com.modulyard.platform.Problem;
import com.modulyard.platform.internal.transfer.ImportCheck;
import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Tells PostgreSQL which company and person each transaction is for. */
@Configuration
class CompanyTransactions {

    @Bean
    JdbcTransactionManager transactionManager(DataSource dataSource) {
        return new Manager(dataSource);
    }

    private static final class Manager extends JdbcTransactionManager {

        Manager(DataSource dataSource) {
            super(dataSource);
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            if (ImportCheck.active()) throw Problem.invalid("This record starts separate work and cannot be checked.");
            super.doBegin(transaction, definition);
            var actor = Actor.find();
            var holder = (ConnectionHolder) TransactionSynchronizationManager.getResource(obtainDataSource());
            // "true" limits the values to this transaction, so a pooled connection never keeps them.
            try (var set = holder.getConnection().prepareStatement(
                    "SELECT set_config('modulyard.company_id', ?, true), set_config('modulyard.user_id', ?, true), set_config('modulyard.key_role', ?, true)")) {
                set.setString(1, text(actor.map(Actor::companyId).orElse(null)));
                set.setString(2, text(actor.map(Actor::userId).orElse(null)));
                set.setString(3, text(actor.map(Actor::keyRole).orElse(null)));
                set.execute();
                if (actor.map(Actor::held).orElse(false)) try (var only = holder.getConnection().createStatement()) {
                    only.execute("SET LOCAL transaction_read_only = on");
                }
            } catch (SQLException e) {
                doCleanupAfterCompletion(transaction);
                throw translateException("Choose company", e);
            }
        }

        private static String text(UUID id) {
            return id == null ? "" : id.toString();
        }
    }
}
