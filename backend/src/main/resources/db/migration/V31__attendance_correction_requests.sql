-- =============================================================================
-- V31: attendance_correction_requests (Solicitudes de Corrección de Asistencia)
-- =============================================================================
-- Permite a un colaborador solicitar la revisión de una marcación propia (entrada o salida),
-- indicando motivo obligatorio y fecha/hora propuesta opcional.
-- Supervisores y administradores pueden consultar y marcar como revisadas o rechazadas,
-- registrando quién respondió y cuándo. No altera la jornada de asistencia.
-- =============================================================================

CREATE TABLE attendance_correction_requests (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    attendance_record_id    UNIQUEIDENTIFIER    NOT NULL,
    target_field            VARCHAR(16)         NOT NULL,
    proposed_datetime       DATETIMEOFFSET(3)   NULL,
    reason                  NVARCHAR(500)       NOT NULL,

    status                  VARCHAR(16)         NOT NULL    DEFAULT 'PENDIENTE',

    reviewed_by_user_id     UNIQUEIDENTIFIER    NULL,
    reviewed_at             DATETIMEOFFSET(3)   NULL,
    review_comment          NVARCHAR(500)       NULL,

    created_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    lock_version            BIGINT              NOT NULL    DEFAULT 0,

    CONSTRAINT pk_attendance_correction_requests
        PRIMARY KEY (id),

    CONSTRAINT uq_attendance_correction_requests_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_attendance_correction_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_attendance_correction_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_attendance_correction_record
        FOREIGN KEY (organization_id, attendance_record_id)
        REFERENCES attendance_records (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_attendance_correction_creator
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_attendance_correction_reviewer
        FOREIGN KEY (organization_id, reviewed_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_attendance_correction_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA')),

    CONSTRAINT chk_attendance_correction_status
        CHECK (status IN ('PENDIENTE', 'REVISADA', 'RECHAZADA')),

    CONSTRAINT chk_attendance_correction_reason
        CHECK (LEN(LTRIM(RTRIM(reason))) > 0),

    CONSTRAINT chk_attendance_correction_lock_version
        CHECK (lock_version >= 0)
);

-- Evita solicitudes duplicadas pendientes para la misma marcación y campo objetivo
CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_correction_pending
    ON attendance_correction_requests (organization_id, attendance_record_id, target_field)
    WHERE status = 'PENDIENTE';

-- Índices de consulta para colaboradores y supervisores
CREATE NONCLUSTERED INDEX ix_attendance_correction_org_emp
    ON attendance_correction_requests (organization_id, employee_id, created_at DESC);

CREATE NONCLUSTERED INDEX ix_attendance_correction_org_status
    ON attendance_correction_requests (organization_id, status, created_at DESC);

CREATE NONCLUSTERED INDEX ix_attendance_correction_record
    ON attendance_correction_requests (organization_id, attendance_record_id);
