# 41 - Diseño Técnico y Plan de Implementación: Bloque 5 - Cesión Unilateral de Turnos y Bolsa de Cobertura

**Fecha:** 12 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Propuesta de Arquitectura)  
**Referencia:** Complementa y detalla la Sección 3.3 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md), integrándose con la gobernanza multisede ([Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md)), el subsistema de certificaciones obligatorias ([Documento 38](38%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%202%20Certificaciones%20y%20Acreditaciones.md)), la preservación de pausas planificadas ([Documento 39](39%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%203%20Pausas%20y%20Descansos%20Intrajornada.md)), el candado operativo de planificación (`PlanningOperationalLockPort`), el motor de validación de cuadrantes (`ScheduleValidationEngine`) y los flujos existentes de intercambios (`V20`) y turnos abiertos (`V23`/`V24`).  
**Propósito:** Especificar la arquitectura de datos relacionales, lógica de dominio, validación en dos fases, control de concurrencia pesimista/optimista, reasignación atómica con conservación de pausas, trazabilidad de auditoría, interfaz de usuario y el plan de entregas incrementales para la **Cesión Unilateral de Turnos (Shift Drop / Shift Giveaway)** y la **Bolsa Interna de Cobertura** en TurnoShift.

---

## 1. Visión General, Invariantes y Principios de Diseño

En organizaciones que operan con turnos intensivos o continuos (retail, logística, restauración, salud, seguridad), las necesidades imprevistas de los trabajadores exigen mecanismos ágiles para liberar turnos asignados sin recurrir a la informalidad ni desmantelar la cobertura de los locales.

TurnoShift ya cuenta con dos subsistemas afines pero con semánticas operativas distintas:
- **Intercambios Supervisados (Shift Swaps, `V20`):** Operación bilateral simétrica ($1 \leftrightarrow 1$) donde dos trabajadores acuerdan permutarse turnos específicos de mutuo acuerdo.
- **Turnos Abiertos (Open Shifts, `V23`/`V24`):** Operación unilateral ($0 \rightarrow 1$) donde el planificador publica una vacante desierta para que colaboradores voluntarios se postulen.

El **Bloque 5 (Cesión Unilateral y Bolsa de Cobertura)** resuelve la necesidad intermedia ($1 \rightarrow 0 \rightarrow 1'$): un colaborador que ya tiene un turno publicado solicita liberarse de él sin tener un sustituto pactado de antemano. El turno se publica en una **Bolsa de Cobertura** accesible a compañeros elegibles de la organización; uno o varios se postulan como candidatos; y el supervisor adjudica la cobertura reasignando formalmente el turno.

```mermaid
flowchart TD
    subgraph P1["1. Responsabilidad Activa del Titular"]
        M1["El turno permanece asignado al titular original<br/>en el cuadrante oficial hasta la aprobación final"]
    end
    subgraph P2["2. Exposición Competitiva en Bolsa"]
        M2["Bolsa de Cobertura visible a personal habilitado<br/>Modelo 1-a-N de postulaciones voluntarias"]
    end
    subgraph P3["3. Validación en Doble Barrera"]
        M3["Filtro preventivo al postular + Re-evaluación<br/>exhaustiva determinista al aprobar"]
    end
    subgraph P4["4. Candado y Reasignación Atómica"]
        M4["sp_getapplock exclusivo + nueva revisión oficial<br/>Preservación incondicional de pausas planificadas"]
    end
    subgraph P5["5. Exclusividad y Anti-Carreras"]
        M5["Candado de asignación (reserva)<br/>Imposibilidad de doble cesión o cesión+swap"]
    end
    subgraph P6["6. Trazabilidad y Deduplicación"]
        M6["Auditoría inmutable de eventos (shift_drop_events)<br/>Notificaciones dirigidas y deduplicadas"]
    end

    P1 --- P2 --- P3 --- P4 --- P5 --- P6
```

### 1.1 Invariantes Críticas No Negociables de la Cesión

1. **Invariante de Responsabilidad Activa del Titular:**  
   El turno publicado **no se desasigna, no se elimina ni pasa a un estado 'huérfano' en la publicación vigente al solicitar la cesión**. En la base de datos oficial, en los reportes de dotación y en el portal del colaborador (`/app/mi-horario`), el turno permanece formal y operativamente asignado al titular con el distintivo:  
   $$\text{"Cesión Solicitada (Responsabilidad Activa)"}$$  
   Si ningún compañero se postula, si la solicitud expira o si el supervisor rechaza la cesión, **el titular sigue siendo el responsable legal y laboral de cubrir la jornada**. La titularidad solo se transfiere cuando la aprobación del supervisor se consolida en una nueva revisión de publicación oficial.
2. **Invariante de Exclusividad de Asignación (Anti-Doble Disposición):**  
   Una asignación publicada (`assignment_id`) no puede estar simultáneamente involucrada en más de una solicitud activa:
   - No puede existir más de una solicitud de cesión activa para el mismo `assignment_id` (garantizado en base de datos mediante la clave primaria en `shift_drop_reservations`).
   - Una asignación que se encuentra reservada en `swap_assignment_reservations` (intercambio en curso) no puede solicitar cesión.
   - Una asignación con cesión activa (`shift_drop_reservations`) no puede ser propuesta para un intercambio bilateral.
   
   > [!IMPORTANT]
   > **Gobierno de Exclusividad Bidireccional en Entrega 5.3:**  
   > La exclusividad recíproca entre cesiones e intercambios se aplicará formalmente en la capa de casos de uso en la **Entrega 5.3**, consultando ambas tablas (`shift_drop_reservations` y `swap_assignment_reservations`) **bajo el mismo candado operativo de planificación (`PlanningOperationalLockPort.acquirePlanningLock(organizationId)`)** tanto al crear una cesión (`CreateShiftDropRequestUseCase`) como al crear un intercambio (`CreateSwapRequestUseCase`), asegurando serialización estricta y prevención absoluta de carreras.
3. **Invariante de Reasignación con Conservación de Identidad, Pausas e Inmutabilidad Histórica:**  
   Al aprobarse la cobertura:
   - Se mantiene el mismo `assignment_id` en el cuadrante (no se destruye el turno ni se genera un identificador nuevo de asignación).
   - Se emite una nueva revisión (`AssignmentRevision`) con el correlativo siguiente (`revision_number = previous + 1`) y el identificador del nuevo titular (`employee_id = candidateId`).
   - **Se conservan intactas todas las pausas planificadas asociadas al turno (`assignment_revision_breaks`)**, replicándolas para la nueva revisión.
   - **Inmutabilidad y Preservación de Enlaces de Publicaciones Previas:** La aprobación de la cesión **inserta los enlaces correspondientes en la nueva publicación oficial (`publication_assignments` con `publication_id = newPublicationId`), vinculando el `assignment_id` a su nueva revisión**, mientras que **conserva totalmente intactos e inmutables los enlaces de la publicación anterior (`publication_assignments` con `publication_id = previousPublicationId`)**. De este modo, la auditoría histórica de cuadrantes pasados refleja con fidelidad quién era el titular en cada versión del horario sin alteraciones retroactivas.
4. **Invariante de Aprobación bajo Candado Operativo de Planificación:**  
   La aprobación de la cesión muta el cuadrante oficial de la organización. Por tanto, exige adquirir previamente el candado operativo exclusivo (`PlanningOperationalLockPort.acquirePlanningLock(organizationId)`), impidiendo condiciones de carrera con publicaciones de borradores, revisiones manuales, aprobaciones de swaps u otras adjudicaciones.
5. **Invariante de Re-comprobación Determinista en Caliente:**  
   El motor jamás confía en la validación realizada en el momento en que el candidato se postuló. Al momento de la aprobación bajo candado, el sistema ejecuta una **simulación completa con el motor oficial (`ScheduleValidationEngine`)**, verificando de forma estricta:
   - Estado activo en nómina.
   - Autorización de sede (Bloque 1, `employee_site_authorizations`).
   - Habilitación de puesto.
   - Certificaciones obligatorias vigentes para el puesto durante el turno (Bloque 2, `employee_certifications`).
   - Ausencia de indisponibilidades, ausencias formales o vacaciones aprobadas (Bloques 2 y 4).
   - Ausencia de solapamientos horarios cross-site (`RN-017`).
   - Respeto del descanso mínimo interjornada cross-site con turnos de frontera (`RN-018`).
   - Conciliación de advertencias operativas (`RN-023`) con huella SHA-256 (`validationFingerprintHex`) y motivo obligatorio.

---

## 2. Ciclo de Vida y Máquina de Estados

El proceso de cesión involucra dos entidades interconectadas con máquinas de estado rigurosas: la **Solicitud de Cesión (`ShiftDropRequest`)** y las **Postulaciones de Candidatos (`ShiftDropClaim`)**.

### 2.1 Máquina de Estados de la Solicitud de Cesión (`ShiftDropRequest`)

```mermaid
stateDiagram-v2
    [*] --> DISPONIBLE_EN_BOLSA: Titular solicita cesión<br/>(Turno publicado futuro)
    
    DISPONIBLE_EN_BOLSA --> APROBADA: Supervisor aprueba a un postulante<br/>(Reasigna turno en nueva publicación)
    DISPONIBLE_EN_BOLSA --> RECHAZADA: Supervisor rechaza la solicitud<br/>(Titular retiene responsabilidad completa)
    DISPONIBLE_EN_BOLSA --> RETIRADA: Titular retira su solicitud<br/>(Antes de resolución del supervisor)
    DISPONIBLE_EN_BOLSA --> VENCIDA: now >= starts_at o tiempo límite<br/>(Sin candidatos aprobados)

    APROBADA --> [*]: Estado Terminal (Turno reasignado)
    RECHAZADA --> [*]: Estado Terminal (Titular mantiene turno)
    RETIRADA --> [*]: Estado Terminal (Titular mantiene turno)
    VENCIDA --> [*]: Estado Terminal (Titular mantiene turno)
```

| Estado | Significado Operativo | Responsable del Turno | Puede recibir postulaciones | Acciones Disponibles |
| :--- | :--- | :--- | :---: | :--- |
| `DISPONIBLE_EN_BOLSA` | El turno se encuentra publicado en la bolsa de cobertura visible para compañeros elegibles. | **Titular original** (activo con badge) | Sí | Postular (candidato), Retirar (titular), Previsualizar/Aprobar (supervisor), Rechazar (supervisor). |
| `APROBADA` | Cobertura concedida formalmente. Se emitió nueva revisión oficial del cuadrante. | **Nuevo titular** (candidato ganador) | No | Consulta histórica y auditoría. |
| `RECHAZADA` | El supervisor denegó la cesión del turno. | **Titular original** (se retira el badge) | No | Consulta histórica. |
| `RETIRADA` | El colaborador titular canceló su solicitud de cesión antes de ser resuelta. | **Titular original** (se retira el badge) | No | Consulta histórica. |
| `VENCIDA` | Se alcanzó la fecha y hora límite (inicio del turno o corte configurado) sin adjudicación. | **Titular original** (se retira el badge) | No | Consulta histórica. |

### 2.2 Máquina de Estados de las Postulaciones (`ShiftDropClaim`)

```mermaid
stateDiagram-v2
    [*] --> PENDIENTE: Candidato elegible se postula
    
    PENDIENTE --> APROBADA: Supervisor adjudica la cobertura a este candidato
    PENDIENTE --> RECHAZADA: Supervisor rechaza a este candidato específico
    PENDIENTE --> DESCARTADA: Solicitud adjudicada a OTRO candidato,<br/>o solicitud RETIRADA / RECHAZADA / VENCIDA
    PENDIENTE --> CANCELADA: Candidato retira su propia postulación

    APROBADA --> [*]: Estado Terminal
    RECHAZADA --> [*]: Estado Terminal
    DESCARTADA --> [*]: Estado Terminal
    CANCELADA --> [*]: Estado Terminal
```

### 2.3 Descripción Detallada de las Transiciones de Negocio

1. **Solicitud de Cesión (Drop Request Creation):**
   - **Actor:** Colaborador Titular.
   - **Precondiciones:**
     - El turno está en una publicación oficial vigente (`SchedulePublication`).
     - El turno está en el futuro: $startsAt > now$ (o con margen mínimo configurable, ej. al menos 2 horas antes de $startsAt$).
     - La asignación no está reservada en un intercambio (`swap_assignment_reservations`) ni en otra cesión activa (`shift_drop_reservations`).
     - Motivo opcional/obligatorio según configuración (`reason_note`).
   - **Efectos:**
     - Se inserta el registro en `shift_drop_requests` con estado `DISPONIBLE_EN_BOLSA`.
     - Se inserta la reserva física en `shift_drop_reservations` para proteger el `assignment_id`.
     - Se registra el evento inicial en `shift_drop_events`.
     - El turno continúa asignado al titular en la publicación oficial.
2. **Postulación a Cobertura (Shift Claiming):**
   - **Actor:** Colaborador Candidato.
   - **Precondiciones (Barrera 1 - Validación Preventiva):**
     - Candidato $\ne$ Titular.
     - Candidato activo, autorizado para la sede del turno y habilitado para el puesto.
     - Certificaciones obligatorias vigentes en las fechas del turno.
     - Sin ausencias, vacaciones ni indisponibilidades en la franja del turno.
     - Sin solapamientos ni infracciones de descanso mínimo interjornada ($\ge 11$h / $12$h).
     - No tener otra postulación activa (`PENDIENTE`) sobre esta misma solicitud.
   - **Efectos:**
     - Se inserta el registro en `shift_drop_claims` con estado `PENDIENTE`.
     - La solicitud de cesión permanece en `DISPONIBLE_EN_BOLSA`, admitiendo más postulantes concurrentes.
3. **Retiro de Postulación (Claim Cancellation):**
   - **Actor:** Colaborador Postulante.
   - **Efectos:** Su postulación pasa a `CANCELADA`. La cesión sigue en bolsa para los demás candidatos.
4. **Retiro de Solicitud de Cesión (Drop Withdrawal):**
   - **Actor:** Colaborador Titular.
   - **Precondición:** La solicitud está en `DISPONIBLE_EN_BOLSA` y no ha sido aprobada aún por el supervisor.
   - **Efectos:**
     - La solicitud pasa a `RETIRADA`.
     - Todas las postulaciones en estado `PENDIENTE` pasan automáticamente a `DESCARTADA`.
     - Se libera la reserva en `shift_drop_reservations`.
     - Se emite el evento de auditoría en `shift_drop_events`.
     - El titular continúa con su turno sin distintivo de cesión.
5. **Rechazo de Postulación Individual:**
   - **Actor:** Supervisor / Administrador.
   - **Efectos:** La postulación seleccionada pasa a `RECHAZADA` con `rejection_reason`. La solicitud de cesión continúa abierta en `DISPONIBLE_EN_BOLSA` para evaluar al resto de candidatos o recibir nuevas postulaciones.
6. **Rechazo Integral de la Cesión:**
   - **Actor:** Supervisor / Administrador.
   - **Efectos:**
     - La solicitud de cesión pasa a `RECHAZADA` con `resolution_note`.
     - Todas las postulaciones pendientes pasan a `DESCARTADA`.
     - Se libera la reserva en `shift_drop_reservations`.
     - El titular retiene el turno de manera definitiva.
7. **Vencimiento Automático (Expiration):**
   - **Disparador:** Tarea programada (job) o evaluación perezosa cuando $now \ge startsAt$ (o $now \ge cutoff$).
   - **Efectos:**
     - Si la solicitud sigue en `DISPONIBLE_EN_BOLSA`: pasa a `VENCIDA`.
     - Todas las postulaciones pendientes pasan a `DESCARTADA`.
     - Se libera la reserva en `shift_drop_reservations`.
     - El titular original asume la asistencia física.
8. **Aprobación de Cobertura y Reasignación Oficial:**
   - **Actor:** Supervisor con alcance sobre la sede (o Administrador global).
   - **Efectos Atómicos:** (Ver Sección 4 para el detalle transaccional completo).

---

## 3. Reutilización y Re-comprobación Rigurosa de Elegibilidad

### 3.1 Matriz de Reutilización de Capacidades Preexistentes

| Capacidad Requerida | Fuente de Reutilización | Justificación Técnica y Adaptación al Bloque 5 |
| :--- | :--- | :--- |
| **Postulaciones Competitivas (1-a-N)** | `open_shifts` (`V23`) | En turnos abiertos, múltiples candidatos aplican a una misma necesidad; el supervisor revisa la lista y elige a uno. La cesión utiliza esta misma relación maestro-detalle (`shift_drop_requests` $\rightarrow$ `shift_drop_claims`). |
| **Descarte en Cascada de Postulaciones** | `open_shift_claims` (`V23`) | Al adjudicar un candidato ganador, las demás postulaciones pendientes pasan atómicamente a `DESCARTADA` con una sola sentencia SQL optimizada. |
| **Previsualización con Huella SHA-256** | `ApproveOpenShiftClaimUseCase` / `PreviewSwapApprovalUseCase` | Flujo en dos fases (`preview` $\rightarrow$ `approve`): el supervisor ve las advertencias, obtiene el fingerprint criptográfico del cuadrante y debe enviarlo en la confirmación para evitar mutaciones intermedias. |
| **Operación sobre Turno Publicado Preexistente** | `swap_requests` (`V20`) | A diferencia de `open_shifts` (que crea un `Assignment` nuevo de la nada), la cesión toma un `assignment_id` preexistente, tal como lo hace el intercambio. |
| **Reasignación por Nueva Revisión** | `ApproveSwapRequestUseCase` (`V20`) | Se genera un nuevo registro `assignment_revisions` para el mismo `assignment_id`, incrementando el número de revisión y cambiando el `employee_id`. |
| **Candado Exclusivo de Asignación** | `swap_assignment_reservations` (`V20`) | Se replica la técnica de reserva física mediante clave primaria `(organization_id, assignment_id)` para garantizar exclusividad absoluta a nivel relacional. |
| **Pista Inmutable de Eventos** | `swap_events` (`V20`) | Se crea `shift_drop_events` con secuencia correlativa (`sequence_number`), tipo de actor (`USER` / `SYSTEM`), código de motivo y `correlation_id`. |
| **Preservación de Pausas Planificadas** | `draft_assignment_breaks` y `assignment_revision_breaks` (`V37`) | Las pausas de la revisión actual del titular se recuperan y se reinsertan en `assignment_revision_breaks` enlazadas a la nueva revisión del candidato. |

### 3.2 Especificación de la Doble Barrera de Comprobación

```mermaid
flowchart TD
    subgraph B1["Barrera 1: Al Registrar Postulación (En memoria y consultas rápidas)"]
        A1["Verificar que candidato != titular"] --> A2["Verificar empleado activo en nómina"]
        A2 --> A3["Verificar sede autorizada (employee_site_authorizations)"]
        A3 --> A4["Verificar puesto habilitado"]
        A4 --> A5["Verificar certificaciones obligatorias vigentes"]
        A5 --> A6["Verificar sin indisponibilidades ni vacaciones"]
        A6 --> A7["Verificar descanso mínimo y solapamientos básicos"]
    end

    subgraph B2["Barrera 2: Al Aprobar Cobertura (Bajo candado operativo sp_getapplock)"]
        C1["Adquirir candado operativo de organización"] --> C2["Verificar que solicitud sigue DISPONIBLE_EN_BOLSA"]
        C2 --> C3["Verificar publicación vigente y titularidad de assignment_id"]
        C3 --> C4["Construir simulación completa de cuadrante semanal con candidato"]
        C4 --> C5["Cargar snapshots frescos: Certificaciones, Cross-site, Fronteras"]
        C5 --> C6["Ejecutar ScheduleValidationEngine.validate()"]
        C6 --> C7{"¿Hay errores bloqueantes?"}
        C7 -- Sí --> C8["Lanzar PublicationBlockedByErrorsException (HTTP 422/409)"]
        C7 -- No --> C9{"¿Huella SHA-256 coincide?"}
        C9 -- No --> C10["Lanzar ValidationFingerprintMismatchException (HTTP 409)"]
        C9 -- Sí --> C11["Validar confirmación explícita de advertencias (RN-023)"]
        C11 --> C12["Persistir Publicación Atómica + Reasignación"]
    end

    B1 -. "Tiempo transcurrido (horas o días) .-> B2
```

#### Reglas de Validación Re-comprobadas en la Barrera 2:

1. **Estado del Colaborador y Habilitaciones:**
   - `employee.isActive() == true`: Previene adjudicar a un colaborador finiquitado o dado de baja entre la postulación y la aprobación.
   - Sede autorizada: Si el cuadrante es de la Sede Norte, se valida que `employee.authorizedSiteIds()` incluya dicha sede (`EMPLOYEE_SITE_UNAUTHORIZED`).
   - Puesto habilitado: El colaborador debe contar con habilitación activa para el `position_id` del turno.
2. **Certificaciones Obligatorias Vigentes (Bloque 2, Documento 38):**
   - El motor recupera `positionRequiredCertifications` para el puesto.
   - Comprueba mediante `CertificationValidityCalculator` que el colaborador posea acreditaciones vigentes durante todo el intervalo $[startsAt, endsAt)$:
     - Si falta una acreditación: `CERTIFICATION_MISSING`.
     - Si la acreditación entra en vigencia después del inicio del turno: `CERTIFICATION_NOT_YET_VALID`.
     - Si la acreditación vence antes del fin del turno: `CERTIFICATION_EXPIRED`.
3. **Disponibilidad, Ausencias y Vacaciones (Bloque 4, Documento 40):**
   - Se consultan `unavailabilities` activas en la ventana horaria:
     - Si existe una indisponibilidad médica, legal o vacaciones aprobadas: `EMPLOYEE_UNAVAILABLE`.
4. **Solapamiento Horario Multi-Sede (`RN-017` / Cross-Site):**
   - Se evalúan los turnos del colaborador en el cuadrante actual y en otras sedes de la organización (`externalCommitments`).
   - Si existe intersección temporal con otro turno: `SHIFT_OVERLAP`.
5. **Descanso Mínimo Interjornada Multi-Sede y Turnos de Frontera (`RN-018`):**
   - Se valida el descanso continuo de al menos $policy.minimumRestMinutes$ (ej. 11 horas / 660 min) antes del turno y después del turno.
   - Se computan los turnos de frontera del domingo anterior (`frontierShifts.previousWeekShifts()`) y lunes posterior (`frontierShifts.nextWeekShifts()`), evaluando todas las sedes de la empresa. Si no se respeta el margen: `MINIMUM_REST_VIOLATION`.
6. **Límite de Horas Semanales (`RN-023` / DEC-04):**
   - Si la suma de minutos planificados del colaborador supera el umbral semanal, se emite una `ValidationWarning`.
   - La aprobación exige que el supervisor envíe el `warningFingerprint` reconocido explícitamente y una justificación textual (`reason`).

---

## 4. Diseño de la Aprobación Atómica bajo Candado de Planificación

### 4.1 Secuencia Transaccional de Aprobación

```mermaid
sequenceDiagram
    autonumber
    actor Sup as Supervisor
    participant Ctrl as ShiftDropController
    participant UC as ApproveShiftDropClaimUseCase
    participant Lock as PlanningOperationalLockPort (sp_getapplock)
    participant Engine as ScheduleValidationEngine
    participant PubRepo as SchedulePublicationRepository
    participant DropRepo as ShiftDropRequestRepository
    participant Notif as NotificationService
    participant DB as SQL Server Database

    Sup->>Ctrl: POST /api/v1/shift-drops/{dropId}/approve (claimId, fingerprint, acks, reason)
    Ctrl->>UC: execute(command)
    
    rect rgb(240, 248, 255)
        Note over UC, DB: Inicio de Transacción (@Transactional)
        UC->>Lock: acquirePlanningLock(orgId) [sp_getapplock EXCLUSIVE]
        Lock->>DB: EXEC sp_getapplock @Resource='TurnoShift_OrgPlanning_<orgId>'
        DB-->>Lock: Lock Concedido
        
        UC->>DropRepo: findById(orgId, dropId)
        DropRepo-->>UC: ShiftDropRequest (status, lockVersion, assignmentId)
        Note over UC: Validar status == DISPONIBLE_EN_BOLSA<br/>Validar expectedVersion == lockVersion
        
        UC->>DB: Verificar publicación vigente de Schedule y titularidad actual de assignmentId
        DB-->>UC: Publicación vigente OK, titular coincide con titular original
        
        UC->>Engine: Re-validar simulación completa en caliente
        Engine-->>UC: ValidationResult (0 errores bloqueantes, fingerprint OK)
        
        Note over UC, PubRepo: Preparar nueva revisión con pausas clonadas
        UC->>PubRepo: createPublicationAtomic(...)
        PubRepo->>DB: INSERT planning_change_sets (type='APROBACION_CESION')
        PubRepo->>DB: INSERT planning_warning_acknowledgements
        PubRepo->>DB: INSERT assignment_revisions (new employeeId, breaks clonados)
        PubRepo->>DB: INSERT assignment_revision_breaks (copia de pausas)
        PubRepo->>DB: INSERT schedule_publications (origin='CESION')
        PubRepo->>DB: INSERT publication_assignments (enlace al nuevo revisionId)
        PubRepo->>DB: UPDATE schedules SET current_publication_id = newPubId
        
        UC->>DropRepo: updateStatusAtomic(APROBADA, adjudicatedClaimId, appliedChangeSetId)
        DropRepo->>DB: UPDATE shift_drop_requests SET status='APROBADA'
        DropRepo->>DB: UPDATE shift_drop_claims SET status='APROBADA' WHERE id=claimId
        DropRepo->>DB: UPDATE shift_drop_claims SET status='DESCARTADA' WHERE drop_id=dropId AND id!=claimId
        DropRepo->>DB: DELETE FROM shift_drop_reservations WHERE assignment_id=assignmentId
        DropRepo->>DB: INSERT INTO shift_drop_events (AUDITORIA)
        
        UC->>Notif: notifyPublication(...) y notificar a involucrados
        Notif->>DB: INSERT internal_notifications (titular, nuevo titular, descartados)
        
        Note over UC, DB: Fin de Transacción (COMMIT + Libera Lock)
    end
    
    UC-->>Ctrl: ShiftDropApprovalResult
    Ctrl-->>Sup: HTTP 200 OK (Detalle de publicación y reasignación)
```

### 4.2 Verificación de Vigencia y Preservación de la Asignación

Antes de generar la nueva publicación, el caso de uso realiza las siguientes validaciones críticas:
1. **Consistencia de Publicación:**  
   Se consulta `schedules.current_publication_id`. Si la publicación cambió desde la creación de la cesión, se analiza si el turno sufrió alteraciones.
2. **Consistencia del Titular:**  
   Se busca el `PublishedShiftRecord` para `source_assignment_id` en la publicación vigente:
   - Si la asignación fue eliminada del cuadrante: se cancela con `ShiftDropInvalidatedException` (`HTTP 409`).
   - Si el `employee_id` de la asignación en la publicación vigente ya no es el titular original (por ejemplo, porque un supervisor modificó el cuadrante manualmente en una revisión intermedia): se cancela con `ShiftDropInvalidatedException` (`HTTP 409`).
   - Si los horarios $[startsAt, endsAt)$ o el puesto variaron: se invalida la cesión por discrepancia estructural de la oferta.

### 4.3 Preservación Incondicional de Pausas Planificadas

Las pausas planificadas representan descansos operativos y para refrigerio acordados en el turno. Al reasignar el turno:
1. Se consultan las pausas planificadas asociadas al `source_revision_id` actual mediante `findBreaksByRevisionId(sourceRevisionId)`.
2. Se construyen los objetos `PlannedBreak` correspondientes:
   - `breakType`: código neutro de tipo de pausa (`DESCANSO_PRINCIPAL`, etc.).
   - `breakStart`: instante de inicio de la pausa.
   - `breakEnd`: instante de fin de la pausa.
   - `isComputable`: indicador de computabilidad.
   - `reducesCoverage`: indicador de reducción de dotación.
3. Al instanciar la nueva `AssignmentRevision` asignada al colaborador postulante, se le inyecta la lista idéntica de `plannedBreaks()`.
4. El método `createPublicationAtomic` de `JdbcSchedulePublicationRepository` inserta automáticamente los registros correspondientes en `assignment_revision_breaks` asociados al nuevo `assignment_revision_id`.

### 4.4 Mitigación de Aprobaciones Concurrentes y Condiciones de Carrera

| Escenario Concurrente | Mecanismo de Defensa | Resultado Operativo |
| :--- | :--- | :--- |
| **Dos supervisores intentan adjudicar diferentes candidatos sobre la misma cesión.** | 1. `sp_getapplock` serializa las peticiones.<br/>2. El primer supervisor aprueba y cambia el estado a `APROBADA`.<br/>3. El segundo supervisor entra y encuentra `status != DISPONIBLE_EN_BOLSA` o fallo en `lock_version`. | El segundo supervisor recibe `HTTP 409 CONFLICT` con mensaje: *"La solicitud de cesión ya fue adjudicada previamente por otro usuario"*. Cuadrante íntegro. |
| **El titular retira la cesión mientras el supervisor evalúa la aprobación.** | 1. El titular ejecuta `withdraw` bajo transacción.<br/>2. Cambia estado a `RETIRADA` e incrementa `lock_version`.<br/>3. La aprobación del supervisor falla en la comprobación optimista. | El supervisor recibe `HTTP 409 CONFLICT` indicando que el colaborador titular retiró la cesión. |
| **El candidato seleccionado recibe simultáneamente otro turno en otra sede.** | 1. Ambos flujos adquieren el candado operativo secuencialmente.<br/>2. La re-validación con `ScheduleValidationEngine` bajo candado detecta `SHIFT_OVERLAP` o `MINIMUM_REST_VIOLATION`. | La segunda aprobación es rechazada tajantemente con `HTTP 422 UNPROCESSABLE_ENTITY`, previniendo solapamientos o infracciones de descanso. |
| **Intento de postular dos veces por el mismo colaborador en paralelo.** | Índice único filtrado en base de datos: `uix_shift_drop_claims_pending` sobre `(organization_id, shift_drop_id, employee_id) WHERE status = 'PENDIENTE'`. | Una petición tiene éxito; la concurrente arroja `DuplicateKeyException` traducida a `HTTP 409 CONFLICT`. |
| **Intento de solicitar cesión sobre turno ya incluido en un intercambio.** | Verificación relacional en `swap_assignment_reservations` + inserción en `shift_drop_reservations`. | Bloqueo preventivo `HTTP 409 CONFLICT`: *"El turno se encuentra comprometido en otro trámite de intercambio o cesión"*. |

---

## 5. Modelo de Datos y Esquema Relacional (Flyway V41)

### 5.1 Comprobación de Versiones de Migración

> [!IMPORTANT]
> **Corrección de Versión Flyway:**  
> En el Documento 36 (§6), el Bloque 5 aparecía referenciado de forma provisional como `V39`. La inspección directa del repositorio confirma que las migraciones `V37`, `V38`, `V39` y `V40` fueron consumidas en la implementación de Pausas (`V37`, `V38`, `V39`) y Vacaciones con Saldos (`V40__vacation_balances_and_ledger.sql`).  
> **La versión correlativa obligatoria para el Bloque 5 es `V41`.**

### 5.2 Diagrama Entidad-Relación

```mermaid
erDiagram
    organizations ||--o{ shift_drop_requests : "organiza"
    organizations ||--o{ shift_drop_claims : "registra"
    organizations ||--o{ shift_drop_reservations : "garantiza exclusividad"
    organizations ||--o{ shift_drop_events : "audita"

    schedules ||--o{ shift_drop_requests : "contiene turnos de"
    assignments ||--o{ shift_drop_requests : "libera"
    assignments ||--o{ shift_drop_reservations : "bloquea"
    schedule_publications ||--o{ shift_drop_requests : "origen del turno"
    assignment_revisions ||--o{ shift_drop_requests : "revisión titular"

    employees ||--o{ shift_drop_requests : "solicita (titular)"
    employees ||--o{ shift_drop_claims : "postula (candidato)"

    shift_drop_requests ||--o{ shift_drop_claims : "recibe postulaciones"
    shift_drop_requests ||--o{ shift_drop_reservations : "retiene"
    shift_drop_requests ||--o{ shift_drop_events : "registra historial"
    shift_drop_requests ||--o| planning_change_sets : "aplica resolucion"

    shift_drop_requests {
        UUID id PK
        UUID organization_id FK
        UUID schedule_id FK
        UUID site_id FK
        UUID assignment_id FK
        UUID source_publication_id FK
        UUID source_revision_id FK
        UUID titular_employee_id FK
        UUID position_id FK
        DATETIMEOFFSET starts_at
        DATETIMEOFFSET ends_at
        VARCHAR status "DISPONIBLE_EN_BOLSA, APROBADA, RECHAZADA, RETIRADA, VENCIDA"
        NVARCHAR reason_note
        DATETIMEOFFSET expires_at
        DATETIMEOFFSET resolved_at
        UUID adjudicated_claim_id FK
        UUID applied_change_set_id FK
        BIGINT lock_version
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }

    shift_drop_claims {
        UUID id PK
        UUID organization_id FK
        UUID shift_drop_id FK
        UUID candidate_employee_id FK
        VARCHAR status "PENDIENTE, APROBADA, RECHAZADA, DESCARTADA, CANCELADA"
        NVARCHAR candidate_note
        NVARCHAR rejection_reason
        BIGINT lock_version
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
    }

    shift_drop_reservations {
        UUID organization_id PK, FK
        UUID assignment_id PK, FK
        UUID shift_drop_id FK
        DATETIMEOFFSET created_at
    }

    shift_drop_events {
        UUID id PK
        UUID organization_id FK
        UUID shift_drop_id FK
        INT sequence_number
        VARCHAR previous_status
        VARCHAR new_status
        VARCHAR actor_type "USER, SYSTEM"
        UUID actor_user_id FK
        VARCHAR system_actor_code
        VARCHAR reason_code
        NVARCHAR reason_note
        UUID correlation_id
        DATETIMEOFFSET occurred_at
    }
```

### 5.3 Script de Migración SQL Server (`V41__shift_drop_and_coverage_pool.sql`)

```sql
-- =============================================================================
-- V41: shift_drop_and_coverage_pool (Bloque 5)
-- =============================================================================
-- Tablas y restricciones para Cesión Unilateral de Turnos y Bolsa de Cobertura.
-- Conforme a DEC-04, RN-034 a RN-052 y Documento 36 (§3.3).
--
-- Incluye:
--   1. Ampliar planning_change_sets con 'APROBACION_CESION'.
--   2. Ampliar schedule_publications con 'CESION'.
--   3. shift_drop_requests (Solicitudes de cesión de turnos publicados).
--   4. shift_drop_claims (Postulaciones de colaboradores a la bolsa de cobertura).
--   5. shift_drop_reservations (Candado exclusivo de asignaciones para cesiones).
--   6. shift_drop_events (Pista de auditoría inmutable de transiciones).
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Ampliar planning_change_sets para admitir 'APROBACION_CESION'
-- -----------------------------------------------------------------------------
ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_type;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_type
    CHECK (change_type IN (
        'PUBLICACION_BORRADOR',
        'REVISION_PUBLICACION',
        'APROBACION_INTERCAMBIO',
        'ADJUDICACION_TURNO_ABIERTO',
        'APROBACION_CESION'
    ));

ALTER TABLE planning_change_sets DROP CONSTRAINT chk_planning_change_sets_draft_coherence;
ALTER TABLE planning_change_sets ADD CONSTRAINT chk_planning_change_sets_draft_coherence
    CHECK (
        (change_type IN ('PUBLICACION_BORRADOR', 'REVISION_PUBLICACION') AND source_draft_id IS NOT NULL)
        OR (change_type IN ('APROBACION_INTERCAMBIO', 'ADJUDICACION_TURNO_ABIERTO', 'APROBACION_CESION'))
    );

-- -----------------------------------------------------------------------------
-- 2. Ampliar schedule_publications para admitir origen 'CESION'
-- -----------------------------------------------------------------------------
ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin
    CHECK (origin IN ('INICIAL', 'REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO', 'CESION'));

ALTER TABLE schedule_publications DROP CONSTRAINT chk_schedule_publications_origin_coherence;
ALTER TABLE schedule_publications ADD CONSTRAINT chk_schedule_publications_origin_coherence
    CHECK (
        (publication_number = 1 AND origin = 'INICIAL')
        OR (publication_number > 1 AND origin IN ('REVISION', 'INTERCAMBIO', 'TURNO_ABIERTO', 'CESION'))
    );

-- -----------------------------------------------------------------------------
-- 3. shift_drop_requests (Solicitudes de Cesión Unilateral)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_requests (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    schedule_id                 UNIQUEIDENTIFIER    NOT NULL,
    site_id                     UNIQUEIDENTIFIER    NOT NULL,
    assignment_id               UNIQUEIDENTIFIER    NOT NULL,
    source_publication_id       UNIQUEIDENTIFIER    NOT NULL,
    source_revision_id          UNIQUEIDENTIFIER    NOT NULL,
    titular_employee_id         UNIQUEIDENTIFIER    NOT NULL,
    position_id                 UNIQUEIDENTIFIER    NOT NULL,
    starts_at                   DATETIMEOFFSET(3)   NOT NULL,
    ends_at                     DATETIMEOFFSET(3)   NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'DISPONIBLE_EN_BOLSA',
    reason_note                 NVARCHAR(500)       NULL,
    expires_at                  DATETIMEOFFSET(3)   NOT NULL,
    resolved_at                 DATETIMEOFFSET(3)   NULL,
    resolution_note             NVARCHAR(500)       NULL,
    adjudicated_claim_id        UNIQUEIDENTIFIER    NULL,
    applied_change_set_id       UNIQUEIDENTIFIER    NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_requests
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_requests_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_shift_drop_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_schedule
        FOREIGN KEY (organization_id, schedule_id)
        REFERENCES schedules (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_site
        FOREIGN KEY (organization_id, site_id)
        REFERENCES sites (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_assignment
        FOREIGN KEY (organization_id, assignment_id)
        REFERENCES assignments (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_publication
        FOREIGN KEY (source_publication_id)
        REFERENCES schedule_publications (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_revision
        FOREIGN KEY (source_revision_id)
        REFERENCES assignment_revisions (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_titular
        FOREIGN KEY (organization_id, titular_employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_position
        FOREIGN KEY (organization_id, position_id)
        REFERENCES positions (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_change_set
        FOREIGN KEY (organization_id, applied_change_set_id)
        REFERENCES planning_change_sets (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_interval
        CHECK (starts_at < ends_at),

    CONSTRAINT chk_shift_drop_status
        CHECK (status IN ('DISPONIBLE_EN_BOLSA', 'APROBADA', 'RECHAZADA', 'RETIRADA', 'VENCIDA')),

    CONSTRAINT chk_shift_drop_resolution
        CHECK (
            (status = 'DISPONIBLE_EN_BOLSA' AND resolved_at IS NULL AND applied_change_set_id IS NULL AND adjudicated_claim_id IS NULL)
            OR (status = 'APROBADA' AND resolved_at IS NOT NULL AND applied_change_set_id IS NOT NULL AND adjudicated_claim_id IS NOT NULL)
            OR (status IN ('RECHAZADA', 'RETIRADA', 'VENCIDA') AND resolved_at IS NOT NULL AND applied_change_set_id IS NULL)
        ),

    CONSTRAINT chk_shift_drop_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_shift_drop_org_status_starts
    ON shift_drop_requests (organization_id, status, starts_at);

CREATE INDEX ix_shift_drop_org_titular
    ON shift_drop_requests (organization_id, titular_employee_id, status);

CREATE INDEX ix_shift_drop_org_site_pos
    ON shift_drop_requests (organization_id, site_id, position_id, status);

-- -----------------------------------------------------------------------------
-- 4. shift_drop_claims (Postulaciones a la Bolsa de Cobertura)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_claims (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
    candidate_employee_id       UNIQUEIDENTIFIER    NOT NULL,
    status                      VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL DEFAULT 'PENDIENTE',
    candidate_note              NVARCHAR(500)       NULL,
    rejection_reason            NVARCHAR(500)       NULL,
    lock_version                BIGINT              NOT NULL    DEFAULT 0,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_claims
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_claims_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_shift_drop_claims_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_claims_drop
        FOREIGN KEY (organization_id, shift_drop_id)
        REFERENCES shift_drop_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_claims_candidate
        FOREIGN KEY (organization_id, candidate_employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_claims_status
        CHECK (status IN ('PENDIENTE', 'APROBADA', 'RECHAZADA', 'DESCARTADA', 'CANCELADA')),

    CONSTRAINT chk_shift_drop_claims_lock_version
        CHECK (lock_version >= 0)
);

-- Solo una postulación activa en PENDIENTE por colaborador y solicitud de cesión
CREATE UNIQUE INDEX uix_shift_drop_claims_pending
    ON shift_drop_claims (organization_id, shift_drop_id, candidate_employee_id)
    WHERE status = 'PENDIENTE';

CREATE INDEX ix_shift_drop_claims_org_candidate
    ON shift_drop_claims (organization_id, candidate_employee_id, status);

CREATE INDEX ix_shift_drop_claims_org_drop
    ON shift_drop_claims (organization_id, shift_drop_id, status);

-- -----------------------------------------------------------------------------
-- 5. shift_drop_reservations (Candado Exclusivo de Asignaciones en Cesión)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_reservations (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    assignment_id               UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_reservations
        PRIMARY KEY (organization_id, assignment_id),

    CONSTRAINT uq_shift_drop_reservations_drop
        UNIQUE (organization_id, shift_drop_id),

    CONSTRAINT fk_shift_drop_res_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_res_assignment
        FOREIGN KEY (organization_id, assignment_id)
        REFERENCES assignments (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_res_drop
        FOREIGN KEY (organization_id, shift_drop_id)
        REFERENCES shift_drop_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION
);

-- -----------------------------------------------------------------------------
-- 6. shift_drop_events (Pista de Auditoría Inmutable)
-- -----------------------------------------------------------------------------
CREATE TABLE shift_drop_events (
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    shift_drop_id               UNIQUEIDENTIFIER    NOT NULL,
    sequence_number             INT                 NOT NULL,
    previous_status             VARCHAR(32) COLLATE Latin1_General_100_BIN2 NULL,
    new_status                  VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL,
    actor_type                  VARCHAR(32) COLLATE Latin1_General_100_BIN2 NOT NULL,
    actor_user_id               UNIQUEIDENTIFIER    NULL,
    system_actor_code           VARCHAR(64)         NULL,
    reason_code                 VARCHAR(64)         NULL,
    reason_note                 NVARCHAR(500)       NULL,
    correlation_id              UNIQUEIDENTIFIER    NOT NULL,
    occurred_at                 DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_shift_drop_events
        PRIMARY KEY (id),

    CONSTRAINT uq_shift_drop_events_seq
        UNIQUE (organization_id, shift_drop_id, sequence_number),

    CONSTRAINT fk_shift_drop_events_org
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT fk_shift_drop_events_drop
        FOREIGN KEY (organization_id, shift_drop_id)
        REFERENCES shift_drop_requests (organization_id, id)
        ON DELETE NO ACTION
        ON UPDATE NO ACTION,

    CONSTRAINT chk_shift_drop_events_seq
        CHECK (sequence_number > 0),

    CONSTRAINT chk_shift_drop_events_actor_type
        CHECK (actor_type IN ('USER', 'SYSTEM'))
);
```

---

## 6. Contratos API HTTP y Modelos DTO

Todos los endpoints mutantes (`POST`) exigen la cabecera `Idempotency-Key: <UUID>` y devuelven respuestas de error bajo el estándar RFC 7807 (`application/problem+json`).

### 6.1 Catálogo de Endpoints REST

| Método | Ruta | Rol Mínimo | Idempotente | Descripción |
| :--- | :--- | :---: | :---: | :--- |
| `POST` | `/api/v1/shift-drops` | `COLABORADOR` | **Sí** | El titular solicita ceder un turno publicado propio. |
| `GET` | `/api/v1/shift-drops/coverage-pool` | `COLABORADOR` | No | Lista turnos en bolsa disponibles para cobertura por el colaborador autenticado. |
| `POST` | `/api/v1/shift-drops/{dropId}/claims` | `COLABORADOR` | **Sí** | El colaborador se postula como voluntario para cubrir el turno. |
| `POST` | `/api/v1/shift-drops/{dropId}/claims/{claimId}/cancel` | `COLABORADOR` | **Sí** | El postulante retira su postulación pendiente. |
| `POST` | `/api/v1/shift-drops/{dropId}/withdraw` | `COLABORADOR` | **Sí** | El titular retira su solicitud de cesión antes de ser aprobada. |
| `GET` | `/api/v1/shift-drops/my-drops` | `COLABORADOR` | No | Lista solicitudes de cesión creadas por el colaborador autenticado. |
| `GET` | `/api/v1/shift-drops/my-claims` | `COLABORADOR` | No | Lista postulaciones realizadas por el colaborador autenticado. |
| `GET` | `/api/v1/shift-drops/supervisor` | `SUPERVISOR` | No | Bandeja de solicitudes de cesión y postulantes en sedes autorizadas. |
| `POST` | `/api/v1/shift-drops/{dropId}/preview-approval` | `SUPERVISOR` | No | Previsualiza el impacto de aprobar a un candidato (calcula huella y advertencias). |
| `POST` | `/api/v1/shift-drops/{dropId}/approve` | `SUPERVISOR` | **Sí** | Aprueba la cesión, consolida la publicación y reasigna el turno. |
| `POST` | `/api/v1/shift-drops/{dropId}/reject` | `SUPERVISOR` | **Sí** | Rechaza integralmente la solicitud de cesión. |
| `POST` | `/api/v1/shift-drops/{dropId}/claims/{claimId}/reject` | `SUPERVISOR` | **Sí** | Rechaza la postulación de un candidato concreto. |

### 6.2 Ejemplos de Cargas Útiles (Payloads)

#### 1. Solicitar Cesión (`POST /api/v1/shift-drops`)
```json
// Request
{
  "assignmentId": "a1b2c3d4-0000-0000-0000-000000000001",
  "reasonNote": "Cita médica familiar impostergable"
}

// Response (HTTP 201 Created)
{
  "id": "f5e4d3c2-1111-2222-3333-444455556666",
  "scheduleId": "b2c3d4e5-0000-0000-0000-000000000002",
  "siteId": "c3d4e5f6-0000-0000-0000-000000000003",
  "assignmentId": "a1b2c3d4-0000-0000-0000-000000000001",
  "titularEmployeeId": "d4e5f6a7-0000-0000-0000-000000000004",
  "titularEmployeeName": "Ana Gómez",
  "positionId": "e5f6a7b8-0000-0000-0000-000000000005",
  "positionName": "Cajero Polivalente",
  "startsAt": "2026-11-20T08:00:00Z",
  "endsAt": "2026-11-20T16:00:00Z",
  "plannedBreaksCount": 1,
  "status": "DISPONIBLE_EN_BOLSA",
  "reasonNote": "Cita médica familiar impostergable",
  "expiresAt": "2026-11-20T08:00:00Z",
  "claimsCount": 0,
  "lockVersion": 0,
  "createdAt": "2026-11-12T19:30:00Z"
}
```

#### 2. Previsualizar Aprobación (`POST /api/v1/shift-drops/{dropId}/preview-approval`)
```json
// Request
{
  "claimId": "99887766-aaaa-bbbb-cccc-ddddeeeeffff"
}

// Response (HTTP 200 OK)
{
  "shiftDropId": "f5e4d3c2-1111-2222-3333-444455556666",
  "candidateEmployeeId": "11223344-5566-7788-9900-aabbccddeeff",
  "candidateName": "Carlos Mendoza",
  "isValid": true,
  "validationFingerprint": "8f4a2b91c0e3d5f78a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f",
  "blockingErrors": [],
  "warnings": [
    {
      "code": "WEEKLY_MAX_HOURS_EXCEEDED",
      "message": "El colaborador acumulará 44 horas semanales, superando el umbral de 40 horas.",
      "warningFingerprintHex": "a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a7b8",
      "plannedMinutes": 2640,
      "thresholdMinutes": 2400
    }
  ]
}
```

#### 3. Confirmar Aprobación Atómica (`POST /api/v1/shift-drops/{dropId}/approve`)
```json
// Request
{
  "claimId": "99887766-aaaa-bbbb-cccc-ddddeeeeffff",
  "expectedDropVersion": 0,
  "expectedClaimVersion": 0,
  "validationFingerprint": "8f4a2b91c0e3d5f78a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f",
  "acknowledgedWarningFingerprints": [
    "a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a7b8"
  ],
  "reason": "Autorizado por necesidad operativa de cobertura en Sede Centro"
}

// Response (HTTP 200 OK)
{
  "shiftDropId": "f5e4d3c2-1111-2222-3333-444455556666",
  "status": "APROBADA",
  "publicationId": "77665544-3322-1100-ffeeddccbbaa",
  "publicationNumber": 3,
  "newAssignmentRevisionId": "33445566-7788-9900-aabb-ccddeeff0011",
  "reassignedEmployeeId": "11223344-5566-7788-9900-aabbccddeeff",
  "reassignedEmployeeName": "Carlos Mendoza",
  "preservedBreaksCount": 1,
  "resolvedAt": "2026-11-12T19:40:00Z"
}
```

---

## 7. Diseño de Interfaz de Usuario (Frontend)

La experiencia de usuario se integra de forma transparente en los tres portales clave:

```mermaid
flowchart LR
    subgraph UI1["Mi Horario (/app/mi-horario)"]
        V1["Tarjeta de Turno Publicado<br/>Botón: 'Solicitar Cesión'"]
        V2["Modal: RequestShiftDropModal<br/>Ingreso de motivo"]
        V3["Badge: Cesión Solicitada<br/>(Responsabilidad Activa)"]
        V4["Botón: 'Retirar Cesión'"]
    end

    subgraph UI2["Bolsa de Cobertura (/app/turnos-abiertos o /app/coberturas)"]
        P1["Catálogo de Turnos en Cesión<br/>Filtro por Sede y Puesto"]
        P2["Semáforo de Elegibilidad<br/>(Apto / Descanso / Certificación)"]
        P3["Botón: 'Postular a Turno'"]
        P4["Pestaña: 'Mis Postulaciones'"]
    end

    subgraph UI3["Bandeja de Supervisión (/app/intercambios)"]
        S1["Pestaña: 'Cesiones de Turno'<br/>Contador de solicitudes activas"]
        S2["Detalle de Cesión y Candidatos<br/>Comparativa de horas semanales"]
        S3["Botón: 'Previsualizar y Aprobar'"]
        S4["Modal de Confirmación<br/>con Reconocimiento de Advertencias"]
    end

    V1 --> V2 --> V3
    V3 --> V4
    V2 -. "Aparece en" .-> P1
    P1 --> P3
    P3 -. "Se visualiza en" .-> S2
    S2 --> S3 --> S4
```

### 7.1 Recorrido del Colaborador Titular (`/app/mi-horario`)
1. **Acción "Solicitar Cesión":**  
   En la tarjeta de cada turno futuro de su cuadrante publicado semanal, el colaborador visualiza el botón *"Solicitar Cesión"*.
2. **Modal `RequestShiftDropModal`:**  
   Informa expresamente: *"El turno seguirá asignado bajo tu responsabilidad física hasta que un compañero se postule y la supervisión apruebe la cobertura. Si nadie cubre el turno, deberás asistir con normalidad."* Permite ingresar el motivo de la cesión.
3. **Estado Visual Activo:**  
   Tras solicitarla, la tarjeta cambia a un borde ámbar punteado con la etiqueta destacada:  
   `[ Cesión Solicitada (Responsabilidad Activa) ]`.  
   Incluye el botón *"Retirar Solicitud"* para cancelar el proceso si el titular decide conservar su turno.

### 7.2 Recorrido del Colaborador Postulante (Bolsa de Cobertura)
1. **Pestaña "Bolsa de Cobertura":**  
   Ubicada en `/app/turnos-abiertos` (o `/app/coberturas`), lista los turnos que sus compañeros han puesto a disposición en las sedes donde el usuario está autorizado a trabajar.
2. **Semáforo de Idoneidad en Vivo:**  
   Cada turno evalúa preliminarmente si el colaborador cumple con descanso y certificaciones. Si existe un solapamiento evidente o descanso insuficiente, la tarjeta muestra el badge gris `No Elegible (Conflicto Horario)` y el botón permanece deshabilitado.
3. **Postulación:**  
   El colaborador pulsa *"Postular a Cobertura"*, ingresando opcionalmente un comentario de disponibilidad. Puede cancelar su postulación en cualquier momento antes de la aprobación del supervisor desde la sub-pestaña *"Mis Postulaciones"*.

### 7.3 Recorrido del Supervisor (`/app/intercambios`)
1. **Pestaña "Cesiones y Coberturas":**  
   Despliega las solicitudes de cesión activas en las sedes bajo su responsabilidad (`supervisor_site_scopes`).
2. **Evaluación de Candidatos:**  
   Al expandir una solicitud, el supervisor observa la lista de colaboradores postulados con:
   - Nombre y foto del colaborador.
   - Sede principal de adscripción y estado de habilitación.
   - Certificaciones vigentes requeridas por el puesto (semáforo verde).
   - Horas semanales acumuladas y proyección tras adjudicar el turno.
3. **Flujo de Previsualización y Confirmación:**  
   El supervisor selecciona al candidato idóneo y presiona *"Previsualizar y Aprobar"*. Se ejecuta la simulación determinista; si surgen advertencias (ej. horas extras), el modal exige confirmar el check *"Reconozco y autorizo el exceso semanal"* e ingresar el motivo antes de habilitar el botón *"Confirmar Reasignación Oficial"*.

---

## 8. Plan de Implementación en Etapas y Pruebas Focalizadas

El desarrollo del Bloque 5 se distribuye en seis entregas incrementales, asegurando estabilidad relacional, cero regresiones en publicaciones preexistentes y preservación íntegra de pausas y datos de demostración.

### 8.1 Desglose de Etapas de Implementación

```mermaid
flowchart TD
    E1["Etapa 5.1: Modelo Relacional y Migración V41"] --> E2["Etapa 5.2: Dominio, Puertos y JDBC"]
    E2 --> E3["Etapa 5.3: Casos de Uso y Validación Hot"]
    E3 --> E4["Etapa 5.4: Capa API HTTP e Idempotencia"]
    E4 --> E5["Etapa 5.5: Interfaz de Usuario Web"]
    E5 --> E6["Etapa 5.6: Matriz de Pruebas y Verificación"]
```

#### Etapa 5.1: Modelo Relacional y Migración Flyway `V41`
- Creación de script `V41__shift_drop_and_coverage_pool.sql`.
- Actualización de checks en `planning_change_sets` (`APROBACION_CESION`) y `schedule_publications` (`CESION`).
- Creación de tablas: `shift_drop_requests`, `shift_drop_claims`, `shift_drop_reservations`, `shift_drop_events`.
- Índices multi-tenant y restricciones de integridad compuestas con `organization_id`.
- Actualización de enumeraciones Java: `PublicationOrigin.CESION`, `PlanningChangeType.APROBACION_CESION`, `NotificationType.CESION_TURNO_*`.

#### Etapa 5.2: Dominio, Puertos y Persistencia JDBC
- Entidades y Value Objects inmutables: `ShiftDropRequest`, `ShiftDropClaim`, `ShiftDropStatus`, `ShiftDropClaimStatus`, `ShiftDropEvent`, `ShiftDropReservation`.
- Jerarquía de excepciones: `ShiftDropNotFoundException`, `ShiftDropConflictException`, `ShiftDropInvalidatedException`, `ShiftDropExpiredException`, `ShiftDropIneligibleException`, `ShiftDropSelfApprovalException`.
- Puertos e interfaces de persistencia: `ShiftDropRequestRepository`, `ShiftDropClaimRepository`.
- Implementaciones Spring JDBC: `JdbcShiftDropRequestRepository`, `JdbcShiftDropClaimRepository`.
- Pruebas unitarias de repositorio y aserciones de inserción/actualización con bloqueos optimistas.

#### Etapa 5.3: Casos de Uso y Orquestación del Motor de Planificación
- `CreateShiftDropRequestUseCase`: valida que el turno esté en el futuro y pertenezca al titular, crea la solicitud y adquiere la reserva exclusiva en `shift_drop_reservations`.
- `ApplyToShiftDropUseCase`: ejecuta la Barrera 1 (pre-validación de elegibilidad, certificaciones y descansos) y registra la postulación `PENDIENTE`.
- `CancelShiftDropClaimUseCase`: permite al candidato retirar su postulación voluntaria.
- `WithdrawShiftDropRequestUseCase`: permite al titular cancelar su cesión, descartando postulaciones y liberando reservas.
- `RejectShiftDropRequestUseCase` y `RejectShiftDropClaimUseCase`: gestión de rechazos por el supervisor.
- `PreviewShiftDropApprovalUseCase`: realiza la simulación en memoria del cuadrante y retorna la huella SHA-256 junto con advertencias operativas.
- `ApproveShiftDropClaimUseCase`: orquestación transaccional con `sp_getapplock`, ejecución de la Barrera 2 con `ScheduleValidationEngine`, llamada a `publicationRepository.createPublicationAtomic` preservando pausas planificadas, actualización de estados, descarte en cascada, auditoría y despacho de notificaciones.
- `ExpireShiftDropRequestsUseCase`: job de expiración para solicitudes sin adjudicar cuyo inicio ha llegado.
- Casos de uso de consulta: `GetCoveragePoolShiftsUseCase`, `GetMyShiftDropsUseCase`, `GetSupervisorShiftDropsUseCase`.

#### Etapa 5.4: Capa API HTTP, Idempotencia y Seguridad RBAC
- Controlador `ShiftDropController` bajo ruta `/api/v1/shift-drops`.
- DTOs de solicitud y respuesta con validaciones declarativas `jakarta.validation`.
- Integración con filtro de idempotencia (`IdempotentCommand` con `Idempotency-Key`).
- Verificación estricta de seguridad RBAC:
  - `COLABORADOR`: restringido a sus propios turnos y postulaciones.
  - `SUPERVISOR`: filtrado estricto por `supervisor_site_scopes`.
  - `ADMINISTRADOR`: alcance global corporativo.
- Mapeo de errores a `ProblemDetail` (HTTP 400, 403, 404, 409, 422).

#### Etapa 5.5: Interfaz de Usuario Web (React / TypeScript)
- Cliente API: `shiftDropApi.ts` con manejo de cabeceras de idempotencia.
- Componentes en `/app/mi-horario`:
  - `RequestShiftDropModal.tsx`: modal para solicitar cesión con advertencia de responsabilidad activa.
  - `ShiftDropBadge.tsx`: indicador visual con estilo diferenciado para turnos en cesión.
- Componentes en `/app/turnos-abiertos` (o `/app/coberturas`):
  - `CoveragePoolTab.tsx`: grilla de turnos en cesión disponibles para postularse.
  - `ApplyCoverageModal.tsx`: confirmación de postulación con validaciones preliminares.
  - `MyClaimsTab.tsx`: historial y estado de mis postulaciones.
- Componentes en `/app/intercambios`:
  - `SupervisorShiftDropsTab.tsx`: bandeja de solicitudes agrupadas por sede.
  - `ShiftDropDetailModal.tsx`: comparativa de postulantes.
  - `ApproveShiftDropModal.tsx`: modal de aprobación en dos fases con advertencias y huella SHA-256.

#### Etapa 5.6: Matriz de Pruebas Focalizadas de Verificación

```mermaid
flowchart LR
    T1["1. Pruebas de Dominio y Estados"] --> T2["2. Pruebas de Reserva y Exclusividad"]
    T2 --> T3["3. Pruebas de Re-validación Hot"]
    T3 --> T4["4. Pruebas de Aprobación bajo Candado"]
    T4 --> T5["5. Pruebas de Pausas y Auditoría"]
```

| ID Prueba | Tipo | Descripción y Criterio de Éxito |
| :--- | :---: | :--- |
| `TC-B5-01` | **Dominio** | **Invariante de Responsabilidad Activa:** Al crear una cesión, el turno continúa asociado al titular en la publicación oficial y en las consultas de cuadrante. |
| `TC-B5-02` | **Integración** | **Exclusividad contra Doble Cesión y Swaps:** Se intenta ceder un turno ya reservado en un swap (`swap_assignment_reservations`) o con cesión activa; el sistema arroja `HTTP 409 CONFLICT`. |
| `TC-B5-03` | **Validación** | **Filtro Preventivo de Postulación:** Un colaborador sin certificación obligatoria para el puesto intenta postularse a la bolsa; la petición es rechazada con `HTTP 422 CERTIFICATION_MISSING`. |
| `TC-B5-04` | **Validación** | **Re-comprobación en Caliente al Aprobar:** Un colaborador postulado adquiere un turno intermedio o una vacación aprobada antes de la resolución; el supervisor pulsa aprobar y el motor bloquea la operación arrojando `HTTP 422 SHIFT_OVERLAP` o `EMPLOYEE_UNAVAILABLE`. |
| `TC-B5-05` | **Concurrencia** | **Aprobaciones Concurrentes de Distintos Candidatos:** Dos supervisores intentan aprobar candidatos distintos simultáneamente sobre la misma cesión; el candado `sp_getapplock` serializa las operaciones: el primero gana y el segundo recibe `HTTP 409 CONFLICT`. |
| `TC-B5-06` | **Concurrencia** | **Carrera Retiro vs Aprobación:** El titular retira la cesión mientras el supervisor aprueba; el control de versión optimista detecta el cambio de estado y rechaza la aprobación con `HTTP 409 CONFLICT`. |
| `TC-B5-07` | **Regresión** | **Preservación Íntegra de Pausas:** Se aprueba la cesión de un turno que contiene 2 pausas planificadas (`V37`); se verifica en base de datos que la nueva revisión en `assignment_revision_breaks` contiene exactamente las 2 pausas clonadas con sus tipos y computabilidad. |
| `TC-B5-08` | **Auditoría** | **Trazabilidad Inmutable:** Se verifica que tras el ciclo de vida completo (crear $\rightarrow$ postular $\rightarrow$ aprobar), `shift_drop_events` contiene la secuencia correlativa inalterable con `sequence_number` 1, 2 y 3. |
| `TC-B5-09` | **Job** | **Vencimiento Automático:** Turnos en bolsa cuyo `starts_at` fue alcanzado sin resolución pasan de forma determinista a `VENCIDA` y liberan las reservas de asignación. |

---

## 9. Conclusiones y Próximos Pasos

El diseño técnico del **Bloque 5 (Cesión Unilateral de Turnos y Bolsa de Cobertura)** proporciona a TurnoShift una solución robusta y empresarialmente rigurosa:
1. **Seguridad Operativa Total:** El principio de responsabilidad activa garantiza que ninguna vacante quede desatendida en el cuadrante publicado.
2. **Reutilización Máxima con Cero Deuda Técnica:** Combina la estructura competitiva de turnos abiertos con la manipulación atómica de publicaciones de los intercambios, sin duplicar modelos ni relajar validaciones.
3. **Consistencia Criptográfica y Preservación Estructural:** Las pausas planificadas se conservan inalteradas y la huella SHA-256 previene aprobaciones desfasadas.
4. **Continuidad del Esquema Flyway:** Se adopta con exactitud la versión **`V41`**, corrigiendo la referencia desactualizada del Documento 36.

Tras la aprobación de este diseño técnico, el equipo procederá con la ejecución incremental de las etapas 5.1 a 5.6 conforme al plan establecido.