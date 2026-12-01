package com.turnoshift.vacation.domain;

/**
 * Catálogo de tipos de transacción para el libro mayor de movimientos de saldo de vacaciones.
 */
public enum VacationTransactionType {
    /**
     * Asignación inicial de bolsa anual para el colaborador en el período.
     */
    ASIGNACION_INICIAL,

    /**
     * Ajuste administrativo directo (crédito o débito) ejecutado por un Administrador.
     */
    AJUSTE_ADMINISTRATIVO,

    /**
     * Reserva preventiva de días al registrarse una solicitud de ausencia de vacaciones en estado PENDIENTE.
     */
    RESERVA_SOLICITUD,

    /**
     * Liberación íntegra de días reservados tras el rechazo de la solicitud por parte del revisor.
     */
    LIBERACION_RECHAZO,

    /**
     * Liberación íntegra de días reservados tras el retiro/cancelación de la solicitud por parte del colaborador.
     */
    LIBERACION_CANCELACION,

    /**
     * Cargo y consumo definitivo del saldo tras la aprobación de la solicitud de vacaciones.
     */
    CONSUMO_APROBACION,

    /**
     * Reversión de consumo tras la anulación formal de unas vacaciones previamente aprobadas.
     */
    REVERSION_CONSUMO
}
