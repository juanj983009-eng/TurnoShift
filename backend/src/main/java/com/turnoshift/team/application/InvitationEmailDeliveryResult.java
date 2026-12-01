package com.turnoshift.team.application;

import java.util.Objects;

/**
 * Resultado estructurado del intento de entrega de invitación de acceso por correo electrónico.
 */
public record InvitationEmailDeliveryResult(
        boolean sent,
        String status,
        String message
) {
    public InvitationEmailDeliveryResult {
        Objects.requireNonNull(status, "status no puede ser nulo");
        Objects.requireNonNull(message, "message no puede ser nulo");
    }

    public static InvitationEmailDeliveryResult sent(String message) {
        return new InvitationEmailDeliveryResult(true, "SENT", message);
    }

    public static InvitationEmailDeliveryResult notConfigured(String message) {
        return new InvitationEmailDeliveryResult(false, "NOT_CONFIGURED", message);
    }

    public static InvitationEmailDeliveryResult failed(String message) {
        return new InvitationEmailDeliveryResult(false, "FAILED", message);
    }

    public static InvitationEmailDeliveryResult notRequested() {
        return new InvitationEmailDeliveryResult(false, "NOT_REQUESTED", "Envío por correo no solicitado.");
    }
}
