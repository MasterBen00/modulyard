package com.modulyard;

import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.activation.DataHandler;
import jakarta.mail.util.ByteArrayDataSource;
import java.util.Map;
import java.util.Properties;

/** A small mail server with one mailbox, for tests that read mail. */
final class MailServer implements AutoCloseable {

    static final String PASSWORD = "practice";
    final String address;
    private final GreenMail server = new GreenMail(new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAP));
    private final GreenMailUser user;

    MailServer(String address) {
        this.address = address;
        server.start();
        user = server.setUser(address, address, PASSWORD);
    }

    Map<String, Object> settings(String receiver) {
        return Map.of("receiver", receiver, "address", address, "host", "127.0.0.1", "port", server.getImap().getPort(), "username", address, "password", PASSWORD);
    }

    /** @param files names and contents, in turns */
    void arrives(String to, String subject, String text, Object... files) throws Exception {
        var mail = new MimeMessage(Session.getInstance(new Properties()));
        mail.setFrom(new InternetAddress("ada@example.com", "Ada Example"));
        mail.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        mail.setSubject(subject);
        var parts = new MimeMultipart();
        var words = new MimeBodyPart();
        words.setText(text);
        parts.addBodyPart(words);
        for (int i = 0; i < files.length; i += 2) {
            var part = new MimeBodyPart();
            part.setDataHandler(new DataHandler(new ByteArrayDataSource((byte[]) files[i + 1], "application/octet-stream")));
            part.setFileName((String) files[i]);
            parts.addBodyPart(part);
        }
        mail.setContent(parts);
        mail.saveChanges();
        user.deliver(mail);
    }

    Map<String, Object> own() { return Map.of("address", address, "host", "127.0.0.1", "port", server.getImap().getPort(), "username", address, "password", PASSWORD); }

    /** A mail with headers in turns, into the inbox or a folder such as Sent. */
    void put(String folder, String from, String to, String subject, String text, String... headers) throws Exception {
        var mail = new MimeMessage(Session.getInstance(new Properties()));
        mail.setFrom(new InternetAddress(from));
        mail.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to));
        mail.setSubject(subject);
        mail.setText(text);
        mail.setSentDate(new java.util.Date());
        mail.saveChanges();
        for (int i = 0; i < headers.length; i += 2) mail.setHeader(headers[i], headers[i + 1]);
        if (folder == null) { user.deliver(mail); return; }
        folder(folder).store(mail);
    }

    com.icegreen.greenmail.store.MailFolder folder(String name) throws Exception {
        var store = server.getManagers().getImapHostManager();
        var there = store.getFolder(user, name);
        return there != null ? there : store.createMailbox(user, name);
    }

    @Override public void close() { server.stop(); }
}
