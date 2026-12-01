package com.turnoshift.organization.domain;

public class SiteLicenseLimitExceededException extends RuntimeException {
    public SiteLicenseLimitExceededException(int currentActive, int maxActive) {
        super("Límite de sedes activas alcanzado (" + currentActive + "/" + maxActive + "). No es posible activar ni crear más sedes.");
    }
}
