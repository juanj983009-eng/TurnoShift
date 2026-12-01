package com.turnoshift.shiftdrop.domain;

import java.util.UUID;

public class ShiftDropClaimNotFoundException extends ShiftDropDomainException {

    public ShiftDropClaimNotFoundException(UUID claimId) {
        super("Postulación a la cesión no encontrada: " + claimId);
    }

    public ShiftDropClaimNotFoundException(String message) {
        super(message);
    }
}
