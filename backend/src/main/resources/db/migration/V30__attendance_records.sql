-- =============================================================================
-- V30: attendance_records (Registros de Asistencia y Jornadas Laborales)
-- =============================================================================
-- Registra entradas (clock-in) y salidas (clock-out) generadas oficialmente en UTC.
-- Impide jornadas simultáneas abiertas mediante índice único filtrado.
-- Aislamiento estricto multi-tenant y clave foránea a employees (organization_id, id).
-- =============================================================================

CREATE TABLE attendance_records (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    employee_id             UNIQUEIDENTIFIER    NOT NULL,

    clock_in_at             DATETIMEOFFSET(3)   NOT NULL,
    clock_out_at            DATETIMEOFFSET(3)   NULL,

    status                  VARCHAR(16)         NOT NULL    DEFAULT 'ABIERTA',

    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_attendance_records
        PRIMARY KEY (id),

    CONSTRAINT uq_attendance_records_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_attendance_records_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_attendance_records_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_attendance_records_status
        CHECK (status IN ('ABIERTA', 'CERRADA')),

    CONSTRAINT chk_attendance_records_chronology
        CHECK (clock_out_at IS NULL OR clock_out_at >= clock_in_at)
);

-- Índice único filtrado para garantizar que un colaborador NO tenga dos jornadas abiertas simultáneas
CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_records_open
    ON attendance_records (organization_id, employee_id)
    WHERE clock_out_at IS NULL;

-- Índices de consulta cronológica
CREATE NONCLUSTERED INDEX ix_attendance_records_emp_clockin
    ON attendance_records (organization_id, employee_id, clock_in_at DESC);

CREATE NONCLUSTERED INDEX ix_attendance_records_org_clockin
    ON attendance_records (organization_id, clock_in_at DESC);
