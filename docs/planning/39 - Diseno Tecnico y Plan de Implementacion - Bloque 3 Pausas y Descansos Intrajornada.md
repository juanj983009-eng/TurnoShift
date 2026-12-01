# 39 - Diseño Técnico y Plan de Implementación: Bloque 3 - Pausas y Descansos Intrajornada (Revisado)

**Fecha:** 10 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Revisión 2 — Aprobado)  
**Referencia:** Complementa y detalla el Bloque 3 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md), apoyándose en la arquitectura multisede del [Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md) y los invariantes de turnos del [Documento 38](38%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%202%20Certificaciones%20y%20Acreditaciones.md)  
**Propósito:** Especificar la arquitectura de datos relacionales, lógica de dominio, cálculo determinista de tiempos y cobertura, control de acceso RBAC multisede, auditoría inmutable de correcciones, tareas de interfaz de usuario y el plan de entregas incrementales para la gestión de pausas y descansos intrajornada (planificados y reales) en TurnoShift.

---

## 1. Visión General y Principios de Diseño

En operaciones de retail, restauración, sanidad, seguridad, logística y centros de atención continua, las jornadas de trabajo contemplan interrupciones intrajornada (descansos para refrigerio, pausas operativas breves, relevos técnicos o descansos visuales).

Modelar incorrectamente estos períodos introduce severos riesgos:
1. **Falsos positivos de descanso interjornada:** Representar una pausa dividiendo un turno en dos asignaciones independientes rompe la regla `RN-018` (`MINIMUM_REST_VIOLATION`), pues el motor interpretaría el lapso intermedio (ej. 45 o 60 minutos) como un descanso entre jornadas consecutivas, cuando la normativa y la política de TurnoShift exigen un reposo continuo sustancial (ej. 11 o 12 horas).
2. **Confusión entre planificación y realidad:** Suponer que una pausa planificada crea automáticamente un fichaje o que una omisión de marcación deduce tiempo real adultera los registros de asistencia.
3. **Pérdida de control de dotación:** Asumir que una pausa computable equivale a presencia en el puesto provoca descubrimientos de servicio no planificados en horas punta.
4. **Vulneración de inmutabilidad en el pasado (`RN-031`):** Modificar las pausas de un turno publicado que ya inició mediante un borrador posterior alteraría subrepticiamente el compromiso laboral oficial.

Para resolver estos requerimientos con total rigor técnico, el **Bloque 3** se rige por los siguientes principios fundamentales:

1. **Estructura Interna del Turno (Un Solo Turno Continuo):**  
   Una asignación de turno (`DraftAssignment`, `PublicationAssignment`) define un único intervalo principal continuo $[startsAt, endsAt)$. Las pausas planificadas se modelan como subintervalos estrictamente contenidos dentro de dicho turno:
   $$startsAt \le breakStart < breakEnd \le endsAt$$
   **No se crean dos turnos separados para simular una pausa.** Las pausas de un mismo turno no pueden solaparse entre sí. Se admiten múltiples pausas por turno y cruces naturales de medianoche en turnos nocturnos expresados en instantes UTC.
2. **Diferenciación entre Granularidad Planificada y Registro Real:**  
   - **Planificación:** Los selectores visuales de planificación pueden sugerir pasos discretos de 5 minutos para comodidad del supervisor y coherencia con las mallas de dotación.
   - **Registro real físico:** Las pausas reales registran los **instantes exactos generados en UTC por el servidor** (`DATETIMEOFFSET(3)` con precisión de milisegundos). **No se impone ninguna duración mínima obligatoria (no existe regla de 5 minutos en fichajes reales) ni se redondean las marcaciones**. Si un colaborador pausa por 2 minutos y retorna, el sistema registra con fidelidad exacta dichos 2 minutos.
3. **Pausas Reales en Asistencia (Unicidad y Concurrencia):**  
   El colaborador registra el inicio y la finalización de una pausa real únicamente dentro de su jornada física abierta (`clock_in_at` activo y `clock_out_at IS NULL`). El registro opera con hora oficial del servidor en UTC, cabecera de idempotencia `Idempotency-Key` y control de concurrencia optimista (`lock_version`). Como máximo puede existir **una única pausa abierta simultánea** por jornada (`WHERE break_out_at IS NULL`).
4. **Separación Estricta entre Planificación y Registro:**  
   Una pausa planificada es una expectativa de cuadrante; **jamás crea automáticamente una pausa real ni descuenta tiempo de asistencia por omisión**. Si un colaborador no ficha su descanso, el sistema no inventa marcaciones ficticias. La asistencia refleja estrictamente las entradas, salidas y pausas efectivamente registradas.
5. **Categorías Operativas Neutras y Determinación de Computabilidad:**  
   - Para la primera versión funcional, TurnoShift adopta **categorías operativas neutras**: `DESCANSO_PRINCIPAL`, `DESCANSO_SECUNDARIO`, `PAUSA_OPERATIVA`, `PAUSA_TECNICA`. Se evitan categorías salariales o supuestos de legislación local.
   - **La computabilidad la determina una configuración autorizada del backend** (`organization_break_types`), no una elección libre del colaborador al fichar.
   - **Inmutabilidad histórica:** Cuando una pausa se registra o publica, se almacena una instantánea (`is_computable`). Si la empresa modifica posteriormente la configuración de un tipo de pausa, el cambio rige exclusivamente hacia el futuro, preservando inmutables los registros históricos y las publicaciones pasadas.
6. **Cómputo Transparente de Tiempo y Preservación de `RN-023`:**  
   El sistema desglosa con exactitud:
   - Duración bruta: $\Delta_{bruta} = \text{Duration}(clockInAt, clockOutAt)$.
   - Pausas no computables: $P_{no\_comp} = \sum \text{Duration}(breakInAt, breakOutAt)$ para pausas con `is_computable = false`.
   - Pausas computables: tiempos de pausa que cuentan como trabajo efectivo. Dado que $clockInAt \le breakInAt < breakOutAt \le clockOutAt$, **ya están físicamente dentro de $\Delta_{bruta}$**, por lo que **no se descuentan y no se suman dos veces**.
   - Tiempo neto registrado: $\Delta_{neta} = \Delta_{bruta} - P_{no\_comp}$.
   - **Preservación estricta de `RN-023`:** El umbral de alerta semanal de planificación (`weeklyWarningMinutes`) **mantiene su criterio actual sobre el intervalo completo del turno** hasta que se defina de forma explícita y consensuada la evolución de las políticas operativas, evitando alteraciones silenciosas del motor. El desglose neto se ofrece como métrica analítica de visualización sin romper la huella criptográfica de validación.
7. **Desacoplamiento Explícito entre Cómputo de Horas y Cobertura:**  
   La disponibilidad para cubrir un puesto de trabajo durante una pausa planificada no se deduce de si la pausa es computable. Cada pausa planificada define explícitamente el indicador `reduces_coverage`:
   - Si `reduces_coverage = true`: el colaborador no cubre el puesto en $[breakStart, breakEnd)$, y el calculador de dotación (`IntervalCoverageCalculator`) resta su presencia.
   - Si `reduces_coverage = false`: el colaborador permanece disponible o de guardia en planta, computando como presencia para la dotación mínima.
8. **Inclusión de Pausas en la Identidad del Turno e Integración con `RN-031`:**  
   Las pausas planificadas forman parte intrínseca de la identidad del turno. Un turno publicado que ya inició ($startsAt \le now$) **no puede sufrir adición, eliminación ni modificación de pausas mediante un borrador posterior**, bloqueándose bajo `RN-031` (`PAST_SHIFT_MODIFICATION`). Las copias semanales, revisiones de publicación, adjudicaciones de turnos abiertos e intercambios supervisados preservan íntegramente las pausas asociadas.
9. **Cierre de Jornada y Acción Compuesta "Finalizar pausa y marcar salida":**  
   - Si se intenta registrar salida con una pausa abierta, la petición es rechazada con `HTTP 409 OPEN_BREAK_EXISTS`.
   - Se admite la acción compuesta explícita *"Finalizar pausa y marcar salida ahora"*, la cual exige identificar obligatoriamente el `attendanceRecordId` y el `attendanceBreakId` concretos con sus respectivas versiones optimistas (`lock_version`). Se ejecuta en una **única transacción atómica** sellando ambos eventos en el instante `now` del servidor. Peticiones retrasadas no pueden actuar sobre jornadas o pausas posteriores.
10. **Corrección Auditada de Pausas y Validación de Límites:**  
    Se permite la creación de pausas omitidas, la modificación de horas y la **anulación sin borrado físico** (`is_cancelled = 1`), manteniendo la evidencia original intacta y registrando historial inmutable. Las pausas corregidas deben quedar estrictamente dentro de $[clockInAt, clockOutAt]$ y no solaparse entre sí. Correcciones de entrada/salida que dejen pausas huérfanas fuera de la jornada son rechazadas con `HTTP 422 BREAK_OUTSIDE_ATTENDANCE_BOUNDS`.

---

## 2. Modelo de Datos y Esquema Relacional

```mermaid
erDiagram
    organizations ||--o{ organization_break_types : "configura tipos neutrales"
    draft_assignments ||--o{ draft_assignment_breaks : "contiene (planificadas)"
    assignment_revisions ||--o{ assignment_revision_breaks : "snapshot oficial inmutable"
    planning_template_shifts ||--o{ planning_template_shift_breaks : "reproducibles en plantilla"
    attendance_records ||--o{ attendance_record_breaks : "fichadas (reales)"
    attendance_record_breaks ||--o{ attendance_record_corrections : "auditoría correcciones"
    attendance_correction_requests ||--o{ attendance_record_corrections : "autoriza"

    organization_break_types {
        UUID id PK
        UUID organization_id FK
        VARCHAR code "DESCANSO_PRINCIPAL, PAUSA_OPERATIVA, etc."
        NVARCHAR name
        BIT is_computable "Configuración corporativa autorizada"
        BIT reduces_coverage_default "Disponibilidad por defecto"
        BIT is_active
        BIGINT lock_version
    }

    draft_assignment_breaks {
        UUID id PK
        UUID organization_id FK
        UUID draft_assignment_id FK
        VARCHAR break_type "Código de tipo neutro"
        DATETIMEOFFSET break_start
        DATETIMEOFFSET break_end
        BIT is_computable "Snapshot de computabilidad"
        BIT reduces_coverage "1=resta dotación, 0=disponible en puesto"
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }

    assignment_revision_breaks {
        UUID id PK
        UUID organization_id FK
        UUID assignment_revision_id FK
        VARCHAR break_type
        DATETIMEOFFSET break_start
        DATETIMEOFFSET break_end
        BIT is_computable "Snapshot inmutable de computabilidad"
        BIT reduces_coverage
        DATETIMEOFFSET created_at
    }

    planning_template_shift_breaks {
        UUID id PK
        UUID organization_id FK
        UUID template_shift_id FK
        VARCHAR break_type
        INT start_offset_minutes "Minutos desde inicio de turno"
        INT duration_minutes "Duración planificada de la pausa"
        BIT is_computable
        BIT reduces_coverage
        DATETIMEOFFSET created_at
    }

    attendance_record_breaks {
        UUID id PK
        UUID organization_id FK
        UUID attendance_record_id FK
        UUID employee_id FK
        VARCHAR break_type
        DATETIMEOFFSET break_in_at "Exacto servidor UTC"
        DATETIMEOFFSET break_out_at "Exacto servidor UTC (NULL=abierta)"
        BIT is_computable "Snapshot inmutable asignado por backend"
        BIT is_cancelled "1=anulada (sin borrado físico)"
        DATETIMEOFFSET cancelled_at "Nullable"
        UUID cancelled_by_user_id "Nullable FK"
        NVARCHAR cancellation_reason "Nullable"
        DATETIMEOFFSET original_break_in_at "Preservado tras corrección"
        DATETIMEOFFSET original_break_out_at "Preservado tras corrección"
        BIT is_corrected "1 si fue modificado formalmente"
        BIGINT lock_version
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }
```

---

### 2.1 Especificación DDL Flyway

Las migraciones continúan estrictamente desde la última migración verificada en el repositorio (`V36__certifications_and_position_requirements.sql`). No se recrean tablas preexistentes (`attendance_correction_requests` en `V31` y `attendance_record_corrections` en `V32` se extienden mediante `ALTER TABLE`).

#### Migración `V37__shift_breaks_planning_and_templates.sql` (Pausas Planificadas, Catálogo Neutro y Plantillas)

```sql
-- =============================================================================
-- V37: Catálogo de Tipos Neutros, Pausas Planificadas y Plantillas (Bloque 3)
-- =============================================================================

-- 1. Catálogo de Tipos Neutros de Pausa por Organización
CREATE TABLE organization_break_types (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    code                        VARCHAR(32)         NOT NULL,
    name                        NVARCHAR(100)       NOT NULL,
    is_computable               BIT                 NOT NULL    DEFAULT 0,
    reduces_coverage_default    BIT                 NOT NULL    DEFAULT 1,
    is_active                   BIT                 NOT NULL    DEFAULT 1,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_organization_break_types
        PRIMARY KEY (id),

    CONSTRAINT uq_org_break_types_org_code
        UNIQUE (organization_id, code),

    CONSTRAINT fk_org_break_types_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_org_break_types_code_fmt
        CHECK (code NOT LIKE '%[^A-Z0-9-_]%' AND LEN(code) >= 2),

    CONSTRAINT chk_org_break_types_name_not_empty
        CHECK (LEN(LTRIM(RTRIM(name))) >= 2)
);
GO

-- Poblado de tipos operativos neutros por defecto para cada organización existente
INSERT INTO organization_break_types (organization_id, code, name, is_computable, reduces_coverage_default)
SELECT id, 'DESCANSO_PRINCIPAL', 'Descanso Principal', 0, 1 FROM organizations;

INSERT INTO organization_break_types (organization_id, code, name, is_computable, reduces_coverage_default)
SELECT id, 'PAUSA_OPERATIVA', 'Pausa Operativa Breve', 1, 0 FROM organizations;
GO

-- 2. Pausas planificadas en asignaciones de borrador
CREATE TABLE draft_assignment_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    draft_assignment_id         UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    DEFAULT 'DESCANSO_PRINCIPAL',
    break_start                 DATETIMEOFFSET(3)   NOT NULL,
    break_end                   DATETIMEOFFSET(3)   NOT NULL,
    is_computable               BIT                 NOT NULL    DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_draft_assignment_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_draft_assignment_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_draft_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_draft_breaks_assignment
        FOREIGN KEY (organization_id, draft_assignment_id)
        REFERENCES draft_assignments (organization_id, id)
        ON DELETE CASCADE ON UPDATE NO ACTION,

    CONSTRAINT chk_draft_breaks_interval
        CHECK (break_start < break_end)
);
GO

CREATE INDEX ix_draft_breaks_assignment
    ON draft_assignment_breaks (organization_id, draft_assignment_id, break_start);
GO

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
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_assignment_revision_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_assignment_revision_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_revision_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_revision_breaks_revision
        FOREIGN KEY (assignment_revision_id)
        REFERENCES assignment_revisions (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_rev_breaks_interval
        CHECK (break_start < break_end)
);
GO

CREATE INDEX ix_revision_breaks_revision
    ON assignment_revision_breaks (organization_id, assignment_revision_id);
GO

-- 4. Pausas recurrentes en definiciones de plantillas semanales
CREATE TABLE planning_template_shift_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    template_shift_id           UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    DEFAULT 'DESCANSO_PRINCIPAL',
    start_offset_minutes        INT                 NOT NULL,
    duration_minutes            INT                 NOT NULL,
    is_computable               BIT                 NOT NULL    DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_planning_template_shift_breaks
        PRIMARY KEY (id),

    CONSTRAINT fk_pts_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_pts_breaks_template_shift
        FOREIGN KEY (template_shift_id)
        REFERENCES planning_template_shifts (id)
        ON DELETE CASCADE ON UPDATE NO ACTION,

    CONSTRAINT chk_pts_breaks_offset
        CHECK (start_offset_minutes >= 0),

    CONSTRAINT chk_pts_breaks_duration
        CHECK (duration_minutes > 0)
);
GO

CREATE INDEX ix_pts_breaks_shift
    ON planning_template_shift_breaks (organization_id, template_shift_id);
GO
```

---

#### Migración `V38__attendance_record_breaks.sql` (Pausas Reales de Asistencia)

```sql
-- =============================================================================
-- V38: attendance_record_breaks (Pausas Reales sin Redondeos Arbitrarios)
-- =============================================================================

CREATE TABLE attendance_record_breaks (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    attendance_record_id        UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,

    break_type                  VARCHAR(32)         NOT NULL    DEFAULT 'DESCANSO_PRINCIPAL',
    break_in_at                 DATETIMEOFFSET(3)   NOT NULL,
    break_out_at                DATETIMEOFFSET(3)   NULL,

    is_computable               BIT                 NOT NULL    DEFAULT 0,

    is_cancelled                BIT                 NOT NULL    DEFAULT 0,
    cancelled_at                DATETIMEOFFSET(3)   NULL,
    cancelled_by_user_id        UNIQUEIDENTIFIER    NULL,
    cancellation_reason         NVARCHAR(500)       NULL,

    original_break_in_at        DATETIMEOFFSET(3)   NULL,
    original_break_out_at       DATETIMEOFFSET(3)   NULL,
    is_corrected                BIT                 NOT NULL    DEFAULT 0,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,

    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_attendance_record_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_attendance_record_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_att_breaks_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_record
        FOREIGN KEY (organization_id, attendance_record_id)
        REFERENCES attendance_records (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_att_breaks_canceller
        FOREIGN KEY (organization_id, cancelled_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_att_breaks_chronology
        CHECK (break_out_at IS NULL OR break_out_at >= break_in_at),

    CONSTRAINT chk_att_breaks_cancellation_consistency
        CHECK (
            (is_cancelled = 0 AND cancelled_at IS NULL AND cancelled_by_user_id IS NULL) OR
            (is_cancelled = 1 AND cancelled_at IS NOT NULL AND cancelled_by_user_id IS NOT NULL AND cancellation_reason IS NOT NULL)
        ),

    CONSTRAINT chk_att_breaks_lock_version
        CHECK (lock_version >= 0)
);
GO

-- Índice único filtrado para garantizar como máximo UNA pausa abierta activa simultánea por jornada
CREATE UNIQUE NONCLUSTERED INDEX uix_attendance_record_breaks_single_open
    ON attendance_record_breaks (organization_id, attendance_record_id)
    WHERE break_out_at IS NULL AND is_cancelled = 0;
GO

CREATE NONCLUSTERED INDEX ix_att_breaks_record_in
    ON attendance_record_breaks (organization_id, attendance_record_id, break_in_at ASC);
GO

CREATE NONCLUSTERED INDEX ix_att_breaks_emp_in
    ON attendance_record_breaks (organization_id, employee_id, break_in_at DESC);
GO
```

---

#### Migración `V39__attendance_breaks_corrections_support.sql` (Corrección Auditada de Pausas)

```sql
-- =============================================================================
-- V39: Extensión de Tablas de Corrección V31 y V32 para Pausas
-- =============================================================================

-- 1. Ampliar target_field y vincular attendance_break_id en solicitudes de corrección (V31)
ALTER TABLE attendance_correction_requests
    DROP CONSTRAINT chk_attendance_correction_target_field;
GO

ALTER TABLE attendance_correction_requests
    ADD attendance_break_id     UNIQUEIDENTIFIER NULL,
        break_type              VARCHAR(32)      NULL,
        proposed_break_end      DATETIMEOFFSET(3) NULL;
GO

ALTER TABLE attendance_correction_requests
    ADD CONSTRAINT chk_attendance_correction_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA', 'PAUSA_INICIO', 'PAUSA_FIN', 'PAUSA_AGREGAR', 'PAUSA_ANULAR'));
GO

ALTER TABLE attendance_correction_requests
    ADD CONSTRAINT fk_att_corr_req_break
        FOREIGN KEY (organization_id, attendance_break_id)
        REFERENCES attendance_record_breaks (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION;
GO

-- 2. Ampliar target_field e historial inmutable en correcciones aplicadas (V32)
ALTER TABLE attendance_record_corrections
    DROP CONSTRAINT chk_att_corr_target_field;
GO

ALTER TABLE attendance_record_corrections
    ADD attendance_break_id     UNIQUEIDENTIFIER NULL,
        previous_text_value     NVARCHAR(200)    NULL,
        new_text_value          NVARCHAR(200)    NULL;
GO

ALTER TABLE attendance_record_corrections
    ADD CONSTRAINT chk_att_corr_target_field
        CHECK (target_field IN ('ENTRADA', 'SALIDA', 'PAUSA_INICIO', 'PAUSA_FIN', 'PAUSA_AGREGAR', 'PAUSA_ANULAR'));
GO

ALTER TABLE attendance_record_corrections
    ADD CONSTRAINT fk_att_corr_log_break
        FOREIGN KEY (organization_id, attendance_break_id)
        REFERENCES attendance_record_breaks (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION;
GO
```

---

## 3. Pausas Planificadas vs. Pausas Reales: Semántica y Ciclo de Vida

```mermaid
stateDiagram-v2
    [*] --> Planificado: Supervisor crea/edita turno con pausas en borrador
    Planificado --> Publicado: Publicación oficial atómica (Snapshot SHA-256)
    
    note right of Publicado
      Inmutable si el turno ya comenzó (RN-031).
      No genera fichajes automáticos.
    end note

    state "Jornada Real de Asistencia" as Real {
        [*] --> JornadaAbierta: POST /attendance/clock-in
        JornadaAbierta --> PausaAbierta: POST /attendance/break-in (Tipo neutro)
        PausaAbierta --> JornadaAbierta: POST /attendance/break-out (Exacto UTC)
        PausaAbierta --> JornadaCerrada: POST /attendance/clock-out\n(con attendanceBreakId y lockVersion)
        JornadaAbierta --> JornadaCerrada: POST /attendance/clock-out
    }
```

### 3.1 Pausas Planificadas (Schedule Planning Domain)

1. **Subintervalo Contenido Estricto:**
   Toda pausa planificada $B = [b_{start}, b_{end})$ asociada a un turno $S = [startsAt, endsAt)$ debe cumplir:
   $$startsAt \le b_{start} < b_{end} \le endsAt$$
2. **No Solapamiento Interno:**
   Para cualquier par de pausas $B_i, B_j$ del mismo turno ($i \ne j$):
   $$b_{end, i} \le b_{start, j} \quad \lor \quad b_{end, j} \le b_{start, i}$$
3. **Turnos Nocturnos:**
   Tanto $startsAt, endsAt$ como $b_{start}, b_{end}$ son instantes continuos UTC (`Instant`). Una pausa a las 01:30 de la madrugada en un turno nocturno de 22:00 a 06:00 se valida y procesa sin discontinuidades de fecha.

### 3.2 Pausas Reales (Attendance Domain)

1. **Condición de Inicio (`POST /api/v1/attendance/break-in`):**
   - Requiere jornada activa (`clock_in_at` presente, `clock_out_at IS NULL`).
   - Requiere ausencia de otra pausa abierta en dicha jornada (garantizado a nivel relacional por `uix_attendance_record_breaks_single_open`).
   - Requiere el identificador o código de categoría neutra (`break_type`).
   - El backend consulta `organization_break_types` para la organización y sella `is_computable` deterministamente.
   - Sella `break_in_at = clock.instant()` oficial del servidor en UTC con precisión de milisegundos.
2. **Condición de Fin (`POST /api/v1/attendance/break-out`):**
   - Requiere la existencia de una pausa abierta en la jornada del colaborador.
   - Sella `break_out_at = clock.instant()` oficial del servidor.
   - Valida que $break\_out\_at \ge break\_in\_at$. **No impone duración mínima de 5 minutos**.
   - Concurrencia optimista sobre el registro de pausa mediante `lock_version`.
3. **Separación de la Planificación:**
   - Una pausa planificada no crea un fichaje real. La omisión del colaborador no deduce tiempo automáticamente.

---

## 4. Cómputo Matemático de Horas y Preservación de `RN-023`

### 4.1 Definición Matemática de Tiempos en Asistencia

Para una jornada de asistencia cerrada $R = (clockInAt, clockOutAt)$ con un conjunto de pausas cerradas y no anuladas $\mathcal{B} = \{b \in \text{breaks} \mid b.breakOutAt \neq \text{null} \land \neg b.isCancelled\}$:

1. **Duración Bruta de Jornada ($\Delta_{bruta}$):**
   $$\Delta_{bruta} = \text{Duration}(clockInAt, clockOutAt)$$

2. **Total de Pausas No Computables ($P_{no\_comp}$):**
   $$P_{no\_comp} = \sum_{b \in \mathcal{B}, \, \neg b.isComputable} \text{Duration}(b.breakInAt, b.breakOutAt)$$

3. **Total de Pausas Computables ($P_{comp}$):**
   $$P_{comp} = \sum_{b \in \mathcal{B}, \, b.isComputable} \text{Duration}(b.breakInAt, b.breakOutAt)$$

4. **Tiempo Neto Registrado Efectivo ($\Delta_{neta}$):**
   $$\Delta_{neta} = \Delta_{bruta} - P_{no\_comp}$$

> [!IMPORTANT]
> **No Duplicidad de Pausas Computables:**  
> Dado que toda pausa real cumple $clockInAt \le b.breakInAt < b.breakOutAt \le clockOutAt$, su duración ya se encuentra físicamente comprendida dentro de $\Delta_{bruta}$.  
> - Las pausas **no computables** se restan explícitamente del bruto.  
> - Las pausas **computables** **no se restan** (permanecen dentro de $\Delta_{neta}$) y **no se suman adicionalmente**, evitando inflar la jornada de forma ficticia. Se reportan como un desglose analítico auditable.

5. **Jornada o Pausa Abierta:**  
   Si la jornada permanece abierta ($clockOutAt = \text{null}$) o una pausa está en curso ($breakOutAt = \text{null}$), no se calcula duración cerrada ni se proyectan horas estimadas; su duración registrada se presenta en UI y Excel como `"En curso"`.

---

### 4.2 Preservación de `RN-023` en el Motor de Planificación

Para evitar alteraciones no consensuadas del motor determinista de TurnoShift:

1. **Cómputo Actual de `RN-023` (Intacto):**
   - El motor `ScheduleValidationEngine` continúa evaluando el umbral de advertencia semanal (`weeklyWarningMinutes`) calculando los minutos planificados según la suma de los intervalos completos de los turnos asignados:
     $$\text{plannedMinutes}(E) = \sum_{T \in \text{turnos}(E)} \text{Duration}(T.startsAt, T.endsAt)$$
   - Esto preserva de manera 100% idéntica la huella de validación SHA-256 (`ValidationFingerprintCalculator`) y los reconocimientos de advertencias (`planning_warning_acknowledgements`, `DEC-04`) para todas las organizaciones existentes.
2. **Desglose Analítico en Resúmenes Semanales:**
   - La estructura `EmployeeWeeklySummary` se amplía con campos analíticos no bloqueantes:
     - `grossPlannedMinutes`: Minutos brutos de turnos asignados.
     - `nonComputableBreakMinutes`: Minutos de pausas planificadas no computables.
     - `netPlannedMinutes`: `grossPlannedMinutes - nonComputableBreakMinutes`.
   - La eventual deducción de pausas en la regla `RN-023` queda diferida hasta que se incorpore formalmente un parámetro explícito en la política operativa (`planning_policy_versions.deduct_breaks_from_weekly_limit`).

---

## 5. Cobertura Operativa y Dotación de Puestos

### 5.1 Desacoplamiento entre Cómputo y Disponibilidad

En `schedule_staffing_requirements` (`V34`), TurnoShift evalúa que en cada franja horaria exista una dotación mínima de personas en un puesto.

Durante una pausa planificada:

| Categoría Operativa | `is_computable` (Horas) | `reduces_coverage` (Dotación) | Comportamiento en Motor |
| :--- | :---: | :---: | :--- |
| **Descanso Principal / Almuerzo** | `false` (no computable) | `true` (ausente del puesto) | No cuenta horas y resta presencia en cobertura. |
| **Descanso Remunerado** | `true` (computable) | `true` (ausente del puesto) | Mantiene horas completas, pero **resta presencia** en cobertura. |
| **Pausa Operativa Breve / Retén** | `true` (computable) | `false` (disponible en puesto) | Mantiene horas y **mantiene presencia** para la dotación mínima. |
| **Pausa Técnica no computable** | `false` (no computable) | `false` (disponible en puesto) | No cuenta horas, pero **mantiene presencia** para la dotación. |

Ambas dimensiones son algebraicamente independientes. El sistema jamás deduce disponibilidad únicamente de si la pausa es computable.

### 5.2 Integración en `IntervalCoverageCalculator`

1. Si el turno del colaborador no contiene pausas con `reduces_coverage = true`, su presencia en el puesto cubre el intervalo $[startsAt, endsAt)$.
2. Si el turno contiene pausas con `reduces_coverage = true` ($B_1, B_2, \dots, B_m$), el turno se fragmenta en subintervalos de presencia efectiva disjuntos:
   $$[startsAt, B_1.breakStart), \quad [B_1.breakEnd, B_2.breakStart), \quad \dots, \quad [B_m.breakEnd, endsAt)$$
3. Cada subintervalo se procesa en el árbol de puntos críticos (`criticalPoints`). Si la dotación baja del requerimiento durante $[B_k.breakStart, B_k.breakEnd)$, el calculador emite inmediatamente `CoverageStatus.DEFICIT`.

---

## 6. Reglas Existentes e Integración con `RN-031`

### 6.1 Preservación del Descanso Mínimo entre Turnos (`RN-018`)
- El descanso mínimo reglamentario (`policy.minimumRestBetweenShifts()`, ej. 11 o 12 horas) aplica estrictamente entre turnos distintos consecutivos.
- Las pausas intrajornada son incidentes internos del turno y jamás sustituyen ni reinician el cómputo de descanso interjornada.

### 6.2 Certificaciones por Puesto (Bloque 2 / Doc 38)
- El colaborador asignado a un puesto regulado debe contar con acreditación legal válida durante **todo el intervalo del turno** $[startsAt, endsAt)$, independientemente de sus pausas.

### 6.3 Integración con `RN-031` (Turnos Publicados ya Iniciados)

> [!CAUTION]
> **Protección Estricta contra Modificación Retroactiva de Pausas (`RN-031`):**  
> En `ScheduleValidationEngine.isStartedImmutableBaseShift`, un turno de borrador vinculado a un turno base de una publicación previa que ya comenzó ($startsAt \le now$) se considera idéntico si y solo si:
> 1. `employeeId`, `positionId`, `startsAt` y `endsAt` permanecen estrictamente idénticos.
> 2. **La colección de pausas planificadas es estrictamente idéntica** en cantidad, tipos (`break_type`), subintervalos $[breakStart, breakEnd)$, computabilidad y efecto en cobertura.
> 
> Si un supervisor intenta añadir, eliminar o modificar las pausas de un turno ya iniciado mediante una nueva revisión de borrador, el motor lo rechaza como error bloqueante `BlockingErrorCode.PAST_SHIFT_MODIFICATION`. Se impide eludir la inmutabilidad de turnos en curso mediante la alteración de sus pausas internas.

---

## 7. Cierre de Jornada y Correcciones Auditadas

### 7.1 Protocolo Compuesto "Finalizar pausa y marcar salida ahora"

**Escenario:** El colaborador pulsa *"Registrar Salida"*, pero su última pausa continúa en estado abierto (`break_out_at IS NULL`).

1. **Comportamiento por Defecto:**  
   Petición ordinaria `POST /api/v1/attendance/clock-out` rechazada con `HTTP 409 CONFLICT`, código `OPEN_BREAK_EXISTS`:
   ```json
   {
     "type": "/problems/open-break-exists",
     "title": "Pausa en curso no finalizada",
     "status": 409,
     "detail": "No se puede registrar la salida mientras exista una pausa abierta. Finalice la pausa o confirme el cierre simultáneo.",
     "code": "OPEN_BREAK_EXISTS"
   }
   ```
2. **Acción Compuesta Explícita e Idempotente:**  
   El colaborador puede confirmar en el modal de la UI *"Finalizar pausa y marcar salida ahora"*, que invoca `POST /api/v1/attendance/clock-out` con el siguiente cuerpo tipado:
   ```json
   {
     "attendanceRecordId": "b1a2c3d4-1111-2222-3333-444455556666",
     "closeOpenBreak": true,
     "attendanceBreakId": "e5f6a7b8-9999-8888-7777-666655554444",
     "expectedRecordLockVersion": 2,
     "expectedBreakLockVersion": 0
   }
   ```
3. **Garantías de Transacción Conjunta y Anti-Carrera:**  
   - La operación se ejecuta en una **única transacción atómica** bajo bloqueo pesimista `SELECT ... WITH (UPDLOCK, ROWLOCK)` sobre la jornada y la pausa.
   - Valida que `attendanceBreakId` pertenezca efectivamente a `attendanceRecordId`, se encuentre abierta (`break_out_at IS NULL`, `is_cancelled = 0`) y coincida con `expectedBreakLockVersion`.
   - Valida que `attendanceRecordId` se encuentre abierta (`clock_out_at IS NULL`) y coincida con `expectedRecordLockVersion`.
   - **Prevención de peticiones tardías:** Si la petición llega demorada tras haber cerrado la pausa manualmente o en otra sesión, la versión no coincidirá (`HTTP 409 CONCURRENT_MODIFICATION`) o la pausa ya no estará abierta, impidiendo actuar accidentalmente sobre una pausa o jornada posterior.
   - Sella atómicamente $break\_out\_at = clock\_out\_at = now$ al instante exacto del servidor.

---

### 7.2 Detalle de la Corrección Auditada de Pausas

Se admiten tres operaciones formales de corrección sobre pausas de asistencia:

```mermaid
flowchart TD
    Corr["Solicitud de Corrección de Pausa"] --> Omitida["1. Pausa Omitida (PAUSA_AGREGAR)\nInserta nueva pausa con is_corrected=1"]
    Corr --> Modif["2. Modificación (PAUSA_INICIO / PAUSA_FIN)\nActualiza instantes preservando originales"]
    Corr --> Anular["3. Anulación de Error (PAUSA_ANULAR)\nis_cancelled=1, preserva evidencia física"]

    Omitida --> Check["Validación de Límites y No Solapamiento:\nclockInAt <= breakIn < breakOut <= clockOutAt\nSin solapamiento con otras pausas activas"]
    Modif --> Check
    Anular --> Historial["Historial Inmutable de Auditoría\n(attendance_record_corrections)"]
    Check --> Historial
```

1. **Creación de Pausa Omitida (`PAUSA_AGREGAR`):**
   - El colaborador olvidó marcar su descanso. Se propone una pausa con `break_type`, `proposed_datetime` (inicio) y `proposed_break_end` (fin).
   - **Límites estrictos:** Debe estar contenida en la jornada cerrada:
     $$clockInAt \le proposedBreakIn < proposedBreakOut \le clockOutAt$$
   - **No solapamiento:** No puede intersectar con ninguna otra pausa activa (`is_cancelled = 0`) de la misma jornada.
   - **Persistencia:** Crea una fila en `attendance_record_breaks` con `is_corrected = 1`, `original_break_in_at = NULL` y registra auditoría.
2. **Modificación de Pausa Existente (`PAUSA_INICIO`, `PAUSA_FIN`):**
   - Corrige las horas de una pausa registrada.
   - Debe mantenerse dentro de $[clockInAt, clockOutAt]$ y respetar el orden cronológico $breakInAt < breakOutAt$.
   - Preserva `original_break_in_at` y `original_break_out_at` tras la primera corrección sin sobreescritura posterior.
3. **Anulación de Pausa Registrada por Error (`PAUSA_ANULAR`):**
   - El colaborador pulsó el botón por error físico (ej. doble pulsación accidental).
   - **Prohibición de borrado físico:** La fila no se elimina (`DELETE` prohibido). Se establece `is_cancelled = 1`, `cancelled_at = now`, `cancelled_by_user_id` y motivo formal obligatorio ($\ge 3$ caracteres).
   - La evidencia original permanece accesible para auditorías laborales.
4. **Efecto en los Reportes:**
   - Las pausas anuladas se excluyen automáticamente del sumatorio de descansos, restituyendo el tiempo neto como labor efectiva.
   - Pausas agregadas o modificadas actualizan inmediatamente los acumuladores netos en pantalla y en Excel.

---

### 7.3 Validación de Límites al Corregir Entrada o Salida de Jornada

Si se corrige `clock_in_at` o `clock_out_at` de una jornada:
- El backend comprueba todas las pausas no anuladas de la jornada:
  $$newClockInAt \le B.breakInAt \quad \land \quad B.breakOutAt \le newClockOutAt$$
- Si la nueva hora de entrada fuera posterior a cualquier pausa o la nueva salida anterior a cualquier fin de pausa, se rechaza la corrección con `HTTP 422 BREAK_OUTSIDE_ATTENDANCE_BOUNDS`. El supervisor debe regularizar primero las pausas antes de acotar la jornada.

---

## 8. Reportes de Horas y Exportaciones Excel

### 8.1 Cálculo en Rangos que Recortan Jornadas

Para un rango de reporte $[W_{start}, W_{end})$ en zona horaria organizacional:

1. **Intersección Bruta de Jornada:**
   $$I_{bruta} = [\max(clockInAt, W_{start}), \, \min(clockOutAt, W_{end}))$$
   $$\Delta_{bruta\_en\_rango} = \text{Duration}(I_{bruta})$$
2. **Intersección de Pausas No Computables en el Rango:**
   Para cada pausa activa no computable $B$:
   $$I_{pausa} = [\max(B.breakInAt, W_{start}), \, \min(B.breakOutAt, W_{end}))$$
   Si $I_{pausa}$ es un intervalo válido ($inicio < fin$):
   $$\Delta_{pausa\_en\_rango} = \text{Duration}(I_{pausa})$$
3. **Tiempo Neto Registrado en el Rango:**
   $$\Delta_{neta\_en\_rango} = \Delta_{bruta\_en\_rango} - \sum \Delta_{pausa\_en\_rango}$$
4. **Cruces de Medianoche y Horario de Verano (DST):**
   El cómputo opera sobre tiempo físico UTC (`Duration`). Las fechas locales de visualización se formatean en la zona horaria institucional sin desajustes por cambios estacionales de reloj.

### 8.2 Paridad Pantalla vs. Excel (.xlsx)

- **Hoja 1 (Resumen):** Código, Colaborador, Jornadas Cerradas, Jornadas Abiertas, Pausas No Computables, Pausas Computables, Tiempo Neto.
- **Hoja 2 (Detalle):** Código, Colaborador, Entrada, Salida, Estado, Pausas No Computables, Pausas Computables, Duración Neta en Rango, Corregida.
- Ambas vistas aplican idéntico formateo textual (`"Xh Ym"`) y protección contra inyección de fórmulas.

---

## 9. Permisos, Autorización RBAC y Multisede

| Acción / Recurso | COLABORADOR | SUPERVISOR | ADMINISTRADOR |
| :--- | :---: | :---: | :---: |
| **Registrar pausa propia** (`/break-in`, `/break-out`) | Permitido | Permitido | Permitido |
| **Consultar estado de asistencia propio** (`/my/status`) | Permitido | Permitido | Permitido |
| **Definir pausas en borrador** (`/schedules/week/drafts`) | Denegado (403) | Permitido (Sedes autorizadas) | Permitido (Global) |
| **Consultar pausas de personal en asistencia** | Solo propias | Solo de sus sedes autorizadas | Permitido (Global) |
| **Solicitar corrección de pausa propia** | Permitido | Permitido | Permitido |
| **Aplicar corrección sobre pausa de colaborador** | Denegado (403) | Permitido (Sedes autorizadas) | Permitido (Global) |
| **Configurar catálogo neutro de pausas** | Denegado (403) | Denegado (403) | Permitido (Global) |
| **Jornadas sin sede explícita (`site_id IS NULL`)** | Solo propias | **Denegado (Oculto)** | **Permitido (Exclusivo)** |

---

## 10. Plan de Implementación Incremental por Entregas y Tareas UI

```mermaid
flowchart TD
    E31["Entrega 3.1:\nCatálogo Neutro, Pausas en Borradores,\nIntegración RN-031 y Editor en Planner"] --> E32["Entrega 3.2:\nCobertura con Pausas, Plantillas\ny Visualización en 'Mi Horario'"]
    E32 --> E33["Entrega 3.3:\nRegistro Real de Asistencia,\nWidget de Fichaje y Salida Compuesta"]
    E33 --> E34["Entrega 3.4:\nCorrección Auditada de Pausas,\nInformes y Exportación Excel"]
```

---

### Entrega 3.1: Catálogo Neutro, Pausas en Borradores, Integración RN-031 y Editor en Planner

- **Propósito:** Permitir al supervisor planificar pausas internas dentro de turnos de borrador, asegurando el subintervalo estricto, la ausencia de solapamiento interno, la integridad de `RN-018`, la protección de turnos iniciados `RN-031` y la gestión del catálogo neutro de pausas.
- **Backend:**
  - Migración `V37__shift_breaks_planning_and_templates.sql` (`organization_break_types`, `draft_assignment_breaks`, `assignment_revision_breaks`, `planning_template_shift_breaks`).
  - Entidades de dominio: `OrganizationBreakType`, `DraftAssignmentBreak`, `DraftAssignment` con pausas asociadas.
  - Casos de uso: `AddDraftAssignmentUseCase`, `UpdateDraftAssignmentUseCase`, `PublishScheduleDraftUseCase`.
  - Motor de validación:
    - Validación de subintervalos de pausas y no solapamiento.
    - Integración estricta en `isStartedImmutableBaseShift` (`RN-031`): rechazo de modificación de pausas en turnos ya iniciados.
    - `RN-023`: preserva cálculo íntegro actual de `plannedMinutes` y expone métricas analíticas netas en `EmployeeWeeklySummary`.
- **Tareas de Interfaz (Frontend UI):**
  - Editor de pausas en el modal de asignación de turnos (`AssignmentModal.tsx` en `/app/planificacion`):
    - Selector desplegable de tipos de pausa neutros (`DESCANSO_PRINCIPAL`, `PAUSA_OPERATIVA`, etc.).
    - Selectores de hora de inicio y fin de pausa con pasos sugeridos de 5 minutos.
    - Checkbox explícito de computabilidad y disponibilidad en cobertura (`reduces_coverage`).
    - Capacidad de agregar múltiples pausas y eliminarlas antes de guardar.
  - Visualización de pausas en la tarjeta de turno dentro de la cuadrícula semanal del Planner (chips compactos de pausa).
- **Recorrido Utilizable al Finalizar la Entrega:**  
  El supervisor puede crear, editar y eliminar turnos con pausas internas en un borrador semanal, ver el desglose en el Planner, validar que no existan inconsistencias temporales y publicar oficialmente el horario con pausas inmutables.
- **Integración Pendiente para Próximas Entregas:**  
  Visualización de pausas en el portal del colaborador (*Mi Horario*), impacto en mallas de dotación y fichaje real en asistencia.

---

### Entrega 3.2: Cobertura con Pausas, Plantillas y Visualización en "Mi Horario"

- **Propósito:** Integrar el impacto de pausas con `reduces_coverage = true` en el cálculo determinista de dotación, incorporar pausas en plantillas semanales y visualizarlas en el portal del trabajador.
- **Backend:**
  - `IntervalCoverageCalculator`: partición de presencia en subintervalos continuos cuando `reduces_coverage = true`.
  - `CreatePlanningTemplateUseCase` y `ApplyPlanningTemplateUseCase`: persistencia y recreación de pausas relativas al turno.
  - `GetMyScheduleUseCase`: enriquecimiento del DTO de turnos publicados con sus pausas planificadas.
- **Tareas de Interfaz (Frontend UI):**
  - **Portal del Colaborador (`/app/mi-horario`):**
    - En `MySchedulePage.tsx`, la tarjeta de turno publicado muestra un acordeón expandible *"Pausas planificadas"*: detalle de horarios previstos y duración estimada de descanso.
  - **Modal de Cobertura de Dotación (`StaffingCoverageModal.tsx`):**
    - Reflejo visual inmediato de tramos en déficit originados por la salida a descanso de colaboradores.
  - **Plantillas Semanales:**
    - Modal de guardado y aplicación de plantillas (`SaveTemplateModal.tsx`) visualizando la cantidad de pausas incluidas en la plantilla.
- **Recorrido Utilizable al Finalizar la Entrega:**  
  El supervisor diseña horarios apoyado en dotación y plantillas con pausas; el colaborador consulta sus turnos publicados y conoce con antelación sus pausas previstas desde su teléfono o PC.
- **Integración Pendiente para Próximas Entregas:**  
  Fichaje físico de pausas reales en asistencia y reportes de horas de asistencia.

---

### Entrega 3.3: Registro Real de Asistencia, Widget de Fichaje y Salida Compuesta

- **Propósito:** Dotar al colaborador de la capacidad de iniciar y finalizar pausas reales dentro de su jornada física abierta, garantizando horas exactas de servidor (sin redondeos), idempotencia, unicidad de pausa abierta y protocolo atómico de salida coordinada.
- **Backend:**
  - Migración `V38__attendance_record_breaks.sql`.
  - Dominio: `AttendanceRecordBreak`, agregación en `AttendanceRecord`.
  - Endpoints: `POST /api/v1/attendance/break-in`, `POST /api/v1/attendance/break-out`, `/api/v1/attendance/my/status`.
  - Endpoint compuesto: `POST /api/v1/attendance/clock-out` admitiendo `closeOpenBreak`, `attendanceBreakId`, `expectedRecordLockVersion` y `expectedBreakLockVersion` en transacción atómica única.
  - Idempotencia: `AttendanceIdempotentCommand` para inicio, fin y salida compuesta.
- **Tareas de Interfaz (Frontend UI):**
  - **Widget de Fichaje de Asistencia (`/app/asistencia` y `/app/mi-horario`):**
    - Botón destacado *"Iniciar Pausa"* (visible únicamente con jornada abierta y sin pausa activa).
    - Selector modal de categoría neutra de pausa.
    - Indicador de estado destacado con distintivo ámbar pulsante `"EN PAUSA"` y contador de tiempo transcurrido desde `break_in_at`.
    - Botón *"Finalizar Pausa"* sellando el fin inmediato.
  - **Modal de Confirmación de Salida con Pausa Abierta:**
    - Ante intento de salida con pausa abierta, diálogo modal con dos acciones: *"Finalizar Pausa Primero"* o *"Finalizar Pausa y Marcar Salida Ahora"*, enviando los IDs de jornada y pausa exactos.
- **Recorrido Utilizable al Finalizar la Entrega:**  
  El colaborador ficha su entrada, sus pausas reales exactas y su salida sin bloqueos ni inconsistencias. Si olvida cerrar la pausa, puede confirmar el cierre simultáneo en un solo clic.
- **Integración Pendiente para Próximas Entregas:**  
  Corrección formal de pausas omitidas/erróneas e informes de horas consolidados con Excel.

---

### Entrega 3.4: Corrección Auditada de Pausas, Informes y Exportación Excel

- **Propósito:** Permitir la corrección formal de pausas (agregar omitida, modificar, anular sin borrar evidencia) bajo auditoría inmutable, y emitir el reporte de horas y archivo Excel con desglose de tiempo bruto, pausas y tiempo neto.
- **Backend:**
  - Migración `V39__attendance_breaks_corrections_support.sql` (extiende `attendance_correction_requests` y `attendance_record_corrections`).
  - `ApplyAttendanceCorrectionUseCase`: soporte para `PAUSA_AGREGAR`, `PAUSA_INICIO`, `PAUSA_FIN`, `PAUSA_ANULAR` y validación `BREAK_OUTSIDE_ATTENDANCE_BOUNDS`.
  - `GetAttendanceHoursReportUseCase` y `AttendanceExcelExporter` actualizados con desglose de pausas y tiempo neto.
- **Tareas de Interfaz (Frontend UI):**
  - **Modal de Solicitud de Corrección de Asistencia (`AttendanceCorrectionModal.tsx`):**
    - Pestaña para solicitar corrección de pausa: agregar pausa omitida, ajustar horario o solicitar anulación de pausa accidental con motivo obligatorio.
  - **Bandeja de Aprobación de Correcciones (`AttendanceCorrectionsPage.tsx`):**
    - Revisión de solicitudes de pausa por supervisor con validación visual de límites y aprobación transaccional.
  - **Pantalla e Informes de Horas de Asistencia (`/app/asistencia/reportes`):**
    - Tabla con columnas: Bruto, Pausas Computables, Pausas No Computables y Tiempo Neto.
    - Botón de exportación Excel descargando archivo `.xlsx` estructurado en dos hojas.
- **Recorrido Utilizable al Finalizar la Entrega:**  
  Ciclo de vida 100% operativo y cerrado: planificación, ejecución física, regularización auditada y liquidación informativa de horas con paridad absoluta entre web y hoja de cálculo.
- **Integración Pendiente:**  
  Ninguna en el alcance del Bloque 3. Módulo finalizado para preproducción.

---

## 11. Decisiones Pendientes y Recomendaciones Concretas

### Decisión 1: Protocolo ante Intento de Salida con Pausa Abierta
- **Recomendación Concreta:** Rechazo por defecto con código `HTTP 409 OPEN_BREAK_EXISTS`, habilitando en el diálogo de UI la acción compuesta *"Finalizar pausa y marcar salida ahora"*. Esta acción exige enviar `attendanceRecordId`, `attendanceBreakId` y sus respectivos `expectedLockVersion`, ejecutando el cierre simultáneo en una sola transacción atómica al instante `now` oficial del servidor. Se rechaza cualquier inferencia de horas ficticias.

### Decisión 2: Clasificación de Pausas Reales y Determinación de Computabilidad
- **Recomendación Concreta:** El colaborador selecciona únicamente una categoría operativa neutra (`DESCANSO_PRINCIPAL`, `PAUSA_OPERATIVA`, etc.). El backend determina la computabilidad a partir de la configuración autorizada de la organización (`organization_break_types`). El valor resuelto se guarda como un snapshot inmutable en el registro de pausa para que modificaciones futuras de configuración no alteren el histórico.

### Decisión 3: Granularidad Temporal en Planificación y Fichaje
- **Recomendación Concreta:** En planificación, los selectores sugieren pasos de 5 minutos para comodidad operativa. En el fichaje real, se conservan los instantes exactos generados en UTC por el servidor sin redondeos ni duración mínima obligatoria (se permite cualquier duración física $breakOutAt \ge breakInAt$).

### Decisión 4: Evolución de la Regla `RN-023`
- **Recomendación Concreta:** Mantener intacto el criterio actual de `RN-023` sobre el tiempo completo del turno para no alterar silenciosamente la huella SHA-256 ni las políticas activas de las organizaciones existentes. Las métricas de tiempo neto planificado se exponen en resúmenes semanales como datos analíticos, posponiendo su inclusión en el umbral semanal a una futura versión configurable de la política operativa.
