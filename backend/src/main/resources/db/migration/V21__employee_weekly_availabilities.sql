-- =============================================================================
-- V21: employee_weekly_availabilities
-- =============================================================================
-- Tabla multi-tenant para registrar la disponibilidad recurrente semanal habitual
-- de los colaboradores (patrón semanal Lunes a Domingo: day_of_week 1..7).
--
-- Se mantiene ESTRICTAMENTE SEPARADA de employee_unavailabilities (V17):
--   - employee_unavailabilities: intervalos UTC discretos [starts_at, ends_at)
--     ligados a fechas específicas del calendario (bajas médicas, permisos,
--     vacaciones aprobadas) que bloquean rígidamente la planificación.
--   - employee_weekly_availabilities: patrón semanal abstracto en horario local
--     (day_of_week 1..7, start_time, end_time) autogestionado por el colaborador
--     y consultado por supervisores/administradores como guía informativa.
--
-- Integridad relacional multi-tenant garantizada mediante claves foráneas compuestas:
--   - (organization_id, employee_id) -> employees(organization_id, id)
-- =============================================================================

CREATE TABLE employee_weekly_availabilities (
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id             UNIQUEIDENTIFIER    NOT NULL,

    -- Día de la semana según estándar ISO-8601 (1 = Lunes, ..., 7 = Domingo)
    day_of_week             TINYINT             NOT NULL,

    -- Franja horaria habitual en hora local
    start_time              TIME(0)             NOT NULL,
    end_time                TIME(0)             NOT NULL,

    -- Marcas temporales de auditoría técnica
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    -- Clave primaria simple
    CONSTRAINT pk_employee_weekly_availabilities
        PRIMARY KEY (id),

    -- Unicidad de franja por día y colaborador dentro del tenant
    CONSTRAINT uq_weekly_availabilities_org_emp_day
        UNIQUE (organization_id, employee_id, day_of_week),

    -- Integridad referencial con la organización
    CONSTRAINT fk_weekly_availabilities_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Clave foránea compuesta a employees: garantiza pertenencia al mismo tenant
    CONSTRAINT fk_weekly_availabilities_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    -- Restricción de día válido (1=Lunes a 7=Domingo)
    CONSTRAINT chk_weekly_availabilities_day
        CHECK (day_of_week BETWEEN 1 AND 7),

    -- Restricción cronológica de la franja habitual
    CONSTRAINT chk_weekly_availabilities_interval
        CHECK (start_time < end_time)
);

-- =============================================================================
-- Índices para Búsqueda Eficiente de Disponibilidad Recurrente
-- =============================================================================

CREATE INDEX ix_weekly_availabilities_employee
    ON employee_weekly_availabilities (organization_id, employee_id, day_of_week);
