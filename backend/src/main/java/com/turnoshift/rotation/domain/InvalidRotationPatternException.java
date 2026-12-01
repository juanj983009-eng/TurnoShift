package com.turnoshift.rotation.domain;

/**
 * Excepción lanzada cuando la estructura de un patrón de rotación es inválida
 * (incompletitud de días, desfases desbordados, duraciones inconsistentes, etc.).
 */
public class InvalidRotationPatternException extends RotationDomainException {

    public InvalidRotationPatternException(String message) {
        super(message);
    }
}
