-- =============================================================================
-- V32: attendance_correction_application (Aplicación Autorizada de Correcciones)
-- =============================================================================
-- Permite a administradores y supervisores aplicar formalmente correcciones sobre
-- jornadas de asistencia a partir de solicitudes de revisión autorizadas.
--
-- Conserva instantes originales antes de la primera corrección y un historial
-- inmutable de auditoría con valores anteriores, nuevos, responsable y motivo.
-- =============================================================================

-- 1. Campos de auditoría e instantes originales en attendance_records
ALTER TABLE attendance_records
    ADD original_clock_in_at    DATETIMEOFFSET(3)   NULL,
        original_clock_out_at   DATETIMEOFFSET(3)   NULL,
        is_corrected            BIT                 NOT NULL    CONSTRAINT df_attendance_records_is_corrected DEFAULT 0,
        lock_version            BIGINT              NOT NULL    CONSTRAINT df_attendance_records_lock_version DEFAULT 0;

-- 2. Permitir estado APLICADA en attendance_correction_requests
ALTER TABLE attendance_correction_requests
    DROP CONSTRAINT chk_attendance_correction_status;

ALTER TABLE attendance_correction_requests
    ADD CONSTRAINT chk_attendance_correction_status
        CHECK (status IN ('PENDIENTE', 'REVISADA', 'RECHAZADA', 'APLICADA'));

-- 3. Historial inmutable de correcciones aplicadas
CREATE TABLE attendance_record_corrections (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    attendance_record_id    UNIQUEIDENTIFIER    NOT NULL,
    correction_request_id   UNIQUEIDENTIFIER    NOT NULL,

    target_field            VARCHAR(16)         NOT NULL,
    previous_value          DATETIMEOFFSET(3)   NULL,
    new_value               DATETIMEOFFSET(3)   NOT NULL,

    applied_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    applied_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    reason                  NVARCHAR(500)       NOT NULL,

    CONSTRAINT pk_attendance_record_corrections
        PRIMARY KEY (id),

    CONSTRAINT uq_attendance_record_corrections_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_att_corr_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_corr_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_corr_record
        FOREIGN KEY (organization_id, attendance_record_id)
        REFERENCES attendance_records (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_corr_request
        FOREIGN KEY (organization_id, correction_request_id)
        REFERENCES attendance_correction_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_att_corr_applied_by
        FOREIGN KEY (organization_id, applied_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_att_corr_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA')),

    CONSTRAINT chk_att_corr_reason
        CHECK (LEN(LTRIM(RTRIM(reason))) >= 3)
);

CREATE NONCLUSTERED INDEX ix_att_corr_record
    ON attendance_record_corrections (organization_id, attendance_record_id, applied_at DESC);

CREATE NONCLUSTERED INDEX ix_att_corr_emp
    ON attendance_record_corrections (organization_id, employee_id, applied_at DESC);
