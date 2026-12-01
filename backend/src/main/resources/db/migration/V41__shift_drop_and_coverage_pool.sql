-- =============================================================================
-- V41: shift_drop_and_coverage_pool (Bloque 5 - Entrega 5.1)
-- =============================================================================
-- Tablas, restricciones e integridad relacional para Cesión Unilateral de Turnos
-- y Bolsa de Cobertura.
-- Conforme a DEC-04, RN-034 a RN-052 y Documento 41.
--
-- Incluye:
--   1. Ampliar planning_change_sets con 'APROBACION_CESION'.
--   2. Ampliar schedule_publications con 'CESION'.
--   3. Claves candidatas compuestas de soporte en schedules y publication_assignments.
--   4. shift_drop_requests (Solicitudes de cesión de turnos publicados).
--   5. shift_drop_claims (Postulaciones de colaboradores a la bolsa de cobertura).
--   6. Clave foránea circular para postulación adjudicada (adjudicated_claim_id).
--   7. shift_drop_reservations (Candado exclusivo de asignaciones en cesión).
--   8. shift_drop_events (Pista de auditoría inmutable de transiciones).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Ampliar planning_change_sets para admitir 'APROBACION_CESION'
-- -----------------------------------------------------------------------------
ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_type;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_type
    CHECK (change_type IN (
        'PUBLICACION_BORRADOR',
        'REVISION_PUBLICACION',
        'APROBACION_INTERCAMBIO',
        'ADJUDICACION_TURNO_ABIERTO',
        'APROBACION_CESION'
    ));

ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_draft_coherence;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_draft_coherence
    CHECK (
        (change_type IN ('PUBLICACION_BORRADOR', 'REVISION_PUBLICACION') AND source_draft_id IS NOT NULL)
        OR (change_type IN ('APROBACION_INTERCAMBIO', 'ADJUDICACION_TURNO_ABIERTO', 'APROBACION_CESION'))
    );

-- -----------------------------------------------------------------------------
-- 2. Ampliar schedule_publications para admitir origen 'CESION'
-- -----------------------------------------------------------------------------
ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin
    CHECK (origin IN ('INICIAL', 'REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO', 'CESION'));

ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin_coherence;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin_coherence
    CHECK (
        (publication_number = 1 AND origin = 'INICIAL')
        OR (publication_number > 1 AND origin IN ('REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO', 'CESION'))
    );

-- -----------------------------------------------------------------------------
-- 3. Claves candidatas compuestas de soporte en tablas preexistentes
-- -----------------------------------------------------------------------------
-- Garantiza que la sede pertenezca exactamente al cuadrante
ALTER TABLE schedules
    ADD CONSTRAINT uq_schedules_org_id_site UNIQUE (organization_id, id, site_id);

-- Garantiza que la revisión pertenezca exactamente a la asignación en la publicación indicada
ALTER TABLE publication_assignments
    ADD CONSTRAINT uq_pub_assignments_org_sched_pub_assign_rev
    UNIQUE (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id);

-- -----------------------------------------------------------------------------
-- 4. shift_drop_requests (Solicitudes de Cesión Unilateral)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_requests (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    schedule_id                 UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    assignment_id               UNIQUEIDENTIFIER    NOT NULL,
    source_publication_id       UNIQUEIDENTIFIER    NOT NULL,
    source_revision_id          UNIQUEIDENTIFIER    NOT NULL,
    titular_employee_id         UNIQUEIDENTIFIER    NOT NULL,
    position_id                 UNIQUEIDENTIFIER    NOT NULL,
    starts_at                   DATETIMEOFFSET(3)   NOT NULL,
    ends_at                     DATETIMEOFFSET(3)   NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'DISPONIBLE_EN_BOLSA',
    reason_note                 NVARCHAR(500)       NULL,
    expires_at                  DATETIMEOFFSET(3)   NOT NULL,
    resolved_at                 DATETIMEOFFSET(3)   NULL,
    resolution_note             NVARCHAR(500)       NULL,
    adjudicated_claim_id        UNIQUEIDENTIFIER    NULL,
    applied_change_set_id       UNIQUEIDENTIFIER    NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_requests
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_requests_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT uq_shift_drop_requests_org_id_assign
        UNIQUE (organization_id, id, assignment_id),

    CONSTRAINT fk_shift_drop_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Garantiza que la sede y el cuadrante pertenezcan exactamente a la misma relación
    CONSTRAINT fk_shift_drop_schedule_site
        FOREIGN KEY (organization_id, schedule_id, site_id)
        REFERENCES schedules (organization_id, id, site_id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Garantiza que la asignación pertenezca al cuadrante
    CONSTRAINT fk_shift_drop_assignment
        FOREIGN KEY (organization_id, schedule_id, assignment_id)
        REFERENCES assignments (organization_id, schedule_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Garantiza que la revisión de origen corresponda a esa asignación dentro de la publicación indicada
    CONSTRAINT fk_shift_drop_pub_assignment_rev
        FOREIGN KEY (organization_id, schedule_id, source_publication_id, assignment_id, source_revision_id)
        REFERENCES publication_assignments (organization_id, schedule_id, publication_id, assignment_id, assignment_revision_id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_titular
        FOREIGN KEY (organization_id, titular_employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_change_set
        FOREIGN KEY (organization_id, applied_change_set_id)
        REFERENCES planning_change_sets (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_interval
        CHECK (starts_at < ends_at AND DATEDIFF(MINUTE, starts_at, ends_at) BETWEEN 15 AND 960),

    CONSTRAINT chk_shift_drop_status
        CHECK (status IN ('DISPONIBLE_EN_BOLSA', 'APROBADA', 'RECHAZADA', 'RETIRADA', 'VENCIDA')),

    CONSTRAINT chk_shift_drop_resolution
        CHECK (
            (status = 'DISPONIBLE_EN_BOLSA' AND resolved_at IS NULL AND applied_change_set_id IS NULL AND adjudicated_claim_id IS NULL)
            OR (status = 'APROBADA' AND resolved_at IS NOT NULL AND applied_change_set_id IS NOT NULL AND adjudicated_claim_id IS NOT NULL)
            OR (status IN ('RECHAZADA', 'RETIRADA', 'VENCIDA') AND resolved_at IS NOT NULL AND applied_change_set_id IS NULL AND adjudicated_claim_id IS NULL)
        ),

    CONSTRAINT chk_shift_drop_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_shift_drop_org_status_starts
    ON shift_drop_requests (organization_id, status, starts_at);

CREATE INDEX ix_shift_drop_org_titular
    ON shift_drop_requests (organization_id, titular_employee_id, status);

CREATE INDEX ix_shift_drop_org_site_pos
    ON shift_drop_requests (organization_id, site_id, position_id, status);

-- -----------------------------------------------------------------------------
-- 5. shift_drop_claims (Postulaciones a la Bolsa de Cobertura)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_claims (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
    candidate_employee_id       UNIQUEIDENTIFIER    NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'PENDIENTE',
    candidate_note              NVARCHAR(500)       NULL,
    rejection_reason            NVARCHAR(500)       NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_claims
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_claims_org_id
        UNIQUE (organization_id, id),

    -- Clave candidata para garantizar que la adjudicación pertenezca a la misma solicitud
    CONSTRAINT uq_shift_drop_claims_org_drop_id
        UNIQUE (organization_id, shift_drop_id, id),

    CONSTRAINT fk_shift_drop_claims_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_claims_drop
        FOREIGN KEY (organization_id, shift_drop_id)
        REFERENCES shift_drop_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_claims_candidate
        FOREIGN KEY (organization_id, candidate_employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_claims_status
        CHECK (status IN ('PENDIENTE', 'APROBADA', 'RECHAZADA', 'DESCARTADA', 'CANCELADA')),

    CONSTRAINT chk_shift_drop_claims_lock_version
        CHECK (lock_version >= 0)
);

-- Solo una postulación activa en PENDIENTE por colaborador y solicitud de cesión
CREATE UNIQUE INDEX uix_shift_drop_claims_pending
    ON shift_drop_claims (organization_id, shift_drop_id, candidate_employee_id)
    WHERE status = 'PENDIENTE';

CREATE INDEX ix_shift_drop_claims_org_candidate
    ON shift_drop_claims (organization_id, candidate_employee_id, status);

CREATE INDEX ix_shift_drop_claims_org_drop
    ON shift_drop_claims (organization_id, shift_drop_id, status);

-- -----------------------------------------------------------------------------
-- 6. Clave foránea circular: Adjudicación de postulación ganadora
-- -----------------------------------------------------------------------------
-- Garantiza que la postulación ganadora pertenezca estrictamente a la misma solicitud de cesión
ALTER TABLE shift_drop_requests
    ADD CONSTRAINT fk_shift_drop_adjudicated_claim
    FOREIGN KEY (organization_id, id, adjudicated_claim_id)
    REFERENCES shift_drop_claims (organization_id, shift_drop_id, id)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION;

-- -----------------------------------------------------------------------------
-- 7. shift_drop_reservations (Candado Exclusivo de Asignaciones en Cesión)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_reservations (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    assignment_id               UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_reservations
        PRIMARY KEY (organization_id, assignment_id),

    CONSTRAINT uq_shift_drop_reservations_org_drop
        UNIQUE (organization_id, shift_drop_id),

    CONSTRAINT fk_shift_drop_res_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_res_assignment
        FOREIGN KEY (organization_id, assignment_id)
        REFERENCES assignments (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Garantiza que la reserva corresponda exactamente al turno asignado en la solicitud
    CONSTRAINT fk_shift_drop_res_drop_assignment
        FOREIGN KEY (organization_id, shift_drop_id, assignment_id)
        REFERENCES shift_drop_requests (organization_id, id, assignment_id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION
);

-- -----------------------------------------------------------------------------
-- 8. shift_drop_events (Pista de Auditoría Inmutable)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_events (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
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

    CONSTRAINT pk_shift_drop_events
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_events_org_drop_seq
        UNIQUE (organization_id, shift_drop_id, sequence_number),

    CONSTRAINT fk_shift_drop_events_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_events_drop
        FOREIGN KEY (organization_id, shift_drop_id)
        REFERENCES shift_drop_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_events_actor
        FOREIGN KEY (organization_id, actor_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_events_seq
        CHECK (sequence_number > 0),

    CONSTRAINT chk_shift_drop_events_actor_type
        CHECK (actor_type IN ('USER', 'SYSTEM'))
);
