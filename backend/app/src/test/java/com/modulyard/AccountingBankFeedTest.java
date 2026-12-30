package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import com.modulyard.platform.internal.jobs.JobWorker;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Bank lines that come in by themselves, and the files that banks give. */
class AccountingBankFeedTest extends IntegrationTest {

    @Autowired JobWorker worker;

    private static final String CAMT = """
            <?xml version="1.0" encoding="UTF-8"?><Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt><GrpHdr><MsgId>1</MsgId></GrpHdr><Stmt><Acct><Id><IBAN>FI0455231152453547</IBAN></Id></Acct>
            <Ntry><Amt Ccy="EUR">120.50</Amt><CdtDbtInd>CRDT</CdtDbtInd><Sts><Cd>BOOK</Cd></Sts><BookgDt><Dt>2026-01-06</Dt></BookgDt><NtryDtls><TxDtls><Refs><EndToEndId>NOTPROVIDED</EndToEndId></Refs><RltdPties><Dbtr><Pty><Nm>Ann &amp; Co</Nm></Pty></Dbtr></RltdPties><RmtInf><Ustrd>INV 7</Ustrd></RmtInf></TxDtls></NtryDtls></Ntry>
            <Ntry><Amt Ccy="EUR">3.00</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts>BOOK</Sts><BookgDt><DtTm>2026-01-07T10:00:00Z</DtTm></BookgDt><AcctSvcrRef>R9</AcctSvcrRef><AddtlNtryInf>Bank fee</AddtlNtryInf></Ntry>
            <Ntry><Amt Ccy="EUR">50.00</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts><Cd>PDNG</Cd></Sts><BookgDt><Dt>2026-01-08</Dt></BookgDt></Ntry></Stmt></BkToCstmrStmt></Document>""";
    private static final String MT940 = """
            :20:STARTUMS
            :25:10020030/1234567
            :28C:1/1
            :60F:C251231EUR1000,00
            :61:2601020102C120,5NTRFINV 7//B1
            :86:166?00Credit?20Invoice 7 ?21thank you?32Ann Bell
            :61:2512311231D3,NMSCNONREF
            :86:Bank fee
            :61:2601030103RC20,00NTRFX1
            Taken back
            :62F:C260103EUR1097,50
            -""";
    private static final String OFX = "OFXHEADER:100\nDATA:OFXSGML\n\n<OFX><BANKMSGSRSV1><STMTTRNRS><STMTRS><CURDEF>USD<BANKACCTFROM><BANKID>1<ACCTID>99</BANKACCTFROM><BANKTRANLIST>\n"
            + "<STMTTRN><TRNTYPE>CREDIT<DTPOSTED>20260106120000[-5:EST]<TRNAMT>120.50<FITID>F1<NAME>Ann &amp; Co<MEMO>INV 7</STMTTRN>\n<STMTTRN><TRNTYPE>DEBIT<DTPOSTED>20260107<TRNAMT>-3.00<FITID>F2<NAME>Fee</STMTTRN>\n</BANKTRANLIST></STMTRS></STMTTRNRS></BANKMSGSRSV1></OFX>";

    private static List<String> lines(Browser owner, String bank) {
        var all = new java.util.ArrayList<String>();
        for (var l : owner.get("/api/accounting/bank/" + bank).ok().body().get("lines")) all.add(l.get("date").asString() + "|" + l.get("description").asString() + "|" + (l.get("reference").isNull() ? "" : l.get("reference").asString()) + "|" + Books.number(l.get("amount")).stripTrailingZeros().toPlainString());
        return all;
    }

    private static Answer bring(Browser owner, String bank, String name, String text) { return owner.upload("/api/accounting/bank/" + bank + "/import", name, text.getBytes(StandardCharsets.UTF_8)); }

    @Test
    void theFilesOfBanksAreRead() {
        for (var one : List.of(Map.entry("a.xml", CAMT), Map.entry("a.ofx", OFX))) {
            var owner = signUp("Bank files");
            var bank = new Books(owner).account("1020");
            assertThat(bring(owner, bank, one.getKey(), one.getValue()).ok().body().get("added").asInt()).isEqualTo(2);
            assertThat(bring(owner, bank, one.getKey(), one.getValue()).ok().body().get("known").asInt()).as("the same file again").isEqualTo(2);
            boolean xml = one.getKey().endsWith("xml");
            assertThat(lines(owner, bank)).containsExactlyInAnyOrder("2026-01-06|Ann & Co INV 7|" + (xml ? "" : "F1") + "|120.5", xml ? "2026-01-07|Bank fee|R9|-3" : "2026-01-07|Fee|F2|-3");
        }
        var owner = signUp("Older bank");
        var bank = new Books(owner).account("1020");
        bring(owner, bank, "a.sta", MT940.replace("\n", "\r\n")).ok();
        assertThat(lines(owner, bank)).containsExactlyInAnyOrder("2026-01-02|Ann Bell Invoice 7 thank you|INV 7|120.5", "2025-12-31|Bank fee||-3", "2026-01-03|Taken back|X1|-20");
        bring(owner, bank, "two.sta", MT940 + "\n" + MT940.replace("1234567", "7654321")).is(422);
        bring(owner, bank, "bad.sta", MT940.replace("2601020102C", "2613020102C")).is(422);
        bring(owner, bank, "evil.xml", CAMT.replace("?><Document", "?><!DOCTYPE x [<!ENTITY y SYSTEM \"file:///etc/passwd\">]><Document")).is(422);
    }

    @Test
    void linesComeInFromTheConnectedBank() {
        var owner = signUp("Bank feed");
        var bank = new Books(owner).account("1020");
        var feed = "/api/accounting/bank/" + bank + "/feed";
        var today = LocalDate.now(ZoneId.of("Asia/Dhaka"));
        assertThat(owner.get(feed).ok().body().get("ready").asBoolean()).isFalse();
        owner.put(feed, Map.of("id", "practice-main", "name", "Practice", "since", today.minusDays(3).toString())).is(409);
        owner.post("/api/connections", Map.of("connector", "fake-bank", "settings", Map.of("account", "a", "key", "k"))).ok();
        var shared = owner.get(feed + "/accounts").ok().body();
        assertThat(shared.findValuesAsString("id")).containsExactly("practice-main", "closed");
        assertThat(shared.get(1).get("fits").asBoolean()).as("another currency").isFalse();
        owner.put(feed, Map.of("id", "practice-main", "name", "Practice", "since", today.plusDays(1).toString())).is(422);

        owner.put(feed, Map.of("id", "practice-main", "name", "Practice", "since", today.minusDays(3).toString())).ok();
        assertThat(owner.get(feed).ok().body().get("asking").asBoolean()).isTrue();
        worker.runWaiting();
        JsonNode view = owner.get(feed).ok().body();
        assertThat(view.get("asking").asBoolean()).isFalse();
        assertThat(view.get("added").asInt()).as("two coffees on one day are two payments").isEqualTo(3);
        assertThat(lines(owner, bank)).hasSize(3);
        owner.post(feed + "/now", Map.of()).ok();
        worker.runWaiting();
        assertThat(owner.get(feed).ok().body().get("added").asInt()).isZero();
        assertThat(lines(owner, bank)).as("nothing comes twice").hasSize(3);

        owner.put(feed, Map.of("id", "closed", "name", "Closed", "since", today.toString())).ok();
        worker.runWaiting();
        assertThat(owner.get(feed).ok().body().get("error").asString()).contains("no longer shares");
        addMember(owner, "Staff").get(feed).is(403);
        signUp("Stranger bank").get(feed).is(404);
        owner.delete(feed).ok();
        assertThat(owner.get(feed).ok().body().get("name").isNull()).isTrue();
        assertThat(lines(owner, bank)).hasSize(3);
    }
}
