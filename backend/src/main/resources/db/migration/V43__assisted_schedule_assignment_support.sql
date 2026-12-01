-- =============================================================================
-- V43: assisted_schedule_assignment_support
-- =============================================================================
-- Amplía la restricción de verificación de la columna 'origin' en draft_assignments
-- para admitir el valor 'ASSISTED', generado por el motor de asignación asistida.
-- Conserva íntegramente los valores existentes ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED'),
-- el valor predeterminado ('MANUAL') y todas las asignaciones existentes.
-- =============================================================================

ALTER TABLE draft_assignments
    DROP CONSTRAINT chk_draft_assignments_origin;
GO

ALTER TABLE draft_assignments
    ADD CONSTRAINT chk_draft_assignments_origin
        CHECK (origin IN ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED', 'ASSISTED'));
GO
