package com.modulyard.platform.internal.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class EmailSenderTest {

    private static java.util.Properties of(String security, String user) {
        var server = new JavaMailSenderImpl();
        server.setUsername(user);
        EmailSender.speak(server, security);
        return server.getJavaMailProperties();
    }

    @Test
    void neverSendsAPasswordInTheOpen() {
        assertThat(of("starttls", "me")).containsEntry("mail.smtp.starttls.required", "true").containsEntry("mail.smtp.auth", "true");
        assertThat(of("ssl", "me")).containsEntry("mail.smtp.ssl.enable", "true");
        assertThat(of("none", "")).isEmpty();
        assertThatThrownBy(() -> of("tls", "me")).hasMessageContaining("starttls");
    }
}
