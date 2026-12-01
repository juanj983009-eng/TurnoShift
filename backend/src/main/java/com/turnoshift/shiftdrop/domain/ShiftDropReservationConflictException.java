package com.turnoshift.shiftdrop.domain;

import java.util.UUID;

public class ShiftDropReservationConflictException extends ShiftDropConflictException {

    public ShiftDropReservationConflictException(UUID assignmentId) {
        super("La asignación " + assignmentId + " ya está reservada en una solicitud de cesión activa (RN-037/RN-040)");
    }

    public ShiftDropReservationConflictException(String message) {
        super(message);
    }
}
