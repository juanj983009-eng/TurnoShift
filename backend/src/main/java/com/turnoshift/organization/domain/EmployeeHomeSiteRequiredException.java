package com.turnoshift.organization.domain;

import java.util.UUID;

public class EmployeeHomeSiteRequiredException extends RuntimeException {
    public EmployeeHomeSiteRequiredException(UUID homeSiteId) {
        super("La sede principal de adscripción del colaborador (" + homeSiteId + ") debe permanecer autorizada.");
    }
}
