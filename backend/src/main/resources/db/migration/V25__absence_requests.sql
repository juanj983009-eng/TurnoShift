-- =============================================================================
-- V25: absence_requests (Solicitudes de Ausencia de Colaboradores)
-- =============================================================================
-- Permite al colaborador solicitar períodos de ausencia (vacaciones, permisos,
-- motivos médicos, etc.), consultar su estado y retirarlas mientras estén pendientes.
-- Un administrador o supervisor puede consultar, aprobar o rechazar solicitudes.
-- Al aprobar, se vincula atómicamente con una indisponibilidad creada bajo el
-- candado operativo de planificación (Lock L2).
-- =============================================================================

CREATE TABLE absence_requests (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    starts_at               DATETIMEOFFSET(3)   NOT NULL,
    ends_at                 DATETIMEOFFSET(3)   NOT NULL,
    reason_code             VARCHAR(32)         NOT NULL,
    explanation             NVARCHAR(500)       NULL,

    status                  VARCHAR(16)         NOT NULL    DEFAULT 'PENDIENTE',

    unavailability_id       UNIQUEIDENTIFIER    NULL,
    reviewed_by_user_id     UNIQUEIDENTIFIER    NULL,
    reviewed_at             DATETIMEOFFSET(3)   NULL,
    review_comment          NVARCHAR(500)       NULL,

    cancelled_at            DATETIMEOFFSET(3)   NULL,

    created_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    lock_version            BIGINT              NOT NULL    DEFAULT 0,

    CONSTRAINT pk_absence_requests
        PRIMARY KEY (id),

    CONSTRAINT uq_absence_requests_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_absence_requests_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_absence_requests_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_absence_requests_creator
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_absence_requests_reviewer
        FOREIGN KEY (organization_id, reviewed_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_absence_requests_unavailability
        FOREIGN KEY (organization_id, unavailability_id)
        REFERENCES employee_unavailabilities (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_absence_requests_interval
        CHECK (ends_at > starts_at),

    CONSTRAINT chk_absence_requests_status
        CHECK (status IN ('PENDIENTE', 'APROBADA', 'RECHAZADA', 'CANCELADA')),

    CONSTRAINT chk_absence_requests_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_absence_requests_org_status
    ON absence_requests (organization_id, status);

CREATE INDEX ix_absence_requests_org_employee
    ON absence_requests (organization_id, employee_id, status);
