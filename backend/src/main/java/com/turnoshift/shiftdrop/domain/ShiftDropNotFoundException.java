package com.turnoshift.shiftdrop.domain;

import java.util.UUID;

public class ShiftDropNotFoundException extends ShiftDropDomainException {

    public ShiftDropNotFoundException(UUID dropId) {
        super("Solicitud de cesión no encontrada: " + dropId);
    }

    public ShiftDropNotFoundException(String message) {
        super(message);
    }
}
