package com.turnoshift.rotation.domain;

/**
 * Excepción lanzada cuando se detecta que un colaborador ya posee una suscripción activa
 * con vigencia superpuesta dentro de la organización.
 */
public class OverlappingRotationSubscriptionException extends RotationDomainException {

    public OverlappingRotationSubscriptionException(String message) {
        super(message);
    }
}
