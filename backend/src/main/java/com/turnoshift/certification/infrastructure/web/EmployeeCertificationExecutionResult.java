package com.turnoshift.certification.infrastructure.web;

public sealed interface EmployeeCertificationExecutionResult {

    record Success(EmployeeCertificationResponse response) implements EmployeeCertificationExecutionResult {}

    record EmployeeNotFound() implements EmployeeCertificationExecutionResult {}

    record CertificationNotFound() implements EmployeeCertificationExecutionResult {}

    record CertificationInactive(String code) implements EmployeeCertificationExecutionResult {}

    record AccreditationNotFound() implements EmployeeCertificationExecutionResult {}

    record AlreadyRevoked() implements EmployeeCertificationExecutionResult {}

    record StaleVersion() implements EmployeeCertificationExecutionResult {}

    record OverlapConflict() implements EmployeeCertificationExecutionResult {}
}
