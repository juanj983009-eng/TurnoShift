package com.turnoshift.assisted.domain;

/**
 * Motivos normativos y operativos por los cuales un candidato es descartado
 * para cubrir una plaza o vacante específica de un turno.
 *
 * <p><b>Importante:</b> Distingue estrictamente los motivos de descarte (bloqueantes
 * para la adjudicación de una plaza concreta) de las advertencias operativas
 * (como el exceso de jornada semanal {@code WEEKLY_PLANNED_MINUTES_EXCEEDED},
 * que conforme a la política vigente se gestiona como aviso {@code ValidationWarning}
 * sin bloquear ni descartar al colaborador si la empresa decide programarlo).
 */
public enum DiscardReason {

    /** El colaborador no se encuentra activo en la organización. */
    EMPLOYEE_INACTIVE,

    /** El colaborador no cuenta con autorización explícita para prestar servicios en la sede del turno. */
    EMPLOYEE_SITE_UNAUTHORIZED,

    /** El puesto asignado no coincide con el puesto principal del colaborador (RN-010). */
    POSITION_MISMATCH,

    /** El colaborador no posee una certificación obligatoria exigida por el puesto. */
    CERTIFICATION_MISSING,

    /** La certificación obligatoria se encuentra vencida durante todo o parte del horario del turno. */
    CERTIFICATION_EXPIRED,

    /** La certificación obligatoria entra en vigencia con posterioridad al inicio del turno. */
    CERTIFICATION_NOT_YET_VALID,

    /** El colaborador presenta una indisponibilidad médica o permiso activo en el intervalo (RN-019). */
    EMPLOYEE_UNAVAILABLE,

    /** El colaborador cuenta con un período de vacaciones aprobado en la fecha del turno (Bloque 4). */
    VACATION_APPROVED,

    /** El turno colisiona temporalmente con otro turno programado en el borrador o con un turno adjudicado previamente en la misma corrida (RN-017). */
    SHIFT_OVERLAP,

    /** El descanso con el turno precedente o subsiguiente no alcanza el mínimo continuo obligatorio (RN-018). */
    MINIMUM_REST_VIOLATION,

    /**
     * El colaborador presenta un compromiso preexistente o descanso obligatorio en otra sede de la organización.
     * Preserva la privacidad de la sede ajena cuando el supervisor no cuenta con permisos sobre ella.
     */
    CROSS_SITE_SCHEDULE_CONFLICT
}
