package com.turnoshift.certification.domain;

import java.time.LocalDate;

/**
 * Excepción lanzada cuando el periodo de vigencia propuesto para una acreditación
 * se solapa destructivamente con otra acreditación activa del mismo colaborador para la misma certificación.
 */
public class EmployeeCertificationOverlapException extends RuntimeException {

    public EmployeeCertificationOverlapException(LocalDate validFrom, LocalDate validUntil) {
        super("El periodo de vigencia (" + validFrom + " a " + (validUntil != null ? validUntil : "indefinido")
                + ") se solapa con otra acreditación activa del colaborador para la misma certificación.");
    }

    public EmployeeCertificationOverlapException(String message) {
        super(message);
    }
}
