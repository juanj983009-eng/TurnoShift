package com.turnoshift.team.infrastructure.email;

import com.turnoshift.team.application.InvitationEmailDeliveryResult;
import com.turnoshift.team.application.InvitationEmailSender;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Adaptador de infraestructura SMTP para el envío seguro de invitaciones de acceso.
 *
 * <p>Reglas de seguridad y privacidad:
 * <ul>
 *   <li>El secreto/token o enlace confidencial NUNCA se expone en logs ni en mensajes de error.</li>
 *   <li>Las direcciones de correo se enmascaran en los logs operativos.</li>
 *   <li>No se reporta éxito si el servidor SMTP rechaza el mensaje.</li>
 * </ul>
 */
@Component
public class SmtpInvitationEmailSender implements InvitationEmailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpInvitationEmailSender.class);
    private static final DateTimeFormatter TIME_FORMATTER =
            DateTimeFormatter.ofPattern("HH:mm 'UTC' (dd/MM/yyyy)").withZone(ZoneOffset.UTC);

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final InvitationEmailProperties properties;

    public SmtpInvitationEmailSender(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            InvitationEmailProperties properties
    ) {
        this.mailSenderProvider = Objects.requireNonNull(mailSenderProvider, "mailSenderProvider no puede ser nulo");
        this.properties = Objects.requireNonNull(properties, "properties no puede ser nulo");
    }

    @Override
    public boolean isConfigured() {
        return properties.isEnabled() && mailSenderProvider.getIfAvailable() != null;
    }

    @Override
    public InvitationEmailDeliveryResult sendInvitation(
            String recipientEmail,
            String employeeDisplayName,
            String role,
            String setupLink,
            Instant expiresAt
    ) {
        Objects.requireNonNull(recipientEmail, "recipientEmail no puede ser nulo");
        Objects.requireNonNull(setupLink, "setupLink no puede ser nulo");
        Objects.requireNonNull(expiresAt, "expiresAt no puede ser nulo");

        if (!isConfigured()) {
            log.info("Servicio de correo electrónico no configurado o inactivo; omitiendo envío para {}", maskEmail(recipientEmail));
            return InvitationEmailDeliveryResult.notConfigured("El servicio de correo electrónico no está configurado.");
        }

        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null) {
            return InvitationEmailDeliveryResult.notConfigured("El cliente de correo electrónico no está disponible.");
        }

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());

            String fromAddress = properties.getFromAddress();
            String fromName = properties.getFromName();
            helper.setFrom(new InternetAddress(fromAddress, fromName, StandardCharsets.UTF_8.name()));
            helper.setTo(recipientEmail);
            helper.setSubject("Invitación para configurar tu acceso a TurnoShift");

            String safeName = (employeeDisplayName != null && !employeeDisplayName.isBlank())
                    ? employeeDisplayName.trim()
                    : "colaborador";
            String safeRole = (role != null && !role.isBlank()) ? role.trim() : "COLABORADOR";
            String formattedExpiry = TIME_FORMATTER.format(expiresAt);

            String textBody = buildPlainTextBody(safeName, safeRole, setupLink, formattedExpiry);
            String htmlBody = buildHtmlBody(safeName, safeRole, setupLink, formattedExpiry);

            helper.setText(textBody, htmlBody);

            mailSender.send(message);

            log.info("Invitación de acceso enviada exitosamente por correo a {}", maskEmail(recipientEmail));
            return InvitationEmailDeliveryResult.sent("Invitación enviada por correo electrónico a " + recipientEmail + ".");
        } catch (MailAuthenticationException e) {
            log.warn("El proveedor de correo rechazó la autenticación para {}", maskEmail(recipientEmail));
            return InvitationEmailDeliveryResult.failed("El proveedor de correo rechazó las credenciales. Revisa la configuración del servicio de correo.");
        } catch (Exception e) {
            log.warn("Fallo al enviar correo de invitación a {}: {}", maskEmail(recipientEmail), e.getMessage());
            return InvitationEmailDeliveryResult.failed("No se pudo entregar el correo de invitación: " + e.getMessage());
        }
    }

    private String buildPlainTextBody(String name, String role, String link, String expiry) {
        return """
                Hola %s,

                Has sido invitado a TurnoShift con el rol de %s.
                Para activar tu cuenta y configurar tu contraseña de acceso, ingresa al siguiente enlace:
                %s

                Este enlace es confidencial, de un solo uso y expirará a las %s (30 minutos de vigencia).
                Si no solicitaste este acceso, puedes ignorar este mensaje de forma segura.

                Atentamente,
                El equipo de TurnoShift
                """.formatted(name, role, link, expiry);
    }

    private String buildHtmlBody(String name, String role, String link, String expiry) {
        return """
                <!DOCTYPE html>
                <html lang="es">
                <head>
                  <meta charset="UTF-8">
                  <title>Invitación a TurnoShift</title>
                </head>
                <body style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; background-color: #f8fafc; margin: 0; padding: 24px; color: #1e293b;">
                  <table align="center" border="0" cellpadding="0" cellspacing="0" width="100%%" style="max-width: 560px; background-color: #ffffff; border-radius: 8px; border: 1px solid #e2e8f0; overflow: hidden;">
                    <tr>
                      <td style="padding: 24px 32px; background-color: #0f172a; color: #ffffff;">
                        <h1 style="margin: 0; font-size: 20px; font-weight: 700; letter-spacing: -0.02em;">TurnoShift</h1>
                      </td>
                    </tr>
                    <tr>
                      <td style="padding: 32px;">
                        <h2 style="margin: 0 0 16px 0; font-size: 18px; color: #0f172a;">Configuración de tu cuenta de acceso</h2>
                        <p style="margin: 0 0 16px 0; font-size: 14px; line-height: 1.6;">Hola <strong>%s</strong>,</p>
                        <p style="margin: 0 0 20px 0; font-size: 14px; line-height: 1.6;">Has sido invitado a formar parte de TurnoShift con el rol de <strong>%s</strong>. Para activar tu cuenta y establecer tu contraseña de acceso, haz clic en el siguiente botón:</p>
                        <div style="text-align: center; margin: 28px 0;">
                          <a href="%s" style="background-color: #2563eb; color: #ffffff; padding: 12px 24px; text-decoration: none; border-radius: 6px; font-size: 14px; font-weight: 600; display: inline-block;">Activar cuenta y crear contraseña</a>
                        </div>
                        <p style="margin: 20px 0 8px 0; font-size: 12px; color: #64748b; line-height: 1.5;">O copia y pega el siguiente enlace en tu navegador:</p>
                        <p style="margin: 0 0 24px 0; font-size: 12px; word-break: break-all; color: #2563eb; background-color: #f1f5f9; padding: 8px 12px; border-radius: 4px;">%s</p>
                        <div style="background-color: #fffbeb; border: 1px solid #fde68a; border-radius: 6px; padding: 12px; margin-bottom: 24px;">
                          <p style="margin: 0; font-size: 12px; color: #92400e; line-height: 1.5;"><strong>Importante:</strong> Este enlace es confidencial, de un solo uso y expirará a las <strong>%s</strong> (30 minutos de vigencia).</p>
                        </div>
                        <p style="margin: 0; font-size: 12px; color: #64748b; line-height: 1.5;">Si tú no solicitaste este acceso, puedes desestimar este mensaje de forma segura.</p>
                      </td>
                    </tr>
                    <tr>
                      <td style="padding: 16px 32px; background-color: #f8fafc; border-top: 1px solid #e2e8f0; text-align: center; font-size: 11px; color: #94a3b8;">
                        TurnoShift — Sistema Integral de Gestión de Turnos Operativos
                      </td>
                    </tr>
                  </table>
                </body>
                </html>
                """.formatted(name, role, link, link, expiry);
    }

    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) return "[VACÍO]";
        int atIndex = email.indexOf('@');
        if (atIndex <= 1) return "***" + (atIndex >= 0 ? email.substring(atIndex) : "");
        String local = email.substring(0, atIndex);
        String domain = email.substring(atIndex);
        if (local.length() <= 2) {
            return local.charAt(0) + "***" + domain;
        }
        return local.charAt(0) + "***" + local.charAt(local.length() - 1) + domain;
    }
}
