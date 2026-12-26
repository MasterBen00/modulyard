package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CatalogueMoveInTest extends IntegrationTest {

    private static final String ITEM = "catalogue.item";
    @Autowired JobWorker worker;

    @Test
    void itemsBringTheirCategoriesAndUnits() {
        var desk = new MoveDesk(signUp("Owner"), worker);
        var export = desk.upload(ITEM, """
                Name,Internal Reference,Product Type,Product Category,Unit of Measure,Sales Price,Cost,Active
                Desk,D-1,Storable Product,All / Office / Furniture,Units,"1,250.00",800,True
                Chair,C-1,Goods,All / Office / Furniture,Units,99.5,40,False
                Assembly,A-1,Service,All,Hours,30,0,True
                """);
        assertThat(export.get("source").asString()).isEqualTo("SUITE.products");
        var done = desk.bring(export, Map.of());
        assertThat(done.get("problems").toString()).isEqualTo("[]");
        assertThat(done.get("added").asInt()).isEqualTo(3);
        var item = desk.one(ITEM, "Desk");
        assertThat(item.get("values").get("salesPrice").asDouble()).isEqualTo(1250);
        assertThat(item.get("values").get("kind").asString()).isEqualTo("GOODS");
        assertThat(item.toString()).contains("Furniture");
        assertThat(desk.one("catalogue.category", "Furniture")).isNotNull();
        assertThat(desk.one("catalogue.unit", "Units")).isNotNull();
        assertThat(desk.one(ITEM, "Chair").get("values").get("state").asString()).isEqualTo("DISCONTINUED");
        assertThat(desk.one(ITEM, "Assembly").get("values").get("kind").asString()).isEqualTo("SERVICE");

        desk.bring(desk.upload(ITEM, "ID,Item Code,Item Name,Item Group,Default Unit of Measure,Maintain Stock,Standard Selling Rate,Disabled\nTEA,TEA,Black tea,Drinks,Nos,1,5,0\nFEE,FEE,,Fees,Nos,0,2,0\n"), Map.of());
        assertThat(desk.one(ITEM, "Black tea").get("values").get("code").asString()).isEqualTo("TEA");
        assertThat(desk.one(ITEM, "FEE").get("values").get("kind").asString()).isEqualTo("NON_STOCK");
    }
}
