# 42 - Diseño Técnico y Plan de Implementación: Bloque 6 - Patrones y Ciclos Rotativos Configurables

**Fecha:** 13 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Entrega 6.1 Aprobada)  
**Referencia:** Complementa y detalla la Sección 3.2 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md), integrándose con la gobernanza multisede ([Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md)), el subsistema de certificaciones obligatorias ([Documento 38](38%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%202%20Certificaciones%20y%20Acreditaciones.md)), la gestión de pausas relativas ([Documento 39](39%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%203%20Pausas%20y%20Descansos%20Intrajornada.md)), el balance de vacaciones y ausencias ([Documento 40](40%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%204%20Vacaciones%20con%20Saldos.md)), la cesión unilateral ([Documento 41](41%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%205%20Cesion%20Unilateral%20y%20Bolsa%20de%20Cobertura.md)), el candado operativo de planificación (`PlanningOperationalLockPort`) y el motor determinista de validación (`ScheduleValidationEngine`).  
**Siguiente Migración Flyway:** `V42__rotation_patterns_and_subscriptions.sql` *(la mención a V40 en el Documento 36 quedó desactualizada al haberse implementado Vacaciones en V40 y Cesión Unilateral en V41)*.

---

## 1. Visión General, Invariantes y Principios de Diseño

En organizaciones que operan con cuadrantes continuos o rotativos (retail, logística, sanidad, restauración, seguridad), la asignación semana a semana de turnos idénticos resulta ineficiente y propensa a errores manuales.

El **Bloque 6 (Patrones y Ciclos Rotativos Configurables)** introduce un mecanismo determinista para parametrizar secuencias de trabajo y descanso de longitud configurable $N$ días (ej. 5x2, 6x1, 4x3, rotativos de 3 turnos, 14, 21 o 28 días) y proyectarlas automáticamente hacia los borradores de semanas futuras, respetando de forma incondicional el descanso mínimo interjornada, las vacaciones, las indisponibilidades y las certificaciones vigentes.

```mermaid
flowchart TD
    subgraph P1["1. Catálogo Cíclico Abstracto"]
        M1["Patrón de N días con días WORK y REST<br/>Soporte de turnos nocturnos y pausas relativas"]
    end
    subgraph P2["2. Asignación con Anclaje y Desfase"]
        M2["Suscripción por colaborador y sede<br/>Escalonamiento determinista de dotación"]
    end
    subgraph P3["3. Proyección No Destructiva (MVP)"]
        M3["PRESERVE_EXISTING: preserva turnos manuales<br/>Puebla borradores editables, jamás publicaciones"]
    end
    subgraph P4["4. Previsualización y Re-cálculo Seguro"]
        M4["Huella de validación + lock_version en 6.3<br/>Re-cálculo atómico bajo candado de planificación"]
    end
    subgraph P5["5. Reutilización Exhaustiva de Reglas"]
        M5["ScheduleValidationEngine valida indisponibilidades,<br/>vacaciones (V40), certificaciones (V36) y descansos"]
    end

    P1 --- P2 --- P3 --- P4 --- P5
```

### 1.1 Invariantes Críticas No Negociables del Bloque 6

1. **Invariante de Publicación Inmutable:**  
   La proyección de rotaciones **jamás muta directamente publicaciones oficiales vigentes (`schedule_publications`)**. Toda proyección se materializa exclusivamente en un borrador de trabajo editable (`schedule_drafts`, `draft_assignments`, `draft_assignment_breaks`). La conversión a cuadrante oficial exige la aprobación formal del supervisor y el flujo estándar de publicación.
2. **Invariante de Conservación No Destructiva (`PRESERVE_EXISTING` en MVP):**  
   Para la versión MVP, la proyección aplica exclusivamente la estrategia no destructiva: si en el borrador el colaborador ya cuenta con una asignación (manual, copiada o previa) en un día civil de la semana proyectada, **la asignación existente se conserva intacta con sus pausas y horarios**. El ciclo solo genera turnos en las celdas desiertas. Los modos de reemplazo o reseteo (`OVERWRITE_ROTATION_ONLY`, `OVERWRITE_ALL`) quedan expresamente fuera de esta entrega y se contemplan como extensiones futuras.
3. **Invariante de Respeto a Turnos Iniciados (`RN-031`):**  
   Si el borrador corresponde a una revisión de un horario publicado (`basePublicationId != null`), ningún turno que ya haya comenzado en el mundo real en la fecha/hora actual (`now`) puede ser alterado o eliminado por la proyección.
4. **Invariante de Verificación en Dos Fases con Huella y Candado en 6.3:**  
   Al previsualizar la proyección hacia una semana futura, el backend calcula la propuesta y emite una huella de previsualización (`previewFingerprintHex`) junto con la versión del borrador (`expectedDraftLockVersion`). Al solicitar la aplicación, el caso de uso adquiere el candado operativo exclusivo (`PlanningOperationalLockPort.acquirePlanningLock(organizationId)`), vuelve a calcular la propuesta contra el estado operativo en caliente, y si detecta cambios o divergencias en el borrador, aborta la transacción con error 409 Conflict (`DraftOutdatedException`).
5. **Invariante de Aislamiento Multitenant con Claves Compuestas:**  
   Toda relación en base de datos utiliza claves foráneas compuestas obligatorias `(organization_id, ...)`. Ningún colaborador, puesto, sede o patrón puede relacionarse entre organizaciones distintas.
6. **Invariante de Gobernanza de Sede:**  
   Un patrón de rotación asociado a una sede específica (`site_id IS NOT NULL`) **solo puede ser suscrito para colaboradores en esa misma sede**. Los patrones corporativos globales (`site_id IS NULL`) pueden suscribirse en cualquier sede de la organización.

---

## 2. Catálogo de Ciclos, Horarios Nocturnos, Pausas y Asignación

### 2.1 Catálogo de Patrones (`rotation_patterns`, `rotation_pattern_days`, `rotation_pattern_day_breaks`)

- **Longitud del Ciclo ($N$ días):** Configurable en `cycle_length_days` ($N \in [1, 365]$).
- **Días del Patrón (`day_index` de $0$ a $N - 1$):**
  - `WORK` (`is_work_day = 1`): Requiere `start_time`, `end_time`, `duration_minutes > 0`, `end_day_offset \in {0, 1}` y puesto opcional.
  - `REST` (`is_work_day = 0`): Descanso programado; horas y duraciones son nulas, `end_day_offset = 0`.
- **Turnos Nocturnos con Cruce de Medianoche:**
  - Se modelan con `end_day_offset = 1` y `end_time < start_time` (ej. 22:00 a 06:00).
  - La duración en minutos se estandariza como:
    $$\text{durationMinutes} = (\text{end\_day\_offset} \times 1440) + \text{toMinutes}(\text{end\_time}) - \text{toMinutes}(\text{start\_time})$$
- **Pausas Intrajornada Previstas (`rotation_pattern_day_breaks`):**
  - Cada pausa define `break_type`, `start_offset_minutes` ($\ge 0$), `duration_minutes` ($> 0$), `is_computable` y `reduces_coverage`.

---

### 2.2 Suscripción con Fecha de Anclaje y Desfase (`employee_rotation_subscriptions`)

- **Fecha de Anclaje (`anchor_date`):** Fecha civil de inicio de referencia en la zona horaria del local (`orgZone`).
- **Desfase de Fase (`phase_offset_days`):** Desplazamiento entero $\ge 0$ que escalona a los colaboradores en el mismo patrón.
- **Vigencia:** `valid_from` obligatoria y `valid_until` opcional (nullable para vigencia indefinida).

#### Función Matemática de Proyección
Para cualquier fecha civil $D$ (`LocalDate`), el índice en el ciclo se calcula mediante aritmética modular euclidiana:

$$\Delta = \text{ChronoUnit.DAYS.between}(\text{anchor\_date}, D)$$

$$\text{effective\_offset} = (\Delta + \text{phase\_offset\_days}) \pmod N$$

$$\text{day\_index} = (\text{effective\_offset} + N) \pmod N$$

#### Ejemplo Numérico 5x2 con Desfases
Patrón semanal ($N=7$ días, anclaje `2026-11-02`):
- Días 0 al 4: `WORK` (08:00 a 16:30, 480 min netos con 30 min de pausa).
- Días 5 y 6: `REST` (Descanso OFF).

| Colaborador | Desfase | Lun 02 | Mar 03 | Mié 04 | Jue 05 | Vie 06 | Sáb 07 | Dom 08 | Comportamiento Operativo |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **Colaborador A** | **0** | **WORK** | **WORK** | **WORK** | **WORK** | **WORK** | REST | REST | Trabaja L-V; libra fin de semana. |
| **Colaborador B** | **2** | **WORK** | **WORK** | **WORK** | REST | REST | **WORK** | **WORK** | Trabaja L-X y S-D; libra J-V. |
| **Colaborador C** | **5** | REST | REST | **WORK** | **WORK** | **WORK** | **WORK** | **WORK** | Libra L-M; trabaja X-D. |

Al proyectar sobre una semana futura (ej. `2026-11-23`, donde $\Delta = 21$ días con $21 \pmod 7 = 0$), el ciclo se reproduce de forma determinista y predecible.

---

### 2.3 Invariantes Multi-Fila y Validación en Dominio (Entrega 6.2)

La base de datos (V42) asegura la integridad estructural y multitenant. Las siguientes invariantes complejas entre múltiples filas se validarán rigurosamente en la capa de dominio (`RotationPatternValidator` y entidades de dominio) en la Entrega 6.2:

1. **Días Consecutivos y Completitud del Ciclo:**  
   Un patrón de longitud $N$ debe contener exactamente $N$ filas de días, con `day_index` consecutivos desde $0$ hasta $N - 1$, sin lagunas, huecos ni duplicados.
2. **Rango del Desfase de Fase:**  
   La suscripción debe cumplir estrictamente:
   $$0 \le \text{phase\_offset\_days} < \text{pattern.cycle\_length\_days}$$
3. **Confinamiento Estricto de Pausas:**  
   Para todo día laborable, cada pausa debe satisfacer:
   $$\text{start\_offset\_minutes} + \text{duration\_minutes} \le \text{day.duration\_minutes}$$
4. **Ausencia de Solapamientos entre Pausas del Mismo Día:**  
   Dos pausas del mismo día no pueden superponerse en sus minutos relativos.
5. **No Superposición de Suscripciones Activas:**  
   Un colaborador no puede tener dos suscripciones de rotación activas simultáneas con rangos de vigencia `[valid_from, valid_until]` solapados en la misma organización.
6. **Coherencia de Sede en Suscripciones:**  
   Si `pattern.site_id` no es nulo, la suscripción del colaborador debe pertenecer obligatoriamente a esa misma sede (`subscription.site_id == pattern.site_id`).
7. **Autorización del Colaborador en Sede:**  
   El colaborador debe contar con autorización activa para prestar servicios en la sede de la suscripción (`employee_site_authorizations`, Bloque 1).

---

## 3. Modelo de Datos y Esquema Relacional (Flyway V42)

### 3.1 Script DDL SQL Server (`V42__rotation_patterns_and_subscriptions.sql`)

```sql
-- =============================================================================
-- V42: rotation_patterns_and_subscriptions (Bloque 6 - Entrega 6.1)
-- =============================================================================
-- Catálogo de ciclos y patrones rotativos, días de trabajo/descanso,
-- pausas intrajornada previstas y suscripciones por colaborador y sede.
-- Conforme a la Sección 3.2 del Documento 36 y Documento 42.
--
-- Tablas y ampliaciones:
--   1. rotation_patterns (Catálogo de patrones de longitud N días).
--   2. rotation_pattern_days (Días WORK/REST y horarios diurnos/nocturnos).
--   3. rotation_pattern_day_breaks (Pausas intrajornada relativas del patrón).
--   4. employee_rotation_subscriptions (Anclaje, desfase y vigencia por empleado).
--   5. draft_assignments (Ampliación con columna 'origin' para trazabilidad).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. rotation_patterns (Catálogo de Patrones Cíclicos)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_patterns (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NULL,
    name                        NVARCHAR(100)       NOT NULL,
    description                 NVARCHAR(500)       NULL,
    cycle_length_days           INT                 NOT NULL,
    is_active                   BIT                 NOT NULL    CONSTRAINT df_rot_patterns_active DEFAULT 1,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rot_patterns_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rot_patterns_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_patterns
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_patterns_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_rotation_patterns_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_patterns_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_patterns_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rotation_patterns_cycle_length
        CHECK (cycle_length_days >= 1 AND cycle_length_days <= 365),

    CONSTRAINT chk_rotation_patterns_name_not_blank
        CHECK (LEN(TRIM(name)) > 0)
);

CREATE INDEX ix_rotation_patterns_org_site
    ON rotation_patterns (organization_id, site_id);

CREATE INDEX ix_rotation_patterns_org_active
    ON rotation_patterns (organization_id, is_active);

-- -----------------------------------------------------------------------------
-- 2. rotation_pattern_days (Días de la Secuencia)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_pattern_days (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    pattern_id                  UNIQUEIDENTIFIER    NOT NULL,
    day_index                   INT                 NOT NULL,
    is_work_day                 BIT                 NOT NULL,
    start_time                  TIME(0)             NULL,
    end_day_offset              INT                 NOT NULL    CONSTRAINT df_rpd_end_day_offset DEFAULT 0,
    end_time                    TIME(0)             NULL,
    duration_minutes            INT                 NOT NULL    CONSTRAINT df_rpd_duration_minutes DEFAULT 0,
    position_id                 UNIQUEIDENTIFIER    NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rpd_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_pattern_days
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_pattern_days_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT uq_rotation_pattern_days_pattern_day
        UNIQUE (organization_id, pattern_id, day_index),

    CONSTRAINT fk_rotation_pattern_days_pattern
        FOREIGN KEY (organization_id, pattern_id)
        REFERENCES rotation_patterns (organization_id, id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT fk_rotation_pattern_days_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rpd_day_index
        CHECK (day_index >= 0),

    CONSTRAINT chk_rpd_end_day_offset
        CHECK (end_day_offset IN (0, 1)),

    CONSTRAINT chk_rpd_work_day_coherence
        CHECK (
            (is_work_day = 1 AND start_time IS NOT NULL AND end_time IS NOT NULL AND duration_minutes > 0)
            OR (is_work_day = 0 AND start_time IS NULL AND end_time IS NULL AND duration_minutes = 0 AND end_day_offset = 0 AND position_id IS NULL)
        )
);

CREATE INDEX ix_rotation_pattern_days_pattern
    ON rotation_pattern_days (organization_id, pattern_id, day_index);

-- -----------------------------------------------------------------------------
-- 3. rotation_pattern_day_breaks (Pausas Intrajornada del Patrón)
-- -----------------------------------------------------------------------------
CREATE TABLE rotation_pattern_day_breaks (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    pattern_day_id              UNIQUEIDENTIFIER    NOT NULL,
    break_type                  VARCHAR(32)         NOT NULL    CONSTRAINT df_rpdb_break_type DEFAULT 'DESCANSO_PRINCIPAL',
    start_offset_minutes        INT                 NOT NULL,
    duration_minutes            INT                 NOT NULL,
    is_computable               BIT                 NOT NULL    CONSTRAINT df_rpdb_is_computable DEFAULT 0,
    reduces_coverage            BIT                 NOT NULL    CONSTRAINT df_rpdb_reduces_coverage DEFAULT 1,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_rpdb_created_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_rotation_pattern_day_breaks
        PRIMARY KEY (id),

    CONSTRAINT uq_rotation_pattern_day_breaks_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_rpdb_pattern_day
        FOREIGN KEY (organization_id, pattern_day_id)
        REFERENCES rotation_pattern_days (organization_id, id)
        ON DELETE CASCADE
        ON UPDATE NO ACTION,

    CONSTRAINT chk_rpdb_start_offset
        CHECK (start_offset_minutes >= 0),

    CONSTRAINT chk_rpdb_duration
        CHECK (duration_minutes > 0)
);

CREATE INDEX ix_rotation_pattern_day_breaks_day
    ON rotation_pattern_day_breaks (organization_id, pattern_day_id);

-- -----------------------------------------------------------------------------
-- 4. employee_rotation_subscriptions (Suscripción por Colaborador y Sede)
-- -----------------------------------------------------------------------------
CREATE TABLE employee_rotation_subscriptions (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    pattern_id                  UNIQUEIDENTIFIER    NOT NULL,
    anchor_date                 DATE                NOT NULL,
    phase_offset_days           INT                 NOT NULL    CONSTRAINT df_ers_phase_offset DEFAULT 0,
    valid_from                  DATE                NOT NULL,
    valid_until                 DATE                NULL,
    custom_position_id          UNIQUEIDENTIFIER    NULL,
    is_active                   BIT                 NOT NULL    CONSTRAINT df_ers_is_active DEFAULT 1,
    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_ers_created_at DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    CONSTRAINT df_ers_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_employee_rotation_subscriptions
        PRIMARY KEY (id),

    CONSTRAINT uq_employee_rotation_subscriptions_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_emp_rot_sub_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_pattern
        FOREIGN KEY (organization_id, pattern_id)
        REFERENCES rotation_patterns (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_rot_sub_pos
        FOREIGN KEY (organization_id, custom_position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_emp_rot_sub_validity
        CHECK (valid_until IS NULL OR valid_until >= valid_from),

    CONSTRAINT chk_emp_rot_sub_phase_offset
        CHECK (phase_offset_days >= 0)
);

CREATE INDEX ix_emp_rot_sub_org_site_emp
    ON employee_rotation_subscriptions (organization_id, site_id, employee_id);

CREATE INDEX ix_emp_rot_sub_org_pattern
    ON employee_rotation_subscriptions (organization_id, pattern_id);

CREATE INDEX ix_emp_rot_sub_active_dates
    ON employee_rotation_subscriptions (organization_id, is_active, valid_from, valid_until);

-- -----------------------------------------------------------------------------
-- 5. draft_assignments (Ampliación con columna origin)
-- -----------------------------------------------------------------------------
ALTER TABLE draft_assignments
    ADD origin VARCHAR(20) NOT NULL
        CONSTRAINT df_draft_assignments_origin DEFAULT 'MANUAL'
        CONSTRAINT chk_draft_assignments_origin CHECK (origin IN ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED'));
GO
```

---

## 4. Plan de Implementación por Entregas

```mermaid
flowchart LR
    E61["Entrega 6.1 (Actual)<br/>Persistencia V42 + Claves Compuestas<br/>draft_assignments.origin + ITs"]
    E62["Entrega 6.2<br/>Dominio y Proyección Temporal<br/>Validaciones Multi-Fila y DST"]
    E63["Entrega 6.3<br/>Casos de Uso y API HTTP<br/>Candado + Huella + PRESERVE_EXISTING"]
    E64["Entrega 6.4<br/>Frontend y Experiencia de Usuario<br/>Catálogo + Previsualización en Planner"]

    E61 --> E62 --> E63 --> E64
```

### Entrega 6.1: Persistencia Relacional y Migración `V42` (Esta Entrega)
- Creación de la migración `V42__rotation_patterns_and_subscriptions.sql`.
- Inclusión de claves compuestas multitenant `(organization_id, ...)` para evitar referencias cruzadas.
- Ampliación retrocompatible de `draft_assignments` con columna `origin` (valores `'MANUAL'`, `'ROTATION'`, `'TEMPLATE'`, `'COPIED'`).
- Pruebas reales de integración Flyway en base de datos aislada (`RotationPersistenceSqlServerIT`).

### Entrega 6.2: Lógica de Dominio y Proyección Temporal
- Entidades inmutables: `RotationPattern`, `RotationPatternDay`, `RotationPatternDayBreak`, `EmployeeRotationSubscription`.
- Validación de invariantes multi-fila: completitud de días $0 \dots N-1$, confinamiento de pausas, rango de desfase, unicidad de vigencia de suscripción por colaborador y concordancia de sede.
- Servicio determinista `RotationCycleCalculator` y `RotationProjectionEngine` con mapeo DST exacto en `orgZone`.

### Entrega 6.3: Casos de Uso, Concurrencia y API HTTP
- Casos de uso de gestión del catálogo (`CreateRotationPatternUseCase`, `UpdateRotationPatternUseCase`) y suscripción (`SubscribeEmployeeRotationUseCase`).
- Endpoint `POST /api/schedules/rotations/preview` que retorna la matriz propuesta, resumen de horas, alertas y huella `previewFingerprintHex`.
- Endpoint `POST /api/schedules/rotations/apply` con cabecera `Idempotency-Key`, `expectedDraftLockVersion` y `previewFingerprintHex`.
- Re-cálculo bajo candado de planificación (`PlanningOperationalLockPort.acquirePlanningLock(organizationId)`) y aplicación con política `PRESERVE_EXISTING`.

### Entrega 6.4: Interfaz de Usuario (Frontend)
- Administración del catálogo en `/app/configuracion` (diseñador visual de patrones de $N$ días, alternador trabajo/descanso, turnos nocturnos y pausas).
- Suscripción de colaboradores en `/app/colaboradores`.
- Modal interactivo de proyección en `/app/planificacion` con previsualización en vivo de cuadrante y alertas preventivas antes de confirmar.
