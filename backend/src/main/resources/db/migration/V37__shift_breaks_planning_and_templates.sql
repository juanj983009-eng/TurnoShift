-- =============================================================================
-- V37: Catálogo de Tipos Neutros de Pausa, Pausas Planificadas y Plantillas (Bloque 3 - Entrega 3.1)
-- =============================================================================
-- 1. organization_break_types:
--    - Catálogo maestro de tipos operativos de pausa intrajornada por organización.
--    - Determina de forma autorizada en backend la computabilidad y reducción de cobertura por defecto.
--    - Particionamiento multi-tenant estricto con (organization_id, id) y (organization_id, code).
--    - Concurrencia optimista vía lock_version.
--
-- 2. draft_assignment_breaks:
--    - Subintervalos de pausa planificada contenidos dentro de cada asignación de borrador.
--    - Clave foránea en cascada hacia draft_assignments.
--    - Conserva snapshot de computabilidad y cobertura.
--
-- 3. assignment_revision_breaks:
--    - Instantáneas inmutables de pausas planificadas en revisiones publicadas.
--    - Protege el historial frente a mutaciones futuras del catálogo maestro.
--
-- 4. planning_template_shift_breaks:
--    - Definición de pausas recurrentes en turnos de plantillas semanales (base relacional).
-- =============================================================================

-- 1. Catálogo de Tipos Neutros de Pausa por Organización
CREATE TABLE organization_break_types (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    code                        VARCHAR(32)         NOT NULL,
    name                        NVARCHAR(100)       NOT NULL,
    is_computable               BIT                 NOT NULL    CONSTRAINT df_org_break_types_is_computable DEFAULT 0,
    reduces_coverage_default    BIT                 NOT NULL    CONSTRAINT df_org_break_types_reduces_cov DEFAULT 1,
    is_active                   BIT                 NOT NULL    CONSTRAINT df_org_break_types_is_active DEFAULT 1,
    lock_version                BIGINT              NOT NULL    CONSTRAINT df_org_break_types_lock_version DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_org_break_types_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_org_break_types_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_organization_break_types
        PRIMARY KEY (id),

    CONSTRAINT uq_org_break_types_org_code
        UNIQUE (organization_id, code),

    CONSTRAINT uq_org_break_types_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_org_break_types_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_org_break_types_code_fmt
        CHECK (
            code NOT LIKE '%[^A-Z0-9-_]%'
            AND LEN(code) >= 2
            AND code NOT LIKE ' %'
            AND code NOT LIKE '% '
        ),

    CONSTRAINT chk_org_break_types_name_not_empty
        CHECK (LEN(LTRIM(RTRIM(name))) >= 2)
);

-- Poblado de tipos operativos neutros por defecto para cada organización existente
INSERT INTO organization_break_types (organization_id, code, name, is_computable, reduces_coverage_default)
SELECT id, 'DESCANSO_PRINCIPAL', 'Descanso Principal', 0, 1 FROM organizations;

INSERT INTO organization_break_types (organization_id, code, name, is_computable, reduces_coverage_default)
SELECT id, 'PAUSA_OPERATIVA', 'Pausa Operativa Breve', 1, 0 FROM organizations;

-- 2. Pausas planificadas en asignaciones de borrador
CREATE TABLE draft_assignment_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    draft_assignment_id         UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    CONSTRAINT df_draft_breaks_type DEFAULT 'DESCANSO_PRINCIPAL',
    break_start                 DATETIMEOFFSET(3)   NOT NULL,
    break_end                   DATETIMEOFFSET(3)   NOT NULL,
    is_computable               BIT                 NOT NULL    CONSTRAINT df_draft_breaks_is_comp DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    CONSTRAINT df_draft_breaks_red_cov DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_draft_breaks_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_draft_breaks_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_draft_assignment_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_draft_assignment_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_draft_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_draft_breaks_assignment
        FOREIGN KEY (organization_id, draft_assignment_id)
        REFERENCES draft_assignments (organization_id, id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT chk_draft_breaks_interval
        CHECK (break_start < break_end)
);

CREATE INDEX ix_draft_breaks_assignment
    ON draft_assignment_breaks (organization_id, draft_assignment_id, break_start);

-- 3. Instantáneas inmutables de pausas en revisiones publicadas
CREATE TABLE assignment_revision_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    assignment_revision_id      UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL,
    break_start                 DATETIMEOFFSET(3)   NOT NULL,
    break_end                   DATETIMEOFFSET(3)   NOT NULL,
    is_computable               BIT                 NOT NULL,
    reduces_coverage            BIT                 NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rev_breaks_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_assignment_revision_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_assignment_revision_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_revision_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_revision_breaks_revision
        FOREIGN KEY (assignment_revision_id)
        REFERENCES assignment_revisions (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rev_breaks_interval
        CHECK (break_start < break_end)
);

CREATE INDEX ix_revision_breaks_revision
    ON assignment_revision_breaks (organization_id, assignment_revision_id);

-- 4. Pausas recurrentes en definiciones de plantillas semanales (base relacional)
CREATE TABLE planning_template_shift_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    template_shift_id           UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    CONSTRAINT df_pts_breaks_type DEFAULT 'DESCANSO_PRINCIPAL',
    start_offset_minutes        INT                 NOT NULL,
    duration_minutes            INT                 NOT NULL,
    is_computable               BIT                 NOT NULL    CONSTRAINT df_pts_breaks_is_comp DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    CONSTRAINT df_pts_breaks_red_cov DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_pts_breaks_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_planning_template_shift_breaks
        PRIMARY KEY (id),

    CONSTRAINT fk_pts_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_pts_breaks_template_shift
        FOREIGN KEY (template_shift_id)
        REFERENCES planning_template_shifts (id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT chk_pts_breaks_offset
        CHECK (start_offset_minutes >= 0),

    CONSTRAINT chk_pts_breaks_duration
        CHECK (duration_minutes > 0)
);
