package com.turnoshift.certification.infrastructure.web;

/**
 * Resultado interno sellado para la ejecución determinista de mutaciones sobre requisitos de puesto.
 */
public sealed interface PositionRequirementsExecutionResult {

    record Success(PositionCertificationRequirementsResponse requirements) implements PositionRequirementsExecutionResult {}

    record PositionNotFound() implements PositionRequirementsExecutionResult {}

    record PositionStaleVersion() implements PositionRequirementsExecutionResult {}

    record CertificationNotFound() implements PositionRequirementsExecutionResult {}

    record CertificationInactive(String code) implements PositionRequirementsExecutionResult {}
}
