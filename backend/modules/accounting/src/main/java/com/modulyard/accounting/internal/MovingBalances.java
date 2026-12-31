package com.modulyard.accounting.internal;

import com.modulyard.platform.MoveIn;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MovingBalances {

    @Bean
    MoveIn balancesMoveIn() {
        return MoveIn.page("/accounting/settings", "accounting", 40, "Account balances and unpaid invoices",
                "Bring your trial balance and a list of unpaid invoices and bills. If you brought in goods above, put their value on the Opening balances account in the trial balance.");
    }
}
