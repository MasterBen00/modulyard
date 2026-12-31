package com.modulyard.assets.internal;

import com.modulyard.accounting.Ledger;
import com.modulyard.assets.Assets;
import com.modulyard.platform.Actor;
import com.modulyard.platform.MoveIn;
import com.modulyard.platform.Problem;
import com.modulyard.platform.records.Records;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MovingAssets {

    @Bean
    MoveIn assetsMoveIn(Records records, Values values, Ledger ledger) {
        var columns = MoveIn.columns("Asset name", "name", "Name", "name", "Asset category", "categoryId", "Category", "categoryId", "Serial number", "serial", "Make and model", "model",
                "Purchase date", "boughtOn", "Bought on", "boughtOn", "Supplier", "supplierId", "Place", "placeId", "Cost", "cost", "Original cost", "cost",
                "Start date", "valuedOn", "Value recorded on", "valuedOn", "Accumulated depreciation", "depreciated", "Written off already", "depreciated", "Depreciated", "depreciated", "Note", "note");
        var how = "Use Asset name, Category, Cost, Start date and Accumulated depreciation. Use the day you start keeping the asset here for its opening value.";
        return MoveIn.of(Assets.ASSET, 60, "Fixed assets", "Set up asset categories first. If these assets are in your trial balance, put their value after depreciation on the Opening balances account.",
                new MoveIn.From("SUITE.assets", "Fixed assets", how, columns),
                new MoveIn.From("SHEET.assets", "Fixed assets", how, columns))
                .also(Set.of("cost", "valuedOn", "depreciated"), (id, input) -> {
                    Actor.current().require(Values.POST);
                    var asset = records.lock(Assets.ASSET, id);
                    var date = date((String) input.get("valuedOn"));
                    values.start(asset, new Values.Start(false, "OPENING", null, amount((String) input.get("cost"), "cost"),
                            amount((String) input.get("depreciated"), "depreciated"), ledger.account("OPENING"), date, null));
                }, asset -> {
                    if (asset.get("valueFrom") == null) return;
                    Actor.current().require(Values.POST);
                    values.undo(asset);
                });
    }

    private static BigDecimal amount(String text, String field) {
        if (text == null) return null;
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw Problem.invalidField(field, "Enter a number.");
        }
    }

    private static LocalDate date(String text) {
        if (text == null) return null;
        try {
            var date = LocalDate.parse(text);
            if (date.getYear() >= 1800 && date.getYear() <= 2200) return date;
        } catch (DateTimeParseException ignored) {}
        throw Problem.invalidField("valuedOn", "Write the date as year-month-day, between 1800 and 2200.");
    }
}
