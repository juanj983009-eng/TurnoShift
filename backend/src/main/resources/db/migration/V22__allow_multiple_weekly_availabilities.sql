-- =============================================================================
-- V22: allow_multiple_weekly_availabilities
-- =============================================================================
-- Elimina la restricción de franja única por día en employee_weekly_availabilities
-- para admitir múltiples franjas horarias no solapadas por colaborador y día
-- (p. ej. turnos partidos de mañana y tarde).
--
-- Conserva íntegros todos los datos de disponibilidad previamente registrados
-- y mantiene el índice filtrado y las claves foráneas de aislamiento multi-tenant.
-- =============================================================================

ALTER TABLE employee_weekly_availabilities
    DROP CONSTRAINT uq_weekly_availabilities_org_emp_day;
