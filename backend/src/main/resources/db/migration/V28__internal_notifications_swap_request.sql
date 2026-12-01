-- =============================================================================
-- V28: internal_notifications_swap_request
-- Soporte para notificaciones internas de propuestas de intercambio (Event 1).
-- Añade columna reference_id (ej. swap_id) y ajusta los índices de deduplicación
-- para permitir múltiples propuestas por publicación distinguidas por reference_id,
-- manteniendo la unicidad de publicaciones para registros sin reference_id.
-- =============================================================================

ALTER TABLE internal_notifications
    ADD reference_id UNIQUEIDENTIFIER NULL;
GO

-- Eliminar la restricción de unicidad estricta exclusiva por publicación
ALTER TABLE internal_notifications
    DROP CONSTRAINT uix_internal_notifications_dedup;
GO

-- Deduplicación para notificaciones de publicación general (reference_id IS NULL)
CREATE UNIQUE INDEX uix_internal_notifications_pub_dedup
    ON internal_notifications (organization_id, publication_id, recipient_employee_id)
    WHERE reference_id IS NULL;
GO

-- Deduplicación para notificaciones de solicitudes puntuales (reference_id IS NOT NULL, ej. swap_id)
CREATE UNIQUE INDEX uix_internal_notifications_ref_dedup
    ON internal_notifications (organization_id, recipient_employee_id, reference_id)
    WHERE reference_id IS NOT NULL;
GO
