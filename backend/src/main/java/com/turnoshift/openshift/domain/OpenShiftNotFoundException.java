package com.turnoshift.openshift.domain;

import java.util.UUID;

public class OpenShiftNotFoundException extends RuntimeException {
    public OpenShiftNotFoundException(UUID id) {
        super("Oferta de turno abierto no encontrada: " + id);
    }
}
