package com.turnoshift.rotation.domain;

/**
 * Excepción lanzada cuando los parámetros de una suscripción de rotación son inválidos
 * (vigencia invertida, desfase negativo, etc.).
 */
public class InvalidRotationSubscriptionException extends RotationDomainException {

    public InvalidRotationSubscriptionException(String message) {
        super(message);
    }
}
