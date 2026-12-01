package com.turnoshift.certification.infrastructure.persistence;

public class CertificationDataAccessException extends RuntimeException {
    public CertificationDataAccessException(Throwable cause) {
        super("Error de acceso a datos en el módulo de certificaciones", cause);
    }
}
