-- =============================================================================
-- V35: Base Relacional Multisede y Compatibilidad (Entrega 1.1)
-- =============================================================================
-- 1. organizations:
--    - Retiro de restricción técnica de sede única chk_organizations_max_active_sites_one.
--    - La restricción comercial chk_organizations_max_active_sites_positive (V1, max_active_sites > 0)
--      permanece activa, preservando el límite comercial configurado sin alteración.
--
-- 2. sites:
--    - Retiro de índice filtrado único uix_sites_org_single_active.
--    - Adición de columna is_primary BIT NOT NULL DEFAULT 0.
--    - Creación de índice único filtrado uix_sites_org_single_primary (exactamente una sede principal por org).
--    - Creación de índice operativo ix_sites_org_active ON sites (organization_id, is_active).
--    - Asignación determinista de is_primary = 1 a las sedes activas existentes.
--
-- 3. employee_site_authorizations:
--    - Autorizaciones de colaboradores para prestar servicio en sedes de su organización.
--    - Poblado automático para colaboradores preexistentes hacia su sede actual.
--    - Claves foráneas compuestas con organization_id para aislamiento multi-tenant estricto.
--
-- 4. supervisor_site_scopes:
--    - Alcance explícito de sedes para usuarios con rol SUPERVISOR.
--    - Poblado automático para todos los supervisores existentes (con o sin employee_id)
--      hacia la sede principal de su organización.
--    - Claves foráneas compuestas con organization_id para aislamiento multi-tenant estricto.
-- =============================================================================

-- 1. Modificar restricciones en organizations (retirar tope técnico de 1 sede activa;
--    chk_organizations_max_active_sites_positive de V1 permanece activa)
ALTER TABLE organizations
    DROP CONSTRAINT chk_organizations_max_active_sites_one;
GO

-- 2. Modificar sites
DROP INDEX uix_sites_org_single_active ON sites;
GO

ALTER TABLE sites
    ADD is_primary BIT NOT NULL CONSTRAINT df_sites_is_primary DEFAULT 0;
GO

-- Asignar deterministamente is_primary = 1 a la sede existente de cada organización
-- (la sede activa, o la más antigua si no hubiera activa).
;WITH RankedSites AS (
    SELECT id,
           ROW_NUMBER() OVER (
               PARTITION BY organization_id
               ORDER BY is_active DESC, created_at ASC, id ASC
           ) AS rn
    FROM sites
)
UPDATE s
SET s.is_primary = 1
FROM sites s
INNER JOIN RankedSites r ON s.id = r.id
WHERE r.rn = 1;
GO

-- Crear índice único filtrado para garantizar como máximo una sede principal por organización
CREATE UNIQUE INDEX uix_sites_org_single_primary
    ON sites (organization_id)
    WHERE is_primary = 1;
GO

-- Crear índice operativo para búsquedas por sede activa dentro de la organización
CREATE INDEX ix_sites_org_active
    ON sites (organization_id, is_active);
GO

-- 3. Crear tabla employee_site_authorizations
CREATE TABLE employee_site_authorizations (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                 UNIQUEIDENTIFIER    NOT NULL,
    authorized_at           DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    authorized_by_user_id   UNIQUEIDENTIFIER    NULL,

    CONSTRAINT pk_employee_site_authorizations
        PRIMARY KEY (organization_id, employee_id, site_id),

    CONSTRAINT fk_employee_site_auth_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_employee_site_auth_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_employee_site_auth_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_employee_site_auth_user
        FOREIGN KEY (organization_id, authorized_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION
);
GO

-- Migrar colaboradores existentes a employee_site_authorizations
INSERT INTO employee_site_authorizations (
    organization_id,
    employee_id,
    site_id,
    authorized_at,
    authorized_by_user_id
)
SELECT
    e.organization_id,
    e.id,
    e.site_id,
    e.created_at,
    NULL
FROM employees e;
GO

-- 4. Crear tabla supervisor_site_scopes
CREATE TABLE supervisor_site_scopes (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    user_id                 UNIQUEIDENTIFIER    NOT NULL,
    site_id                 UNIQUEIDENTIFIER    NOT NULL,
    assigned_at             DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    assigned_by_user_id     UNIQUEIDENTIFIER    NULL,

    CONSTRAINT pk_supervisor_site_scopes
        PRIMARY KEY (organization_id, user_id, site_id),

    CONSTRAINT fk_supervisor_scopes_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_supervisor_scopes_user
        FOREIGN KEY (organization_id, user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_supervisor_scopes_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_supervisor_scopes_assigner
        FOREIGN KEY (organization_id, assigned_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION
);
GO

-- Migrar supervisores existentes (con o sin employee_id) asignándoles la sede principal activa
INSERT INTO supervisor_site_scopes (
    organization_id,
    user_id,
    site_id,
    assigned_at,
    assigned_by_user_id
)
SELECT
    u.organization_id,
    u.id,
    s.id,
    u.created_at,
    NULL
FROM app_users u
INNER JOIN sites s ON s.organization_id = u.organization_id AND s.is_primary = 1
WHERE u.role_code = 'SUPERVISOR';
GO
