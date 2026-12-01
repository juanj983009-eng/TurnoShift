package com.turnoshift.certification.domain;

import java.util.UUID;

public class EmployeeCertificationNotFoundException extends RuntimeException {
    private final UUID employeeCertificationId;

    public EmployeeCertificationNotFoundException(UUID employeeCertificationId) {
        super("Acreditación de empleado no encontrada con id: " + employeeCertificationId);
        this.employeeCertificationId = employeeCertificationId;
    }

    public UUID getEmployeeCertificationId() {
        return employeeCertificationId;
    }
}
