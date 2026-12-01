-- =============================================================================
-- V23: open_shifts
-- =============================================================================
-- Tablas del módulo de turnos abiertos (Open Shifts / Ofertas de turnos).
-- Conforme a la política operativa vigente y aislamiento multi-tenant estricto.
--
-- Incluye:
--   1. open_shifts (Ofertas de turnos disponibles en horarios publicados).
--   2. open_shift_claims (Postulaciones de colaboradores a turnos abiertos).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. open_shifts (Ofertas de Turnos Abiertos)
-- -----------------------------------------------------------------------------
CREATE TABLE open_shifts (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    schedule_id                 UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    position_id                 UNIQUEIDENTIFIER    NOT NULL,
    starts_at                   DATETIMEOFFSET(3)   NOT NULL,
    ends_at                     DATETIMEOFFSET(3)   NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'DISPONIBLE',
    note                        NVARCHAR(500)       NULL,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_open_shifts
        PRIMARY KEY (id),

    CONSTRAINT uq_open_shifts_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_open_shifts_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shifts_schedule
        FOREIGN KEY (organization_id, schedule_id)
        REFERENCES schedules (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shifts_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shifts_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shifts_created_by
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_open_shifts_interval
        CHECK (starts_at < ends_at AND DATEDIFF(MINUTE, starts_at, ends_at) BETWEEN 15 AND 960),

    CONSTRAINT chk_open_shifts_status
        CHECK (status IN ('DISPONIBLE', 'ADJUDICADO', 'CANCELADO')),

    CONSTRAINT chk_open_shifts_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_open_shifts_org_schedule_status
    ON open_shifts (organization_id, schedule_id, status);

CREATE INDEX ix_open_shifts_org_site_pos_starts
    ON open_shifts (organization_id, site_id, position_id, starts_at);

-- -----------------------------------------------------------------------------
-- 2. open_shift_claims (Postulaciones a Turnos Abiertos)
-- -----------------------------------------------------------------------------
CREATE TABLE open_shift_claims (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    open_shift_id               UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'PENDIENTE',
    rejection_reason            NVARCHAR(500)       NULL,
    cancellation_reason         NVARCHAR(500)       NULL,
    applied_change_set_id       UNIQUEIDENTIFIER    NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_open_shift_claims
        PRIMARY KEY (id),

    CONSTRAINT uq_open_shift_claims_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_open_shift_claims_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shift_claims_open_shift
        FOREIGN KEY (organization_id, open_shift_id)
        REFERENCES open_shifts (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shift_claims_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_open_shift_claims_change_set
        FOREIGN KEY (organization_id, applied_change_set_id)
        REFERENCES planning_change_sets (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_open_shift_claims_status
        CHECK (status IN ('PENDIENTE', 'APROBADA', 'RECHAZADA', 'CANCELADA', 'DESCARTADA')),

    CONSTRAINT chk_open_shift_claims_lock_version
        CHECK (lock_version >= 0)
);

-- Solo una postulación activa en estado PENDIENTE por colaborador y turno abierto
CREATE UNIQUE INDEX uix_open_shift_claims_pending
    ON open_shift_claims (organization_id, open_shift_id, employee_id)
    WHERE status = 'PENDIENTE';

CREATE INDEX ix_open_shift_claims_org_emp_status
    ON open_shift_claims (organization_id, employee_id, status);

CREATE INDEX ix_open_shift_claims_org_shift_status
    ON open_shift_claims (organization_id, open_shift_id, status);
