-- =============================================================================
-- V39: attendance_breaks_corrections_support
-- =============================================================================
-- Extiende attendance_correction_requests y attendance_record_corrections
-- para soportar solicitudes y aplicaciones auditadas de correcciones sobre pausas:
-- PAUSA_AGREGAR, PAUSA_INICIO, PAUSA_FIN, PAUSA_ANULAR.
-- =============================================================================

-- 1. Ampliar target_field en attendance_correction_requests
ALTER TABLE attendance_correction_requests
    DROP CONSTRAINT chk_attendance_correction_target_field;
GO

ALTER TABLE attendance_correction_requests
    ADD CONSTRAINT chk_attendance_correction_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA', 'PAUSA_AGREGAR', 'PAUSA_INICIO', 'PAUSA_FIN', 'PAUSA_ANULAR'));
GO

-- Añadir columnas para pausas en attendance_correction_requests
ALTER TABLE attendance_correction_requests
    ADD attendance_break_id     UNIQUEIDENTIFIER    NULL,
        break_type              VARCHAR(32)         NULL,
        proposed_break_end      DATETIMEOFFSET(3)   NULL;
GO

ALTER TABLE attendance_correction_requests
    ADD CONSTRAINT fk_attendance_correction_break
        FOREIGN KEY (organization_id, attendance_break_id)
        REFERENCES attendance_record_breaks (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION;
GO

-- Ajustar índice único de solicitudes pendientes:
-- Se reemplaza uix_attendance_correction_pending para permitir solicitudes pendientes por pausa concreta
DROP INDEX uix_attendance_correction_pending ON attendance_correction_requests;
GO

CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_correction_record_pending
    ON attendance_correction_requests (organization_id, attendance_record_id, target_field)
    WHERE status = 'PENDIENTE' AND attendance_break_id IS NULL;
GO

CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_correction_break_pending
    ON attendance_correction_requests (organization_id, attendance_record_id, attendance_break_id, target_field)
    WHERE status = 'PENDIENTE' AND attendance_break_id IS NOT NULL;
GO

-- 2. Ampliar target_field en attendance_record_corrections
ALTER TABLE attendance_record_corrections
    DROP CONSTRAINT chk_att_corr_target_field;
GO

ALTER TABLE attendance_record_corrections
    ADD CONSTRAINT chk_att_corr_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA', 'PAUSA_AGREGAR', 'PAUSA_INICIO', 'PAUSA_FIN', 'PAUSA_ANULAR'));
GO

-- Permitir new_value NULL para operaciones de anulación o que no definen valor nuevo
ALTER TABLE attendance_record_corrections
    ALTER COLUMN new_value DATETIMEOFFSET(3) NULL;
GO

-- Añadir columnas de pausa en attendance_record_corrections
ALTER TABLE attendance_record_corrections
    ADD attendance_break_id     UNIQUEIDENTIFIER    NULL,
        previous_end_value      DATETIMEOFFSET(3)   NULL,
        new_end_value           DATETIMEOFFSET(3)   NULL;
GO

ALTER TABLE attendance_record_corrections
    ADD CONSTRAINT fk_att_corr_break
        FOREIGN KEY (organization_id, attendance_break_id)
        REFERENCES attendance_record_breaks (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION;
GO

