package com.modulyard.platform.internal.access;

import com.modulyard.platform.connections.Connector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.xml.XMLConstants;
import javax.xml.crypto.KeySelector;
import javax.xml.crypto.MarshalException;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureException;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * The part of SAML 2.0 that signing in needs: we ask with a redirect, the service answers with a signed form.
 * Values are only read from the element whose signature was checked, and only answers to a question of ours count.
 */
final class Saml {

    /** How a service describes itself. */
    record Service(String name, String address, List<String> certificates) {}
    record Person(String subject, String email, String name) {}
    /** An answer that must not be believed. */
    static final class Wrong extends Exception {
        Wrong(String why) { super(why); }
    }

    private static final String P = "urn:oasis:names:tc:SAML:2.0:protocol", A = "urn:oasis:names:tc:SAML:2.0:assertion", M = "urn:oasis:names:tc:SAML:2.0:metadata", D = XMLSignature.XMLNS;
    private static final String FORM = "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST", REDIRECT = "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect";
    private static final Set<String> SIGNATURES = Set.of("http://www.w3.org/2001/04/xmldsig-more#rsa-sha256", "http://www.w3.org/2001/04/xmldsig-more#rsa-sha384", "http://www.w3.org/2001/04/xmldsig-more#rsa-sha512",
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha256", "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha384", "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha512");
    private static final Set<String> DIGESTS = Set.of("http://www.w3.org/2001/04/xmlenc#sha256", "http://www.w3.org/2001/04/xmldsig-more#sha384", "http://www.w3.org/2001/04/xmlenc#sha512");
    private static final Set<String> TRANSFORMS = Set.of(Transform.ENVELOPED, "http://www.w3.org/2001/10/xml-exc-c14n#", "http://www.w3.org/2001/10/xml-exc-c14n#WithComments");
    private static final Set<String> EMAIL = Set.of("email", "mail", "emailaddress", "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress", "urn:oid:0.9.2342.19200300.100.1.3");
    private static final Set<String> NAME = Set.of("displayname", "name", "cn", "http://schemas.microsoft.com/identity/claims/displayname", "urn:oid:2.16.840.1.113730.3.1.241");
    private static final Set<String> FIRST = Set.of("firstname", "givenname", "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/givenname", "urn:oid:2.5.4.42");
    private static final Set<String> LAST = Set.of("lastname", "surname", "sn", "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/surname", "urn:oid:2.5.4.4");
    private static final Duration SLACK = Duration.ofMinutes(2);

    private Saml() {}

    static Document read(byte[] xml) throws Wrong {
        try {
            var factory = DocumentBuilderFactory.newDefaultNSInstance();
            // No document type means no outside files and no bombs.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new Wrong("It is not readable XML.");
        }
    }

    static Service service(byte[] xml) {
        Element root;
        try {
            root = read(xml).getDocumentElement();
        } catch (Wrong e) {
            throw new Connector.Refused("This is not the description of a sign-in service.");
        }
        var all = root.getElementsByTagNameNS(M, "IDPSSODescriptor");
        if (all.getLength() != 1) throw new Connector.Refused("This does not describe exactly one sign-in service.");
        var it = (Element) all.item(0);
        var name = ((Element) it.getParentNode()).getAttribute("entityID").strip();
        var address = children(it, M, "SingleSignOnService").stream().filter(e -> e.getAttribute("Binding").equals(REDIRECT)).map(e -> e.getAttribute("Location")).findFirst()
                .orElseThrow(() -> new Connector.Refused("The service does not take people who are sent with a redirect."));
        var certificates = new ArrayList<String>();
        for (var key : children(it, M, "KeyDescriptor")) {
            if (key.getAttribute("use").equals("encryption")) continue;
            var found = key.getElementsByTagNameNS(D, "X509Certificate");
            for (int i = 0; i < found.getLength(); i++) certificates.add(found.item(i).getTextContent().replaceAll("\\s", ""));
        }
        if (name.isEmpty() || certificates.isEmpty() || certificates.size() > 10) throw new Connector.Refused("The description has no name or no certificate.");
        certificates.forEach(Saml::certificate);
        return new Service(name, address, certificates.stream().distinct().toList());
    }

    private static X509Certificate certificate(String base64) {
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
        } catch (Exception e) {
            throw new Connector.Refused("One of the certificates cannot be read.");
        }
    }

    /** Where the browser goes with our question. */
    static String ask(String service, String id, String ours, String back, String state) {
        var xml = "<samlp:AuthnRequest xmlns:samlp=\"" + P + "\" xmlns:saml=\"" + A + "\" ID=\"" + id + "\" Version=\"2.0\" IssueInstant=\"" + Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS) + "\" Destination=\"" + safe(service)
                + "\" ProtocolBinding=\"" + FORM + "\" AssertionConsumerServiceURL=\"" + safe(back) + "\"><saml:Issuer>" + safe(ours) + "</saml:Issuer><samlp:NameIDPolicy AllowCreate=\"true\"/></samlp:AuthnRequest>";
        var small = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(small, new Deflater(Deflater.DEFAULT_COMPRESSION, true))) {
            out.write(xml.getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return service + (service.contains("?") ? "&" : "?") + "SAMLRequest=" + URLEncoder.encode(Base64.getEncoder().encodeToString(small.toByteArray()), StandardCharsets.UTF_8) + "&RelayState=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }

    /** How we describe ourselves, for the people who set up the service. */
    static String describe(String ours, String back) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<md:EntityDescriptor xmlns:md=\"" + M + "\" entityID=\"" + safe(ours) + "\"><md:SPSSODescriptor AuthnRequestsSigned=\"false\" WantAssertionsSigned=\"true\" protocolSupportEnumeration=\"" + P
                + "\"><md:AssertionConsumerService Binding=\"" + FORM + "\" Location=\"" + safe(back) + "\" index=\"0\" isDefault=\"true\"/></md:SPSSODescriptor></md:EntityDescriptor>\n";
    }

    private static String safe(String text) { return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;"); }

    /** Whether nobody asked for this, for example because the person started on the page of their service. */
    static boolean unasked(String answer) {
        try {
            var root = read(Base64.getMimeDecoder().decode(answer)).getDocumentElement();
            return root.getLocalName().equals("Response") && root.getAttribute("InResponseTo").isEmpty();
        } catch (Wrong | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * @param service who must have signed it
     * @param asked   the number of our question
     * @param ours    our name there
     * @param back    the address the answer was sent to
     */
    static Person person(String answer, Service service, String asked, String ours, String back, Instant now) throws Wrong {
        Document document;
        try {
            document = read(Base64.getMimeDecoder().decode(answer));
        } catch (IllegalArgumentException e) {
            throw new Wrong("It is not encoded as it should be.");
        }
        var response = document.getDocumentElement();
        must(P.equals(response.getNamespaceURI()) && "Response".equals(response.getLocalName()), "It is no answer.");
        must(document.getElementsByTagNameNS(A, "EncryptedAssertion").getLength() == 0, "The answer is encrypted. Turn that off in the service, the connection is encrypted already.");
        var status = one(one(response, P, "Status"), P, "StatusCode").getAttribute("Value");
        must(status.equals("urn:oasis:names:tc:SAML:2.0:status:Success"), "The service said no: " + status);
        // A second one anywhere could be read by mistake instead of the signed one.
        must(document.getElementsByTagNameNS(A, "Assertion").getLength() == 1, "There must be exactly one statement.");
        var said = one(response, A, "Assertion");
        var signed = children(said, D, "Signature").isEmpty() ? response : said;
        check(signed, service.certificates());

        must(response.getAttribute("InResponseTo").equals(asked), "It answers another question.");
        must(response.getAttribute("Destination").isEmpty() || response.getAttribute("Destination").equals(back), "It is meant for another address.");
        must(text(one(said, A, "Issuer")).equals(service.name()), "Somebody else made it.");
        var who = one(said, A, "Subject");
        boolean confirmed = children(who, A, "SubjectConfirmation").stream().filter(c -> c.getAttribute("Method").equals("urn:oasis:names:tc:SAML:2.0:cm:bearer")).flatMap(c -> children(c, A, "SubjectConfirmationData").stream())
                .anyMatch(c -> c.getAttribute("Recipient").equals(back) && c.getAttribute("InResponseTo").equals(asked) && c.getAttribute("NotBefore").isEmpty() && before(now, c.getAttribute("NotOnOrAfter"), true));
        must(confirmed, "It is not for us, or too old.");
        var rules = one(said, A, "Conditions");
        must(after(now, rules.getAttribute("NotBefore")) && before(now, rules.getAttribute("NotOnOrAfter"), false), "It is not valid at this time.");
        var audiences = children(rules, A, "AudienceRestriction");
        must(!audiences.isEmpty() && audiences.stream().allMatch(a -> children(a, A, "Audience").stream().anyMatch(x -> text(x).equals(ours))), "It is meant for another app.");

        var id = one(who, A, "NameID");
        var subject = text(id);
        must(!subject.isEmpty() && subject.length() <= 500, "It does not say who it is.");
        must(!id.getAttribute("Format").endsWith(":transient"), "The service gives a new name every time. Choose the email address or a lasting ID as the name.");
        String email = null, name = null, first = null, last = null;
        for (var list : children(said, A, "AttributeStatement")) for (var a : children(list, A, "Attribute")) {
            var key = a.getAttribute("Name").toLowerCase(java.util.Locale.ROOT);
            var values = children(a, A, "AttributeValue");
            if (values.isEmpty()) continue;
            var value = text(values.getFirst());
            if (EMAIL.contains(key)) email = value;
            else if (NAME.contains(key)) name = value;
            else if (FIRST.contains(key)) first = value;
            else if (LAST.contains(key)) last = value;
        }
        if (email == null && subject.contains("@")) email = subject;
        // Some services put the sign-in name under "name", which says less than the two parts.
        if (first != null && last != null && (name == null || name.contains("@"))) name = first + " " + last;
        return new Person(subject, email, name);
    }

    private static void check(Element signed, List<String> certificates) throws Wrong {
        var signature = one(signed, D, "Signature");
        var id = signed.getAttribute("ID");
        must(!id.isEmpty(), "The signed part has no number.");
        for (var certificate : certificates) {
            var context = new DOMValidateContext(KeySelector.singletonKeySelector((Key) certificate(certificate).getPublicKey()), signature);
            context.setProperty("org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
            context.setIdAttributeNS(signed, null, "ID");
            try {
                var it = XMLSignatureFactory.getInstance("DOM").unmarshalXMLSignature(context);
                var about = it.getSignedInfo().getReferences();
                must(SIGNATURES.contains(it.getSignedInfo().getSignatureMethod().getAlgorithm()), "The signature is of a kind that is not safe any more. Use SHA-256.");
                must(about.size() == 1 && about.getFirst().getURI().equals("#" + id), "The signature is about something else.");
                must(DIGESTS.contains(about.getFirst().getDigestMethod().getAlgorithm()), "The signature is of a kind that is not safe any more. Use SHA-256.");
                must(about.getFirst().getTransforms().stream().allMatch(t -> TRANSFORMS.contains(t.getAlgorithm())), "The signature leaves something out.");
                must(count(signed, id) == 1, "Two parts have the same number.");
                if (it.validate(context)) return;
            } catch (MarshalException | XMLSignatureException | RuntimeException e) {
                throw new Wrong("The signature cannot be read.");
            }
        }
        throw new Wrong("The signature is not from this service.");
    }

    private static int count(Element signed, String id) {
        var all = signed.getOwnerDocument().getElementsByTagName("*");
        int count = 0;
        for (int i = 0; i < all.getLength(); i++) if (((Element) all.item(i)).getAttribute("ID").equals(id)) count++;
        return count;
    }

    private static boolean before(Instant now, String time, boolean needed) { return time.isEmpty() ? !needed : now.minus(SLACK).isBefore(OffsetDateTime.parse(time).toInstant()); }
    private static boolean after(Instant now, String time) { return time.isEmpty() || !now.plus(SLACK).isBefore(OffsetDateTime.parse(time).toInstant()); }
    private static String text(Element e) { return e.getTextContent().strip(); }
    private static void must(boolean right, String why) throws Wrong { if (!right) throw new Wrong(why); }

    private static List<Element> children(Element in, String space, String name) {
        var found = new ArrayList<Element>();
        for (Node n = in.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e && space.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) found.add(e);
        return found;
    }

    private static Element one(Element in, String space, String name) throws Wrong {
        var found = children(in, space, name);
        must(found.size() == 1, "It has " + (found.isEmpty() ? "no " : "more than one ") + name + ".");
        return found.getFirst();
    }
}
