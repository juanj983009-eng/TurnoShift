package com.turnoshift.organization.domain;

public class EmployeeHasPendingCommitmentsException extends RuntimeException {
    public EmployeeHasPendingCommitmentsException(String reason) {
        super(reason);
    }
}
