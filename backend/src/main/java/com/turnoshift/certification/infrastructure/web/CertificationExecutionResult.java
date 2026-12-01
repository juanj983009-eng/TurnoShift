package com.turnoshift.certification.infrastructure.web;

/**
 * Resultado interno sellado para la ejecución determinista de mutaciones sobre certificaciones.
 */
public sealed interface CertificationExecutionResult {

    record Success(CertificationResponse certification) implements CertificationExecutionResult {}

    record CodeAlreadyExists(String code) implements CertificationExecutionResult {}

    record NotFound() implements CertificationExecutionResult {}

    record StaleVersion() implements CertificationExecutionResult {}
}
