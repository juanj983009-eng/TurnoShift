-- =============================================================================
-- V26: Notificaciones internas para publicaciones y cambios de horario (I3/I4/I5)
-- =============================================================================

CREATE TABLE internal_notifications (
    id                      UNIQUEIDENTIFIER    NOT NULL,
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    recipient_employee_id   UNIQUEIDENTIFIER    NOT NULL,
    title                   NVARCHAR(150)       NOT NULL,
    message                 NVARCHAR(500)       NOT NULL,
    type                    VARCHAR(50)         NOT NULL,
    schedule_id             UNIQUEIDENTIFIER    NOT NULL,
    week_start              DATE                NOT NULL,
    publication_id          UNIQUEIDENTIFIER    NOT NULL,
    publication_number      INT                 NOT NULL,
    is_read                 BIT                 NOT NULL    DEFAULT 0,
    read_at                 DATETIMEOFFSET(3)   NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_internal_notifications
        PRIMARY KEY (id),

    CONSTRAINT fk_internal_notifications_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_internal_notifications_employee
        FOREIGN KEY (organization_id, recipient_employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_internal_notifications_schedule
        FOREIGN KEY (organization_id, schedule_id)
        REFERENCES schedules (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_internal_notifications_publication
        FOREIGN KEY (publication_id)
        REFERENCES schedule_publications (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT uix_internal_notifications_dedup
        UNIQUE (organization_id, publication_id, recipient_employee_id)
);

CREATE INDEX ix_internal_notifications_recipient
    ON internal_notifications (organization_id, recipient_employee_id, is_read, created_at DESC);
