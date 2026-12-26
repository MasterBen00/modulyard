package com.modulyard.accounting.internal;

import com.modulyard.platform.MoveIn;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MovingBalances {

    @Bean
    MoveIn balancesMoveIn() {
        return MoveIn.page("/accounting/settings", "accounting", 40, "Account balances and unpaid invoices",
                "Take the trial balance of the last day in the old software. Write what each customer owes and what you owe each supplier on a line of its own, with the invoice number and the due date. Leave the value of stock out if you brought the goods in above.");
    }
}
