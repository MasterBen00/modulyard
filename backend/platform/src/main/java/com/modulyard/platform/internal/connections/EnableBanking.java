package com.modulyard.platform.internal.connections;

import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads accounts and payments of European banks through Enable Banking, as described at {@code enablebanking.com/docs/api/reference}, read in
 * December 2026. A person says yes on the page of the bank. It only reads: nothing here can move money.
 */
@Component
class EnableBanking implements Connector {

    private static final String APP = "applicationId", KEY = "privateKey", BANK = "bank", COUNTRY = "country", PRIVATE = "privateCustomer";
    private static final int MOST = 5_000_000, PAGES = 100;
    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();
    /** An RSA key alone, as older tools write it, needs these bytes and the lengths in front. */
    private static final byte[] RSA = {0x02, 0x01, 0x00, 0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00};

    private final OutsideWeb web;
    private final JsonMapper json;

    EnableBanking(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "enable-banking"; }
    @Override public String title() { return "Enable Banking"; }
    @Override public Kind kind() { return Kind.BANK; }
    @Override public String about() {
        return "Brings in the payments of your accounts at most European banks. It can only read, never pay. You say yes on the page of your bank, and the bank asks again after some months. Register an application at enablebanking.com first and give it the address of this page.";
    }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting(APP, "Application ID", false), new Setting(KEY, "Private key of the application, the whole text", true), new Setting(BANK, "Your bank, as Enable Banking writes it, such as Nordea", false),
                new Setting(COUNTRY, "Country of the bank, in two letters such as FI", false), new Setting(PRIVATE, "Write yes when the account is a private one", false, true));
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> settings) {
        var wrong = new LinkedHashMap<String, String>();
        if (!String.valueOf(settings.get(APP)).matches("[0-9A-Fa-f-]{36}")) wrong.put(APP, "This is 32 letters and numbers in five groups.");
        if (!String.valueOf(settings.get(COUNTRY)).matches("[A-Za-z]{2}")) wrong.put(COUNTRY, "Enter two letters, such as FI or DE.");
        try {
            privateKey(settings.get(KEY));
        } catch (Refused e) {
            wrong.put(KEY, e.getMessage());
        }
        return wrong;
    }

    // ---- saying yes at the bank

    @Override
    public SignIn signIn() {
        return new SignIn() {
            @Override
            public URI start(Map<String, String> settings, boolean live, String state, String challenge, URI back) {
                try {
                    var until = OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(validity(settings)).minusMinutes(5).withNano(0);
                    var said = tell(settings, "/auth", Map.of("access", Map.of("valid_until", until.toString(), "transactions", true), "aspsp", Map.of("name", settings.get(BANK).strip(), "country", country(settings)),
                            "state", state, "redirect_url", back.toString(), "psu_type", type(settings)));
                    var page = URI.create(said.path("url").asString(""));
                    if (!"https".equals(page.getScheme())) throw new Refused("Enable Banking gave no page to go to.");
                    return page;
                } catch (IOException e) {
                    throw new Refused("Enable Banking does not answer now. Try again later.");
                }
            }

            @Override
            public Tokens finish(Map<String, String> settings, boolean live, String code, String verifier, URI back) throws IOException {
                var said = tell(settings, "/sessions", Map.of("code", code));
                var session = said.path("session_id").asString("");
                if (session.isBlank()) throw new Refused("The bank did not let us in. Try again.");
                var until = said.path("access").path("valid_until").asString("");
                return new Tokens(session, null, until.isBlank() ? null : Duration.between(Instant.now(), OffsetDateTime.parse(until).toInstant()));
            }

            /** Only the person can say yes again. */
            @Override
            public Tokens renew(Map<String, String> settings, boolean live, String renewal) { throw new KeyRefused("The bank wants a new yes from you. Sign in again."); }
        };
    }

    /** Each bank has a longest time. A name that it does not know is told with the ones that come close. */
    private long validity(Map<String, String> settings) throws IOException {
        var wanted = settings.get(BANK).strip();
        var near = new TreeSet<String>();
        for (var bank : look(settings, "/aspsps?country=" + country(settings) + "&psu_type=" + type(settings)).path("aspsps")) {
            var name = bank.path("name").asString("");
            if (name.equals(wanted)) return Math.max(86_400, Math.min(bank.path("maximum_consent_validity").asLong(7_776_000), 31_536_000));
            if (name.toLowerCase(java.util.Locale.ROOT).contains(wanted.toLowerCase(java.util.Locale.ROOT).split("\\s+")[0])) near.add(name);
        }
        throw new Refused("Enable Banking knows no bank called " + wanted + " in " + country(settings) + "." + (near.isEmpty() ? "" : " It knows " + String.join(", ", near.stream().limit(10).toList()) + "."));
    }

    // ---- reading

    @Override
    public Map<String, Object> call(Call call) throws IOException {
        var s = call.settings();
        return switch (call.operation()) {
            case TEST -> {
                look(s, "/application");
                yield Map.of("status", "ready");
            }
            case "accounts" -> {
                var all = new ArrayList<Map<String, Object>>();
                for (var one : session(s).path("accounts_data")) {
                    var more = look(s, "/accounts/" + id(one.path("uid").asString("")) + "/details");
                    var number = more.path("account_id").path("iban").asString("");
                    if (number.isBlank()) number = more.path("all_account_ids").path(0).path("identification").asString("");
                    var name = more.path("name").asString("");
                    all.add(Map.of("id", one.path("identification_hash").asString(""), "name", name.isBlank() ? s.get(BANK) : name, "number", number, "currency", more.path("currency").asString("")));
                }
                yield Map.of("accounts", all);
            }
            case "lines" -> Map.of("lines", lines(s, String.valueOf(call.data().get("account")), String.valueOf(call.data().get("from"))));
            default -> throw new Refused("Enable Banking cannot do this.");
        };
    }

    private JsonNode session(Map<String, String> s) throws IOException {
        if (s.get(ACCESS) == null) throw new KeyRefused("Sign in at your bank first.");
        return look(s, "/sessions/" + id(s.get(ACCESS)));
    }

    /** The bank gives an account another id after each new yes. Its hash stays the same. */
    private List<Map<String, Object>> lines(Map<String, String> s, String account, String from) throws IOException {
        if (!from.matches("\\d{4}-\\d{2}-\\d{2}")) throw new Refused("Say from which day.");
        String uid = null;
        for (var one : session(s).path("accounts_data")) if (one.path("identification_hash").asString("").equals(account)) uid = one.path("uid").asString("");
        if (uid == null) throw new Refused("The bank no longer shares this account. Choose the account again.");
        var lines = new ArrayList<Map<String, Object>>();
        String more = null;
        for (int page = 0; page < PAGES; page++) {
            var said = look(s, "/accounts/" + id(uid) + "/transactions?date_from=" + from + (more == null ? "" : "&continuation_key=" + URLEncoder.encode(more, StandardCharsets.UTF_8)));
            for (var t : said.path("transactions")) if (t.path("status").asString("").equals("BOOK")) lines.add(line(t));
            more = said.path("continuation_key").asString("");
            if (more.isBlank()) return lines;
        }
        throw new Refused("There are too many payments since " + from + ". Choose a later day to start from.");
    }

    private static Map<String, Object> line(JsonNode t) {
        boolean in = t.path("credit_debit_indicator").asString("").equals("CRDT");
        var amount = new BigDecimal(t.path("transaction_amount").path("amount").asString("0")).abs();
        var words = new ArrayList<String>();
        words.add(t.path(in ? "debtor" : "creditor").path("name").asString(""));
        for (var w : t.path("remittance_information")) words.add(w.asString(""));
        if (words.stream().allMatch(String::isBlank)) words.add(t.path("bank_transaction_code").path("description").asString(""));
        var date = t.path("booking_date").asString("");
        if (date.isBlank()) date = t.path("value_date").asString("");
        return Map.of("date", date, "description", String.join(" ", words.stream().filter(w -> !w.isBlank()).distinct().toList()).strip(), "reference", t.path("reference_number").asString(""),
                "amount", (in ? amount : amount.negate()).toPlainString(), "currency", t.path("transaction_amount").path("currency").asString(""));
    }

    // ---- talking

    private static String country(Map<String, String> settings) { return settings.get(COUNTRY).strip().toUpperCase(java.util.Locale.ROOT); }
    private static String type(Map<String, String> settings) { return "yes".equalsIgnoreCase(String.valueOf(settings.get(PRIVATE)).strip()) ? "personal" : "business"; }

    private static String id(String id) {
        if (!id.matches("[0-9A-Za-z-]{1,80}")) throw new Refused("Enable Banking gave an account we do not understand.");
        return id;
    }

    private JsonNode look(Map<String, String> s, String path) throws IOException { return answer(web.look(address(s, path), headers(s), MOST)); }
    private JsonNode tell(Map<String, String> s, String path, Map<String, Object> body) throws IOException { return answer(web.tell(address(s, path), headers(s), json.writeValueAsBytes(body), MOST)); }
    private static String address(Map<String, String> s, String path) { return s.getOrDefault(STAND_IN, "https://api.enablebanking.com") + path; }

    /** A pass of ten minutes that only the holder of the key can write. */
    private Map<String, String> headers(Map<String, String> s) {
        long now = Instant.now().getEpochSecond();
        var text = URL.encodeToString(json.writeValueAsBytes(new java.util.TreeMap<>(Map.of("typ", "JWT", "alg", "RS256", "kid", s.get(APP).strip())))) + "."
                + URL.encodeToString(json.writeValueAsBytes(new java.util.TreeMap<>(Map.of("iss", "enablebanking.com", "aud", "api.enablebanking.com", "iat", now - 5, "exp", now + 600))));
        try {
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey(s.get(KEY)));
            signature.update(text.getBytes(StandardCharsets.US_ASCII));
            return Map.of("Authorization", "Bearer " + text + "." + URL.encodeToString(signature.sign()), "Content-Type", "application/json", "Accept", "application/json");
        } catch (GeneralSecurityException e) {
            throw new KeyRefused("The private key does not work.");
        }
    }

    /** Pasting into one line loses the line ends, so only the letters between the first and last line count. */
    private static PrivateKey privateKey(String text) {
        var given = String.valueOf(text);
        try {
            var key = Base64.getDecoder().decode(given.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s+", ""));
            if (given.contains("BEGIN RSA PRIVATE KEY")) key = part(0x30, joined(RSA, part(0x04, key)));
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(key));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new KeyRefused("This is not a private RSA key. Paste the whole text, with its first and last line.");
        }
    }

    private static byte[] part(int kind, byte[] body) {
        int n = body.length;
        var head = n < 128 ? new byte[] {(byte) kind, (byte) n} : n < 256 ? new byte[] {(byte) kind, (byte) 0x81, (byte) n} : new byte[] {(byte) kind, (byte) 0x82, (byte) (n >> 8), (byte) n};
        return joined(head, body);
    }

    private static byte[] joined(byte[] a, byte[] b) {
        var all = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }

    private JsonNode answer(OutsideWeb.Reply reply) throws IOException {
        JsonNode said;
        try {
            said = json.readTree(reply.body());
        } catch (RuntimeException e) {
            if (reply.good()) throw new IOException("Enable Banking gave an answer we do not understand");
            said = json.createObjectNode();
        }
        if (reply.good()) return said;
        var error = said.path("error").asString("");
        if (List.of("EXPIRED_SESSION", "CLOSED_SESSION", "REVOKED_SESSION").contains(error)) throw new KeyRefused("The bank wants a new yes from you. Sign in again.");
        if (List.of("ASPSP_TIMEOUT", "ASPSP_ERROR", "ASPSP_RATE_LIMIT_EXCEEDED").contains(error)) throw new IOException("The bank does not answer now");
        var why = said.path("message").isString() ? said.path("message").asString("") : "";
        throw new Refused(why.isBlank() ? "Enable Banking said no (" + reply.code() + ")." : why);
    }
}
