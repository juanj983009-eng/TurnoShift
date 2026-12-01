-- =============================================================================
-- V29: supervisor_admin_internal_notifications
-- Ampliación de notificaciones internas para supervisores y administradores.
-- Permite dirigir avisos a app_users (recipient_user_id) aunque no tengan employee_id,
-- hace opcionales schedule_id, week_start, publication_id y publication_number para
-- solicitudes independientes de horario publicado (ej. ausencias), y crea índices
-- filtrados de deduplicación para destinatarios de usuario.
-- =============================================================================

ALTER TABLE internal_notifications
    DROP CONSTRAINT fk_internal_notifications_employee;
GO

ALTER TABLE internal_notifications
    DROP CONSTRAINT fk_internal_notifications_schedule;
GO

ALTER TABLE internal_notifications
    DROP CONSTRAINT fk_internal_notifications_publication;
GO

DROP INDEX uix_internal_notifications_pub_dedup ON internal_notifications;
GO

DROP INDEX uix_internal_notifications_ref_dedup ON internal_notifications;
GO

DROP INDEX ix_internal_notifications_recipient ON internal_notifications;
GO

ALTER TABLE internal_notifications
    ALTER COLUMN recipient_employee_id UNIQUEIDENTIFIER NULL;
GO

ALTER TABLE internal_notifications
    ALTER COLUMN schedule_id UNIQUEIDENTIFIER NULL;
GO

ALTER TABLE internal_notifications
    ALTER COLUMN week_start DATE NULL;
GO

ALTER TABLE internal_notifications
    ALTER COLUMN publication_id UNIQUEIDENTIFIER NULL;
GO

ALTER TABLE internal_notifications
    ALTER COLUMN publication_number INT NULL;
GO

ALTER TABLE internal_notifications
    ADD recipient_user_id UNIQUEIDENTIFIER NULL;
GO

ALTER TABLE internal_notifications
    ADD CONSTRAINT fk_internal_notifications_employee
    FOREIGN KEY (organization_id, recipient_employee_id)
    REFERENCES employees (organization_id, id)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION;
GO

ALTER TABLE internal_notifications
    ADD CONSTRAINT fk_internal_notifications_schedule
    FOREIGN KEY (organization_id, schedule_id)
    REFERENCES schedules (organization_id, id)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION;
GO

ALTER TABLE internal_notifications
    ADD CONSTRAINT fk_internal_notifications_publication
    FOREIGN KEY (publication_id)
    REFERENCES schedule_publications (id)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION;
GO

ALTER TABLE internal_notifications
    ADD CONSTRAINT fk_internal_notifications_user
    FOREIGN KEY (organization_id, recipient_user_id)
    REFERENCES app_users (organization_id, id)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION;
GO

CREATE UNIQUE INDEX uix_internal_notifications_pub_dedup
    ON internal_notifications (organization_id, publication_id, recipient_employee_id)
    WHERE reference_id IS NULL AND recipient_employee_id IS NOT NULL;
GO

CREATE UNIQUE INDEX uix_internal_notifications_emp_ref_dedup
    ON internal_notifications (organization_id, recipient_employee_id, reference_id)
    WHERE reference_id IS NOT NULL AND recipient_employee_id IS NOT NULL;
GO

CREATE UNIQUE INDEX uix_internal_notifications_user_ref_dedup
    ON internal_notifications (organization_id, recipient_user_id, reference_id)
    WHERE reference_id IS NOT NULL AND recipient_user_id IS NOT NULL;
GO

CREATE INDEX ix_internal_notifications_recipient_emp
    ON internal_notifications (organization_id, recipient_employee_id, is_read, created_at DESC)
    WHERE recipient_employee_id IS NOT NULL;
GO

CREATE INDEX ix_internal_notifications_recipient_user
    ON internal_notifications (organization_id, recipient_user_id, is_read, created_at DESC)
    WHERE recipient_user_id IS NOT NULL;
GO
