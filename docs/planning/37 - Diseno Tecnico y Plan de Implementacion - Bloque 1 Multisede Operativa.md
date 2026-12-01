# 37 - Diseño Técnico y Plan de Implementación: Bloque 1 — Multisede Operativa (Corregido)

**Fecha:** 8 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Revisión 2)  
**Referencia:** Complementa y detalla el Bloque 1 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md)  
**Propósito:** Especificar la arquitectura de datos, lógica de dominio, control de acceso RBAC, protección cross-site de descansos y el plan de entregas incrementales para la multisede operativa en TurnoShift, garantizando total compatibilidad hacia atrás con las organizaciones y datos existentes.

---

## 1. Visión General y Principios de Diseño

El paso de una arquitectura mono-sede (`max_active_sites = 1`) a una **multisede operativa** permite a las organizaciones gestionar múltiples sucursales, locales o centros de trabajo, manteniendo el aislamiento multi-tenant, la seguridad del personal y la integridad histórica:

1. **Aislamiento Organizacional Inviolable:** La frontera multi-tenant sigue siendo estrictamente `organization_id`. Las sedes son subdivisiones operativas dentro de una misma empresa; jamás existe visibilidad ni contaminación de datos entre organizaciones distintas.
2. **Autorización Estricta en Backend:** La selección visual de sede en la interfaz gráfica jamás sustituye la verificación de permisos en el backend. Cada mutación y consulta valida que el actor tenga permisos sobre la sede requerida (`supervisor_site_scopes`).
3. **Protección Integral de la Persona (Cross-Site Safety) según Política Operativa:**
   - Un colaborador es una única persona física. El sistema impide que sea programado en turnos solapados en distintas sedes o con descansos inferiores al **descanso mínimo configurado en la política operativa de la organización** (`policy.minimumRestBetweenShifts()`).
   - **No se fija un valor arbitrario de 11 horas** en el motor ni se prohíbe automáticamente trabajar en dos sedes el mismo día. Si un colaborador realiza un turno de mañana en Sede A y un turno de tarde/noche en Sede B cumpliendo los descansos mínimos de la política y sin solapamiento, la planificación es matemáticamente válida.
   - El **tiempo de traslado físico entre sedes** se reconoce como una regla adicional independiente, pendiente de formalizar (matriz de tiempos de viaje entre sedes o colchón temporal), la cual complementará pero jamás sustituirá ni relajará las reglas de descanso reglamentario.
4. **Validación Cross-Site Basada Estrictamente en Compromisos Oficiales:**
   - Solo las **publicaciones oficiales vigentes** (`schedule_publications`) constituyen compromisos efectivos vinculantes.
   - Los borradores de trabajo (`schedule_drafts`) de otras sedes son privados, mutables e hipótesis en construcción. **Jamás se convierten silenciosamente en compromisos oficiales** que bloqueen la planificación de otros supervisores.
   - La prevención de colisiones por publicaciones simultáneas entre dos sedes se garantiza mediante serialización transaccional con el candado operativo de organización (`TurnoShift_OrgPlanning_<orgId>`). Al publicar, se revalida el borrador contra las publicaciones oficiales vigentes actualizadas de toda la empresa.
5. **Privacidad Estricta en Conflictos con Sedes no Autorizadas:**
   - Cuando un supervisor de Sede A intenta programar a un colaborador y existe una colisión con un compromiso oficial en Sede B (no autorizada para dicho supervisor), el sistema rechaza la asignación informando un **conflicto genérico sobre la propuesta propia** (ej. *"El turno propuesto presenta una incompatibilidad con un compromiso oficial preexistente del colaborador en otra sede de la organización"*).
   - **Prohibición de Horarios y Límites Calculados:** El mensaje **no mostrará horarios exactos del turno ajeno ni límites calculados** (como horas mínimas de inicio o máximas de fin derivadas del descanso) que permitan al supervisor deducir o reconstruir matemáticamente a qué hora entra o sale el colaborador en la otra sucursal. La privacidad operativa entre sedes es absoluta.
6. **No Atribución Retroactiva en Asistencia y Protección de Datos Personales:**
   - Los registros de asistencia (`attendance_records`) pertenecen al colaborador dentro de la organización.
   - **Jamás se atribuyen registros de asistencia pasados a una sede mediante la adscripción actual del colaborador.** Si un registro histórico no tiene sede explícita (`site_id IS NULL`), permanece como registro puro de organización.
   - Un supervisor solo puede consultar fichajes y reportes de jornadas explícitamente registradas en sus sedes autorizadas. Las jornadas sin sede o de sedes ajenas no son visibles para el supervisor, impidiendo la exposición de horas o rutinas del colaborador fuera del ámbito del supervisor. El `ADMINISTRADOR` es el único con visión global consolidada.
7. **Zona Horaria Organizacional Única como Alcance Inicial Estable:**
   - En la primera versión del Bloque 1, todas las sedes operativas comparten la zona horaria corporativa (`organizations.timezone_id`).
   - Se explicitan los límites técnicos y se pospone la heterogeneidad de husos horarios por sede para no desestabilizar la definición semanal ($W_{start}$ a $W_{end}$), el portal del colaborador y las exportaciones de asistencia.
8. **Compatibilidad Incremental Estricta:**
   - Ninguna organización existente sufre regresiones. Las llamadas mono-sede existentes (`findActiveSiteByOrganizationId`) se mapean determinísticamente a la **sede principal activa** (`is_primary = 1`).
   - La operación multisede efectiva permanecerá estrictamente bloqueada hasta completar permisos, consumidores y validación cross-site, incluida la Entrega 1.4.

---

## 2. Modelo de Datos y Esquema Relacional

```mermaid
erDiagram
    organizations ||--o{ sites : "tiene"
    organizations ||--o{ employees : "emplea"
    organizations ||--o{ app_users : "gestiona"
    sites ||--o{ employees : "adscripción principal"
    employees ||--o{ employee_site_authorizations : "sedes secundarias autorizadas"
    sites ||--o{ employee_site_authorizations : "autoriza"
    app_users ||--o{ supervisor_site_scopes : "alcance supervisión"
    sites ||--o{ supervisor_site_scopes : "asignada a"
    sites ||--o{ schedules : "cuadrantes por sede"
    schedules ||--o{ schedule_drafts : "borradores"
    schedules ||--o{ schedule_publications : "publicaciones oficiales"

    sites {
        UUID id PK
        UUID organization_id FK
        VARCHAR code
        NVARCHAR name
        VARCHAR timezone_id "NULL = hereda org"
        BIT is_active
        BIT is_primary
        BIGINT lock_version
    }

    employee_site_authorizations {
        UUID organization_id FK
        UUID employee_id FK
        UUID site_id FK
        DATETIMEOFFSET authorized_at
        UUID authorized_by_user_id FK
    }

    supervisor_site_scopes {
        UUID organization_id FK
        UUID user_id FK
        UUID site_id FK
        DATETIMEOFFSET assigned_at
        UUID assigned_by_user_id FK
    }
```

### 2.1 Modificaciones sobre Tablas Existentes

#### 1. Tabla `organizations`:
- Se elimina la restricción CHECK `chk_organizations_max_active_sites_one` (que limitaba `max_active_sites = 1`).
- Se mantiene `max_active_sites INT NOT NULL DEFAULT 1` como capacidad de licencia contratada (con restricción `max_active_sites >= 1`).

#### 2. Tabla `sites`:
- Se elimina el índice único filtrado `uix_sites_org_single_active` (que forzaba una sola sede con `is_active = 1`).
- Se añade `is_primary BIT NOT NULL DEFAULT 0` para distinguir la sede principal de la empresa.
- Se crea el índice único filtrado:
  ```sql
  CREATE UNIQUE INDEX uix_sites_org_single_primary
  ON sites (organization_id)
  WHERE is_primary = 1;
  ```
  Esto garantiza a nivel de motor exactamente una sede principal por organización.
- Se añade el índice de búsqueda operativa:
  ```sql
  CREATE INDEX ix_sites_org_active
  ON sites (organization_id, is_active);
  ```
- Se añade la columna `timezone_id VARCHAR(64) NULL`:
  - En la primera versión de multisede, este campo permanece `NULL` o hereda el valor de `organizations.timezone_id`. Toda la operativa semanal y de reportes se ejecuta bajo la zona horaria organizacional única.

### 2.2 Nuevas Tablas de Relación y Alcance

#### 1. Tabla `employee_site_authorizations` (Adscripciones Secundarias):
Habilita al colaborador para prestar servicios y ser planificado en sedes distintas a su sede principal:
```sql
CREATE TABLE employee_site_authorizations (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    site_id                 UNIQUEIDENTIFIER    NOT NULL,
    authorized_at           DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    authorized_by_user_id   UNIQUEIDENTIFIER    NOT NULL,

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
```

#### 2. Tabla `supervisor_site_scopes` (Alcance de Supervisores por Sede):
Delimita explícitamente sobre qué sedes tiene autoridad un usuario con rol `SUPERVISOR`:
```sql
CREATE TABLE supervisor_site_scopes (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    user_id                 UNIQUEIDENTIFIER    NOT NULL,
    site_id                 UNIQUEIDENTIFIER    NOT NULL,
    assigned_at             DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    assigned_by_user_id     UNIQUEIDENTIFIER    NOT NULL,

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
```

---

## 3. Matriz de Propiedad de Datos: Colaborador vs. Sede

| Entidad / Dominio | Pertenencia Primaria | Relación con la Sede | Justificación Técnica y Regla de Privacidad |
| :--- | :--- | :--- | :--- |
| **Colaborador (`employees`)** | **Organización** | Sede principal (`site_id`) + Sedes secundarias (`employee_site_authorizations`) | Una sola persona física y un único contrato con la empresa. Puede estar habilitado en una o varias sedes. |
| **Horario Personal (`/my/schedule`)** | **Colaborador** | Muestra turnos de todas las sedes con indicación de `siteCode` y `siteName` | El colaborador tiene derecho a ver su semana completa de trabajo unificada. |
| **Control de Asistencia (`attendance_records`)** | **Colaborador** | `site_id` opcional explícito; **sin inferencia automática** | **Regla inmutable:** Un marcaje histórico o actual sin sede física informada pertenece a la organización, jamás se imputa dinámicamente a la sede principal del colaborador. |
| **Cuadrantes y Borradores (`schedules`, `drafts`)** | **Sede** | `(organization_id, site_id, week_start)` | Cada local físico planifica sus propios turnos de operación. |
| **Requisitos de Dotación y Cobertura** | **Sede** | `site_id` obligatorio | La dotación mínima responde a la demanda física del local. |
| **Turnos Abiertos / Vacantes** | **Sede** | `site_id` obligatorio | La vacante pertenece a un local. Solo pueden postularse quienes tengan adscripción o habilitación en dicha sede. |
| **Intercambios de Turnos (`swaps`)** | **Colaboradores** | Restringidos a la **misma sede** en fase 1 | Se mantiene dentro de la misma sede para no requerir flujos de aprobación cruzada entre supervisores distintos. |
| **Indisponibilidades y Ausencias** | **Colaborador** | Bloqueo en **todas las sedes** | Una ausencia médica o legal de la persona física impide su programación en cualquier local de la organización. |
| **Plantillas de Turnos (`templates`)** | **Sede** | `site_id` obligatorio | Patrón de horarios de apertura y puestos propio de cada sucursal. |
| **Reportes de Horas de Asistencia** | **Colaborador / Sede** | Filtrable por sede autorizada; consulta global solo para Administrador | El supervisor solo ve horas de sus sedes asignadas. No tiene visibilidad de jornadas sin sede ni de otras sucursales. |

---

## 4. Asistencia, Reportes Operativos y Protección de Datos Personales

### 4.1 Tratamiento de Jornadas sin Sede Explícita
1. **Historial Preexistente:** En el modelo actual (`V30`), `attendance_records` registra `(organization_id, id, employee_id, clock_in_at, clock_out_at, status)` sin campo `site_id`. Esos registros representan tiempo efectivamente trabajado en la organización.
2. **Prohibición de Atribución Dinámica:** El sistema **no imputa retrospectivamente** esos registros a la sede principal del colaborador (`employee.site_id`). Si el colaborador Juan pertenecía a Sede Norte y fue reasignado a Sede Sur, sus jornadas históricas no deben cambiar de sede.
3. **Fichajes Futuros:** Cuando se incorpore la captura de sede en asistencia, será un dato explícito proveniente del punto de fichaje (quiosco, geolocalización o terminal). Si no se suministra sede en el marcaje, el registro queda registrado con `site_id = NULL` ("Sede no especificada").

### 4.2 Visibilidad y Alcance del Supervisor en Asistencia
- **Principio de Mínimo Privilegio:** Un supervisor solo está autorizado a gestionar y conocer la actividad laboral ocurrida dentro de su ámbito territorial/funcional (`supervisor_site_scopes`).
- **Jornadas con Sede Explícita:**
  - Si una jornada tiene `site_id = Sede A` y el Supervisor está asignado a Sede A $\rightarrow$ Visible para consulta, revisión y corrección auditada.
  - Si una jornada tiene `site_id = Sede B` y el Supervisor NO está asignado a Sede B $\rightarrow$ **Totalmente invisible para el supervisor.** No aparece en listados, filtros ni totales del reporte de horas.
- **Jornadas sin Sede Explícita (`site_id IS NULL`):**
  - **No son visibles para los supervisores.** No pueden ser consultadas ni corregidas por supervisores, ya que el sistema no puede acreditar que ocurrieron bajo su responsabilidad.
  - **Exclusividad del Administrador:** Solo el rol `ADMINISTRADOR` (con alcance global corporativo) puede consultar jornadas no asignadas a sede, revisar solicitudes de corrección sobre ellas y ver el reporte de horas global sin filtro de sede.
- **Protección contra Fuga en Totales de Reporte:**
  - En el reporte operativo de horas por colaborador, cuando un supervisor consulta un rango de fechas, los cálculos (tiempo registrado, jornadas cerradas, jornadas corregidas) se calculan **únicamente sobre las jornadas ocurridas en las sedes que dicho supervisor tiene autorizadas**.
  - No se muestra el total global de la empresa ni se revela si el colaborador completó horas adicionales en otras sucursales, protegiendo la intimidad y la confidencialidad de la actividad del personal en otros centros.

---

## 5. Validación Cross-Site: Descansos, Compromisos Oficiales y Concurrencia

### 5.1 Reglas de Descanso y Jornadas Multisede
- **Descanso Mínimo según Política:** Se evalúa estrictamente el descanso configurado en la política de la organización (`policy.minimumRestBetweenShifts()`). Se elimina cualquier valor fijo codificado en el motor.
- **Permisión de Múltiples Sedes en el Mismo Día:** No existe prohibición automática de programar a un colaborador en dos sedes el mismo día. Si un turno en Sede A termina a las 14:00 y un turno en Sede B inicia a las 16:00, no hay solapamiento temporal. Si la política exige descanso interjornada únicamente entre días distintos o un intervalo mínimo entre turnos, se aplica exactamente la regla formalizada.
- **Tiempo de Traslado entre Sedes (Regla Pendiente):** Se deja explícitamente formalizado que el desplazamiento físico entre locales es una regla de negocio futura complementaria (ej. matriz de tiempos mínimos de traslado en minutos según la distancia entre centros). Esta regla operará como una restricción adicional, pero jamás sustituirá el cumplimiento de los descansos mínimos obligatorios.

### 5.2 Compromisos Oficiales vs. Borradores de Otras Sedes
- **Solo las Publicaciones Vigentes son Vinculantes:**
  - Cuando el Supervisor A planifica en Sede A, el motor de validación contrasta sus asignaciones contra:
    1. Las asignaciones de su propio borrador en Sede A.
    2. Las **publicaciones oficiales vigentes** (`schedule_publications`) de todas las demás sedes de la organización.
  - **Los borradores de otras sedes NO son compromisos:** Si el Supervisor B tiene a Juan en un borrador abierto en Sede B, dicho borrador no bloquea al Supervisor A. Un borrador es una propuesta provisional de trabajo que puede ser descartada o editada en cualquier momento.
  - **Aviso Informativo Opcional (No Bloqueante):** La UI puede mostrar una advertencia contextual si detecta que otra sede tiene al mismo colaborador en un borrador abierto, pero el motor determinista no genera un error de validación bloqueante por este motivo.

### 5.3 Concurrencia y Prevención de Publicaciones Incompatibles
¿Qué sucede si Supervisor A (Sede A) y Supervisor B (Sede B) tienen borradores con turnos simultáneos para Juan e intentan publicar al mismo tiempo?
1. **Candado Operativo Exclusivo Organizacional (`sp_getapplock`):**
   - El caso de uso `PublishScheduleDraftUseCase` ya implementa la adquisición del candado exclusivo de aplicación a nivel de organización: `TurnoShift_OrgPlanning_<organizationId>`.
   - Por tanto, dos publicaciones dentro de la misma empresa **jamás se ejecutan en paralelo**. La segunda publicación espera o se serializa obligatoriamente.
2. **Revalidación Estricta Pre-Persistencia:**
   - La primera publicación en adquirir el candado (ej. Sede B) se valida, se sella y sus turnos pasan a ser compromisos oficiales publicados (`schedule_publications` + `publication_assignments`). El candado se libera al terminar la transacción.
   - Cuando la segunda publicación (Sede A) adquiere el candado e ingresa a su transacción:
     - El motor de validación (`ScheduleValidationEngine`) consulta las publicaciones oficiales vigentes actualizadas de todas las sedes.
     - Detecta que Juan ahora tiene un compromiso oficial publicado en Sede B que genera solapamiento (`SHIFT_OVERLAP`) o vulnera el descanso mínimo (`MINIMUM_REST_VIOLATION`).
     - La publicación de Sede A es **rechazada de inmediato** con `PublicationBlockedByErrorsException` (HTTP 409/422).
   - **Resultado:** Es físicamente imposible que dos publicaciones concurrentes generen colisiones en la base de datos.

### 5.4 Formateo de Conflicto con Preservación Estricta de Privacidad
Cuando el Supervisor A recibe un rechazo por colisión con un compromiso oficial de una sede que no tiene autorizada:
- **Restricción Genérica sobre la Asignación en Edición:**
  - El error no expone la ficha del turno ajeno, su horario de inicio/fin, sus notas ni el local donde se desempeña.
  - **Tampoco expone límites calculados** (como horas mínimas de inicio o máximas de fin derivadas del descanso reglamentario) que permitan al supervisor reconstruir matemáticamente el turno ajeno.
  - El mensaje comunica un conflicto genérico sobre la propuesta propia:
  ```json
  {
    "type": "/problems/schedule-conflict",
    "title": "Incompatibilidad de horario con otra sede",
    "status": 422,
    "code": "CROSS_SITE_SCHEDULE_CONFLICT",
    "detail": "El turno propuesto presenta una incompatibilidad de disponibilidad o descanso obligatorio con un compromiso oficial preexistente del colaborador en otra sede de la organización.",
    "employeeId": "e3b0c442-98fc-1c14-9afbf4c8996fb924",
    "candidateShiftId": "turno-propuesto-123",
    "resolutionGuidance": "Modifique el turno propuesto o seleccione a otro colaborador disponible."
  }
  ```
  - Esto salvaguarda la confidencialidad de la operación de las otras sedes frente a sondeos deliberados.

---

## 6. Zonas Horarias: Análisis de Impacto y Recomendación

### 6.1 Impacto de Zonas Horarias Heterogéneas por Sede
Introducir una zona horaria distinta para cada sede física genera complejidades profundas en todo el sistema:

1. **Límites Semanales del Cuadrante ($W_{start}$ a $W_{end}$):**
   - Actualmente, la semana de planificación inicia el lunes a las 00:00:00 local y termina el siguiente lunes a las 00:00:00 local exclusivo, convirtiéndose a instantes UTC.
   - Si Sede Madrid está en `Europe/Madrid` (UTC+1/+2) y Sede Bogotá en `America/Bogota` (UTC-5), la "Semana del 16 de noviembre" representa intervalos UTC desfasados por 6 o 7 horas.
   - Un turno planificado para el lunes a las 02:00 UTC en Madrid pertenece a la semana en curso; en Bogotá ese mismo instante aún corresponde al domingo de la semana anterior.
2. **Horario Personal Consolidado (`/my/schedule`):**
   - Si un colaborador tiene turnos en ambas sedes, ¿en qué zona horaria se le presenta el calendario?
   - Si se muestra en su hora local de dispositivo, un turno de 08:00 a 16:00 en Madrid se renderizaría como 02:00 a 10:00 para un colaborador ubicado temporalmente en Colombia, induciendo a errores operativos.
3. **Reportes Operativos de Horas y Exportaciones Excel:**
   - La agregación diaria de horas (00:00 a 24:00) depende del inicio y fin del día civil local.
   - Si un reporte consolida horas de sedes con husos distintos, no existe una medianoche común, forzando a particionar turnos o definir una zona de reporte arbitraria.
4. **Turnos de Frontera ($W-1, W+1$):**
   - Los turnos que cruzan la medianoche del domingo al lunes requieren alineación exacta de fronteras temporales para calcular descansos interjornada.

### 6.2 Recomendación Técnica y Límites de la Primera Versión
- **Recomendación:** **Zona Horaria Organizacional Única para el Bloque 1.**
  - Todas las sedes de la organización operan bajo la misma zona horaria oficial corporativa (`organizations.timezone_id`).
  - La columna `timezone_id` en `sites` se define como nullable y, si no se especifica, hereda el huso horario corporativo. En esta primera versión, el sistema valida que cualquier sede creada comparta o herede la zona corporativa.
  - **Límites Explícitos del MVP Ampliado:**
    - Diseñado para organizaciones con múltiples locales en el mismo país o huso horario (ej. cadenas de retail, franquicias de restauración, hospitales con sedes en la misma región).
    - No admite sedes en husos horarios diferentes en esta fase; la multisede internacional o intercontinental queda diferida como una evolución posterior que requerirá rediseño integral de la representación de cuadrantes en el calendario del colaborador y exportaciones.

---

## 7. Compatibilidad Incremental: Catálogo de Consumidores de `findActiveSiteByOrganizationId`

### 7.1 Catálogo Exhaustivo de Puntos de Llamada Actuales
Se han identificado 13 clases del backend que invocan `findActiveSiteByOrganizationId` o `findActiveSiteByOrganizationIdWithLock`:

| Consumidor | Archivo | Método Invocado | Uso Actual | Adaptación Requerida |
| :--- | :--- | :--- | :--- | :--- |
| **Configuración Org** | `GetOrganizationConfigurationUseCase.java:41` | `findActiveSiteByOrganizationId` | Consulta de sede activa única | Cambia a `findPrimarySiteByOrganizationId` |
| **Nombre Sede** | `UpdateActiveSiteNameUseCase.java:36` | `findActiveSiteByOrganizationId` | Actualiza nombre de sede única | Cambia a endpoint explícito por `siteId` |
| **Mi Horario** | `GetMyWeeklyScheduleUseCase.java:70` | `findActiveSiteByOrganizationId` | Obtiene sede para semana de horario | Debe consultar turnos consolidados de todas las sedes |
| **Crear Requisito** | `CreateStaffingRequirementUseCase.java:57` | `findActiveSiteByOrganizationId` | Fallback si `siteId` es nulo | Requiere `siteId` obligatorio y validado en scope |
| **Evaluar Cobertura** | `EvaluateOperationalCoverageUseCase.java:115` | `findActiveSiteByOrganizationId` | Fallback si `siteId` es nulo | Requiere `siteId` obligatorio y validado en scope |
| **Listar Requisitos** | `GetStaffingRequirementsUseCase.java:51` | `findActiveSiteByOrganizationId` | Fallback si `siteId` es nulo | Requiere `siteId` obligatorio y validado en scope |
| **Controlador Plantillas** | `PlanningTemplateController.java:120, 180` | `findActiveSiteByOrganizationId` | Resuelve sede para crear/aplicar plantilla | Requiere `siteId` explícito en request |
| **Controlador Planificación**| `SchedulePlanningController.java:185, 245, 339` | `findActiveSiteByOrganizationId` | Resuelve sede para cuadrante semanal | Requiere `siteId` explícito y validado en scope |
| **Controlador Cobertura** | `StaffingCoverageController.java:152, 233, 494` | `findActiveSiteByOrganizationId` | Resuelve sede para dotación y cobertura | Requiere `siteId` explícito y validado en scope |
| **Crear Swap** | `CreateSwapRequestUseCase.java:115` | `findActiveSiteByOrganizationId` | Valida sede del turno a intercambiar | Valida que los turnos pertenezcan a la misma sede |
| **Candidatos Swap** | `GetSwapCandidatesUseCase.java:52` | `findActiveSiteByOrganizationId` | Busca colaboradores de la misma sede | Filtra colaboradores asignados a la sede del turno |
| **Crear Colaborador** | `CreateEmployeeUseCase.java:52` | `findActiveSiteByOrganizationId` | Asigna sede principal por defecto | Asigna `siteId` explícito o principal por defecto |
| **Importar Colaboradores** | `ImportEmployeesUseCase.java:193` | `findActiveSiteByOrganizationIdWithLock` | Bloquea sede activa para validar importación | Bloquea y asigna sede explícita o principal |

### 7.2 Comportamiento durante las Entregas 1.1 y 1.2
Para evitar cualquier rotura durante las entregas iniciales:
1. **Comportamiento Determinista de `findActiveSiteByOrganizationId`:**
   - La consulta SQL se ajusta para filtrar estrictamente por la **sede principal activa**:
     ```sql
     SELECT id, code, name, lock_version
     FROM sites
     WHERE organization_id = ?
       AND is_active = 1
       AND is_primary = 1;
     ```
   - Al existir la restricción `uix_sites_org_single_primary`, esta consulta siempre devuelve un único registro determinista.
   - Todos los casos de uso existentes continúan funcionando de forma idéntica sobre la sede principal sin percibir cambios de esquema.

2. **Gating de Operación Multisede (Candado de Activación):**
   - **La operación multisede permanecerá bloqueada hasta completar permisos, consumidores y validación cross-site, incluida la Entrega 1.4.**
   - En las Entregas 1.1 y 1.2, el sistema y la API/UI no habilitan la creación u operación multisede en producción; las consultas resuelven exclusivamente la sede principal activa.
   - La activación y uso operativo de múltiples sedes concurrentes solo se habilita una vez que la adaptación de consumidores, el control RBAC (`supervisor_site_scopes`) y el motor determinista de validación cross-site con protección de privacidad estén 100% completados y verificados al cierre de la Entrega 1.4.

---

## 8. Plan de Implementación Incremental en 4 Entregas

```mermaid
flowchart TD
    E1["Entrega 1.1: Esquema Relacional Multisede y Migración Compatible\n(DDL, índices, tablas asociativas, preservación de datos)"] --> E2["Entrega 1.2: Gestión Administrativa de Sedes y Asignación de Alcance\n(Endpoints CRUD sedes, scopes supervisor, adscripciones, UI Admin)"]
    E2 --> E3["Entrega 1.3: Selección Explícita y Autorización RBAC en Planificación\n(siteId obligatorio, guardias de seguridad en backend, conmutador UI)"]
    E3 --> E4["Entrega 1.4: Validación Cross-Site de Descansos y Privacidad\n(Motor determinista multisede, candado de publicación, Mi Horario)"]
```

### Entrega 1.1: Esquema Relacional Multisede y Migración Compatible
- **Alcance:**
  - Migración DDL/DML incremental Flyway:
    - Retiro de `chk_organizations_max_active_sites_one` y de `uix_sites_org_single_active`.
    - Añadido de `is_primary BIT NOT NULL DEFAULT 0` con índice único filtrado `uix_sites_org_single_primary`.
    - Añadido de `timezone_id VARCHAR(64) NULL` en `sites`.
    - Creación de tablas `employee_site_authorizations` y `supervisor_site_scopes`.
    - Creación de índice `ix_sites_org_active ON sites (organization_id, is_active)`.
  - Migración de datos preexistentes:
    - Marcado de la sede activa existente de cada organización como `is_primary = 1`.
    - Creación automática de autorizaciones en `employee_site_authorizations` para la sede actual de cada colaborador.
    - Creación automática de scopes en `supervisor_site_scopes` para los supervisores existentes sobre la sede actual.
  - Ajuste en `JdbcOrganizationConfigurationRepository` para que `findActiveSiteByOrganizationId` filtre por `is_primary = 1`.
- **Pruebas Focalizadas:**
  - Persistencia IT: inserción de múltiples sedes activas en la misma empresa.
  - Integridad IT: rechazo a nivel de base de datos de dos sedes principales activas en la misma empresa.
  - Compatibilidad IT: verificación de que las organizaciones existentes mantienen sus relaciones íntegras.
- **Criterio de Aceptación:**
  - La migración corre limpiamente y las suites de pruebas de persistencia existentes (`OrganizationsSitesSchemaIT`, `EmployeePersistenceIT`, `SchedulePlanningPersistenceIT`) pasan al 100%.

### Entrega 1.2: Gestión Administrativa de Sedes y Asignación de Alcance
- **Alcance:**
  - Endpoints administrativos (`/api/v1/organization/sites`):
    - `GET /api/v1/organization/sites`: Listado de sedes de la organización.
    - `POST /api/v1/organization/sites`: Creación de nueva sede (código, nombre, dirección opcional). Valida `max_active_sites`.
    - `PUT /api/v1/organization/sites/{siteId}`: Edición de datos de sede bajo `expectedLockVersion`.
    - `PATCH /api/v1/organization/sites/{siteId}/status`: Activación/desactivación lógica (`is_active`). Valida que no existan borradores abiertos ni publicaciones vigentes/futuras (`HTTP 409 SITE_HAS_PENDING_COMMITMENTS`).
    - `PUT /api/v1/organization/supervisors/{userId}/site-scopes`: Asignación de sedes autorizadas al supervisor.
    - `POST /api/v1/employees/{employeeId}/site-authorizations`: Habilitación de sedes secundarias para el colaborador.
  - Frontend: Sección de gestión de sedes en la pantalla de administración y configuración de scopes en la gestión de equipo.
- **Pruebas Focalizadas:**
  - Controller tests y Casos de Uso: creación de sedes, validación de límite de licencia, rechazo de desactivación si existen cuadrantes vigentes o borradores abiertos.
- **Criterio de Aceptación:**
  - El administrador puede registrar una segunda sede secundaria y asignar el alcance de supervisión a un usuario supervisor desde la API y la UI.

### Entrega 1.3: Selección Explícita y Autorización RBAC en Planificación y Cobertura
- **Alcance:**
  - Modificación de los endpoints de planificación, cobertura y plantillas (`SchedulePlanningController`, `StaffingCoverageController`, `PlanningTemplateController`):
    - El parámetro `siteId` pasa a ser obligatorio.
    - Guardia de seguridad RBAC: si el actor tiene rol `SUPERVISOR`, se verifica que `siteId` forme parte de sus sedes asignadas en `supervisor_site_scopes`. Si no, retorna de inmediato `HTTP 403 SITE_ACCESS_DENIED`.
  - Frontend: Conmutador de sede en la cabecera de `/app/planificacion`, cargando únicamente las sedes autorizadas para el usuario activo.
- **Pruebas Focalizadas:**
  - Security / Controller tests:
    - Supervisor intenta consultar o mutar cuadrante de sede no asignada $\rightarrow$ HTTP 403.
    - Supervisor consulta cuadrante de sede asignada $\rightarrow$ HTTP 200.
    - Administrador consulta cualquier sede $\rightarrow$ HTTP 200.
- **Criterio de Aceptación:**
  - Ningún supervisor puede acceder a la planificación ni requisitos de una sede ajena, y las selecciones de sede son validadas contractualmente en el backend.

### Entrega 1.4: Validación Cross-Site de Descansos, Compromisos Oficiales y Privacidad
- **Alcance:**
  - Ampliación de `PlanningContextSnapshotPort` y `JdbcPlanningContextSnapshotAdapter` para cargar turnos publicados del colaborador en todas las sedes de la empresa.
  - `ScheduleValidationEngine`:
    - Detección de solapamiento (`SHIFT_OVERLAP`) y descanso insuficiente (`MINIMUM_REST_VIOLATION`) contra compromisos oficiales publicados en otras sedes, según la política operativa.
    - Eliminación de referencias a valores fijos de descanso y permisión de turnos en distintas sedes el mismo día si no hay solapamiento y se cumplen descansos.
  - Concurrencia de publicaciones: serialización garantizada por `TurnoShift_OrgPlanning_<organizationId>` y revalidación estricta antes de persistir la publicación oficial.
  - Formateo de errores con preservación estricta de privacidad (restricción descrita sobre la propuesta del supervisor, sin divulgar horarios completos, notas ni clientes de otras sedes).
  - Consulta consolidada en `/api/v1/my/schedule`: devuelve turnos de todas las sedes con indicación de su sede respectiva.
- **Pruebas Focalizadas:**
  - Motor determinista unitario: colisión cross-site de solapamiento y descanso mínimo según política.
  - Prueba de concurrencia: dos intentos simultáneos de publicación de sedes distintas con el mismo colaborador se serializan y el segundo se bloquea si colisiona.
  - Prueba de privacidad: comprobación de que el payload del error de validación no revela datos confidenciales ni horarios ajenos.
- **Criterio de Aceptación:**
  - Un supervisor no puede publicar un cuadrante que comprometa el descanso reglamentario o la presencia de un colaborador que ya tenga un turno oficial en otra sede, recibiendo un mensaje accionable y protegido.

---

## 9. Decisiones Pendientes y Recomendaciones Concretas

1. **Tiempo de Desplazamiento Físico entre Sedes:**
   - *Decisión Pendiente:* Definir la fórmula o matriz de tiempos de viaje entre sedes (ej. margen fijo de $N$ minutos o matriz origen-destino).
   - *Recomendación Concreta:* En esta primera fase, aplicar estrictamente las reglas de solapamiento temporal y el descanso mínimo configurado en la política operativa, permitiendo turnos en dos sedes el mismo día siempre que no intersecten. Formalizar el tiempo de traslado como un parámetro de configuración complementario en una fase posterior.
2. **Jornadas de Asistencia sin Sede y Alcance de Supervisores:**
   - *Decisión Pendiente:* Cómo gestionar la regularización de marcajes históricos o entradas sin sede declarada.
   - *Recomendación Concreta:* Mantener los registros sin sede (`site_id IS NULL`) como pertenecientes exclusivamente al ámbito organizacional. Los supervisores solo visualizan y corrigen jornadas con sede explícitamente autorizada. Las jornadas huérfanas solo pueden ser auditadas y corregidas por el `ADMINISTRADOR`.
3. **Zona Horaria Heterogénea por Sede:**
   - *Decisión Pendiente:* Soportar sedes con diferentes husos horarios en la misma empresa.
   - *Recomendación Concreta:* Mantener la **zona horaria corporativa única** (`organizations.timezone_id`) para todas las sedes en el Bloque 1. Registrar este límite en la documentación del producto y diferir el soporte multizona para una fase posterior donde se rediseñe la representación semanal de cuadrantes.
4. **Intercambios Supervisados entre Distintas Sedes:**
   - *Decisión Pendiente:* Permitir que un colaborador de Sede A intercambie un turno con un colaborador de Sede B.
   - *Recomendación Concreta:* Restringir inicialmente los intercambios a turnos de la **misma sede**. Los intercambios cross-site requieren un flujo complejo de doble aprobación entre supervisores de distintos locales que se abordará en una etapa posterior.
