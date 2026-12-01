package com.turnoshift.organization.domain;

import java.util.UUID;

public class InvalidSupervisorRoleException extends RuntimeException {
    public InvalidSupervisorRoleException(UUID userId) {
        super("El usuario con id " + userId + " no tiene rol SUPERVISOR requerido para asignarle ámbito de sedes.");
    }
}
