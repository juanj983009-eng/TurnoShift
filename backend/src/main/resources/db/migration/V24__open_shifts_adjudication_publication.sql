-- =============================================================================
-- V24: open_shifts_adjudication_publication
-- =============================================================================
-- Permite que las adjudicaciones de turnos abiertos generen publicaciones oficiales
-- inmutables y conjuntos de cambio (PlanningChangeSet) asociados.
-- =============================================================================

-- 1. Ampliar chk_planning_change_sets_type con 'ADJUDICACION_TURNO_ABIERTO'
ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_type;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_type
    CHECK (change_type IN ('PUBLICACION_BORRADOR', 'REVISION_PUBLICACION', 'APROBACION_INTERCAMBIO', 'ADJUDICACION_TURNO_ABIERTO'));

-- 2. Ampliar chk_planning_change_sets_draft_coherence para permitir ADJUDICACION_TURNO_ABIERTO sin draft
ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_draft_coherence;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_draft_coherence
    CHECK (
        (change_type IN ('PUBLICACION_BORRADOR', 'REVISION_PUBLICACION') AND source_draft_id IS NOT NULL)
        OR (change_type IN ('APROBACION_INTERCAMBIO', 'ADJUDICACION_TURNO_ABIERTO'))
    );

-- 3. Ampliar chk_schedule_publications_origin con 'TURNO_ABIERTO'
ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin
    CHECK (origin IN ('INICIAL', 'REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO'));

-- 4. Ampliar chk_schedule_publications_origin_coherence
ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin_coherence;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin_coherence
    CHECK (
        (publication_number = 1 AND origin = 'INICIAL')
        OR (publication_number > 1 AND origin IN ('REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO'))
    );
