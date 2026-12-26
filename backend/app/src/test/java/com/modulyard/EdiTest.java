package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class EdiTest extends IntegrationTest {

    private static final String MESSAGE = "sales.edi_message", THEM = "4000001000005", US = "4000001000012";
    @Autowired private JobWorker worker;
    @TempDir private Path folder;

    private static String edifact(String number, String task, String code) {
        return "UNA:+.? 'UNB+UNOC:3+" + THEM + ":14+" + US + ":14+260101:1000+7'UNH+1+ORDERS:D:96A:UN:EAN008'BGM+220+" + number + "+" + task + "'DTM+137:20260101:102'DTM+2:20990105:102'NAD+BY+" + THEM + "::9'"
                + "NAD+DP+4000001000999::9++Lager Süd+Weg 1+Köln++50667+DE'LIN+1++" + code + ":EN'PIA+1+X9:SA'IMD+F++:::Bob?'s tea'QTY+21:10'PRI+AAA:4.50'UNS+S'CNT+2:1'UNT+12+1'UNZ+1+7'";
    }

    private static final String UBL_ORDER = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Order xmlns="urn:oasis:names:specification:ubl:schema:xsd:Order-2" xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2" xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
              <cbc:ID>U-1</cbc:ID><cbc:IssueDate>2026-01-01</cbc:IssueDate>
              <cac:BuyerCustomerParty><cac:Party><cbc:EndpointID schemeID="0088">%s</cbc:EndpointID></cac:Party></cac:BuyerCustomerParty>
              <cac:OrderLine><cac:LineItem><cbc:ID>1</cbc:ID><cbc:Quantity unitCode="C62">3</cbc:Quantity><cac:Price><cbc:PriceAmount currencyID="EUR">500</cbc:PriceAmount><cbc:BaseQuantity>100</cbc:BaseQuantity></cac:Price>
                <cac:Item><cbc:Name>Tea</cbc:Name><cac:SellersItemIdentification><cbc:ID>tea-1</cbc:ID></cac:SellersItemIdentification></cac:Item></cac:LineItem></cac:OrderLine>
            </Order>""".formatted(THEM);

    private static String base64(String text) { return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.ISO_8859_1)); }

    private JsonNode upload(SalesDesk s, String name, String text) {
        var ids = s.owner.post("/api/sales/edi", Map.of("name", name, "content", base64(text))).ok().body().get("ids");
        assertThat(ids.size()).isEqualTo(1);
        return s.get(MESSAGE, ids.get(0).asString());
    }

    private String tea(SalesDesk s, Object... more) {
        var unit = Fill.add(s.owner, "catalogue.unit", Map.of("name", "Edi piece", "symbol", "pcs", "decimals", 0));
        return Fill.add(s.owner, "catalogue.item", Map.of("name", "Tea", "kind", "SERVICE", "state", "ACTIVE", "unitId", unit, "code", "TEA-1", "barcode", "4006381333931", "salesPrice", 5));
    }

    private void partner(SalesDesk s, String format, String channel) {
        Fill.add(s.owner, "sales.edi_partner", Map.of("contactId", s.customer, "format", format, "theirNumber", THEM, "ourNumber", US, "zeroTax", "Z", "channel", channel, "invoices", true, "active", true));
    }

    @Test
    void anOrderFileBecomesADraftOrder() {
        var s = new SalesDesk(signUp("Edi in"));
        // Nobody known yet: the file waits with its reason, and can be read again.
        var id = s.owner.post("/api/sales/edi", Map.of("name", "1.edi", "content", base64(edifact("K?+1", "9", "4006381333931")))).ok().body().get("ids").get(0).asString();
        assertThat(s.text(MESSAGE, id, "problem")).contains("No partner has the number " + THEM);
        partner(s, "EDIFACT", "HAND");
        s.act(MESSAGE, id, "again").ok();
        worker.runWaiting();
        assertThat(s.text(MESSAGE, id, "problem")).contains("no item").contains("4006381333931 (Bob's tea)");
        tea(s);
        s.act(MESSAGE, id, "again").ok();
        worker.runWaiting();
        assertThat(s.text(MESSAGE, id, "state")).isEqualTo("DONE");
        var order = s.get(SalesDesk.ORDER, s.text(MESSAGE, id, "orderId"));
        assertThat(order.get("state").asString()).isEqualTo("DRAFT");
        assertThat(order.get("reference").asString()).isEqualTo("K+1");
        assertThat(order.get("promisedOn").asString()).isEqualTo("2099-01-05");
        assertThat(order.get("address").asString()).contains("Lager Süd").contains("Köln");
        assertThat(order.get("lines").get(0).get("quantity").asDouble()).isEqualTo(10);
        assertThat(order.get("lines").get(0).get("price").asDouble()).isEqualTo(5);
        assertThat(order.get("note").asString()).contains("Tea: theirs").contains("4.5");

        // The same file, the same number in another file, a change, a broken file and one that is no order.
        s.owner.post("/api/sales/edi", Map.of("name", "1.edi", "content", base64(edifact("K?+1", "9", "4006381333931")))).is(409);
        assertThat(upload(s, "2.edi", edifact("K?+1", "9", "4006381333931")).get("problem").asString()).contains("already have");
        assertThat(upload(s, "3.edi", edifact("K2", "4", "4006381333931")).get("problem").asString()).contains("changes an order");
        assertThat(upload(s, "4.edi", edifact("K3", "9", "4006381333931").substring(0, 200)).get("problem").asString()).contains("not complete");
        assertThat(upload(s, "5.xml", "<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><a>&x;</a>").get("problem").asString()).contains("damaged");
        assertThat(upload(s, "6.txt", "hello").get("problem").asString()).contains("UBL or EDIFACT");

        // The other form, with a price for a hundred.
        var ubl = upload(s, "7.xml", UBL_ORDER);
        assertThat(ubl.get("state").asString()).isEqualTo("DONE");
        assertThat(ubl.get("problem").isNull()).isTrue();
    }

    @Test
    void aPostedInvoiceBecomesAFile() {
        var s = new SalesDesk(signUp("Edi out"));
        var books = new Books(s.owner);
        partner(s, "UBL", "HAND");
        var line = Map.<String, Object>of("itemId", tea(s), "description", "Tea & <milk>", "quantity", 4, "price", 5, "discount", 10, "accountId", books.account("4000"));
        var invoice = s.draft(SalesDesk.INVOICE, Map.of("reference", "K9"), List.of(line));
        assertThat(s.find(MESSAGE, "direction", "OUT")).isEmpty();
        s.act(SalesDesk.INVOICE, invoice, "post").ok();
        var id = s.find(MESSAGE, "direction", "OUT").getFirst();
        assertThat(s.text(MESSAGE, id, "state")).isEqualTo("READY");
        var file = s.owner.get("/api/sales/edi/" + id).ok().body();
        assertThat(file.get("name").asString()).startsWith("invoice-INV").endsWith(".xml");
        assertThat(file.get("content").asString()).contains("<cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>", "<cac:OrderReference><cbc:ID>K9</cbc:ID>", "Tea &amp; &lt;milk&gt;", "unitCode=\"C62\">4<", ">18.00</cbc:PayableAmount>", ">4.5</cbc:PriceAmount>",
                "schemeID=\"0088\">" + US, "schemeID=\"0160\">4006381333931");
        s.act(MESSAGE, id, "send").ok();
        assertThat(s.text(MESSAGE, id, "problem")).contains("No file server");
    }

    @Test
    void filesComeAndGoOverTheServer() throws Exception {
        var s = new SalesDesk(signUp("Edi server"));
        var books = new Books(s.owner);
        var tea = tea(s);
        try (var box = new SftpBox(folder)) {
            s.owner.post("/api/connections", Map.of("connector", "sftp", "live", true, "settings", box.settings())).ok();
            Files.write(folder.resolve("in/o.edi"), edifact("K1", "9", "4006381333931").getBytes(StandardCharsets.ISO_8859_1));
            partner(s, "EDIFACT", "SERVER");
            worker.runWaiting();
            assertThat(s.find(SalesDesk.ORDER, "reference", "K1")).hasSize(1);
            assertThat(folder.resolve("in/done/o.edi")).exists();
            var invoice = s.draft(SalesDesk.INVOICE, Map.of(), List.of(Map.of("itemId", tea, "description", "Bob's tea", "quantity", 2, "price", 5, "accountId", books.account("4000"))));
            s.act(SalesDesk.INVOICE, invoice, "post").ok();
            worker.runWaiting();
            var id = s.find(MESSAGE, "direction", "OUT").getFirst();
            assertThat(s.text(MESSAGE, id, "state")).isEqualTo("DONE");
            var file = Files.readString(folder.resolve("out/" + s.text(MESSAGE, id, "name")));
            assertThat(file).contains("BGM+380+", "IMD+F++:::Bob?'s tea'", "QTY+47:2'", "MOA+77:10.00'");
            // The count at the end is that of the segments from UNH to UNT.
            var segments = List.of(file.split("'\r\n"));
            int from = segments.indexOf("UNH+1+INVOIC:D:96A:UN"), to = segments.size() - 2;
            assertThat(segments.get(to)).isEqualTo("UNT+" + (to - from + 1) + "+1");
            // Saving again starts a new row of looks, and the old one ends: only one waits.
            s.owner.daily();
            worker.runWaiting();
            assertThat(everything().sql("SELECT count(*) FROM platform.job WHERE company_id = ? AND kind = 'sales.edi.look' AND status = 'waiting' AND payload->>'token' = (SELECT token::text FROM sales.edi_clock c WHERE c.company_id = platform.job.company_id)")
                    .param(s.owner.companyId()).query(Integer.class).single()).isEqualTo(1);
        }
    }
}
