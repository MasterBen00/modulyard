package com.modulyard.crm.internal;

import com.modulyard.crm.Crm;
import com.modulyard.platform.MoveIn;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MovingDeals {

    @Bean
    MoveIn dealsMoveIn() {
        var columns = MoveIn.columns("Opportunity name", "name", "Deal name", "name", "Name", "name", "Customer", "contactId", "Company", "contactId", "Contact", "contactId",
                "Person to talk to", "personId", "Stage", "stageId", "Expected revenue", "value", "Deal value", "value", "Value", "value",
                "Probability", "chance", "Chance %", "chance", "Expected closing", "expectedOn", "Close date", "expectedOn", "Expected on", "expectedOn",
                "Next step", "nextStep", "Next step on", "nextStepOn", "Notes", "note");
        var how = "Export open deals with Deal name, Customer, Stage, Value, Chance %, Expected on and Next step.";
        return MoveIn.of(Crm.DEAL, 70, "Open deals", "Bring in your contacts first. Use a list of deals you are still working on.",
                new MoveIn.From("SUITE.deals", "Open deals", how, columns),
                new MoveIn.From("SHEET.deals", "Open deals", how, columns));
    }
}
