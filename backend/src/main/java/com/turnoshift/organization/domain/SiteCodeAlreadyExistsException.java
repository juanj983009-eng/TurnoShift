package com.turnoshift.organization.domain;

public class SiteCodeAlreadyExistsException extends RuntimeException {
    public SiteCodeAlreadyExistsException(String code) {
        super("Ya existe una sede con el código especificado en la organización: " + code);
    }
}
