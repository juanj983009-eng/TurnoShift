package com.turnoshift.rotation.domain;

/**
 * Excepción lanzada cuando se intenta suscribir un patrón asociado a una sede específica
 * en una sede distinta o discrepante.
 */
public class PatternSiteMismatchException extends RotationDomainException {

    public PatternSiteMismatchException(String message) {
        super(message);
    }
}
