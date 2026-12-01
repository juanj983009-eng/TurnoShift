package com.turnoshift.openshift.domain;

import java.util.UUID;

public class OpenShiftClaimNotFoundException extends RuntimeException {

    public OpenShiftClaimNotFoundException(UUID claimId) {
        super("No se encontró la postulación con identificador " + claimId);
    }

    public OpenShiftClaimNotFoundException(String message) {
        super(message);
    }
}
