package com.turnoshift.rotation.domain;

import java.util.List;
import java.util.Objects;

/**
 * Validador de dominio para suscripciones de rotación.
 * Contiene la regla pura que detecta suscripciones activas con vigencias superpuestas
 * para el mismo colaborador dentro de la misma organización.
 */
public final class RotationSubscriptionValidator {

    private RotationSubscriptionValidator() {
    }

    /**
     * Valida que una suscripción activa no se superponga temporalmente con ninguna otra suscripción
     * activa preexistente del mismo colaborador dentro de la misma organización.
     */
    public static void validateNoOverlappingActiveSubscriptions(
            List<EmployeeRotationSubscription> existingSubs,
            EmployeeRotationSubscription newSub
    ) {
        Objects.requireNonNull(existingSubs, "existingSubs no puede ser nulo");
        Objects.requireNonNull(newSub, "newSub no puede ser nulo");

        if (!newSub.isActive()) {
            return;
        }

        for (EmployeeRotationSubscription existing : existingSubs) {
            if (!existing.isActive()) {
                continue;
            }
            if (existing.id().equals(newSub.id())) {
                continue;
            }
            if (!existing.organizationId().equals(newSub.organizationId())) {
                continue;
            }
            if (!existing.employeeId().equals(newSub.employeeId())) {
                continue;
            }

            if (existing.overlapsValidity(newSub.validFrom(), newSub.validUntil())) {
                throw new OverlappingRotationSubscriptionException(
                        "El colaborador " + newSub.employeeId() + " ya cuenta con una suscripción activa (" + existing.id() +
                        ") cuya vigencia [" + existing.validFrom() + " a " + (existing.validUntil() != null ? existing.validUntil() : "indefinido") +
                        "] se solapa con la nueva suscripción [" + newSub.validFrom() + " a " + (newSub.validUntil() != null ? newSub.validUntil() : "indefinido") + "]."
                );
            }
        }
    }
}
