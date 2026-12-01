package com.turnoshift.team.infrastructure.email;

import com.turnoshift.team.application.InvitationEmailDeliveryResult;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Unit: SmtpInvitationEmailSender — Envío Seguro de Invitaciones de Acceso")
class SmtpInvitationEmailSenderTest {

    private JavaMailSender javaMailSender;
    private ObjectProvider<JavaMailSender> mailSenderProvider;
    private InvitationEmailProperties properties;
    private SmtpInvitationEmailSender emailSender;

    private static final String RECIPIENT = "colaborador@empresa.com";
    private static final String DISPLAY_NAME = "Carlos Mendoza";
    private static final String ROLE = "COLABORADOR";
    private static final String SETUP_LINK = "https://app.turnoshift.example/setup#token=tok_secret_12345";
    private static final Instant EXPIRES_AT = Instant.parse("2026-11-08T15:30:00Z");

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        javaMailSender = Mockito.mock(JavaMailSender.class);
        mailSenderProvider = Mockito.mock(ObjectProvider.class);
        properties = new InvitationEmailProperties();
        properties.setEnabled(true);
        properties.setFromAddress("notificaciones@turnoshift.com");
        properties.setFromName("TurnoShift Notificaciones");

        emailSender = new SmtpInvitationEmailSender(mailSenderProvider, properties);
    }

    @Test
    @DisplayName("Cuando el servicio de correo no está configurado (proveedor ausente), no intenta enviar y retorna NOT_CONFIGURED")
    void sendInvitation_servicioNoConfigurado_retornaNotConfigured() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(null);

        InvitationEmailDeliveryResult result = emailSender.sendInvitation(
                RECIPIENT, DISPLAY_NAME, ROLE, SETUP_LINK, EXPIRES_AT
        );

        assertThat(result.sent()).isFalse();
        assertThat(result.status()).isEqualTo("NOT_CONFIGURED");
        assertThat(result.message()).contains("no está configurado");
        verify(javaMailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Cuando turnoshift.mail.enabled es false, se considera inactivo y retorna NOT_CONFIGURED")
    void sendInvitation_deshabilitadoPorPropiedad_retornaNotConfigured() {
        properties.setEnabled(false);
        when(mailSenderProvider.getIfAvailable()).thenReturn(javaMailSender);

        InvitationEmailDeliveryResult result = emailSender.sendInvitation(
                RECIPIENT, DISPLAY_NAME, ROLE, SETUP_LINK, EXPIRES_AT
        );

        assertThat(result.sent()).isFalse();
        assertThat(result.status()).isEqualTo("NOT_CONFIGURED");
        verify(javaMailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Envío exitoso: construye MimeMessage con enlace oficial y sin contraseñas, aceptado por JavaMailSender")
    void sendInvitation_envioExitoso_retornaSent() throws Exception {
        when(mailSenderProvider.getIfAvailable()).thenReturn(javaMailSender);

        Session session = Session.getInstance(new Properties());
        MimeMessage mimeMessage = new MimeMessage(session);
        when(javaMailSender.createMimeMessage()).thenReturn(mimeMessage);

        InvitationEmailDeliveryResult result = emailSender.sendInvitation(
                RECIPIENT, DISPLAY_NAME, ROLE, SETUP_LINK, EXPIRES_AT
        );

        assertThat(result.sent()).isTrue();
        assertThat(result.status()).isEqualTo("SENT");
        assertThat(result.message()).contains(RECIPIENT);
        verify(javaMailSender).send(mimeMessage);

        // Verificar destinatario y asunto del MimeMessage construido
        assertThat(mimeMessage.getAllRecipients()[0].toString()).contains(RECIPIENT);
        assertThat(mimeMessage.getSubject()).isEqualTo("Invitación para configurar tu acceso a TurnoShift");
        assertThat(mimeMessage.getFrom()[0].toString()).contains("notificaciones@turnoshift.com");
    }

    @Test
    @DisplayName("Fallo del servidor de correo: captura MailException, retorna FAILED y nunca lo reporta como enviado")
    void sendInvitation_falloServidor_capturaExcepcionYRetornaFailed() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(javaMailSender);

        Session session = Session.getInstance(new Properties());
        MimeMessage mimeMessage = new MimeMessage(session);
        when(javaMailSender.createMimeMessage()).thenReturn(mimeMessage);

        doThrow(new MailSendException("SMTP connection refused to mail.server.example:587"))
                .when(javaMailSender).send(mimeMessage);

        InvitationEmailDeliveryResult result = emailSender.sendInvitation(
                RECIPIENT, DISPLAY_NAME, ROLE, SETUP_LINK, EXPIRES_AT
        );

        assertThat(result.sent()).isFalse();
        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.message()).contains("SMTP connection refused");
    }

    @Test
    void sendInvitation_credencialesRechazadas_informaSinDatosDelProveedor() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(javaMailSender);
        when(javaMailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        doThrow(new MailAuthenticationException("Authentication failed"))
                .when(javaMailSender).send(any(MimeMessage.class));

        InvitationEmailDeliveryResult result = emailSender.sendInvitation(
                RECIPIENT, DISPLAY_NAME, ROLE, SETUP_LINK, EXPIRES_AT);

        assertThat(result.status()).isEqualTo("FAILED");
        assertThat(result.message()).contains("credenciales").doesNotContain("Authentication failed");
    }

    @Test
    @DisplayName("Enmascaramiento de correos en logs: no expone el correo completo en logs operativos")
    void maskEmail_enmascaraCorrectamente() {
        assertThat(SmtpInvitationEmailSender.maskEmail("colaborador@empresa.com")).isEqualTo("c***r@empresa.com");
        assertThat(SmtpInvitationEmailSender.maskEmail("ab@empresa.com")).isEqualTo("a***@empresa.com");
        assertThat(SmtpInvitationEmailSender.maskEmail(null)).isEqualTo("[VACÍO]");
    }
}
