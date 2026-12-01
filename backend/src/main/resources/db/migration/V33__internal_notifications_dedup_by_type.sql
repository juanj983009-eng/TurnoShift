-- =============================================================================
-- V33: Deduplicación de notificaciones de solicitud considerando el tipo de evento
-- Permite que una misma solicitud genere notificaciones para eventos distintos
-- (ej. REVISADA y posteriormente APLICADA) sin permitir duplicados ante reintentos
-- del mismo evento.
-- =============================================================================

DROP INDEX IF EXISTS uix_internal_notifications_emp_ref_dedup ON internal_notifications;
GO

DROP INDEX IF EXISTS uix_internal_notifications_user_ref_dedup ON internal_notifications;
GO

CREATE UNIQUE INDEX uix_internal_notifications_emp_ref_dedup
    ON internal_notifications (organization_id, recipient_employee_id, reference_id, type)
    WHERE reference_id IS NOT NULL AND recipient_employee_id IS NOT NULL;
GO

CREATE UNIQUE INDEX uix_internal_notifications_user_ref_dedup
    ON internal_notifications (organization_id, recipient_user_id, reference_id, type)
    WHERE reference_id IS NOT NULL AND recipient_user_id IS NOT NULL;
GO
