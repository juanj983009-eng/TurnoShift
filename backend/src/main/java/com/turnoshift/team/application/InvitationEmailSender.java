package com.turnoshift.team.application;

import java.time.Instant;

/**
 * Puerto de aplicación para el envío de invitaciones de acceso y activación a colaboradores.
 */
public interface InvitationEmailSender {

    /**
     * Envía la invitación con el enlace oficial de activación de un solo uso al colaborador.
     *
     * @param recipientEmail      correo electrónico destinatario
     * @param employeeDisplayName nombre visible del colaborador
     * @param role                rol asignado (COLABORADOR o SUPERVISOR)
     * @param setupLink           enlace oficial con token temporal (nunca debe registrarse en logs)
     * @param expiresAt           instante de expiración del enlace
     * @return resultado estructurado del intento de entrega
     */
    InvitationEmailDeliveryResult sendInvitation(
            String recipientEmail,
            String employeeDisplayName,
            String role,
            String setupLink,
            Instant expiresAt
    );

    /**
     * Indica si el servicio de correo se encuentra configurado y disponible para emitir envíos.
     */
    boolean isConfigured();
}
