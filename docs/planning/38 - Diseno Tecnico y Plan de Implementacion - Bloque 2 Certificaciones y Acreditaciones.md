# 38 - Diseño Técnico y Plan de Implementación: Bloque 2 — Certificaciones y Acreditaciones por Puesto

**Fecha:** 9 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Aprobado para Desarrollo)  
**Referencia:** Complementa y detalla el Bloque 2 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md) y se apoya en la arquitectura multisede del [Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md)  
**Propósito:** Especificar con rigor técnico y matemático la arquitectura relacional, la lógica de dominio, la conversión temporal en zona horaria organizacional, el control de acceso RBAC con privacidad multisede, la integración determinista con el motor de validación, la protección de compromisos oficiales publicados y el plan incremental de entregas para el módulo de Certificaciones y Acreditaciones de TurnoShift.

---

## 1. Visión General y Principios de Diseño

En operaciones de retail, restauración, sanidad, seguridad, manufactura y logística, ciertos puestos de trabajo exigen por mandato legal, normativo o de calidad interna que el colaborador cuente con **habilitaciones formales vigentes** (ej. Carné de Manipulación de Alimentos, Certificación de Primeros Auxilios, Licencia de Operador de Montacargas, Prevención de Riesgos Específica).

La asignación de un trabajador no acreditado a un puesto regulado expone a la organización a severas sanciones administrativas, clausuras operativas o contingencias de seguridad laboral.

Para responder a esta necesidad sin comprometer la velocidad ni la estabilidad del sistema, el **Bloque 2** se rige por los siguientes principios fundamentales:

1. **Aislamiento Multi-Tenant Absoluto:**
   - Tanto el catálogo de certificaciones como los requisitos de puestos y las acreditaciones de los colaboradores están estrictamente particionados por `organization_id`.
   - Jamás existe contaminación de catálogos ni cruce de acreditaciones entre empresas clientes distintas.
2. **Determinismo Laboral Estricto y Rechazo de Relajaciones Silenciosas:**
   - La comprobación de acreditaciones es determinista y binaria: o el colaborador cumple todas las certificaciones obligatorias del puesto con vigencia ininterrumpida durante el turno, o la asignación es rechazada como error bloqueante.
   - Ninguna sugerencia, rotación o asignación asistida relaja silenciosamente un requisito obligatorio de certificación.
3. **Retrocompatibilidad Plena (Zero Disruption):**
   - Un puesto de trabajo que no tenga requisitos asociados (`COUNT == 0`) conserva su funcionamiento actual al 100%.
   - Los datos históricos y las organizaciones existentes no son poblados con requisitos ni acreditaciones ficticias.
4. **Semántica Temporal Continua y Cobertura Total del Turno:**
   - Una acreditación no se evalúa únicamente en la fecha de inicio del turno: **debe cubrir el turno completo de principio a fin**, desde su instante exacto de inicio ($startsAt$) hasta su instante exacto de finalización ($endsAt$), contemplando cruces de medianoche en turnos nocturnos.
   - Las fechas locales de calendario (`valid_from`, `valid_until`) son inclusivas y se transforman deterministamente a instantes UTC utilizando exclusivamente la zona horaria organizacional (`organizations.timezone_id`).
5. **Inmutabilidad y Protección de Compromisos Oficiales Publicados:**
   - Las publicaciones oficiales vigentes (`schedule_publications`) e históricas son instantáneas inmutables respaldadas por huella criptográfica SHA-256.
   - La revocación o acortamiento de una acreditación, la desactivación de una certificación o la adición de requisitos a un puesto **jamás mutila ni invalida silenciosamente publicaciones históricas o vigentes**.
   - Se establece una política explícita de impacto preventivo en mutaciones administrativas y bloqueo estricto en nuevas revisiones de borradores y operaciones activas (swaps y turnos abiertos).
6. **Privacidad Operativa y Control de Acceso RBAC Multisede:**
   - El rol `ADMINISTRADOR` gestiona globalmente catálogo, requisitos y acreditaciones.
   - El rol `SUPERVISOR` consulta únicamente las acreditaciones de colaboradores que presten servicio en sus sedes autorizadas (`supervisor_site_scopes`), sin posibilidad de auditar personal ajeno.
   - El rol `COLABORADOR` consulta de forma transparente sus propias acreditaciones.
   - Los mensajes de conflicto reportados al supervisor informan con claridad la deficiencia técnica sin revelar turnos, asignaciones ni datos confidenciales de sedes no autorizadas.
7. **Delimitación Funcional Estricta de la Primera Versión:**
   - Se excluyen intencionalmente archivos adjuntos (PDFs, imágenes de diplomas), información médica o de salud ocupacional, y conexiones con APIs gubernamentales o entidades certificadoras externas. La primera versión modela puramente la idoneidad temporal operativa.

---

## 2. Modelo de Datos y Esquema Relacional

```mermaid
erDiagram
    organizations ||--o{ certifications : "cataloga"
    organizations ||--o{ positions : "define"
    organizations ||--o{ employees : "emplea"
    organizations ||--o{ app_users : "gestiona"

    positions ||--o{ position_certification_requirements : "exige"
    certifications ||--o{ position_certification_requirements : "es requerida en"

    employees ||--o{ employee_certifications : "obtiene"
    certifications ||--o{ employee_certifications : "acredita"

    certifications {
        UUID id PK
        UUID organization_id FK
        VARCHAR code "UK per org"
        NVARCHAR name
        NVARCHAR description "Nullable"
        BIT is_active
        BIGINT lock_version
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }

    position_certification_requirements {
        UUID organization_id FK
        UUID position_id FK
        UUID certification_id FK
        DATETIMEOFFSET created_at
        UUID created_by_user_id FK
    }

    employee_certifications {
        UUID id PK
        UUID organization_id FK
        UUID employee_id FK
        UUID certification_id FK
        DATE valid_from
        DATE valid_until "Nullable (indefinida)"
        VARCHAR status "ACTIVE, REVOKED"
        DATETIMEOFFSET revoked_at "Nullable"
        UUID revoked_by_user_id "Nullable FK"
        NVARCHAR revocation_reason "Nullable"
        BIGINT lock_version
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }
```

### 2.1 Especificación DDL Flyway (Migración `V36`)

A continuación se detalla el script DDL SQL Server correspondiente a la migración correlativa `V36__certifications_and_position_requirements.sql`:

```sql
-- =============================================================================
-- V36: Catálogo de Certificaciones, Requisitos por Puesto y Acreditaciones (Bloque 2)
-- =============================================================================

-- 1. Tabla de Catálogo de Certificaciones por Organización
CREATE TABLE certifications (
    id                      UNIQUEIDENTIFIER    NOT NULL,
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    code                    VARCHAR(32)         NOT NULL,
    name                    NVARCHAR(100)       NOT NULL,
    description             NVARCHAR(500)       NULL,
    is_active               BIT                 NOT NULL CONSTRAINT df_certifications_is_active DEFAULT 1,
    lock_version            BIGINT              NOT NULL CONSTRAINT df_certifications_lock_version DEFAULT 0,
    created_at              DATETIMEOFFSET(3)   NOT NULL CONSTRAINT df_certifications_created_at DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL CONSTRAINT df_certifications_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_certifications
        PRIMARY KEY (organization_id, id),

    CONSTRAINT fk_certifications_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_certifications_code_format
        CHECK (code NOT LIKE '%[^A-Z0-9-_]%' AND LEN(code) >= 2),

    CONSTRAINT chk_certifications_name_not_empty
        CHECK (LEN(LTRIM(RTRIM(name))) >= 3)
);
GO

-- Índice único por código de certificación dentro de cada organización
CREATE UNIQUE INDEX uix_certifications_org_code
    ON certifications (organization_id, code);
GO

-- Índice de búsqueda operativa para listados filtrados por estado activo
CREATE INDEX ix_certifications_org_active
    ON certifications (organization_id, is_active);
GO

-- 2. Tabla de Requisitos Obligatorios de Certificación por Puesto
CREATE TABLE position_certification_requirements (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    position_id             UNIQUEIDENTIFIER    NOT NULL,
    certification_id        UNIQUEIDENTIFIER    NOT NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL CONSTRAINT df_pos_cert_req_created_at DEFAULT SYSUTCDATETIME(),
    created_by_user_id      UNIQUEIDENTIFIER    NOT NULL,

    CONSTRAINT pk_position_certification_requirements
        PRIMARY KEY (organization_id, position_id, certification_id),

    CONSTRAINT fk_pos_cert_req_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_certification
        FOREIGN KEY (organization_id, certification_id)
        REFERENCES certifications (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_pos_cert_req_user
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION
);
GO

-- Índice inverso para consultas de puestos afectados por una certificación
CREATE INDEX ix_pos_cert_req_cert
    ON position_certification_requirements (organization_id, certification_id);
GO

-- 3. Tabla de Acreditaciones de Colaboradores
CREATE TABLE employee_certifications (
    id                      UNIQUEIDENTIFIER    NOT NULL,
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    certification_id        UNIQUEIDENTIFIER    NOT NULL,
    valid_from              DATE                NOT NULL,
    valid_until             DATE                NULL,
    status                  VARCHAR(16)         NOT NULL CONSTRAINT df_emp_cert_status DEFAULT 'ACTIVE',
    revoked_at              DATETIMEOFFSET(3)   NULL,
    revoked_by_user_id      UNIQUEIDENTIFIER    NULL,
    revocation_reason       NVARCHAR(255)       NULL,
    lock_version            BIGINT              NOT NULL CONSTRAINT df_emp_cert_lock_version DEFAULT 0,
    created_at              DATETIMEOFFSET(3)   NOT NULL CONSTRAINT df_emp_cert_created_at DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL CONSTRAINT df_emp_cert_updated_at DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_employee_certifications
        PRIMARY KEY (organization_id, id),

    CONSTRAINT fk_emp_cert_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_certification
        FOREIGN KEY (organization_id, certification_id)
        REFERENCES certifications (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_emp_cert_revoked_by
        FOREIGN KEY (organization_id, revoked_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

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

-- Índice operativo para consultas de validación temporal y cobertura (búsqueda rápida por colaborador y certificación)
CREATE INDEX ix_emp_cert_employee_lookup
    ON employee_certifications (organization_id, employee_id, certification_id, status, valid_from, valid_until);
GO

-- Índice por colaborador para auditoría y listado histórico cronológico
CREATE INDEX ix_emp_cert_employee_list
    ON employee_certifications (organization_id, employee_id, created_at DESC);
GO
```

---

## 3. Lógica de Dominio y Reglas de Negocio

### 3.1 Entidades y Agregados del Módulo

#### 1. Entidad `Certification` (`com.turnoshift.certification.domain`):
- Modela un título, carné o habilitación formal.
- Invariantes:
  - `code`: Normalizado a mayúsculas, alfanumérico con guiones y guiones bajos (`^[A-Z0-9-_]{2,32}$`).
  - `name`: Longitud entre 3 y 100 caracteres sin espacios periféricos.
  - `isActive`: Boolean que determina si la certificación puede ser exigida o acreditada. Si se desactiva, deja de exigirse en nuevas asignaciones pero preserva su registro histórico.
  - Concurrencia optimista mediante `lockVersion`.

#### 2. Entidad / Relación de Valor `PositionCertificationRequirement`:
- Asociación pura entre `positionId` y `certificationId`.
- En esta versión, toda certificación asociada a un puesto tiene carácter **obligatorio**.
- Invariante: Solo se pueden asociar certificaciones que pertenezcan a la misma `organizationId` y que se encuentren activas en el momento de la asociación.

#### 3. Entidad `EmployeeCertification`:
- Modela la acreditación concedida a un colaborador específico para una certificación del catálogo.
- Permite almacenar períodos históricos, acreditaciones vigentes en curso y renovaciones pactadas a futuro sin solapamiento destructivo.
- **Diferenciación entre Estado Administrativo y Vigencia Temporal:**
  - **Estado Administrativo (`status`):**
    - `ACTIVE`: La acreditación es formalmente legítima y no ha sido revocada. Se encuentra administrativamente activa. Puede referirse a un período ya vencido (histórico auditable), al período en curso o a una renovación anticipada que entrará en vigencia a futuro.
    - `REVOKED`: La acreditación fue expresamente anulada o retirada por decisión de la empresa, autoridad o pérdida de licencia. La revocación inhabilita de inmediato cualquier cobertura para turnos, sin importar las fechas que tuviera registradas.
  - **Vigencia Temporal:** Se evalúa de forma dinámica en tiempo de ejecución contrastando la fecha/hora del turno frente al intervalo $[T_{from}, T_{until\_exclusive})$. Un registro `ACTIVE` puede encontrarse:
    - *Futuro (Renovación anticipada):* $t < T_{from}$. No cubre turnos actuales, pero ya está registrado en el expediente para activarse automáticamente cuando llegue su fecha.
    - *Vigente en curso:* $T_{from} \le t \le T_{until\_exclusive}$. Habilita al colaborador para prestar servicios en puestos regulados.
    - *Expirado por calendario:* $t > T_{until\_exclusive}$. La acreditación expiró naturalmente; permanece en el historial con estado `ACTIVE` para auditoría retrospectiva de turnos pasados, pero el motor bloquea turnos futuros.
- Invariantes:
  - `validFrom`: Fecha de inicio obligatoria (`LocalDate`).
  - `validUntil`: Fecha de caducidad opcional (`LocalDate`, nullable). Si es `null`, la vigencia es indefinida mientras no se revoque.
  - Si `validUntil` está presente, debe ser $\ge validFrom$.
  - `status`: Estado operativo (`ACTIVE` o `REVOKED`).
  - Transición a `REVOKED`: Requiere registrar `revokedAt` (instante UTC), `revokedByUserId` (usuario administrador) y opcionalmente un motivo. Una acreditación revocada no vuelve a ser activa; si el colaborador renueva el título tras una revocación, se emite una nueva acreditación.
  - **Registro de Renovaciones Futuras sin Revocar la Actual:** Se permite que un colaborador cuente con múltiples acreditaciones `ACTIVE` para la misma certificación, siempre que correspondan a períodos temporales disjuntos o consecutivos (ej. acreditación actual hasta el 31 de diciembre y renovación futura a partir del 1 de enero).

---

## 4. Vigencia Temporal, Intervalos y Conversión Horaria

### 4.1 Definición Matemática Formal

Un turno planificado o publicado en TurnoShift se representa formalmente como un intervalo semiabierto de instantes UTC:
$$\text{Turno} = [startsAt, endsAt)$$
donde $startsAt$ y $endsAt$ son valores de tipo `java.time.Instant`, con la restricción $startsAt < endsAt$ y una duración comprendida entre 15 y 960 minutos (16 horas).

Una acreditación define fechas locales de calendario:
- $validFrom \in \text{LocalDate}$
- $validUntil \in \text{LocalDate} \cup \{\text{null}\}$

Ambas fechas son **inclusivas** en el calendario local de la empresa, según su zona horaria corporativa oficial:
$$Z_{org} = \text{ZoneId.of}(org.\text{timezone\_id})$$

La conversión determinista de las fechas locales a instantes UTC continuos se formula de la siguiente manera:

1. **Instante de Inicio de Vigencia ($T_{from}$):**
   Comienza en el primer instante del día de inicio (medianoche local, 00:00:00.000):
   $$T_{from} = validFrom.\text{atStartOfDay}(Z_{org}).\text{toInstant}()$$

2. **Instante de Fin de Vigencia ($T_{until\_exclusive}$):**
   Dado que $validUntil$ es inclusiva (cubre todo el día hasta las 23:59:59.999... local), su cota superior exclusiva en UTC corresponde exactamente al inicio del día siguiente:
   $$T_{until\_exclusive} = \begin{cases} 
   validUntil.\text{plusDays}(1).\text{atStartOfDay}(Z_{org}).\text{toInstant}(), & \text{si } validUntil \neq \text{null} \\
   +\infty, & \text{si } validUntil = \text{null}
   \end{cases}$$

El intervalo continuo de vigencia de la acreditación en la línea de tiempo UTC es:
$$\text{Vigencia} = [T_{from}, T_{until\_exclusive})$$

### 4.2 Invariante de Cobertura Total del Turno

> [!IMPORTANT]
> **Regla de Cobertura Ininterrumpida:**  
> Un colaborador está debidamente cualificado para realizar un turno en un puesto con requisitos de certificación si y solo si, para cada certificación obligatoria activa $C$:
> 1. Posee una acreditación para $C$ con estado $status = \text{ACTIVE}$.
> 2. El intervalo completo del turno está **estrictamente contenido** dentro del intervalo de vigencia de la acreditación:
> $$[startsAt, endsAt) \subseteq [T_{from}, T_{until\_exclusive})$$
> lo que equivale algebraicamente a verificar la conjunción:
> $$T_{from} \le startsAt \quad \land \quad endsAt \le T_{until\_exclusive}$$

### 4.3 Casos de Borde: Turnos Nocturnos y Vencimiento Intrajornada

La regla de cobertura total resuelve de forma natural y exacta cualquier tipología de turno:

#### Caso 1: Turno nocturno con vencimiento el mismo día calendario de inicio
- **Escenario:** Un colaborador tiene acreditación de manipulación de alimentos con $validUntil = \text{2026-11-15}$.
- El supervisor programa un turno nocturno el domingo 15 de noviembre:
  - $startsAt = \text{2026-11-15 22:00:00 local}$
  - $endsAt = \text{2026-11-16 06:00:00 local}$ (cruza la medianoche hacia el lunes).
- **Cálculo:**
  - $T_{until\_exclusive} = \text{2026-11-16 00:00:00 local}$
  - A las 22:00 del día 15, la acreditación está vigente ($T_{from} \le startsAt$).
  - Sin embargo, $endsAt > T_{until\_exclusive}$ (el turno finaliza 6 horas después de que expiró la acreditación a medianoche).
- **Resultado:** **INVÁLIDO.** La acreditación vence durante el turno. El motor emite el error bloqueante `CERTIFICATION_EXPIRED`. El colaborador no puede trabajar desprotegido durante el tramo de 00:00 a 06:00.

#### Caso 2: Acreditación que entra en vigencia a medianoche
- **Escenario:** Un colaborador aprueba su curso y su carné entra en vigor el lunes 16 de noviembre ($validFrom = \text{2026-11-16}$).
- Se le asigna el turno nocturno del domingo 15 (22:00 a 06:00).
- **Cálculo:**
  - $T_{from} = \text{2026-11-16 00:00:00 local}$
  - $startsAt = \text{2026-11-15 22:00:00 local}$
  - Aquí $startsAt < T_{from}$ (el turno comienza 2 horas antes de que la acreditación cobre validez).
- **Resultado:** **INVÁLIDO.** El motor emite el error bloqueante `CERTIFICATION_NOT_YET_VALID`.

#### Caso 3: Acreditación de vigencia permanente ($validUntil = \text{null}$)
- Mientras la acreditación permanezca activa y no revocada, $T_{until\_exclusive} = +\infty$.
- Cualquier turno con $startsAt \ge T_{from}$ queda completamente cubierto.

#### Caso 4: Renovación anticipada y períodos consecutivos sin huecos (Seamless Coverage)
- **Escenario:** Un colaborador posee su acreditación actual $A_1$ que vence el 31 de diciembre ($validFrom = \text{2026-01-01}$, $validUntil = \text{2026-12-31}$).
- La empresa gestiona el curso con antelación y registra en noviembre su renovación $A_2$ para el año siguiente ($validFrom = \text{2027-01-01}$, $validUntil = \text{2027-12-31}$), ambas con estado administrativo `ACTIVE`.
- Se programa un turno nocturno de fin de año: del 31 de diciembre a las 22:00 al 1 de enero a las 06:00 local.
- **Cálculo Matemático:**
  - En la zona horaria organizacional $Z_{org}$:
    - Cota superior de $A_1$: $T_{until\_exclusive}^{A_1} = \text{2026-12-31} + 1\text{ día a las 00:00:00} = \text{2027-01-01 00:00:00 local}$.
    - Cota inferior de $A_2$: $T_{from}^{A_2} = \text{2027-01-01 00:00:00 local}$.
  - Se cumple la igualdad matemática exacta:
    $$T_{until\_exclusive}^{A_1} = T_{from}^{A_2}$$
  - La unión de ambos intervalos continuos:
    $$[T_{from}^{A_1}, T_{until\_exclusive}^{A_1}) \cup [T_{from}^{A_2}, T_{until\_exclusive}^{A_2}) = [T_{from}^{A_1}, T_{until\_exclusive}^{A_2})$$
    forma **un único intervalo continuo sin fisuras ni huecos temporales** (0 microsegundos de desprotección).
- **Evaluación en Motor:**
  - El tramo de 22:00 a 00:00 está cubierto por $A_1$.
  - El tramo de 00:00 a 06:00 está cubierto por $A_2$.
  - El turno completo $[startsAt, endsAt)$ está estrictamente contenido en la unión de períodos activos.
- **Resultado:** **VÁLIDO.** La acreditación se evalúa como continua y cubre la totalidad del turno sin exigir revocar la acreditación previa ni crear fechas ficticias.

---

## 5. Integración con el Motor de Validación y Componentes Afectados

### 5.1 Ampliación de Snapshots en el Dominio

Para preservar la pureza determinista del motor `ScheduleValidationEngine` (sin llamadas I/O directas dentro de la validación), se incorporan las siguientes estructuras inmutables:

```java
package com.turnoshift.schedule.domain.validation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Instantánea inmutable de una acreditación activa de colaborador para evaluación en motor.
 */
public record EmployeeCertificationSnapshot(
        UUID certificationId,
        String certificationCode,
        Instant validFromUtc,
        Instant validUntilUtcExclusive, // null = sin caducidad
        boolean isActive
) {
    public EmployeeCertificationSnapshot {
        Objects.requireNonNull(certificationId, "certificationId no puede ser nulo");
        Objects.requireNonNull(certificationCode, "certificationCode no puede ser nulo");
        Objects.requireNonNull(validFromUtc, "validFromUtc no puede ser nulo");
    }

    public boolean covers(Instant startsAt, Instant endsAt) {
        if (!isActive) {
            return false;
        }
        boolean startCovered = !validFromUtc.isAfter(startsAt);
        boolean endCovered = (validUntilUtcExclusive == null) || !validUntilUtcExclusive.isBefore(endsAt);
        return startCovered && endCovered;
    }
}
```

### 5.2 Ampliación de `ValidationContext`

El registro `ValidationContext` incorpora:
- `Map<UUID, Set<UUID>> positionRequiredCertifications`: Diccionario indexado por `positionId` con los IDs de las certificaciones obligatorias activas que exige cada puesto.
- `Map<UUID, List<EmployeeCertificationSnapshot>> employeeCertifications`: Diccionario indexado por `employeeId` con la lista de acreditaciones activas del colaborador.

### 5.3 Códigos de Error Bloqueante (`BlockingErrorCode`)

Se incorporan tres códigos canónicos específicos:
- `CERTIFICATION_MISSING`: El colaborador asignado al turno no cuenta con una acreditación activa para una certificación obligatoria exigida por el puesto.
- `CERTIFICATION_NOT_YET_VALID`: El colaborador posee la acreditación, pero su vigencia inicia con posterioridad al inicio del turno.
- `CERTIFICATION_EXPIRED`: La acreditación del colaborador ha vencido o vence antes de la finalización del turno (incluyendo expiraciones intrajornada).

### 5.4 Evaluación en `ScheduleValidationEngine`

Dentro de `ScheduleValidationEngine.validate(context, assignments)`:

```java
private static void validateCertifications(
        ValidationContext context,
        List<DraftAssignment> assignments,
        List<ValidationBlockingError> blockingErrors
) {
    for (DraftAssignment da : assignments) {
        Set<UUID> requiredCertIds = context.positionRequiredCertifications().get(da.positionId());
        if (requiredCertIds == null || requiredCertIds.isEmpty()) {
            continue; // Puesto sin requisitos: conserva comportamiento actual
        }

        List<EmployeeCertificationSnapshot> empCerts = context.employeeCertifications()
                .getOrDefault(da.employeeId(), List.of());

        Map<UUID, EmployeeCertificationSnapshot> certMap = empCerts.stream()
                .filter(EmployeeCertificationSnapshot::isActive)
                .collect(Collectors.toMap(
                        EmployeeCertificationSnapshot::certificationId,
                        c -> c,
                        (existing, replacement) -> existing
                ));

        for (UUID reqCertId : requiredCertIds) {
            EmployeeCertificationSnapshot cert = certMap.get(reqCertId);
            if (cert == null) {
                blockingErrors.add(ValidationBlockingError.of(
                        BlockingErrorCode.CERTIFICATION_MISSING,
                        "El colaborador no cuenta con la certificación obligatoria requerida por el puesto",
                        da.id(),
                        da.employeeId(),
                        da.positionId(),
                        Map.of(
                                "requiredCertificationId", reqCertId.toString(),
                                "positionId", da.positionId().toString()
                        )
                ));
            } else if (da.startsAt().isBefore(cert.validFromUtc())) {
                blockingErrors.add(ValidationBlockingError.of(
                        BlockingErrorCode.CERTIFICATION_NOT_YET_VALID,
                        "La certificación requerida entra en vigencia después del inicio del turno programado",
                        da.id(),
                        da.employeeId(),
                        da.positionId(),
                        Map.of(
                                "certificationId", reqCertId.toString(),
                                "validFromUtc", cert.validFromUtc().toString(),
                                "shiftStartsAt", da.startsAt().toString()
                        )
                ));
            } else if (cert.validUntilUtcExclusive() != null && da.endsAt().isAfter(cert.validUntilUtcExclusive())) {
                blockingErrors.add(ValidationBlockingError.of(
                        BlockingErrorCode.CERTIFICATION_EXPIRED,
                        "La certificación requerida vence antes de que finalice el turno programado",
                        da.id(),
                        da.employeeId(),
                        da.positionId(),
                        Map.of(
                                "certificationId", reqCertId.toString(),
                                "validUntilUtcExclusive", cert.validUntilUtcExclusive().toString(),
                                "shiftEndsAt", da.endsAt().toString()
                        )
                ));
            }
        }
    }
}
```

### 5.5 Integración en Componentes Afectados

```mermaid
flowchart TD
    Engine["ScheduleValidationEngine\n(Valida requisitos y vigencias)"]
    
    Drafts["Evaluación y Previsualización de Borradores\n(GET /schedules/{id}/validation)"] --> Engine
    Publish["Publicación Atómica de Borrador\n(PublishScheduleDraftUseCase)"] --> Engine
    OpenShifts["Adjudicación de Turnos Abiertos\n(ApproveOpenShiftClaimUseCase)"] --> Engine
    Swaps["Aprobación de Intercambios\n(ApproveSwapRequestUseCase)"] --> Engine
    Claims["Postulación a Turnos Abiertos\n(ApplyToOpenShiftUseCase)"] -.->|"Filtro previo de elegibilidad"| Engine
```

1. **Publicación de Horarios (`PublishScheduleDraftUseCase`):**
   - Se ejecuta bajo el candado operativo de organización `TurnoShift_OrgPlanning_<orgId>`.
   - Si el borrador contiene asignaciones con certificaciones ausentes o vencidas, `blockingErrors` no estará vacío.
   - El caso de uso aborta la transacción y lanza `PublicationBlockedByErrorsException`, protegiendo la publicación oficial.
2. **Turnos Abiertos (`OpenShift`):**
   - **Al postularse (`ApplyToOpenShiftUseCase`):** Antes de insertar la postulación en `open_shift_claims`, el sistema verifica si el puesto del turno vacante exige certificaciones y comprueba que el postulante las tenga vigentes para el intervalo del turno. Si no cumple, rechaza de inmediato con `HTTP 422 OPEN_SHIFT_APPLICANT_NOT_CERTIFIED`.
   - **Al adjudicar (`ApproveOpenShiftClaimUseCase`):** Bajo el candado operativo, revalida en vivo todas las reglas del motor. Si la acreditación caducó entre la postulación y la adjudicación, se rechaza la aprobación.
3. **Intercambios de Turno (`ShiftExchange` / `Swap`):**
   - **Al crear / aceptar solicitud (`CreateSwapRequestUseCase`, `AcceptSwapRequestUseCase`):** Cada participante debe cumplir con las certificaciones obligatorias del puesto del turno que recibirá. Si el receptor carece de la habilitación requerida, la solicitud se rechaza con `SwapParticipantIneligibleException` (`PARTICIPANT_LACKS_REQUIRED_CERTIFICATION`).
   - **Al aprobar (`ApproveSwapRequestUseCase`):** Revalida deterministamente en caliente el cuadrante resultante. Cualquier déficit bloquea la emisión de la nueva revisión oficial.

---

## 6. Protección de Compromisos Publicados y Gobernanza Operativa

### 6.1 El Problema Operativo y la Inmutabilidad de Compromisos

¿Qué sucede cuando se produce un cambio administrativo en frío sobre certificaciones, por ejemplo:
- Se revoca la acreditación de un colaborador?
- Se acorta la fecha de vigencia ($validUntil$) de una acreditación ya registrada?
- Se desactiva una certificación en el catálogo corporativo?
- Se añade una nueva certificación obligatoria a un puesto que ya tiene turnos asignados en semanas publicadas vigentes o futuras?

Si el sistema invalidara automáticamente los turnos publicados o los borrara de la base de datos:
1. Se destruiría la inmutabilidad de la instantánea de publicación (`SchedulePublication`) y su huella SHA-256.
2. Se vulneraría el compromiso laboral formal comunicado a los trabajadores en su portal *Mi Horario*.
3. Se generaría un vacío imprevisto e inauditable en la cuadrícula de dotación del local.

### 6.2 Política Explícita Recomendada (Trifásica y No Bloqueante para la Verdad Real)

```mermaid
flowchart TD
    AdminAction["Acción Administrativa:\nRevocar/Acortar acreditación,\nDesactivar certificación o\nAñadir requisito a puesto"] --> ExecImmediate["Aplica mutación inmediatamente en DB\n(Refleja de inmediato el estado administrativo real)"]

    ExecImmediate --> ImpactCalc["Calcula impacto sobre compromisos futuros:\nTurnos en semanas publicadas con déficit"]
    
    ImpactCalc --> Response["Retorna HTTP 200 OK con payload enriquecido:\nEstado actualizado + complianceImpact estructurado\n(N turnos, semanas, sedes y puestos afectados)"]
    
    Response --> EventAlert["Emite Alerta de Cumplimiento Operativo:\nVisible en Planner y Equipo como\n'Compromiso Pendiente de Regularización'"]

    EventAlert --> FutureRevisions["En próximas revisiones de borrador:\nScheduleValidationEngine BLOQUEA publicación\nhasta sustituir al colaborador"]
```

#### Fase 1: Reflejo Inmediato del Estado Real (Truth in Administrative State)
- La revocación o acortamiento de una acreditación tiene efecto administrativo inmediato en la base de datos (`status = 'REVOKED'` o nuevo `valid_until`).
- **No se mantiene una acreditación falsamente vigente:** Si un colaborador pierde su habilitación formal, carné de conducir o colegiatura, el sistema registra la revocación en el momento exacto en que se instruye la orden. No se condiciona ni se impide la revocación por el hecho de tener turnos publicados asignados.
- Se preserva íntegramente la trazabilidad de auditoría: `revoked_at` (instante UTC), `revoked_by_user_id` y motivo formal de revocación (`revocation_reason`).

#### Fase 2: Preservación de Publicaciones Oficiales y Aviso Enriquecido de Impacto
- **Inmutabilidad de Publicaciones:** Los turnos ya publicados en `schedule_publications` y `published_assignments` se mantienen formalmente intactos, preservando su validez legal y su huella criptográfica SHA-256. El colaborador revocado continúa figurando como el titular nominal del turno en la instantánea histórica publicada, evitando vacíos silenciosos en la dotación.
- **Aviso Estructurado en la Respuesta Administrativa:** La API HTTP retorna exitosamente (`HTTP 200 OK`) con un payload enriquecido que detalla el impacto operativo inmediato:
  ```json
  {
    "certification": {
      "id": "e4b2d3c1-0000-0000-0000-000000000001",
      "status": "REVOKED",
      "revokedAt": "2026-11-09T16:15:00Z"
    },
    "complianceImpact": {
      "hasAffectedPublishedShifts": true,
      "affectedPublishedShiftsCount": 2,
      "affectedSchedules": [
        {
          "scheduleId": "b1a2c3d4-1111-2222-3333-444455556666",
          "siteId": "a0a1a2a3-bbbb-cccc-dddd-eeeeffff0000",
          "weekStart": "2026-11-16",
          "shiftStartsAt": "2026-11-17T08:00:00Z",
          "shiftEndsAt": "2026-11-17T16:00:00Z",
          "positionName": "Manipulador de Alimentos"
        }
      ]
    }
  }
  ```
- **Alerta de Cumplimiento Operativo (*Compliance Resolution Tracking*):**
  - El sistema activa un indicador de regularización pendiente en `/app/planificacion` y `/app/equipo` para los turnos futuros identificados.
  - Los supervisores de las sedes involucradas son notificados con un mensaje de acción operativa: *"Turno publicado con acreditación revocada: requiere sustitución o regularización antes de la siguiente revisión"*.

#### Fase 3: Bloqueo Determinista en Nuevas Revisiones y Operaciones Activas
- Si un supervisor abre un nuevo borrador de trabajo (`ScheduleDraft`) para editar o corregir la semana afectada:
  - El motor `ScheduleValidationEngine` detecta en caliente el error bloqueante `CERTIFICATION_MISSING` o `CERTIFICATION_EXPIRED`.
  - El supervisor **no podrá publicar la nueva revisión del cuadrante** hasta que resuelva la inconsistencia (reasignando el turno a un colaborador cualificado o cancelando la necesidad).
- El colaborador con acreditación revocada queda automáticamente deshabilitado para postularse a turnos abiertos de ese puesto o recibir turnos en intercambios.

---

## 7. Permisos, Autorización RBAC y Privacidad Multisede

### 7.1 Matriz de Acceso por Rol (RBAC)

| Capacidad / Endpoint | ADMINISTRADOR | SUPERVISOR | COLABORADOR |
| :--- | :---: | :---: | :---: |
| **Crear / Editar / Desactivar Certificaciones de Catálogo** | Permitido | Denegado (HTTP 403) | Denegado (HTTP 403) |
| **Consultar Catálogo de Certificaciones** | Permitido | Permitido | Denegado (o limitado a sus títulos) |
| **Asociar / Desasociar Requisitos de Certificación a Puestos** | Permitido | Denegado (HTTP 403) | Denegado (HTTP 403) |
| **Consultar Requisitos por Puesto** | Permitido | Permitido | Denegado (HTTP 403) |
| **Acreditar / Actualizar Vigencia / Revocar Certificación a Colaborador** | Permitido | Denegado (HTTP 403) | Denegado (HTTP 403) |
| **Consultar Acreditaciones de un Colaborador Específico** | Permitido (Cualquier colaborador) | Solo si el colaborador pertenece a su alcance multisede | Solo sus propias acreditaciones |
| **Consultar Sus Propias Acreditaciones (`/api/v1/my/certifications`)** | Permitido (si tiene empleado) | Permitido (si tiene empleado) | Permitido |

### 7.2 Regla de Alcance Multisede para Supervisores

En consonancia con el [Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md):
- Un usuario con rol `SUPERVISOR` tiene un conjunto asignado de sedes autorizadas: $S_{sup} \subseteq \text{supervisor\_site\_scopes}$.
- Un colaborador $E$ está dentro del alcance del supervisor si:
  $$E.\text{site\_id} \in S_{sup} \quad \lor \quad (\text{employee\_site\_authorizations}(E) \cap S_{sup} \neq \emptyset)$$
- Si un supervisor intenta consultar las acreditaciones de un colaborador que no pertenece a ninguna de sus sedes asignadas, la API responde determinísticamente con `HTTP 404 NOT_FOUND` o `HTTP 403 FORBIDDEN` (evitando confirmar la existencia de personal en sedes ajenas).

### 7.3 Mensajes de Conflicto y Privacidad Cross-Site

Cuando un supervisor de la Sede A valida un borrador, evalúa un intercambio o aprueba un turno abierto, los mensajes de error de certificación reportados se adhieren a la política de no divulgación:
- **Mensaje Limpio sobre la Propuesta:**
  `"El colaborador [Nombre] no cuenta con la certificación obligatoria [Código] vigente para el puesto [Puesto] durante el horario del turno programado (2026-11-16 08:00 - 16:00)."`
- **Prohibición de Filtración:** El mensaje jamás divulga asignaciones, nombres de supervisores o turnos que el colaborador pudiera tener en otras sedes de la organización. La deficiencia se circunscribe estrictamente al puesto y horario que se pretende programar en la sede local.

---

## 8. Consistencia: Concurrencia, Idempotencia y Huellas Criptográficas

### 8.1 Control de Concurrencia Optimista

1. **`certifications`:**
   - Protegida por `lock_version BIGINT`. Las mutaciones administrativas (`PUT /api/v1/organization/certifications/{id}`) requieren `expectedLockVersion`. Si otra sesión modificó el registro en paralelo, se retorna `HTTP 409 STALE_VERSION`.
2. **`position_certification_requirements`:**
   - La asignación de requisitos a un puesto muta la estructura del puesto y se coordina con `positions.lock_version` o se implementa mediante actualización atómica transaccional con detección de versiones obsoletas.
3. **`employee_certifications`:**
   - Protegida por `lock_version BIGINT`. La extensión de vigencia o revocación exige `expectedLockVersion`.
   - La restricción relacional `uix_emp_cert_active_unique` garantiza que dos peticiones concurrentes jamás puedan dar de alta dos acreditaciones simultáneas activas para el mismo par (empleado, certificación).

### 8.2 Idempotencia en la API HTTP

Todas las mutaciones del módulo admiten la cabecera estándar `Idempotency-Key`:
- `POST /api/v1/organization/certifications`
- `PUT /api/v1/organization/positions/{positionId}/certification-requirements`
- `POST /api/v1/employees/{employeeId}/certifications`
- `PATCH /api/v1/employees/{employeeId}/certifications/{certId}/validity`
- `POST /api/v1/employees/{employeeId}/certifications/{certId}/revoke`

Las peticiones se canalizan a través de la infraestructura existente `api_operations` (`V11`), garantizando respuestas idénticas y reintentos seguros sin duplicación de registros.

### 8.3 Huella Criptográfica de Validación SHA-256

En `ValidationFingerprintCalculator`, la huella de validación sintetiza el estado determinista del borrador. Al evaluar un borrador semanal, la huella canónica de validación incorpora de forma ordenada los requisitos de certificación de los puestos programados y el estado de las acreditaciones de los colaboradores involucrados:
$$\text{CertEntry} = \text{"cert:"} \parallel empId \parallel \text{":"} \parallel certId \parallel \text{":"} \parallel validFrom \parallel \text{":"} \parallel (validUntil \neq \text{null} ? validUntil : \text{"none"}) \parallel \text{";"}$$

Si un administrador revoca o acorta una acreditación entre el momento en que el supervisor visualizó el borrador y el momento en que pulsó *Publicar*, la huella enviada por el cliente colisionará con la huella recalculada en caliente bajo el candado `TurnoShift_OrgPlanning_<orgId>`, rechazando la publicación con `HTTP 409 VALIDATION_FINGERPRINT_MISMATCH`.

---

## 9. Diseño de Interfaz de Usuario (UI) y Experiencia de Operación

Se reutilizan de forma armónica los patrones, colores (`#10B981` éxito, `#F59E0B` atención, `#EF4444` error) y componentes del Design System de TurnoShift.

```mermaid
flowchart LR
    Puestos["/app/puestos\n(Puestos de Trabajo)"] -->|"Modal Puesto"| TabReq["Pestaña / Selector:\nCertificaciones Obligatorias"]
    Puestos -->|"Botón Cabecera"| CatModal["Modal:\nCatálogo de Certificaciones"]
    
    Equipo["/app/equipo\n(Directorio de Colaboradores)"] -->|"Fila Colaborador"| CertModal["Modal / Drawer:\nAcreditaciones del Colaborador\n(Semáforo de Vigencia)"]
    
    MiHorario["/app/mi-horario\n(Portal Colaborador)"] --> TarjetaCerts["Tarjeta Informativa:\nMis Certificaciones Vigentes"]
    
    Plan["/app/planificacion\n(Planificador Semanal)"] --> CeldaError["Celda con Badge Rojo\ny Alerta de Validación"]
```

### 9.1 Pantalla de Puestos (`/app/puestos`): Requisitos y Catálogo

1. **Gestión del Catálogo de Certificaciones:**
   - En la cabecera de `/app/puestos` (visible para `ADMINISTRADOR`), se añade el botón secundario con icono de credencial: *"Catálogo de Certificaciones"*.
   - Abre un modal (`CertificationsCatalogModal.tsx`) que lista las certificaciones existentes (código, nombre, estado), permite crearlas con código y nombre, editar su descripción y alternar su estado activo/inactivo.
2. **Requisitos Obligatorios por Puesto (`PositionModal.tsx`):**
   - En el modal de creación y edición de puesto:
   - Se añade la sección *"Certificaciones Obligatorias"*:
     - Un componente multi-select con búsqueda rápida desplegando las certificaciones activas del catálogo corporativo.
     - Cada certificación seleccionada se representa como un badge removible con su código y nombre (ej. `[MANIP-ALIM] Manipulación de Alimentos ×`).
   - En la tabla principal de `/app/puestos`:
     - Nueva columna *"Requisitos"*, que muestra badges compactos de las certificaciones exigidas por cada puesto (o *"Sin requisitos"* en color neutro).

### 9.2 Pantalla de Colaboradores (`/app/equipo`): Acreditaciones de Personal

1. **Indicador en Tabla Principal:**
   - En la tabla de colaboradores, la columna *"Puesto / Credenciales"* muestra el puesto principal y un chip interactivo de acreditaciones:
     - Verde: *"2 vigentes"*
     - Ámbar: *"1 por vencer (< 30 días)"*
     - Rojo: *"1 vencida / requerida"*
2. **Modal de Acreditaciones (`EmployeeCertificationsModal.tsx`):**
   - Al pulsar sobre el chip o la acción *"Acreditaciones"* del menú contextual del colaborador:
   - Se despliega el panel de certificaciones del trabajador:
     - Tabla con columnas: Certificación, Vigencia Desde, Vigencia Hasta, Estado, Acciones.
     - **Semáforo de Vigencia:**
       - **Vigente:** Badge verde con icono de check.
       - **Próxima a vencer ($\le 30$ días):** Badge ámbar indicando días restantes.
       - **Vencida:** Badge rojo alertando caducidad.
       - **Revocada:** Badge gris con tooltip indicando fecha y motivo.
   - Acciones para el `ADMINISTRADOR`:
     - Botón *"Acreditar Certificación"*: Formulario con selector de certificación, fecha de inicio (`validFrom`) y selector de fecha de vencimiento (`validUntil` o checkbox *"Vigencia Indefinida"*).
     - Botón *"Actualizar Vigencia"*: Modificación de fecha fin bajo control de concurrencia.
     - Botón *"Revocar"*: Confirmación modal con ingreso obligatorio de motivo.
   - Vista para el `SUPERVISOR`: Modo de solo lectura de acreditaciones para colaboradores dentro de sus sedes asignadas.

### 9.3 Portal del Colaborador (`/app/mi-horario`): Mis Certificaciones

- En el portal del trabajador, se incorpora un acordeón o pestaña *"Mis Certificaciones"*:
  - Muestra una tarjeta limpia y accesible con sus acreditaciones vigentes, fecha de caducidad y avisos amigables si alguna está próxima a expirar.
  - No expone datos de configuración interna ni opciones de edición.

### 9.4 Cuadrícula de Planificación (`/app/planificacion`)

- Si el planificador asigna un turno en un puesto que exige certificaciones a un colaborador no acreditado o cuya acreditación vence antes de culminar el turno:
  - La celda muestra un reborde rojo con icono de escudo de advertencia.
  - Al pasar el cursor, el tooltip detalla: *"Falta certificación obligatoria: MANIP-ALIM (Manipulación de Alimentos)"* o *"Certificación MANIP-ALIM vencida el 2026-11-15 (Turno cruza medianoche)"*.
  - En el panel lateral de validación, el error se lista como bloqueante, inhabilitando el botón *"Publicar Horario"*.

---

## 10. Plan de Implementación Incremental por Entregas

El Bloque 2 se estructura en 5 entregas pequeñas, atómicas y verificables:

```mermaid
flowchart TD
    E21["Entrega 2.1:\nModelo Relacional Flyway V36\ny Repositorios JDBC"] --> E22["Entrega 2.2:\nCatálogo de Certificaciones y\nRequisitos de Puestos (API y Casos de Uso)"]
    E22 --> E23["Entrega 2.3:\nAcreditaciones de Colaboradores,\nVigencias Temporales y RBAC"]
    E23 --> E24["Entrega 2.4:\nIntegración con Motor, Publicación,\nTurnos Abiertos e Intercambios"]
    E24 --> E25["Entrega 2.5:\nInterfaces de Usuario (Frontend)\nen Puestos, Equipo y Planner"]
```

---

### Entrega 2.1: Modelo Relacional Flyway V36 y Repositorios JDBC

- **Propósito:** Crear la estructura de tablas relacionales, índices y restricciones en base de datos, así como las entidades de dominio y repositorios JDBC básicos con control de concurrencia.
- **Alcance:**
  - Migración `V36__certifications_and_position_requirements.sql`:
    - Tablas `certifications`, `position_certification_requirements`, `employee_certifications`.
    - Claves foráneas compuestas con `organization_id`.
    - Restricciones CHECK de formato de código, nombres, estados y coherencia de fechas.
    - Índices únicos y operativos (`uix_certifications_org_code`, `uix_emp_cert_active_unique`, `ix_emp_cert_employee_lookup`).
  - Entidades de dominio: `Certification`, `EmployeeCertification`.
  - Interfaces y adaptadores JDBC:
    - `CertificationRepository` y `JdbcCertificationRepository`.
    - `PositionCertificationRequirementRepository` y `JdbcPositionCertificationRequirementRepository`.
    - `EmployeeCertificationRepository` y `JdbcEmployeeCertificationRepository`.
- **Pruebas Focalizadas:**
  - `CertificationsSchemaIT` (Testcontainers SQL Server):
    - Creación de certificaciones y rechazo de duplicados de código en la misma organización.
    - Admisión de idéntico código en organizaciones distintas (aislamiento multi-tenant).
    - Verificación del índice único filtrado de acreditación activa única.
    - Rechazo de inserción con fecha fin menor a fecha inicio (`chk_emp_cert_validity_dates`).
- **Criterio de Aceptación:**
  - La migración corre sin advertencias en la base de datos limpia y con datos preexistentes; los repositorios insertan, leen y actualizan registros respetando `lock_version`.

---

### Entrega 2.2: Catálogo de Certificaciones y Requisitos por Puesto (API y Casos de Uso)

- **Propósito:** Permitir la gestión administrativa del catálogo de certificaciones y la configuración de qué certificaciones son obligatorias por puesto.
- **Alcance:**
  - Casos de uso de catálogo:
    - `CreateCertificationUseCase`, `UpdateCertificationUseCase`, `ChangeCertificationStatusUseCase`, `GetCertificationsUseCase`.
  - Casos de uso de requisitos:
    - `AssignPositionCertificationRequirementsUseCase`, `GetPositionCertificationRequirementsUseCase`.
  - Endpoints REST en `CertificationController` y `PositionRequirementsController`:
    - `GET /api/v1/organization/certifications` (ADMINISTRADOR y SUPERVISOR).
    - `POST /api/v1/organization/certifications` (ADMINISTRADOR).
    - `PUT /api/v1/organization/certifications/{id}` (ADMINISTRADOR).
    - `PATCH /api/v1/organization/certifications/{id}/status` (ADMINISTRADOR).
    - `GET /api/v1/organization/positions/{positionId}/certification-requirements` (ADMINISTRADOR y SUPERVISOR).
    - `PUT /api/v1/organization/positions/{positionId}/certification-requirements` (ADMINISTRADOR, con soporte de idempotencia y control de impacto en turnos futuros).
- **Pruebas Focalizadas:**
  - Pruebas unitarias de casos de uso (`CertificationUseCasesTest`).
  - Pruebas de integración web (`CertificationControllerIT`):
    - Supervisor intentando crear certificación $\rightarrow$ `HTTP 403 FORBIDDEN`.
    - Administrador creando certificación con clave de idempotencia $\rightarrow$ `HTTP 201 CREATED`.
    - Detección de colisión concurrente con versión desactualizada $\rightarrow$ `HTTP 409 STALE_VERSION`.
- **Criterio de Aceptación:**
  - El administrador puede definir el catálogo corporativo y asociar certificaciones requeridas a puestos mediante API REST con protección de roles e idempotencia.

---

### Entrega 2.3: Acreditaciones de Colaboradores, Vigencias Temporales y RBAC

- **Propósito:** Gestionar el otorgamiento, vigencia y revocación de acreditaciones a los colaboradores, con cálculo determinista de cotas temporales en zona horaria organizacional y filtro de sedes para supervisores.
- **Alcance:**
  - Casos de uso de acreditaciones:
    - `GrantEmployeeCertificationUseCase` (ADMINISTRADOR).
    - `UpdateEmployeeCertificationValidityUseCase` (ADMINISTRADOR).
    - `RevokeEmployeeCertificationUseCase` (ADMINISTRADOR).
    - `GetEmployeeCertificationsUseCase` (ADMINISTRADOR para todos; SUPERVISOR filtrado a su alcance de sedes).
    - `GetMyCertificationsUseCase` (COLABORADOR).
  - Componente de dominio temporal `CertificationValidityCalculator`:
    - Convierte `validFrom` y `validUntil` a instantes UTC $[T_{from}, T_{until\_exclusive})$ usando la zona horaria corporativa.
  - Endpoints REST:
    - `GET /api/v1/employees/{employeeId}/certifications`
    - `POST /api/v1/employees/{employeeId}/certifications`
    - `PATCH /api/v1/employees/{employeeId}/certifications/{certId}/validity`
    - `POST /api/v1/employees/{employeeId}/certifications/{certId}/revoke`
    - `GET /api/v1/my/certifications`
- **Pruebas Focalizadas:**
  - Pruebas unitarias matemáticas de `CertificationValidityCalculatorTest`:
    - Conversión de turnos diurnos estándar.
    - Turnos nocturnos cruzando medianoche (expiración exacta al inicio del día siguiente).
    - Vigencia indefinida ($validUntil = \text{null}$).
  - Pruebas de seguridad RBAC (`EmployeeCertificationControllerIT`):
    - Supervisor intentando consultar colaborador fuera de sus sedes asignadas $\rightarrow$ `HTTP 403 / 404`.
    - Colaborador consultando exitosamente sus títulos y fallando al consultar a terceros.
- **Criterio de Aceptación:**
  - Las acreditaciones se registran con exactitud temporal, los supervisores respetan el alcance multisede y los colaboradores tienen visibilidad de sus títulos.

---

### Entrega 2.4: Integración con Motor, Publicación, Turnos Abiertos e Intercambios

- **Propósito:** Conectar las certificaciones obligatorias con el motor determinista de planificación y todas las operaciones activas de la plataforma.
- **Alcance:**
  - Ampliación de `PlanningContextSnapshotPort` y `JdbcPlanningContextSnapshotAdapter` para cargar requisitos de puestos y acreditaciones activas en la ventana del cuadrante.
  - Implementación de `validateCertifications` en `ScheduleValidationEngine`:
    - Emisión de errores `CERTIFICATION_MISSING`, `CERTIFICATION_NOT_YET_VALID`, `CERTIFICATION_EXPIRED`.
    - Puestos sin requisitos: 0 sobrecoste, 100% retrocompatible.
  - Inclusión de huellas de certificación en `ValidationFingerprintCalculator`.
  - Integración en:
    - `PublishScheduleDraftUseCase`: Bloqueo atómico de publicación bajo candado de organización ante errores de certificación.
    - `ApplyToOpenShiftUseCase`: Verificación de certificaciones al registrar postulación a turno abierto.
    - `ApproveOpenShiftClaimUseCase`: Revalidación determinista al adjudicar turno abierto.
    - `CreateSwapRequestUseCase` y `ApproveSwapRequestUseCase`: Verificación bilateral de requisitos de puesto en el intercambio de turnos.
- **Pruebas Focalizadas:**
  - Pruebas de motor puro (`ScheduleValidationEngineCertificationTest`):
    - Turno diurno en puesto con requisito y colaborador no acreditado $\rightarrow$ error bloqueante `CERTIFICATION_MISSING`.
    - Turno nocturno con vencimiento el día de inicio $\rightarrow$ error bloqueante `CERTIFICATION_EXPIRED` (por cruzar medianoche desprotegido).
    - Puesto sin requisitos $\rightarrow$ validación aprobada exitosamente.
  - Pruebas de integración de publicación (`PublishScheduleDraftUseCaseIT`):
    - Intento de publicar borrador con colaborador de certificación vencida $\rightarrow$ `PublicationBlockedByErrorsException`.
  - Pruebas de swaps y open shifts con validación de requisitos.
- **Criterio de Aceptación:**
  - Ningún borrador, turno abierto ni intercambio que vulnere las certificaciones obligatorias de un puesto puede ser publicado ni adjudicado en el sistema.

---

### Entrega 2.5: Interfaces de Usuario (Frontend) en Puestos, Equipo y Planner

- **Propósito:** Proveer las interfaces gráficas completas y reactivas para gestionar el catálogo, los requisitos por puesto, las acreditaciones de personal y la visualización de bloqueos en la cuadrícula.
- **Alcance:**
  - Puestos (`/app/puestos`):
    - Modal de catálogo de certificaciones (`CertificationsCatalogModal.tsx`).
    - Pestaña / selector de certificaciones obligatorias en `PositionModal.tsx`.
    - Columna de requisitos en la tabla principal con badges y tooltips.
  - Colaboradores (`/app/equipo`):
    - Columna con indicador de estado de acreditaciones.
    - Modal de gestión de acreditaciones (`EmployeeCertificationsModal.tsx`) con semáforo de vigencia (verde, ámbar, rojo, gris).
    - Acciones de alta, extensión de vigencia y revocación con confirmación modal.
  - Portal del Colaborador (`/app/mi-horario`):
    - Tarjeta informativa de "Mis Acreditaciones".
  - Planificador Semanal (`/app/planificacion`):
    - Renderizado visual de celdas en conflicto con badges y tooltips informativos.
    - Integración de los mensajes de error en el panel de validación de borrador.
- **Pruebas Focalizadas:**
  - Pruebas de componentes React y contratos TypeScript con validación estricta de payloads API.
  - Pruebas de accesibilidad visual y flujo de usuario sin recargas forzadas.
- **Criterio de Aceptación:**
  - Los administradores configuran requisitos y acreditaciones desde la interfaz web, los colaboradores visualizan sus títulos y los planificadores identifican inmediatamente los bloqueos de acreditación en la cuadrícula.

---

## 11. Estrategia de Migración Compatible sin Datos Ficticios

Para garantizar la continuidad operativa total de las organizaciones existentes en el sistema:

1. **Sin Inserción de Requisitos Ficticios:**
   - La migración `V36` crea las tablas `certifications`, `position_certification_requirements` y `employee_certifications` completamente limpias.
   - **No se insertan filas artificiales** ni certificaciones simuladas.
   - Los puestos existentes continúan con 0 requisitos asociados.
2. **Preservación Inmediata del Comportamiento Preexistente:**
   - Al no tener requisitos asociados (`requiredCertIds.isEmpty()`), el motor `ScheduleValidationEngine` omite la comprobación de certificaciones para esos puestos.
   - Todos los cuadrantes publicados, borradores abiertos, plantillas, turnos abiertos e intercambios existentes continúan funcionando de forma idéntica a la actual.
3. **Poblado Progresivo y Autónomo:**
   - Cada empresa cliente podrá dar de alta su propio catálogo corporativo y asociar requisitos a sus puestos de trabajo en el momento en que decida activar la gobernanza de certificaciones, a su propio ritmo y sin dependencias externas.

---

## 12. Decisiones Pendientes y Recomendaciones Concretas

1. **Política ante Vencimientos Intrajornada en Turnos Nocturnos:**
   - *Decisión Pendiente:* Permitir trabajar el turno completo si el colaborador inicia la jornada con la acreditación vigente, o exigir cobertura matemática hasta el final del turno.
   - *Recomendación Concreta:* **Exigir cobertura total ininterrumpida ($startsAt$ a $endsAt$).** Si una habilitación vence a las 23:59:59 del domingo, trabajar de madrugada el lunes sin habilitación legal expone a la empresa a contingencias regulatorias y de seguros laborales. La política adoptada es estricta, determinista y segura.
2. **Tratamiento de Publicaciones Futuras ante Revocaciones Administrativas:**
   - *Decisión Pendiente:* Cancelar automáticamente los turnos futuros del colaborador revocado o impedir la revocación mientras existan turnos publicados.
   - *Recomendación Concreta:* **Reflejar de inmediato la verdad administrativa real (`REVOKED`) sin alterar silenciosamente las publicaciones oficiales históricas ni vigentes.** El endpoint administrativo aplica la revocación al instante y devuelve en su respuesta un informe enriquecido (`complianceImpact`) con la cantidad y detalle de los turnos comprometidos a futuro. Se activa un seguimiento de regularización operativa en el sistema, y cualquier intento de publicar una nueva revisión de borrador sobre dichas semanas queda estrictamente bloqueado por el motor determinista hasta que el supervisor sustituya al colaborador.
3. **Plazo para Advertencia de Próximo Vencimiento:**
   - *Decisión Pendiente:* Definir el umbral de días para clasificar una acreditación como "Próxima a Vencer" (semáforo ámbar).
   - *Recomendación Concreta:* Adoptar un umbral estándar de **30 días de calendario**. Otorga tiempo suficiente a la administración para coordinar cursos de renovación o recertificaciones antes de que el motor comience a bloquear turnos futuros.
4. **Archivos Adjuntos de Acreditación (Diplomas, PDFs):**
   - *Decisión Pendiente:* Incluir almacenamiento de documentos o enlaces a archivos en esta versión.
   - *Recomendación Concreta:* **Excluir del alcance del Bloque 2.** El MVP ampliado se centra exclusivamente en la gobernanza operativa y la idoneidad temporal determinista. El almacenamiento binario de comprobantes documentales se abordará en una fase complementaria de gestión documental sin alterar el motor de validación.

---

## 13. Primer Bloque Propuesto (Paso a Paso Inmediato)

El trabajo comenzará de inmediato con la **Entrega 2.1: Modelo Relacional Flyway V36 y Repositorios JDBC**:

1. **Paso 1:** Redactar la migración Flyway `V36__certifications_and_position_requirements.sql` en `backend/src/main/resources/db/migration`, incorporando las 3 tablas, claves foráneas con `organization_id`, restricciones CHECK e índices filtrados.
2. **Paso 2:** Crear las entidades inmutables de dominio `Certification` y `EmployeeCertification` en el paquete `com.turnoshift.team.domain` o `com.turnoshift.certification.domain`.
3. **Paso 3:** Implementar las interfaces de repositorio y sus adaptadores Spring JDBC con RowMappers dedicados y gestión de `lock_version`.
4. **Paso 4:** Desarrollar la suite de pruebas de integración relacional con Testcontainers SQL Server (`CertificationsSchemaIT` y `JdbcCertificationRepositoryIT`), verificando claves foráneas, índices únicos filtrados y control de concurrencia optimista.
