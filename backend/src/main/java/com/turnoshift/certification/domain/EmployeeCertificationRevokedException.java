package com.turnoshift.certification.domain;

import java.util.UUID;

/**
 * Excepción lanzada al intentar modificar o revocar una acreditación que ya se encuentra revocada.
 */
public class EmployeeCertificationRevokedException extends InvalidEmployeeCertificationDataException {

    public EmployeeCertificationRevokedException(UUID accreditationId) {
        super("La acreditación " + accreditationId + " ya se encuentra revocada y no admite modificaciones.");
    }

    public EmployeeCertificationRevokedException(String message) {
        super(message);
    }
}
