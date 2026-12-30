package com.modulyard;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.w3c.dom.Element;
import tools.jackson.databind.json.JsonMapper;

/** Signing in through a company's SAML service. A practice service signs the answers with its own key, and forged ones are tried. */
class SamlSignInTest extends IntegrationTest {

    private static final String SERVICE = "https://idp.test/entity";
    private static PrivateKey key, otherKey;
    private static String certificate;
    @LocalServerPort private int port;
    @org.springframework.beans.factory.annotation.Autowired private JsonMapper json;

    @BeforeAll
    static void keys(@TempDir Path folder) throws Exception {
        for (var name : List.of("right", "wrong")) {
            var file = folder.resolve(name + ".p12");
            var made = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=" + name, "-validity", "30",
                    "-storetype", "PKCS12", "-keystore", file.toString(), "-storepass", "practice").redirectErrorStream(true).start();
            made.getInputStream().readAllBytes();
            assertThat(made.waitFor()).isZero();
            var store = KeyStore.getInstance("PKCS12");
            try (var in = Files.newInputStream(file)) { store.load(in, "practice".toCharArray()); }
            var own = (PrivateKey) store.getKey("k", "practice".toCharArray());
            if (name.equals("right")) {
                key = own;
                certificate = Base64.getMimeEncoder().encodeToString(store.getCertificate("k").getEncoded());
            } else otherKey = own;
        }
    }

    private static String description() {
        return "<EntityDescriptor xmlns=\"urn:oasis:names:tc:SAML:2.0:metadata\" entityID=\"" + SERVICE + "\"><IDPSSODescriptor protocolSupportEnumeration=\"urn:oasis:names:tc:SAML:2.0:protocol\"><KeyDescriptor use=\"signing\">"
                + "<KeyInfo xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><X509Data><X509Certificate>" + certificate + "</X509Certificate></X509Data></KeyInfo></KeyDescriptor>"
                + "<SingleSignOnService Binding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect\" Location=\"http://127.0.0.1:1/saml?tenant=1\"/></IDPSSODescriptor></EntityDescriptor>";
    }

    /** What the practice service says. Each part can be made wrong. */
    private final class Says {
        final Map<String, String> values = new HashMap<>();
        PrivateKey signsWith = key;
        String signs = "Assertion", method = "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256";
        UnaryOperator<String> after = xml -> xml;

        Says(UUID company, String asked, String subject, String email) {
            var root = "http://web.test/api/open/sso/" + company;
            values.putAll(Map.of("back", root + "/back", "ours", root + "/metadata", "asked", asked, "subject", subject, "email", email, "issuer", SERVICE, "until", soon(5), "status", "Success", "format", "2.0:nameid-format:persistent"));
        }

        String answer() throws Exception {
            var v = values;
            var xml = "<p:Response xmlns:p=\"urn:oasis:names:tc:SAML:2.0:protocol\" xmlns:a=\"urn:oasis:names:tc:SAML:2.0:assertion\" ID=\"_r\" Version=\"2.0\" IssueInstant=\"" + soon(0) + "\" Destination=\"" + v.get("back") + "\" InResponseTo=\"" + v.get("asked") + "\">"
                    + "<a:Issuer>" + v.get("issuer") + "</a:Issuer><p:Status><p:StatusCode Value=\"urn:oasis:names:tc:SAML:2.0:status:" + v.get("status") + "\"/></p:Status>"
                    + "<a:Assertion ID=\"_a\" Version=\"2.0\" IssueInstant=\"" + soon(0) + "\"><a:Issuer>" + v.get("issuer") + "</a:Issuer>"
                    + "<a:Subject><a:NameID Format=\"urn:oasis:names:tc:SAML:" + v.get("format") + "\">" + v.get("subject") + "</a:NameID><a:SubjectConfirmation Method=\"urn:oasis:names:tc:SAML:2.0:cm:bearer\"><a:SubjectConfirmationData NotOnOrAfter=\"" + v.get("until")
                    + "\" Recipient=\"" + v.get("back") + "\" InResponseTo=\"" + v.get("asked") + "\"/></a:SubjectConfirmation></a:Subject><a:Conditions NotBefore=\"" + soon(-1) + "\" NotOnOrAfter=\"" + v.get("until") + "\"><a:AudienceRestriction><a:Audience>" + v.get("ours")
                    + "</a:Audience></a:AudienceRestriction></a:Conditions><a:AttributeStatement><a:Attribute Name=\"email\"><a:AttributeValue>" + v.get("email") + "</a:AttributeValue></a:Attribute>"
                    + "<a:Attribute Name=\"firstName\"><a:AttributeValue>Ann</a:AttributeValue></a:Attribute><a:Attribute Name=\"lastName\"><a:AttributeValue>Saml</a:AttributeValue></a:Attribute></a:AttributeStatement></a:Assertion></p:Response>";
            return Base64.getEncoder().encodeToString(after.apply(signs == null ? xml : sign(xml)).getBytes(StandardCharsets.UTF_8));
        }

        private String sign(String xml) throws Exception {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            var document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            var part = signs.equals("Response") ? document.getDocumentElement() : (Element) document.getElementsByTagNameNS("*", "Assertion").item(0);
            part.setIdAttribute("ID", true);
            var dsig = XMLSignatureFactory.getInstance("DOM");
            var digest = method.contains("sha1") ? "http://www.w3.org/2000/09/xmldsig#sha1" : "http://www.w3.org/2001/04/xmlenc#sha256";
            var reference = dsig.newReference("#" + part.getAttribute("ID"), dsig.newDigestMethod(digest, null),
                    List.of(dsig.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null), dsig.newTransform(CanonicalizationMethod.EXCLUSIVE, (TransformParameterSpec) null)), null, null);
            var info = dsig.newSignedInfo(dsig.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null), dsig.newSignatureMethod(method, null), List.of(reference));
            var context = new DOMSignContext(signsWith, part, part.getElementsByTagNameNS("*", "Issuer").item(0).getNextSibling());
            context.setDefaultNamespacePrefix("ds");
            dsig.newXMLSignature(info, null).sign(context);
            var out = new StringWriter();
            var writer = TransformerFactory.newDefaultInstance().newTransformer();
            writer.setOutputProperty("omit-xml-declaration", "yes");
            writer.transform(new DOMSource(document), new StreamResult(out));
            return out.toString();
        }
    }

    private static String soon(int minutes) { return Instant.now().plus(minutes, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS).toString(); }

    /** A browser window. The cookie stays away from forms of other sites, as in a real one. */
    private final class Window {
        final Map<String, String> cookies = new HashMap<>();
        String state, asked;

        HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            try (var client = HttpClient.newHttpClient()) {
                var answer = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                answer.headers().allValues("Set-Cookie").forEach(c -> { var one = c.split(";")[0].split("=", 2); cookies.put(one[0], one[1]); });
                return answer;
            }
        }
        HttpResponse<String> get(String path) throws Exception {
            return send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; "))));
        }
        Window leave(UUID company) throws Exception {
            var there = get("/api/open/sso/" + company + "?next=/settings/account").headers().firstValue("Location").orElseThrow();
            assertThat(there).startsWith("http://127.0.0.1:1/saml?tenant=1&SAMLRequest=");
            var asks = Arrays.stream(there.substring(there.indexOf('?') + 1).split("&")).map(p -> p.split("=", 2)).collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
            state = asks.get("RelayState");
            var question = new String(new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(asks.get("SAMLRequest"))), new Inflater(true)).readAllBytes(), StandardCharsets.UTF_8);
            assertThat(question).contains("AssertionConsumerServiceURL=\"http://web.test/api/open/sso/" + company + "/back\"");
            asked = question.replaceFirst("(?s).* ID=\"([^\"]+)\".*", "$1");
            return this;
        }
        /** @return the address the page goes on to */
        String post(UUID company, String answer) throws Exception {
            var form = "SAMLResponse=" + URLEncoder.encode(answer, StandardCharsets.UTF_8) + (state == null ? "" : "&RelayState=" + URLEncoder.encode(state, StandardCharsets.UTF_8));
            var page = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/open/sso/" + company + "/back")).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)));
            assertThat(page.statusCode()).as(page.body()).isEqualTo(200);
            return page.body().replaceFirst("(?s).*0;url=http://web.test([^\"]+)\".*", "$1").replace("&amp;", "&");
        }
        String end(String path) throws Exception { return get(path).headers().firstValue("Location").orElseThrow(); }
    }

    private static Map<String, Object> settings(Browser owner, Map<String, Object> more) {
        var all = new HashMap<String, Object>(Map.of("active", true, "kind", "SAML", "metadata", description(), "domains", List.of("ours.test"), "roleId", owner.roleId("Staff")));
        all.putAll(more);
        return all;
    }

    @Test
    void peopleComeInWithASignedAnswer() throws Exception {
        var owner = signUp("Saml company");
        owner.put("/api/company/sign-in", settings(owner, Map.of("metadata", ""))).is(422);
        owner.put("/api/company/sign-in", settings(owner, Map.of("metadata", "<!DOCTYPE x [<!ENTITY y SYSTEM \"file:///etc/passwd\">]><x>&y;</x>"))).is(422);
        owner.put("/api/company/sign-in", settings(owner, Map.of("metadata", description().replace("HTTP-Redirect", "HTTP-POST")))).is(422);
        var set = owner.put("/api/company/sign-in", settings(owner, Map.of())).ok().body();
        assertThat(set.get("samlIssuer").asString()).isEqualTo(SERVICE);
        // Saved again without the description: it is kept.
        owner.put("/api/company/sign-in", settings(owner, Map.of("metadata", ""))).ok();
        var company = owner.companyId();
        assertThat(new Window().get("/api/open/sso/" + company + "/metadata").body()).contains("entityID=\"http://web.test/api/open/sso/" + company + "/metadata\"").contains("WantAssertionsSigned=\"true\"");

        for (var signed : List.of("Assertion", "Response")) {
            var window = new Window().leave(company);
            var says = new Says(company, window.asked, "ann-7", "ann7@ours.test");
            says.signs = signed;
            var on = window.post(company, says.answer());
            // Somebody else's browser cannot use what this one asked for.
            assertThat(new Window().end(on)).contains("stopped=late");
            assertThat(window.end(on)).isEqualTo("http://web.test/settings/account");
            var me = json.readTree(window.get("/api/auth/start").body()).get("me");
            assertThat(me.get("name").asString()).isEqualTo("Ann Saml");
            assertThat(me.get("companyId").asString()).isEqualTo(company.toString());
            assertThat(me.get("throughCompany").asBoolean()).isTrue();
            // The same answer again is worth nothing.
            assertThat(window.post(company, says.answer())).contains("stopped=late");
        }
        // Who starts on the page of the service is asked first.
        var there = new Window();
        var says = new Says(company, "", "ann-7", "ann7@ours.test");
        says.after = xml -> xml.replace(" InResponseTo=\"\"", "");
        assertThat(there.post(company, says.answer())).isEqualTo("/api/open/sso/" + company);
    }

    @Test
    void aForgedAnswerIsNotBelieved() throws Exception {
        var owner = signUp("Saml forged");
        owner.put("/api/company/sign-in", settings(owner, Map.of())).ok();
        var company = owner.companyId();
        var wrong = new java.util.LinkedHashMap<String, java.util.function.Consumer<Says>>();
        wrong.put("not signed", s -> s.signs = null);
        wrong.put("signed by somebody else", s -> s.signsWith = otherKey);
        wrong.put("signed in an old way", s -> s.method = "http://www.w3.org/2000/09/xmldsig#rsa-sha1");
        wrong.put("changed after signing", s -> s.after = xml -> xml.replace("eve@ours.test", "boss@ours.test"));
        wrong.put("a second statement in front", s -> s.after = xml -> xml.replace("<a:Assertion ", "<a:Assertion ID=\"_b\"><a:Issuer>" + SERVICE + "</a:Issuer></a:Assertion><a:Assertion "));
        wrong.put("the signed one hidden inside another", s -> s.after = xml -> {
            var from = xml.indexOf("<a:Assertion "); var to = xml.indexOf("</a:Assertion>") + 14;
            var signed = xml.substring(from, to);
            var signature = signed.substring(signed.indexOf("<ds:Signature"), signed.indexOf("</ds:Signature>") + 15);
            var evil = signed.replace(signature, signature.replace("</ds:Signature>", "<ds:Object>" + signed.replace(signature, "") + "</ds:Object></ds:Signature>")).replaceFirst("_a", "_evil").replaceFirst("eve@ours.test", "boss@ours.test");
            return xml.substring(0, from) + evil + xml.substring(to);
        });
        wrong.put("for another app", s -> s.values.put("ours", "https://other.test"));
        wrong.put("for another address", s -> s.values.put("back", "https://other.test/back"));
        wrong.put("an answer to another question", s -> s.values.put("asked", "_other"));
        wrong.put("too old", s -> s.values.put("until", soon(-10)));
        wrong.put("from another service", s -> s.values.put("issuer", "https://else.test"));
        wrong.put("a no", s -> s.values.put("status", "Responder"));
        wrong.put("a passing name", s -> s.values.put("format", "2.0:nameid-format:transient"));
        for (var one : wrong.entrySet()) {
            var window = new Window().leave(company);
            var says = new Says(company, window.asked, "eve", "eve@ours.test");
            one.getValue().accept(says);
            assertThat(window.post(company, says.answer())).as(one.getKey()).contains("stopped=service");
        }
        assertThat(new Window().post(company, "nonsense")).contains("stopped=late");
        assertThat(everything().sql("SELECT count(*) FROM platform.sso_person WHERE company_id = ?").param(company).query(Integer.class).single()).isZero();
        // The rules about who may join are the same as with the other kind.
        var stranger = new Window().leave(company);
        assertThat(stranger.end(stranger.post(company, new Says(company, stranger.asked, "zoe", "zoe@elsewhere.test").answer()))).contains("stopped=stranger");
    }
}
