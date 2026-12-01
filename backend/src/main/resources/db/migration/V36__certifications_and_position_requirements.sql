-- =============================================================================
-- V36: Catálogo de Certificaciones, Requisitos por Puesto y Acreditaciones (Bloque 2)
-- =============================================================================
-- 1. certifications:
--    - Catálogo maestro de certificaciones y habilitaciones por organización.
--    - Particionamiento multi-tenant estricto con (organization_id, id) y (organization_id, code).
--    - Concurrencia optimista vía lock_version.
--
-- 2. position_certification_requirements:
--    - Requisitos de certificación obligatorios por puesto.
--    - Clave primaria compuesta (organization_id, position_id, certification_id).
--    - Claves foráneas compuestas hacia organizations, positions, certifications y app_users.
--
-- 3. employee_certifications:
--    - Acreditaciones de colaboradores con fechas de vigencia y estado administrativo.
--    - Permite conservar historial y registrar renovaciones futuras sin solapar ni revocar prematuramente.
--    - Restricción de coherencia entre status ('ACTIVE', 'REVOKED') y campos de revocación.
-- =============================================================================

-- 1. Tabla de Catálogo de Certificaciones por Organización
CREATE TABLE certifications (
    id                  UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id     UNIQUEIDENTIFIER    NOT NULL,
    code                VARCHAR(32)
                        COLLATE Latin1_General_100_BIN2
                        NOT NULL,
    name                NVARCHAR(100)       NOT NULL,
    description         NVARCHAR(500)       NULL,
    is_active           BIT                 NOT NULL    CONSTRAINT df_certifications_is_active DEFAULT 1,
    lock_version        BIGINT              NOT NULL    CONSTRAINT df_certifications_lock_version DEFAULT 0,
    created_at          DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_certifications_created_at DEFAULT SYSUTCDATETIME(),
    updated_at          DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_certifications_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_certifications
        PRIMARY KEY (id),

    CONSTRAINT uq_certifications_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT uq_certifications_org_code
        UNIQUE (organization_id, code),

    CONSTRAINT fk_certifications_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_certifications_code_format
        CHECK (
            LEN(code) >= 2
            AND LEN(code) <= 32
            AND code NOT LIKE '%[^A-Z0-9-_]%'
            AND code NOT LIKE ' %'
            AND code NOT LIKE '% '
        ),

    CONSTRAINT chk_certifications_name_not_empty
        CHECK (LEN(LTRIM(RTRIM(name))) >= 3)
);
GO

-- Índice operativo para búsquedas de certificaciones activas por organización
CREATE INDEX ix_certifications_org_active
    ON certifications (organization_id, is_active);
GO

-- 2. Tabla de Requisitos Obligatorios de Certificación por Puesto
CREATE TABLE position_certification_requirements (
    organization_id     UNIQUEIDENTIFIER    NOT NULL,
    position_id         UNIQUEIDENTIFIER    NOT NULL,
    certification_id    UNIQUEIDENTIFIER    NOT NULL,
    created_at          DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_pos_cert_req_created_at DEFAULT SYSUTCDATETIME(),
    created_by_user_id  UNIQUEIDENTIFIER    NOT NULL,

    CONSTRAINT pk_position_certification_requirements
        PRIMARY KEY (organization_id, position_id, certification_id),

    CONSTRAINT fk_pos_cert_req_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_certification
        FOREIGN KEY (organization_id, certification_id)
        REFERENCES certifications (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION
);
GO

-- Índice inverso para consultas de puestos que exigen una certificación específica
CREATE INDEX ix_pos_cert_req_cert
    ON position_certification_requirements (organization_id, certification_id);
GO

-- 3. Tabla de Acreditaciones de Colaboradores
CREATE TABLE employee_certifications (
    id                  UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id     UNIQUEIDENTIFIER    NOT NULL,
    employee_id         UNIQUEIDENTIFIER    NOT NULL,
    certification_id    UNIQUEIDENTIFIER    NOT NULL,
    valid_from          DATE                NOT NULL,
    valid_until         DATE                NULL,
    status              VARCHAR(16)         NOT NULL    CONSTRAINT df_emp_cert_status DEFAULT 'ACTIVE',
    revoked_at          DATETIMEOFFSET(3)   NULL,
    revoked_by_user_id  UNIQUEIDENTIFIER    NULL,
    revocation_reason   NVARCHAR(255)       NULL,
    lock_version        BIGINT              NOT NULL    CONSTRAINT df_emp_cert_lock_version DEFAULT 0,
    created_at          DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_emp_cert_created_at DEFAULT SYSUTCDATETIME(),
    updated_at          DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_emp_cert_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_employee_certifications
        PRIMARY KEY (id),

    CONSTRAINT uq_employee_certifications_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_emp_cert_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_certification
        FOREIGN KEY (organization_id, certification_id)
        REFERENCES certifications (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_revoked_by
        FOREIGN KEY (organization_id, revoked_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_emp_cert_status_enum
        CHECK (status IN ('ACTIVE', 'REVOKED')),

    CONSTRAINT chk_emp_cert_validity_dates
        CHECK (valid_until IS NULL OR valid_until >= valid_from),

    CONSTRAINT chk_emp_cert_revocation_consistency
        CHECK (
            (status = 'ACTIVE' AND revoked_at IS NULL AND revoked_by_user_id IS NULL) OR
            (status = 'REVOKED' AND revoked_at IS NOT NULL AND revoked_by_user_id IS NOT NULL)
        )
);
GO

-- Índice para consultas de validación temporal y cobertura (búsqueda rápida por colaborador y certificación)
CREATE INDEX ix_emp_cert_employee_lookup
    ON employee_certifications (organization_id, employee_id, certification_id, status, valid_from, valid_until);
GO

-- Índice por colaborador para auditoría y listado cronológico de acreditaciones
CREATE INDEX ix_emp_cert_employee_list
    ON employee_certifications (organization_id, employee_id, created_at DESC);
GO
