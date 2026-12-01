-- =============================================================================
-- V38: attendance_record_breaks (Pausas Reales de Asistencia sin Redondeos)
-- =============================================================================
-- Registra pausas intrajornada vinculadas a una jornada concreta de asistencia.
-- Conserva instantes exactos en UTC generados por el servidor sin redondeos.
-- Garantiza como máximo UNA pausa abierta activa por jornada mediante índice único filtrado.
-- =============================================================================

CREATE TABLE attendance_record_breaks (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    attendance_record_id        UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,

    break_type                  VARCHAR(32)         NOT NULL    DEFAULT 'DESCANSO_PRINCIPAL',
    break_in_at                 DATETIMEOFFSET(3)   NOT NULL,
    break_out_at                DATETIMEOFFSET(3)   NULL,

    is_computable               BIT                 NOT NULL    DEFAULT 0,

    is_cancelled                BIT                 NOT NULL    DEFAULT 0,
    cancelled_at                DATETIMEOFFSET(3)   NULL,
    cancelled_by_user_id        UNIQUEIDENTIFIER    NULL,
    cancellation_reason         NVARCHAR(500)       NULL,

    original_break_in_at        DATETIMEOFFSET(3)   NULL,
    original_break_out_at       DATETIMEOFFSET(3)   NULL,
    is_corrected                BIT                 NOT NULL    DEFAULT 0,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,

    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_attendance_record_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_attendance_record_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_att_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_record
        FOREIGN KEY (organization_id, attendance_record_id)
        REFERENCES attendance_records (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_canceller
        FOREIGN KEY (organization_id, cancelled_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_att_breaks_chronology
        CHECK (break_out_at IS NULL OR break_out_at >= break_in_at),

    CONSTRAINT chk_att_breaks_cancellation_consistency
        CHECK (
            (is_cancelled = 0 AND cancelled_at IS NULL AND cancelled_by_user_id IS NULL) OR
            (is_cancelled = 1 AND cancelled_at IS NOT NULL AND cancelled_by_user_id IS NOT NULL AND cancellation_reason IS NOT NULL)
        ),

    CONSTRAINT chk_att_breaks_lock_version
        CHECK (lock_version >= 0)
);

-- Índice único filtrado para garantizar como máximo UNA pausa abierta activa simultánea por jornada
CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_record_breaks_single_open
    ON attendance_record_breaks (organization_id, attendance_record_id)
    WHERE break_out_at IS NULL AND is_cancelled = 0;

CREATE NONCLUSTERED INDEX ix_att_breaks_record_in
    ON attendance_record_breaks (organization_id, attendance_record_id, break_in_at ASC);

CREATE NONCLUSTERED INDEX ix_att_breaks_emp_in
    ON attendance_record_breaks (organization_id, employee_id, break_in_at DESC);
