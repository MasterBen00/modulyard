package com.modulyard;

import static com.modulyard.WebsiteDesk.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Files a customer buys and loads. */
class StoreDownloadTest extends IntegrationTest {

    private static final String DOWNLOAD = "website.download";

    private static String file(Page page) {
        var m = java.util.regex.Pattern.compile("/order/[^\"/]+/file/[0-9a-f-]{36}").matcher(page.text());
        if (!m.find()) throw new AssertionError("No download: " + page.plain());
        return m.group();
    }

    @Test
    void aPaidOrderGivesTheFilesSoOftenAsAgreed() {
        var d = new WebsiteDesk(signUp("Patterns"), port, json);
        d.site.put("payCash", true);
        d.save();
        d.add(WAY, Map.of("name", "Post", "kind", "DELIVER", "charge", 20));
        var item = d.work("Coat pattern", 100);
        d.product(item);
        var bag = d.work("Bag repair", 50);
        d.product(bag);
        var download = d.add(DOWNLOAD, Map.of("name", "Coat", "itemId", item, "days", 10, "most", 2));
        d.owner.upload("/api/files/of/" + DOWNLOAD + "/" + download, "coat.txt", "the pattern".getBytes()).ok();

        // Nothing to send: no address, no way of delivery, no charge, and no cash at the door.
        var s = d.shopper().takes(item, 1);
        s.press("/checkout", "name", "Rina", "email", newEmail()).is(303);
        var pay = s.see("/checkout/pay").is(200);
        assertThat(pay.text()).doesNotContain("value=\"CASH\"");
        assertThat(pay.plain()).contains("right after payment").doesNotContain("Post");
        s.press("/checkout/pay", "pay", "TEST", "seen", pay.field("seen")).is(422);
        s.press("/checkout/pay", "pay", "CASH", "seen", pay.field("seen"), "atOnce", 1).is(422);
        var path = s.press("/checkout/pay", "pay", "TEST", "seen", pay.field("seen"), "atOnce", 1).is(303).to().substring(s.base.length()).replace("/pay", "");
        assertThat(s.see(path).plain()).doesNotContain("coat.txt");
        var row = everything().sql("SELECT id::text FROM platform.stored_file WHERE record_id = ?::uuid").param(download).query(String.class).single();
        s.see(path + "/file/" + row).is(404);
        s.press(path + "/pay", "result", "paid").is(303);

        var page = s.see(path).is(200);
        assertThat(page.plain()).contains("Your downloads").contains("2 times more").doesNotContain("Send something back");
        assertThat(d.get(ORDER, d.only().get("id").asString()).get("state").asString()).isEqualTo("SENT");
        var file = file(page);
        var got = s.see(file).is(200);
        assertThat(got.text()).isEqualTo("the pattern");
        assertThat(got.headers().get("content-disposition").getFirst()).startsWith("attachment").contains("coat.txt");
        assertThat(s.see(path).plain()).contains("once more");
        s.see(file).is(200);
        s.see(file).is(409);

        // The files of one order do not open with the page of another.
        var other = d.shopper().takes(bag, 1).says(newEmail());
        other.press("/checkout/delivery", "way", other.see("/checkout/delivery").text().replaceAll("(?s).*name=\"way\" value=\"([^\"]+)\".*", "$1"));
        var second = other.done("BANK");
        other.see(second + "/file/" + row).is(404);

        // The days are over.
        everything().sql("UPDATE website.downloaded SET times = 0 WHERE file_id = ?::uuid").param(row).update();
        everything().sql("UPDATE website.store_order SET paid_on = paid_on - 11 WHERE paid_on IS NOT NULL AND company_id = ?::uuid").param(d.owner.companyId()).update();
        s.see(file).is(404);
    }
}
