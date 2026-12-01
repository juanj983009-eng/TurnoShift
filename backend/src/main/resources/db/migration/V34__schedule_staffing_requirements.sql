-- =============================================================================
-- V34: schedule_staffing_requirements
-- =============================================================================
-- Requisitos de dotación y cobertura operativa de personal para la planificación.
-- Permite definir para una semana, sede y puesto concreto, la cantidad mínima
-- de colaboradores simultáneos requeridos en franjas horarias locales.
-- =============================================================================

CREATE TABLE schedule_staffing_requirements (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    week_start                  DATE                NOT NULL,
    requirement_date            DATE                NOT NULL,
    position_id                 UNIQUEIDENTIFIER    NOT NULL,
    start_time                  TIME(0)             NOT NULL,
    end_time                    TIME(0)             NOT NULL,
    min_employees               INT                 NOT NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_schedule_staffing_requirements
        PRIMARY KEY (id),

    CONSTRAINT uq_staffing_requirements_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_staffing_requirements_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_staffing_requirements_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_staffing_requirements_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_staffing_requirements_user
        FOREIGN KEY (created_by_user_id)
        REFERENCES app_users (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_staffing_requirements_week_start_monday
        CHECK (DATEDIFF(DAY, '19000101', week_start) % 7 = 0),

    CONSTRAINT chk_staffing_requirements_date_within_week
        CHECK (requirement_date >= week_start AND requirement_date < DATEADD(DAY, 7, week_start)),

    CONSTRAINT chk_staffing_requirements_time_range
        CHECK (start_time < end_time),

    CONSTRAINT chk_staffing_requirements_min_employees
        CHECK (min_employees > 0),

    CONSTRAINT chk_staffing_requirements_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_staffing_requirements_org_site_week
    ON schedule_staffing_requirements (organization_id, site_id, week_start, requirement_date, position_id);

CREATE INDEX ix_staffing_requirements_org_pos
    ON schedule_staffing_requirements (organization_id, position_id);
