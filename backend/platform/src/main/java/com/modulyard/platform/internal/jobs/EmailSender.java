package com.modulyard.platform.internal.jobs;

import com.modulyard.platform.Trial;
import com.modulyard.platform.Email;
import com.modulyard.platform.Jobs;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.mail.javamail.MimeMessagePreparator;
import org.springframework.stereotype.Component;

@Component
class EmailSender implements Jobs.Handler<Email> {

    private final JavaMailSender mail;
    private final String from;
    private final Trial trial;

    EmailSender(JavaMailSender mail, @Value("${modulyard.mail-from}") String from, @Value("${modulyard.smtp-security:none}") String security, Trial trial) {
        this.trial = trial;
        this.mail = mail;
        this.from = from;
        if (mail instanceof JavaMailSenderImpl server) speak(server, security);
    }

    /** Never falls back to sending a password or a letter in the open. */
    static void speak(JavaMailSenderImpl server, String security) {
        var how = server.getJavaMailProperties();
        switch (security) {
            case "none" -> {}
            case "starttls" -> {
                how.setProperty("mail.smtp.starttls.enable", "true");
                how.setProperty("mail.smtp.starttls.required", "true");
                how.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            }
            case "ssl" -> {
                how.setProperty("mail.smtp.ssl.enable", "true");
                how.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            }
            default -> throw new IllegalStateException("MODULYARD_SMTP_SECURITY is \"" + security + "\". Use none, starttls or ssl.");
        }
        if (server.getUsername() != null && !server.getUsername().isBlank()) how.setProperty("mail.smtp.auth", "true");
    }

    @Override public String kind() { return Email.KIND; }
    @Override public Class<Email> payloadType() { return Email.class; }

    @Override
    public void run(Email email) {
        if (trial.here()) return;
        MimeMessagePreparator message = mime -> {
            var text = new MimeMessageHelper(mime, email.file() != null, "UTF-8");
            text.setFrom(from);
            text.setTo(email.to());
            text.setSubject(email.subject());
            text.setText(email.text());
            if (email.file() != null) text.addAttachment(email.file().name(), new org.springframework.core.io.ByteArrayResource(email.file().content()), email.file().type());
            for (var header : email.headers().entrySet()) mime.setHeader(header.getKey(), header.getValue());
        };
        mail.send(message);
    }
}
