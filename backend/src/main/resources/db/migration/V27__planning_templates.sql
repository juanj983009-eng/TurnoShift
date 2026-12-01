-- =============================================================================
-- V27: planning_templates
-- =============================================================================
-- Plantillas de planificación semanal para TurnoShift.
-- Permite guardar la distribución de turnos de una semana publicada
-- y reutilizarla para crear nuevos borradores semanales futuros.
-- =============================================================================

CREATE TABLE planning_templates (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    name                        NVARCHAR(100)       NOT NULL,
    description                 NVARCHAR(500)       NULL,
    source_publication_id       UNIQUEIDENTIFIER    NULL,
    shift_count                 INT                 NOT NULL    DEFAULT 0,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_planning_templates
        PRIMARY KEY (id),

    CONSTRAINT uq_planning_templates_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT uq_planning_templates_org_site_name
        UNIQUE (organization_id, site_id, name),

    CONSTRAINT fk_planning_templates_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_planning_templates_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_planning_templates_user
        FOREIGN KEY (created_by_user_id)
        REFERENCES app_users (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_planning_templates_shift_count_non_negative
        CHECK (shift_count >= 0)
);

CREATE TABLE planning_template_shifts (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    template_id                 UNIQUEIDENTIFIER    NOT NULL,
    start_day_offset            INT                 NOT NULL,
    start_time                  TIME(0)             NOT NULL,
    end_day_offset              INT                 NOT NULL,
    end_time                    TIME(0)             NOT NULL,
    duration_minutes            INT                 NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    position_id                 UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_planning_template_shifts
        PRIMARY KEY (id),

    CONSTRAINT fk_planning_template_shifts_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_planning_template_shifts_template
        FOREIGN KEY (organization_id, template_id)
        REFERENCES planning_templates (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_planning_template_shifts_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_planning_template_shifts_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_pts_start_day_offset
        CHECK (start_day_offset >= 0 AND start_day_offset <= 6),

    CONSTRAINT chk_pts_end_day_offset
        CHECK (end_day_offset >= start_day_offset AND end_day_offset <= start_day_offset + 1),

    CONSTRAINT chk_pts_duration_positive
        CHECK (duration_minutes > 0)
);

CREATE INDEX ix_planning_templates_org_site
    ON planning_templates (organization_id, site_id);

CREATE INDEX ix_planning_template_shifts_template
    ON planning_template_shifts (organization_id, template_id);
