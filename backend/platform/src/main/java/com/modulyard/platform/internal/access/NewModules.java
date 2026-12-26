package com.modulyard.platform.internal.access;

import com.modulyard.platform.Actor;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** When the app starts with a module it did not have before, people in existing companies can use it without somebody changing their roles first. */
@Component
class NewModules {

    private final Companies companies;
    private final TransactionTemplate transaction;

    NewModules(Companies companies, TransactionTemplate transaction) {
        this.companies = companies;
        this.transaction = transaction;
    }

    @EventListener(ApplicationStartedEvent.class)
    void welcome() {
        for (var company : transaction.execute(t -> companies.withNewModules())) {
            try (var ignored = Actor.enter(Actor.system(company))) {
                transaction.executeWithoutResult(t -> companies.welcomeNewModules());
            }
        }
    }
}
