package com.turnoshift.team.infrastructure.web;

import com.turnoshift.team.application.EmployeeUserAccountEmission;
import com.turnoshift.team.application.InvitationEmailDeliveryResult;

import java.time.Instant;
import java.util.UUID;

public record EmployeeUserAccountResponse(
        UUID userId,
        UUID employeeId,
        String email,
        String role,
        String setupLink,
        Instant expiresAt,
        boolean emailSent,
        String emailDeliveryStatus,
        String emailDeliveryMessage
) {
    public static EmployeeUserAccountResponse from(EmployeeUserAccountEmission emission) {
        return new EmployeeUserAccountResponse(
                emission.userId(),
                emission.employeeId(),
                emission.email(),
                emission.role(),
                emission.setupLink(),
                emission.expiresAt(),
                false,
                "NOT_REQUESTED",
                "Envío por correo no solicitado."
        );
    }

    public static EmployeeUserAccountResponse from(
            EmployeeUserAccountEmission emission,
            InvitationEmailDeliveryResult deliveryResult
    ) {
        return new EmployeeUserAccountResponse(
                emission.userId(),
                emission.employeeId(),
                emission.email(),
                emission.role(),
                emission.setupLink(),
                emission.expiresAt(),
                deliveryResult.sent(),
                deliveryResult.status(),
                deliveryResult.message()
        );
    }

    public EmployeeUserAccountResponse withDeliveryResult(InvitationEmailDeliveryResult deliveryResult) {
        return new EmployeeUserAccountResponse(
                userId,
                employeeId,
                email,
                role,
                setupLink,
                expiresAt,
                deliveryResult.sent(),
                deliveryResult.status(),
                deliveryResult.message()
        );
    }

    public EmployeeUserAccountResponse(
            UUID userId,
            UUID employeeId,
            String email,
            String role,
            String setupLink,
            Instant expiresAt
    ) {
        this(userId, employeeId, email, role, setupLink, expiresAt, false, "NOT_REQUESTED", "Envío por correo no solicitado.");
    }

    @Override
    public String toString() {
        return "EmployeeUserAccountResponse[userId=" + userId + ", employeeId=" + employeeId + ", email=" + email + ", role=" + role + ", setupLink=[PROTECTED], expiresAt=" + expiresAt + ", emailSent=" + emailSent + ", emailDeliveryStatus=" + emailDeliveryStatus + "]";
    }
}
