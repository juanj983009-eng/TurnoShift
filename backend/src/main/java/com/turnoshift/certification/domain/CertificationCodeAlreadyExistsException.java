package com.turnoshift.certification.domain;

public class CertificationCodeAlreadyExistsException extends RuntimeException {
    private final String code;

    public CertificationCodeAlreadyExistsException(String code) {
        super("Ya existe una certificación con el código: " + code);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
