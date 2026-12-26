package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ChequePaperTest extends IntegrationTest {

    @Test
    void aChequeIsPrintedOnTheLeafOfItsBank() {
        var owner = signUp("Cheque printer");
        var books = new Books(owner);
        String supplier = Fill.add(owner, "contacts.contact", Map.of("name", "Paper & Co", "kind", "ORGANISATION", "supplier", true));
        String cheque = Fill.add(owner, "accounting.cheque_out", Map.of("contactId", supplier, "chequeNo", "000123", "amount", 1250.5, "bankId", books.account("1020")));
        var path = "/api/accounting/cheques/" + cheque;
        assertThat(owner.get(path + "/paper").ok().body().get("words").asString()).isEqualTo("BDT One thousand two hundred fifty and 50/100 only");
        owner.get(path + "/print").is(409);
        String paper = Fill.add(owner, "accounting.cheque_paper", Map.of("name", "City bank", "bankId", books.account("1020")));
        owner.post("/api/records/accounting.cheque_paper", Map.of("name", "Again", "bankId", books.account("1020"))).is(422);
        assertThat(owner.get(path + "/paper").ok().body().get("paperId").asString()).isEqualTo(paper);
        addMember(owner, "Staff").get(path + "/print").is(403);
        owner.post("/api/records/accounting.cheque_out/" + cheque + "/actions/post").ok();
        owner.post("/api/records/accounting.cheque_out/" + cheque + "/actions/cancel").ok();
        owner.get(path + "/print").is(409);
    }
}
