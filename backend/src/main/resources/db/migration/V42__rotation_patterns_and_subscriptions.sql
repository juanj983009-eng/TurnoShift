-- =============================================================================
-- V42: rotation_patterns_and_subscriptions (Bloque 6 - Entrega 6.1)
-- =============================================================================
-- Catálogo de ciclos y patrones rotativos, días de trabajo/descanso,
-- pausas intrajornada previstas y suscripciones por colaborador y sede.
-- Conforme a la Sección 3.2 del Documento 36 y Documento 42.
--
-- Tablas y ampliaciones:
--   1. rotation_patterns (Catálogo de patrones de longitud N días).
--   2. rotation_pattern_days (Días WORK/REST y horarios diurnos/nocturnos).
--   3. rotation_pattern_day_breaks (Pausas intrajornada relativas del patrón).
--   4. employee_rotation_subscriptions (Anclaje, desfase y vigencia por empleado).
--   5. draft_assignments (Ampliación con columna 'origin' para trazabilidad).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. rotation_patterns (Catálogo de Patrones Cíclicos)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_patterns (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NULL,
    name                        NVARCHAR(100)       NOT NULL,
    description                 NVARCHAR(500)       NULL,
    cycle_length_days           INT                 NOT NULL,
    is_active                   BIT                 NOT NULL    CONSTRAINT df_rot_patterns_active DEFAULT 1,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rot_patterns_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rot_patterns_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_patterns
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_patterns_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_rotation_patterns_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_patterns_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_patterns_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rotation_patterns_cycle_length
        CHECK (cycle_length_days >= 1 AND cycle_length_days <= 365),

    CONSTRAINT chk_rotation_patterns_name_not_blank
        CHECK (LEN(TRIM(name)) > 0)
);
GO

CREATE INDEX ix_rotation_patterns_org_site
    ON rotation_patterns (organization_id, site_id);
GO

CREATE INDEX ix_rotation_patterns_org_active
    ON rotation_patterns (organization_id, is_active);
GO

CREATE UNIQUE INDEX uq_rotation_patterns_org_site_name
    ON rotation_patterns (organization_id, site_id, name)
    WHERE site_id IS NOT NULL;
GO

CREATE UNIQUE INDEX uq_rotation_patterns_org_global_name
    ON rotation_patterns (organization_id, name)
    WHERE site_id IS NULL;
GO

-- -----------------------------------------------------------------------------
-- 2. rotation_pattern_days (Días de la Secuencia)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_pattern_days (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    pattern_id                  UNIQUEIDENTIFIER    NOT NULL,
    day_index                   INT                 NOT NULL,
    is_work_day                 BIT                 NOT NULL,
    start_time                  TIME(0)             NULL,
    end_day_offset              INT                 NOT NULL    CONSTRAINT df_rpd_end_day_offset DEFAULT 0,
    end_time                    TIME(0)             NULL,
    duration_minutes            INT                 NOT NULL    CONSTRAINT df_rpd_duration_minutes DEFAULT 0,
    position_id                 UNIQUEIDENTIFIER    NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rpd_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_pattern_days
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_pattern_days_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT uq_rotation_pattern_days_pattern_day
        UNIQUE (organization_id, pattern_id, day_index),

    CONSTRAINT fk_rotation_pattern_days_pattern
        FOREIGN KEY (organization_id, pattern_id)
        REFERENCES rotation_patterns (organization_id, id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_pattern_days_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rpd_day_index
        CHECK (day_index >= 0),

    CONSTRAINT chk_rpd_end_day_offset
        CHECK (end_day_offset IN (0, 1)),

    CONSTRAINT chk_rpd_work_day_coherence
        CHECK (
            (is_work_day = 1 AND start_time IS NOT NULL AND end_time IS NOT NULL AND duration_minutes > 0)
            OR (is_work_day = 0 AND start_time IS NULL AND end_time IS NULL AND duration_minutes = 0 AND end_day_offset = 0 AND position_id IS NULL)
        )
);
GO

CREATE INDEX ix_rotation_pattern_days_pattern
    ON rotation_pattern_days (organization_id, pattern_id, day_index);
GO

-- -----------------------------------------------------------------------------
-- 3. rotation_pattern_day_breaks (Pausas Intrajornada del Patrón)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_pattern_day_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    pattern_day_id              UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    CONSTRAINT df_rpdb_break_type DEFAULT 'DESCANSO_PRINCIPAL',
    start_offset_minutes        INT                 NOT NULL,
    duration_minutes            INT                 NOT NULL,
    is_computable               BIT                 NOT NULL    CONSTRAINT df_rpdb_is_computable DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    CONSTRAINT df_rpdb_reduces_coverage DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rpdb_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_pattern_day_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_pattern_day_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_rpdb_pattern_day
        FOREIGN KEY (organization_id, pattern_day_id)
        REFERENCES rotation_pattern_days (organization_id, id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rpdb_start_offset
        CHECK (start_offset_minutes >= 0),

    CONSTRAINT chk_rpdb_duration
        CHECK (duration_minutes > 0)
);
GO

CREATE INDEX ix_rotation_pattern_day_breaks_day
    ON rotation_pattern_day_breaks (organization_id, pattern_day_id);
GO

-- -----------------------------------------------------------------------------
-- 4. employee_rotation_subscriptions (Suscripción por Colaborador y Sede)
-- -----------------------------------------------------------------------------
CREATE TABLE employee_rotation_subscriptions (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    pattern_id                  UNIQUEIDENTIFIER    NOT NULL,
    anchor_date                 DATE                NOT NULL,
    phase_offset_days           INT                 NOT NULL    CONSTRAINT df_ers_phase_offset DEFAULT 0,
    valid_from                  DATE                NOT NULL,
    valid_until                 DATE                NULL,
    custom_position_id          UNIQUEIDENTIFIER    NULL,
    is_active                   BIT                 NOT NULL    CONSTRAINT df_ers_is_active DEFAULT 1,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_ers_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_ers_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_employee_rotation_subscriptions
        PRIMARY KEY (id),

    CONSTRAINT uq_employee_rotation_subscriptions_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_emp_rot_sub_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_pattern
        FOREIGN KEY (organization_id, pattern_id)
        REFERENCES rotation_patterns (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_pos
        FOREIGN KEY (organization_id, custom_position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_emp_rot_sub_validity
        CHECK (valid_until IS NULL OR valid_until >= valid_from),

    CONSTRAINT chk_emp_rot_sub_phase_offset
        CHECK (phase_offset_days >= 0)
);
GO

CREATE INDEX ix_emp_rot_sub_org_site_emp
    ON employee_rotation_subscriptions (organization_id, site_id, employee_id);
GO

CREATE INDEX ix_emp_rot_sub_org_pattern
    ON employee_rotation_subscriptions (organization_id, pattern_id);
GO

CREATE INDEX ix_emp_rot_sub_active_dates
    ON employee_rotation_subscriptions (organization_id, is_active, valid_from, valid_until);
GO

-- -----------------------------------------------------------------------------
-- 5. draft_assignments (Ampliación con columna origin)
-- -----------------------------------------------------------------------------
ALTER TABLE draft_assignments
    ADD origin VARCHAR(20) NOT NULL
        CONSTRAINT df_draft_assignments_origin DEFAULT 'MANUAL'
        CONSTRAINT chk_draft_assignments_origin CHECK (origin IN ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED'));
GO
