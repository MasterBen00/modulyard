package com.modulyard.inventory.internal;

import com.modulyard.catalogue.Catalogue;
import com.modulyard.platform.ChatCommand;
import com.modulyard.platform.Company;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** {@code /stock} in the team chat. */
@Configuration
class HowMuch {

    private static final int MOST = 5;

    @Bean
    ChatCommand inventoryHowMuch(Records records, StockGoods goods, Company.Current companies) {
        return new ChatCommand("stock", "name of an item", "How much of an item is there", Catalogue.ITEM + ".view", text -> {
            if (text.length() < 2) throw Problem.invalidField("text", "Type the name of an item after /stock.");
            var found = records.find(Catalogue.ITEM, new Records.Query(text, List.of(new Records.Filter("kind", "is", "GOODS")), null, false, 0, MOST));
            var lines = new ArrayList<String>();
            var cards = new ArrayList<ChatCommand.Found>();
            for (var item : found.rows()) {
                var level = goods.level(item.id(), null);
                var next = level.nextOn() == null ? "" : ", next expected " + companies.get().date(level.nextOn());
                lines.add("- " + item.text("name") + ": " + companies.get().number(level.available()) + " free of " + companies.get().number(level.onHand()) + next);
                cards.add(new ChatCommand.Found(Catalogue.ITEM, item.id(), item.text("name")));
            }
            if (found.total() > MOST) lines.add("And " + (found.total() - MOST) + " more. Type more of the name.");
            return new ChatCommand.Answer(lines.isEmpty() ? "No item found for \"" + text + "\"." : String.join("\n", lines), cards);
        });
    }
}
