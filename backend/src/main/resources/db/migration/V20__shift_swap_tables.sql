-- =============================================================================
-- V20: shift_swap_tables
-- =============================================================================
-- Tablas del módulo de intercambios supervisados de turnos (I4 / MVP-07).
-- Conforme a DEC-04, RN-034 a RN-052 y Documento 07 (§8).
--
-- Incluye:
--   1. Añadir uq_assignments_org_id a assignments para integridad referencial.
--   2. swap_requests (Solicitudes de intercambio entre turnos publicados).
--   3. swap_assignment_reservations (Candado atómico contra solicitudes concurrentes).
--   4. swap_events (Pista de auditoría inmutable de transiciones y resoluciones).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Clave candidata en assignments para referencias compuestas multi-tenant
-- -----------------------------------------------------------------------------
ALTER TABLE assignments
    ADD CONSTRAINT uq_assignments_org_id UNIQUE (organization_id, id);

-- -----------------------------------------------------------------------------
-- 2. swap_requests (Solicitudes de Intercambio)
-- -----------------------------------------------------------------------------
CREATE TABLE swap_requests (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    requester_user_id           UNIQUEIDENTIFIER    NOT NULL,
    recipient_user_id           UNIQUEIDENTIFIER    NOT NULL,
    source_schedule_id          UNIQUEIDENTIFIER    NOT NULL,
    source_publication_id       UNIQUEIDENTIFIER    NOT NULL,
    source_assignment_id        UNIQUEIDENTIFIER    NOT NULL,
    source_revision_id          UNIQUEIDENTIFIER    NOT NULL,
    target_schedule_id          UNIQUEIDENTIFIER    NOT NULL,
    target_publication_id       UNIQUEIDENTIFIER    NOT NULL,
    target_assignment_id        UNIQUEIDENTIFIER    NOT NULL,
    target_revision_id          UNIQUEIDENTIFIER    NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'PENDIENTE_COMPANERO',
    expires_at                  DATETIMEOFFSET(3)   NOT NULL,
    resolved_at                 DATETIMEOFFSET(3)   NULL,
    resolution_code             VARCHAR(64)         NULL,
    resolution_note             NVARCHAR(500)       NULL,
    applied_change_set_id       UNIQUEIDENTIFIER    NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_swap_requests
        PRIMARY KEY (id),

    CONSTRAINT uq_swap_requests_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_swap_requests_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_requester
        FOREIGN KEY (organization_id, requester_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_recipient
        FOREIGN KEY (organization_id, recipient_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_source_schedule
        FOREIGN KEY (organization_id, source_schedule_id)
        REFERENCES schedules (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_source_pub
        FOREIGN KEY (organization_id, source_schedule_id, source_publication_id)
        REFERENCES schedule_publications (organization_id, schedule_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_source_assign
        FOREIGN KEY (organization_id, source_schedule_id, source_assignment_id)
        REFERENCES assignments (organization_id, schedule_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_source_rev
        FOREIGN KEY (organization_id, source_schedule_id, source_assignment_id, source_revision_id)
        REFERENCES assignment_revisions (organization_id, schedule_id, assignment_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_target_schedule
        FOREIGN KEY (organization_id, target_schedule_id)
        REFERENCES schedules (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_target_pub
        FOREIGN KEY (organization_id, target_schedule_id, target_publication_id)
        REFERENCES schedule_publications (organization_id, schedule_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_target_assign
        FOREIGN KEY (organization_id, target_schedule_id, target_assignment_id)
        REFERENCES assignments (organization_id, schedule_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_target_rev
        FOREIGN KEY (organization_id, target_schedule_id, target_assignment_id, target_revision_id)
        REFERENCES assignment_revisions (organization_id, schedule_id, assignment_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_requests_change_set
        FOREIGN KEY (organization_id, applied_change_set_id)
        REFERENCES planning_change_sets (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_swap_requests_distinct_users
        CHECK (requester_user_id <> recipient_user_id),

    CONSTRAINT chk_swap_requests_distinct_assignments
        CHECK (source_assignment_id <> target_assignment_id),

    CONSTRAINT chk_swap_requests_status
        CHECK (status IN (
            'PENDIENTE_COMPANERO', 'PENDIENTE_SUPERVISOR',
            'APROBADA', 'RECHAZADA', 'CANCELADA', 'VENCIDA', 'INVALIDADA'
        )),

    CONSTRAINT chk_swap_requests_terminal_resolution
        CHECK (
            (status IN ('PENDIENTE_COMPANERO', 'PENDIENTE_SUPERVISOR') AND resolved_at IS NULL AND applied_change_set_id IS NULL)
            OR
            (status = 'APROBADA' AND resolved_at IS NOT NULL AND applied_change_set_id IS NOT NULL)
            OR
            (status IN ('RECHAZADA', 'CANCELADA', 'VENCIDA', 'INVALIDADA') AND resolved_at IS NOT NULL AND applied_change_set_id IS NULL)
        ),

    CONSTRAINT chk_swap_requests_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_swap_requests_org_requester
    ON swap_requests (organization_id, requester_user_id, status);

CREATE INDEX ix_swap_requests_org_recipient
    ON swap_requests (organization_id, recipient_user_id, status);

CREATE INDEX ix_swap_requests_org_status
    ON swap_requests (organization_id, status, expires_at);

-- -----------------------------------------------------------------------------
-- 3. swap_assignment_reservations (Candado Exclusivo de Asignaciones)
-- -----------------------------------------------------------------------------
CREATE TABLE swap_assignment_reservations (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    assignment_id               UNIQUEIDENTIFIER    NOT NULL,
    swap_request_id             UNIQUEIDENTIFIER    NOT NULL,
    side                        VARCHAR(16) COLLATE Latin1_General_100_BIN2 NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_swap_assignment_reservations
        PRIMARY KEY (organization_id, assignment_id),

    CONSTRAINT uq_swap_reservations_req_side
        UNIQUE (organization_id, swap_request_id, side),

    CONSTRAINT fk_swap_reservations_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_reservations_assignment
        FOREIGN KEY (organization_id, assignment_id)
        REFERENCES assignments (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_reservations_request
        FOREIGN KEY (organization_id, swap_request_id)
        REFERENCES swap_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_swap_reservations_side
        CHECK (side IN ('SOURCE', 'TARGET'))
);

-- -----------------------------------------------------------------------------
-- 4. swap_events (Trazabilidad y Auditoría Inmutable)
-- -----------------------------------------------------------------------------
CREATE TABLE swap_events (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    swap_request_id             UNIQUEIDENTIFIER    NOT NULL,
    sequence_number             INT                 NOT NULL,
    previous_status             VARCHAR(32) COLLATE Latin1_General_100_BIN2 NULL,
    new_status                  VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL,
    actor_type                  VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL,
    actor_user_id               UNIQUEIDENTIFIER    NULL,
    system_actor_code           VARCHAR(64)         NULL,
    reason_code                 VARCHAR(64)         NULL,
    reason_note                 NVARCHAR(500)       NULL,
    correlation_id              UNIQUEIDENTIFIER    NOT NULL,
    occurred_at                 DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_swap_events
        PRIMARY KEY (id),

    CONSTRAINT uq_swap_events_org_req_seq
        UNIQUE (organization_id, swap_request_id, sequence_number),

    CONSTRAINT fk_swap_events_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_swap_events_request
        FOREIGN KEY (organization_id, swap_request_id)
        REFERENCES swap_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_swap_events_seq_positive
        CHECK (sequence_number > 0),

    CONSTRAINT chk_swap_events_actor_type
        CHECK (actor_type IN ('USER', 'SYSTEM'))
);
