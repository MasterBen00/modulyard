package com.modulyard.catalogue.internal;

import static com.modulyard.catalogue.Catalogue.BRAND;
import static com.modulyard.catalogue.Catalogue.CATEGORY;
import static com.modulyard.catalogue.Catalogue.ITEM;
import static com.modulyard.catalogue.Catalogue.PRICE_LIST;
import static com.modulyard.catalogue.Catalogue.TAX_GROUP;
import static com.modulyard.catalogue.Catalogue.UNIT;

import com.modulyard.contacts.Contacts;
import com.modulyard.platform.ModuleManifest;
import com.modulyard.platform.ModuleManifest.Permission;
import com.modulyard.platform.ModuleTables;
import com.modulyard.platform.records.Field;
import com.modulyard.platform.records.Field.Kind;
import com.modulyard.platform.records.RecordType;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CatalogueTypes {

    static final String SEE_COST = "catalogue.cost.view";

    @Bean
    com.modulyard.platform.Approvable.Category approvalsByCategory() {
        return new com.modulyard.platform.Approvable.Category(CATEGORY);
    }

    @Bean
    static ModuleTables catalogueTables() {
        return new ModuleTables("catalogue", List.of("contacts"));
    }

    @Bean
    RecordType item(ItemRules rules, Launches launches) {
        return new RecordType(ITEM, "Item", "Items", "catalogue.item", "name",
                Field.text("name", "Name").asRequired().searchable(),
                Field.text("code", "Code").searchable(),
                Field.choice("kind", "Kind", "GOODS", "Goods", "SERVICE", "Service", "BUNDLE", "Bundle", "NON_STOCK", "Not counted in stock").asRequired(),
                Field.choice("state", "State", "DRAFT", "Draft", "ACTIVE", "Active", "DISCONTINUED", "Discontinued").asRequired(),
                Field.link("categoryId", "Category", CATEGORY),
                Field.link("brandId", "Brand", BRAND).hiddenInList(),
                Field.link("unitId", "Counted in", UNIT).asRequired().hiddenInList(),
                Field.text("barcode", "Barcode").searchable().hiddenInList(),
                Field.of("salesPrice", "Sales price", Kind.MONEY),
                Field.of("launchOn", "Scheduled release date", Kind.DATE).hiddenInList(),
                Field.link("launchRequestedById", "Release requested by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.link("launchApprovedById", "Release approved by", Field.MEMBER).asReadOnly().hiddenInList(),
                Field.of("launchedAt", "Released at", Kind.MOMENT).asReadOnly().hiddenInList(),
                Field.of("cost", "Cost", Kind.MONEY).hiddenInList().sensitive(SEE_COST),
                Field.link("taxGroupId", "Tax", TAX_GROUP).hiddenInList(),
                Field.of("tags", "Tags", Kind.TAGS),
                Field.link("variantOfId", "Variant of", ITEM).asReadOnly().hiddenInList(),
                Field.text("variant", "Variant").asReadOnly().hiddenInList(),
                Field.of("description", "Description", Kind.LONG_TEXT).hiddenInList(),
                Field.of("warrantyMonths", "Warranty, in months", Kind.WHOLE_NUMBER).hiddenInList(), Field.of("warrantyTerms", "What the warranty covers", Kind.LONG_TEXT).hiddenInList(),
                Field.of("comesOn", "First comes on. Until then it can be ordered ahead", Kind.DATE).hiddenInList(), Field.of("preorderMost", "Take orders ahead for at most so many", Kind.DECIMAL).hiddenInList(),
                Field.link("replacedById", "Sell this instead", ITEM).hiddenInList(),
                Field.of("weight", "Weight of one, in kg", Kind.DECIMAL).hiddenInList(), Field.of("volume", "Volume of one, in litres", Kind.DECIMAL).hiddenInList(),
                Field.lines("papers", "Certificates and papers", "catalogue.item_paper", Field.text("name", "Paper").asRequired(), Field.of("validUntil", "Valid until", Kind.DATE), Field.text("number", "Number"), Field.text("issuer", "Given by")),
                Field.lines("packs", "Packs", "catalogue.item_pack",
                        Field.link("unitId", "Unit", UNIT).asRequired(),
                        Field.of("quantity", "Holds", Kind.DECIMAL),
                        Field.text("barcode", "Barcode"),
                        Field.of("price", "Own price", Kind.MONEY)),
                Field.lines("options", "Options for variants", "catalogue.item_option",
                        Field.text("name", "Option").asRequired(),
                        Field.of("choices", "Choices", Kind.TAGS).asRequired()),
                Field.lines("parts", "In this bundle", "catalogue.bundle_part",
                        Field.link("itemId", "Item", ITEM).asRequired(),
                        Field.of("quantity", "Quantity", Kind.DECIMAL).asRequired()))
                .beforeSave(d -> { rules.check(d); launches.check(d); }).afterSave(rules::saveBarcodes)
                .lockedWhen(launches::locked)
                .action(new RecordType.Action("approve_launch", "Approve scheduled release", Launches.APPROVE, true,
                        r -> launches.pending(r) && r.get("launchApprovedById") == null && r.is("state", "DRAFT"), launches::approve))
                .action(new RecordType.Action("cancel_launch", "Cancel scheduled release", Launches.APPROVE, true, launches::pending, launches::cancel));
    }

    @Bean
    RecordType category(TreeRules trees) {
        return RecordType.forSetUp(CATEGORY, "Category", "Categories", "catalogue.category", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.link("parentId", "Inside", CATEGORY),
                Field.of("minMargin", "Least margin, % of the price. Empty to take it from the category above", Kind.DECIMAL).sensitive(SEE_COST)).beforeSave(trees::checkCategory);
    }

    @Bean
    RecordType brand() {
        return RecordType.forSetUp(BRAND, "Brand", "Brands", "catalogue.brand", "name", Field.text("name", "Name").asRequired().searchable());
    }

    @Bean
    RecordType unit(TreeRules trees) {
        return RecordType.forSetUp(UNIT, "Unit", "Units", "catalogue.unit", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.text("symbol", "Short name").asRequired(),
                Field.of("decimals", "Digits after the point", Kind.WHOLE_NUMBER).hiddenInList(),
                Field.of("factor", "Is this many", Kind.DECIMAL), Field.link("baseUnitId", "Of this unit", UNIT)).beforeSave(trees::checkUnit);
    }

    @Bean
    RecordType taxGroup(TreeRules trees) {
        return RecordType.forSetUp(TAX_GROUP, "Tax group", "Tax groups", "catalogue.tax_group", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.of("notClaimable", "Cannot be claimed back on purchases", Kind.YES_NO).hiddenInList(), Field.text("source", "Where the rate is published"),
                Field.lines("rates", "Rates", "catalogue.tax_rate",
                        Field.of("startsOn", "From", Kind.DATE).asRequired(), Field.of("percent", "Percent", Kind.DECIMAL).asRequired()))
                .beforeSave(trees::checkTax);
    }

    @Bean
    RecordType priceList(TreeRules trees, MarginLimits limits) {
        return RecordType.forSetUp(PRICE_LIST, "Price list", "Price lists", "catalogue.price_list", "name",
                Field.text("name", "Name").asRequired().searchable(), Field.text("currencyCode", "Currency"),
                Field.of("startsOn", "From", Kind.DATE), Field.of("endsOn", "Until", Kind.DATE),
                Field.choice("state", "State", "ACTIVE", "In use", "WAITING", "Waits for approval", "REFUSED", "Not approved").asReadOnly(),
                Field.of("roundTo", "Round worked out prices to, such as 0.5", Kind.DECIMAL).hiddenInList(), Field.of("keepMargin", "Raise prices to the least margin of their category", Kind.YES_NO).hiddenInList(),
                Field.of("customerTags", "For customers tagged", Kind.TAGS), Field.of("everyone", "For everyone", Kind.YES_NO), Field.of("chosenOnly", "Only where it is chosen, such as for a shop", Kind.YES_NO).hiddenInList(),
                Field.lines("customers", "For these customers", "catalogue.price_list_customer", Field.link("contactId", "Customer", Contacts.CONTACT).asRequired()),
                Field.lines("rules", "Prices", "catalogue.price_rule",
                        Field.link("itemId", "Item", ITEM), Field.link("categoryId", "Or category", CATEGORY),
                        Field.of("minQuantity", "From quantity", Kind.DECIMAL), Field.of("price", "Price", Kind.MONEY), Field.of("discount", "Or % off", Kind.DECIMAL), Field.of("markup", "Or % on top of the cost", Kind.DECIMAL)))
                .beforeSave(trees::checkPriceList).afterSave(limits::saved);
    }

    @Bean
    ModuleManifest catalogueManifest(RecordType item, RecordType category, RecordType brand, RecordType unit, RecordType taxGroup, RecordType priceList) {
        return new ModuleManifest("catalogue", "Items and prices", List.of("contacts"), Stream.concat(
                Stream.of(new Permission(SEE_COST, "See what items cost", false),
                        new Permission(Launches.APPROVE, "Approve scheduled item releases", false, ModuleManifest.Staff.NOTHING)),
                Stream.of(item, category, brand, unit, taxGroup, priceList).flatMap(t -> t.permissions().stream())).toList());
    }
}
