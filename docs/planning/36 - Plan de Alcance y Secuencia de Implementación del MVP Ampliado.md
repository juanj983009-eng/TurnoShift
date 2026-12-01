# 36 - Plan de Alcance y Secuencia de Implementación del MVP Ampliado

**Fecha:** 8 de noviembre de 2026  
**Estado:** Documento Maestro de Alcance y Secuencia de Implementación (MVP Ampliado)  
**Propósito:** Definir con rigor técnico y funcional la primera versión de las 7 capacidades incorporadas al alcance del MVP de preproducción por decisión del propietario: Pausas, Rotaciones, Cesión Unilateral de Turnos, Vacaciones con Saldos, Certificaciones, Multisede Operativa y Asignación Asistida Determinista. Establece el recorrido operativo, los criterios de aceptación, las dependencias técnicas, los cambios sobre decisiones previas y la secuencia ordenada de ejecución.

---

## 1. Contexto y Objetivos del MVP Ampliado

El propietario de TurnoShift ha ampliado formalmente el alcance del MVP de preproducción. Las capacidades complementarias que anteriormente se consideraban extensiones posteriores o dependientes de acuerdos particulares pasan a ser componentes estructurales de la versión preproducción.

El objetivo central se mantiene inalterable: **permitir que una empresa piloto opere el sistema de forma completa, predecible y autónoma en su entorno real**. Esta ampliación no incorpora supuestos legales ni cálculos salariales/nómina, sino que robustece el motor operativo de planificación y control de presencia.

### Principios Rectores del Incremento:
1. **Continuidad y Preservación:** Se conservan intactos todos los módulos previamente construidos (V1 a V34, API REST, Planner UI, Portal Mi Horario, Intercambios, Control de Asistencia, Reportes de Horas y Cobertura Operativa).
2. **Determinismo y Rigor Laboral:** Ninguna automatización ni asignación asistida relaja restricciones silenciosamente ni utiliza modelos heurísticos u opacos. Si una necesidad no puede cubrirse sin infringir una regla, se informa explícitamente.
3. **Inmutabilidad y Auditoría:** Se preserva la separación relacional estricta entre borradores editables e instantáneas inmutables de publicación (*snapshots* con huella criptográfica SHA-256).
4. **Desacoplamiento del Entorno:** La preparación técnica local (diseño, migraciones Flyway, dominio, pruebas automatizadas en Testcontainers y frontend) se desarrolla de forma independiente de la contratación de servidores de hosting, dominios públicos o servicios SMTP externos.

---

## 2. Línea Base Verificada del Sistema (Migraciones V1 a V34)

La siguiente tabla refleja el estado técnico real de los componentes construidos, distinguiendo con rigor entre lo implementado en código, las pruebas técnicas reportadas en el build y los ensayos integrados que permanecen pendientes en preproducción.

| Módulo / Capacidad | Componentes Implementados en Código | Pruebas Técnicas Reportadas | Ensayo Integrado Pendiente |
| :--- | :--- | :--- | :--- |
| **Identidad, Sesiones y Multi-tenant** | Migraciones `V1`–`V11`. Argon2id, Spring Session JDBC en SQL Server (`V9`), tokens SHA-256 no persistidos en texto plano (`V6`), límite 8h, particionamiento por `organization_id`. Frontend `LoginPage` y `SetupPage`. | Pruebas unitarias y de integración sobre Testcontainers (`SecurityInfrastructureIT`, `PasswordResetHttpIT`, `OperatorSecuritySessionIT`). | Concurrencia de múltiples usuarios en red externa iniciando sesión y expirando sesiones. |
| **Operador de Plataforma e Incorporación** | Migraciones `V10`, `V11`. `PlatformOperator`, bloqueo `sp_getapplock`, endpoints `/api/v1/operator/**`, idempotencia en `api_operations`. | Pruebas IT en `OperatorOrganizationOnboardingIT` y `OperatorInitialAccessLinkIT`. | Incorporación de organización real desde el entorno de preproducción. |
| **Configuración, Puestos y Empleados** | Migraciones `V12`, `V13`, `V14`. `OrganizationConfigurationController`, `PositionController`, `EmployeeController`, `expectedLockVersion`. Frontend `/app/configuracion`, `/app/puestos`, `/app/equipo`. | Pruebas unitarias y de integración (`PositionControllerIT`, `EmployeeControllerTest`, `EmployeePersistenceIT`). | Creación y mantenimiento de estructura y personal en sesión continua de navegador. |
| **Importación Masiva Excel** | `EmployeeImportController`, `EmployeeExcelParser` con Apache POI, transaccionalidad atómica y reporte de errores por fila. Frontend `EmployeeImportModal.tsx`. | Pruebas unitarias e IT (`EmployeeImportControllerIT`) con archivos válidos, inválidos y límites de tamaño. | Carga en vivo de la nómina real de la empresa piloto desde su archivo corporativo. |
| **Políticas Operativas e Indisponibilidades** | Migraciones `V15`, `V16`, `V17`. `planning_policy_versions` append-only, candado `sp_getapplock`, `UnavailabilityController`, regla RN-013. Frontend `/app/indisponibilidades`. | Pruebas unitarias e IT (`PolicyPersistenceIT`, `UnavailabilityControllerIT`). | Registro de indisponibilidades y verificación de bloqueo en cuadrícula por el planificador. |
| **Planificación Semanal y Publicación (I3)** | Migraciones `V18`, `V19`. Dominio `ShiftInterval`, motor determinista `ScheduleValidationEngine`, candado `TurnoShift_OrgPlanning_<orgId>`, publicación en 7 pasos atómicos con huella SHA-256. Frontend `/app/planificacion`. | Pruebas de persistencia y motor (`SchedulePlanningPersistenceIT`, `ScheduleValidationEngineTest`, repositorios JDBC). | Elaboración de un cuadrante semanal de 30 personas, resolución de advertencias y publicación oficial. |
| **Portal del Colaborador e Intercambios (I4)** | Migración `V20`. Dominio `ShiftExchange`, validación cruzada determinista, aprobación atómica. Frontend `/app/mi-horario` e `/app/intercambios`. | Pruebas unitarias e IT de swaps. Comprobación funcional previa con usuarios de prueba. | Flujo de intercambio entre dos colaboradores reales desde smartphones y aprobación por supervisor. |
| **Disponibilidad Semanal Preferida** | Migraciones `V21`, `V22`. Endpoints para declarar disponibilidad semanal preferida por colaborador. | Pruebas unitarias de repositorio y controladores. | Declaración de disponibilidad y visualización por el planificador en la cuadrícula. |
| **Turnos Abiertos / Vacantes (Open Shifts)** | Migraciones `V23`, `V24`. `open_shifts`, publicación de turnos vacantes, adjudicación transaccional. | Pruebas de integración de base de datos y casos de uso. | Publicación de turno abierto por supervisor, postulación de colaborador y adjudicación al cuadrante. |
| **Solicitudes de Ausencia Formales** | Migración `V25`. Circuito de solicitud de ausencia por colaborador y aprobación por supervisor. | Pruebas de persistencia y aplicación de reglas. | Solicitud de ausencia en UI, aprobación de supervisión y reflejo en cuadrícula. |
| **Plantillas de Planificación Semanal** | Migración `V27`. Entidades de plantilla, endpoints y casos de uso de guardado y aplicación. | Pruebas unitarias de dominio y persistencia. | Guardar cuadrante complejo como plantilla y aplicarlo sobre semana futura vacía. |
| **Control y Fichaje de Asistencia** | Migración `V30`. `AttendanceController`, jornadas abiertas/cerradas, cálculo de duración, comparación con turnos planificados y exportación Excel. | Pruebas de integración de asistencia (`AttendanceIT`, `AttendanceReportIT`). | Marcación de entrada y salida real por colaboradores comprobando estado de jornada en vivo. |
| **Corrección de Asistencia con Historial** | Migraciones `V31`, `V32`. `attendance_correction_requests`, `attendance_correction_histories`, aplicación autorizada transaccional, control de concurrencia coordinado con salidas normales. | Pruebas de integración con concurrencia real y pruebas unitarias de casos de uso de corrección. | Solicitud de corrección por colaborador, aplicación por supervisor en UI y auditoría inmutable. |
| **Reporte de Horas y Exportación Excel** | Endpoint y casos de uso de reporte de horas de asistencia por rango local, intersección de jornadas nocturnas y exportación Excel (.xlsx). | Pruebas unitarias de cálculo de horas y pruebas de integración de exportación Excel. | Comparación celda por celda entre el reporte visual en pantalla y los registros del archivo Excel. |
| **Requisitos y Cobertura de Dotación** | Migración `V34`. `IntervalCoverageCalculator` determinista en intervalos semiabiertos, cálculo de solapamientos por colaborador único simultáneo, validación estricta de borrador abierto/activo. Frontend `StaffingCoverageModal`. | 26 pruebas automatizadas aprobadas (`IntervalCoverageCalculatorTest`, `StaffingCoverageControllerTest`, `StaffingCoverageIT`, `StaffingCoverageOpenApiContractTest`). | Configuración de requisitos en una semana real, adición progresiva de turnos y verificación visual de tramos cubiertos/déficit. |
| **Notificaciones Internas** | Migraciones `V26`, `V28`, `V29`, `V33`. Tabla `internal_notifications` con deduplicación por tipo y actor. Componente frontend `NotificationBell`. | Pruebas unitarias de eventos y navegación segura. | Recepción en vivo de campana ante eventos de intercambio y corrección de asistencia durante la operación. |
| **Invitaciones por Correo (SMTP)** | `SmtpInvitationEmailSender` (`com.turnoshift.team.infrastructure.email`), `InvitationEmailProperties`, integración con `JavaMailSender` en backend y modal de aprovisionamiento en frontend. Formato `#token=...` en fragmento hash compatible con `DEC-09`. | Pruebas unitarias de composición de mensajes HTML/texto y enmascaramiento de logs. | Conexión y prueba con servidor SMTP real en preproducción para recepción efectiva en bandeja de entrada. |

---

## 3. Definición Funcional de las 7 Nuevas Capacidades

```mermaid
flowchart TD
    M1["1. Multisede Operativa\n(Sedes activas, adscripción,\npermisos, descansos cross-site)"] --> M2["2. Certificaciones\n(Catálogo, requisitos por puesto,\nvigencias, bloqueo determinista)"]
    M2 --> M3["3. Pausas en Turnos\n(Planificación interna, fichaje,\nregla de horas sin alterar descanso)"]
    M3 --> M4["4. Vacaciones con Saldos\n(Bolsa de días, solicitud,\nreserva, consumo e indisponibilidad)"]
    M4 --> M5["5. Cesión Unilateral\n(Drop shift, bolsa de cobertura,\nno desvinculación previa, aprobación)"]
    M5 --> M6["6. Rotaciones Configurables\n(Ciclos de turnos/descansos,\nproyección a borradores futuros)"]
    M6 --> M7["7. Asignación Asistida Determinista\n(Generación de borrador desde dotación,\ndisponibilidad y reglas; reporte de déficits)"]
```

---

### 3.1 Módulo 1: Pausas — Planificación y Registro de Descansos Intrajornada

#### Incompatibilidad Crítica Identificada:
> [!WARNING]
> **No utilizar dos turnos separados para simular una pausa.**  
> En el motor determinista de TurnoShift, la regla `RN-018` (`MINIMUM_REST_VIOLATION`) exige un descanso continuo mínimo (ej. 11 o 12 horas) entre turnos consecutivos del mismo colaborador. Si se programaran dos turnos separados el mismo día (ej. 08:00–12:00 y 13:00–17:00), el intervalo intermedio de 1 hora dispararía una infracción de descanso mínimo interjornada, corrompiendo la semántica legal de los descansos diarios.

#### Diseño Funcional y Reglas Operativas:
1. **Estructura Interna del Turno:**
   - Una asignación de turno (`DraftAssignment`, `PublicationAssignment`) define un intervalo principal continuo $[startsAt, endsAt)$ (15 a 960 min) y puede contener una o varias pausas planificadas (`planned_breaks`).
   - Cada pausa define un subintervalo $[breakStart, breakEnd)$ estrictamente contenido dentro del turno: $startsAt \le breakStart < breakEnd \le endsAt$.
   - Las pausas de un mismo turno no pueden solaparse entre sí.
   - Cada pausa tiene una clasificación operativa: **Computable** (tiempo que cuenta dentro de la jornada efectiva) o **No Computable** (descanso que se deduce del tiempo efectivo de jornada, ej. refrigerio no computado). No realiza cálculos monetarios ni de nómina.
2. **Registro de Pausas en Asistencia:**
   - En la jornada física (`attendance_records`), el colaborador puede registrar eventos de inicio y fin de pausa (`break_in_at` y `break_out_at`) vinculados a su marcación de entrada activa.
   - Las pausas participan del mismo control de concurrencia optimista (`lock_version`) de la jornada de asistencia.
3. **Efecto en las Horas Registradas:**
   - Duración bruta de la jornada cerrada: $\Delta_{bruta} = clockOut - clockIn$.
   - Duración efectiva neta registrada: $\Delta_{neta} = \Delta_{bruta} - \sum \text{Pausas No Computables}$.
   - Las pausas computables no se descuentan de la duración efectiva.
   - Si una jornada permanece abierta, no se infiere su salida ni el cierre de pausas en curso.

#### Actores y Recorrido:
- **Supervisor:** Al crear o editar un turno en la cuadrícula de planificación, define opcionalmente las pausas programadas indicando horario y si computa para las horas del turno.
- **Colaborador:** Al iniciar su refrigerio o descanso, pulsa *"Iniciar Pausa"* en `/app/asistencia`. Al retornar a su puesto, pulsa *"Finalizar Pausa"*. En su historial visualiza el desglose de tiempo bruto, pausas y tiempo efectivo.

#### Criterios Observables de Aceptación:
- El motor de validación valida un turno con pausa interna sin disparar la infracción de descanso mínimo `RN-018`.
- Un turno con una pausa no computable de 60 minutos refleja en la planificación y en el reporte de horas exactamente la duración neta deduciendo dichos 60 minutos.
- El colaborador no puede registrar inicio de pausa si no tiene una jornada abierta previamente (`clock_in_at` activo).

---

### 3.2 Módulo 2: Rotaciones — Ciclos Configurables de Turnos y Descansos

#### Diseño Funcional y Reglas Operativas:
1. **Definición de Patrones Cíclicos:**
   - Catálogo de ciclos de rotación (`rotation_patterns`): define una plantilla secuencial de longitud configurable en días ($N$ días, ej. 7, 14, 21, 28 días).
   - Cada día de la secuencia define:
     - Tipo de día: **Laborable** (con hora inicio, hora fin, puesto y pausas) o **Descanso / Libre (OFF)**.
   - Ejemplos soportados: ciclos 5x2 (5 laborables, 2 libres), 6x1, 4x3, o rotaciones semanales de turno (Semana 1 Mañana, Semana 2 Tarde, Semana 3 Noche).
2. **Asignación y Desfase por Colaborador:**
   - Un colaborador se suscribe a un ciclo de rotación indicando una fecha de anclaje (fecha de inicio del ciclo) y un desfase inicial (*phase offset*) para escalonar la presencia de varios colaboradores en el mismo ciclo.
3. **Proyección hacia Semanas Futuras:**
   - La aplicación de un ciclo a semanas futuras genera asignaciones en un **borrador de trabajo estándar (`ScheduleDraft`)**, sin saltarse ninguna regla:
     - Reutiliza exactamente los agregados existentes de borrador.
     - El motor determinista (`ScheduleValidationEngine`) valida el borrador generado frente a indisponibilidades, solapamientos y descansos en fronteras.
     - **Invariante de publicación inmutable:** La rotación jamás escribe directamente en publicaciones oficiales; crea o actualiza un borrador editable para que el supervisor lo revise, ajuste celda por celda y lo publique oficialmente.

#### Actores y Recorrido:
- **Administrador:** Crea y cataloga los patrones de rotación corporativos en la configuración del sistema.
- **Supervisor:** Asigna colaboradores a una rotación y proyecta el ciclo sobre una semana futura en `/app/planificacion`. El sistema pre-popula el borrador semanal; el supervisor revisa advertencias, realiza ajustes contextuales y ejecuta la publicación oficial.

#### Criterios Observables de Aceptación:
- La proyección de un ciclo 5x2 sobre una semana de 7 días genera exactamente 5 turnos laborables y 2 días libres según el desfase del colaborador.
- La proyección respeta las indisponibilidades activas del colaborador, señalando la inconsistencia en el borrador generado si coincide con un día de turno.
- Los turnos generados por rotación permanecen en estado borrador mutable hasta que el supervisor los publica formalmente.

---

### 3.3 Módulo 3: Cesión Unilateral de Turnos (Shift Giveaway / Drop Shift)

#### Diseño Funcional y Reglas Operativas:
1. **Fase 1: Solicitud de Liberación (Drop Request):**
   - El colaborador titular de un turno publicado solicita liberarlo indicando el motivo de la cesión.
   - **Invariante crítica de compromiso publicado:** El titular original **sigue siendo el responsable formal del turno publicado** hasta que la cobertura sea aceptada por un compañero y aprobada oficialmente por el supervisor. El turno no desaparece ni se elimina de la publicación vigente antes de resolver la cobertura.
2. **Fase 2: Publicación en Bolsa de Cobertura y Postulación:**
   - El turno solicitado para liberación se expone a colaboradores elegibles en una bolsa interna de turnos a cubrir (reutilizando y coordinando con la estructura de turnos vacantes `open_shifts`, `V23`/`V24`).
   - Criterios de elegibilidad del postulante:
     - Mismo puesto de trabajo del turno.
     - Colaborador activo en nómina.
     - Certificaciones obligatorias vigentes para el puesto.
     - Libre de solapamientos horarios con turnos propios en la misma fecha.
     - Respeto estricto del descanso mínimo interjornada antes y después del turno a cubrir.
   - Uno o más colaboradores elegibles pueden postularse para cubrir el turno.
3. **Fase 3: Aprobación del Responsable y Resolución Atómica:**
   - El supervisor revisa las postulaciones recibidas para el turno en cesión.
   - Al seleccionar a un postulante y aprobar la cesión:
     - El sistema ejecuta una transacción atómica que emite una nueva revisión de publicación (`SchedulePublication` de origen `REVISION` o evento de cesión).
     - Se transfiere formalmente la titularidad del turno al colaborador postulante.
     - Se notifica internamente al titular original (confirmando su liberación) y al nuevo titular (confirmando su asignación).
     - Si vence el plazo de cobertura sin postulantes o el supervisor rechaza la cesión, el turno permanece asignado al titular original.

#### Actores y Recorrido:
- **Colaborador Titular:** Desde `/app/mi-horario`, selecciona un turno publicado y pulsa *"Solicitar Cesión / Liberación"*, ingresando el motivo.
- **Colaborador Postulante:** En su portal, visualiza la sección de turnos disponibles para cobertura, verifica el horario y pulsa *"Postular a Turno"*.
- **Supervisor:** En la bandeja de gestión de turnos (`/app/intercambios` o bandeja de cobertura), visualiza la solicitud de cesión y los candidatos postulados, selecciona al colaborador idóneo y pulsa *"Aprobar Cesión"*.

#### Criterios Observables de Aceptación:
- El titular original visualiza el turno como *"Cesión Solicitada (Responsabilidad Activa)"* en su portal hasta la aprobación final.
- El sistema impide postularse a un colaborador cuyo descanso mínimo o solapamiento horario sea violado por el turno en cesión.
- Al aprobarse la cesión, el cuadrante oficial vigente actualiza el titular del turno sin pérdida de trazabilidad en el historial de eventos de publicación.

---

### 3.4 Módulo 4: Vacaciones con Saldos — Asignación, Reserva y Consumo

#### Delimitación Legal:
> [!IMPORTANT]
> **No inventar legislaciones laborales ni reglas salariales por país.**  
> TurnoShift modela la gestión operativa del saldo de días de vacaciones acordado entre la empresa y el trabajador (días asignados, días consumidos, días disponibles). No liquida vacaciones en dinero, no computa aportes provisionales ni deduce indemnizaciones laborales.

#### Diseño Funcional y Reglas Operativas:
1. **Configuración de Bolsa de Vacaciones:**
   - Registro de saldo por colaborador y período anual (`employee_vacation_balances`):
     - `period_year`: Año o ciclo de asignación (ej. 2026).
     - `total_days_allocated`: Días totales asignados o devengados configurables por la administración (ej. 15, 20 o 30 días, según política de la empresa).
     - `days_used`: Días consumidos mediante vacaciones efectivamente aprobadas y gozadas.
     - `days_pending_approval`: Días comprometidos en solicitudes pendientes de resolución.
     - Saldo disponible: $Saldo = total\_days\_allocated - (days\_used + days\_pending\_approval)$.
2. **Circuito de Solicitud y Reserva:**
   - El colaborador solicita vacaciones seleccionando un rango de fechas $[fechaInicio, fechaFin]$.
   - El sistema calcula la cantidad de días del intervalo y valida que no supere el saldo disponible del colaborador.
   - Al registrar la solicitud, los días requeridos pasan a `days_pending_approval`, reservando el saldo para evitar solicitudes simultáneas que excedan el total disponible.
3. **Resolución y Efecto en la Planificación:**
   - **Aprobación:**
     - Los días pasan de `days_pending_approval` a `days_used`.
     - Se genera automáticamente una indisponibilidad de personal (`employee_unavailabilities`, `V17`) con motivo `VACACIONES` para el rango aprobado.
     - El motor de planificación (`ScheduleValidationEngine`) bloquea preventivamente cualquier intento de asignar turnos al colaborador en esas fechas.
   - **Rechazo:**
     - Los días reservados en `days_pending_approval` se liberan inmediatamente al saldo disponible.
     - Se registra el motivo del rechazo en el historial de la solicitud y se notifica al colaborador.

#### Actores y Recorrido:
- **Administrador:** Configura la asignación inicial de días de vacaciones por colaborador en `/app/equipo`.
- **Colaborador:** Consulta su saldo disponible en su portal y registra una solicitud de vacaciones con fecha de inicio y fin.
- **Supervisor / Administrador:** Recibe la solicitud en su bandeja de ausencias, revisa el impacto en la cobertura operativa y aprueba o rechaza la solicitud.

#### Criterios Observables de Aceptación:
- El colaborador no puede solicitar más días de los que tiene en su saldo disponible actual.
- Al aprobarse una solicitud, el supervisor no puede asignar turnos al colaborador durante ese período en ningún borrador semanal (infracción `EMPLOYEE_UNAVAILABLE`).
- Al rechazarse una solicitud, el saldo disponible del colaborador se restablece exactamente al valor previo a la solicitud.

---

### 3.5 Módulo 5: Certificaciones y Acreditaciones de Personal

#### Diseño Funcional y Reglas Operativas:
1. **Catálogo Corporativo de Certificaciones:**
   - Entidad `certifications`: código único (`[A-Z0-9-]`), nombre descriptivo (ej. *"Carné de Manipulador de Alimentos"*, *"Primeros Auxilios"*, *"Operador de Montacargas"*), descripción y tipo de vigencia (vigencia en meses o sin caducidad).
2. **Requisitos de Certificación por Puesto:**
   - Asociación `position_certification_requirements`: define qué certificaciones son de tenencia **obligatoria** para poder ser asignado a un puesto específico (`position_id`).
   - Un puesto puede exigir 0, 1 o varias certificaciones obligatorias concurrentes.
3. **Acreditaciones por Colaborador y Control de Vigencia:**
   - Registro `employee_certifications`: vincula a un colaborador con una certificación del catálogo, indicando fecha de expedición, fecha de vencimiento (`valid_until` nullable) y número de acreditación/documento.
   - Estado evaluado en tiempo real: **Vigente** ($valid\_until \ge fecha$) o **Vencida** ($valid\_until < fecha$).
4. **Comprobación Determinista en Planificación y Adjudicaciones:**
   - En el motor `ScheduleValidationEngine`: al evaluar una asignación de turno (en borrador, copia, rotación, postulación a turno abierto o cesión):
     - El motor recupera las certificaciones obligatorias del puesto.
     - Valida que el colaborador posea cada una de las certificaciones requeridas con vigencia activa durante la fecha y horario del turno.
     - Si falta una certificación requerida o está vencida en la fecha del turno: emite un error bloqueante `CERTIFICATION_MISSING` o `CERTIFICATION_EXPIRED`.

#### Actores y Recorrido:
- **Administrador:** Gestiona el catálogo de certificaciones y define qué certificaciones son obligatorias para cada puesto en `/app/puestos`. Registra y actualiza las acreditaciones y vigencias del personal en `/app/equipo`.
- **Supervisor:** Al armar la planificación o revisar postulaciones a turnos, el motor previene asignaciones a colaboradores cuyas certificaciones se encuentren vencidas en la semana del cuadrante.

#### Criterios Observables de Aceptación:
- Si el puesto `COC-01` exige la certificación `SAN-01` y un colaborador tiene su acreditación vencida antes del lunes de la semana planificada, el motor bloquea la asignación del turno reportando el error de certificación.
- Una certificación sin fecha de caducidad (`valid_until = NULL`) se evalúa permanentemente como vigente mientras permanezca activa.

---

### 3.6 Módulo 6: Multisede Operativa con Protección Cross-Site

#### Invariante Crítica de Protección de Personal:
> [!IMPORTANT]
> **Protección Cross-Site de Solapamientos y Descansos:**  
> Un colaborador no puede estar presente físicamente en dos sedes al mismo tiempo, ni se le pueden exigir jornadas consecutivas que violen su descanso mínimo legal por el hecho de alternar entre sucursales. Las restricciones de descanso interjornada (`RN-018`) y solapamiento horario (`RN-017`) deben evaluarse **a nivel de toda la organización**, independientemente de la sede en la que se planifiquen los turnos.

#### Diseño Funcional y Reglas Operativas:
1. **Desmantelamiento de Restricción Mono-sede:**
   - Se elimina la restricción de sede única activa por organización (`max_active_sites = 1`, `V2`, `V3`).
   - Cada organización puede mantener múltiples sedes activas (`sites`), cada una con su código, nombre comercial, zona horaria y dirección.
2. **Adscripción y Sedes Habilitadas:**
   - Cada colaborador tiene una sede principal de adscripción (`site_id` en `employees`).
   - Tabla de habilitaciones secundarias (`employee_site_authorizations`): lista qué otras sedes de la organización están autorizadas para programar turnos al colaborador.
3. **Gobernanza de Supervisión por Sede:**
   - Los usuarios con rol `SUPERVISOR` reciben una lista de sedes asignadas (`supervisor_site_scopes`). Solo pueden crear borradores, gestionar turnos y autorizar correcciones en las sedes que tengan autorizadas.
   - Los usuarios con rol `ADMINISTRADOR` mantienen alcance global sobre todas las sedes de la organización.
4. **Planificación y Validación Cruzada entre Sedes:**
   - La planificación se gestiona por cuadrantes semanales de sede (`schedules` por `site_id` y `week_start`).
   - Al validar un borrador en la Sede A, el motor consulta las asignaciones ya publicadas o en borrador del colaborador en la Sede B para esa misma semana:
     - `SHIFT_OVERLAP`: detecta y bloquea solapamientos entre turnos de distintas sedes.
     - `MINIMUM_REST_VIOLATION`: valida el descanso mínimo continuo entre la salida de un turno en la Sede A y la entrada del siguiente turno en la Sede B (con posibilidad de configurar un margen adicional de traslado entre locales).

#### Actores y Recorrido:
- **Administrador:** Crea nuevas sedes en `/app/configuracion` y asigna a los supervisores las sedes que tienen bajo su responsabilidad.
- **Supervisor:** Selecciona la sede operativa a planificar desde un conmutador de sede en la cabecera del Planner (`/app/planificacion`). El motor previene que programe a personal que ya tiene turnos o descansos comprometidos en otra sucursal.
- **Colaborador:** En `/app/mi-horario`, visualiza sus turnos semanales consolidados con indicación explícita de la sede y dirección correspondiente a cada turno.

#### Criterios Observables de Aceptación:
- El supervisor de la Sede Centro intenta programar a un colaborador de 14:00 a 22:00, pero el sistema bloquea la asignación porque el colaborador ya está programado en la Sede Norte de 08:00 a 16:00 del mismo día (solapamiento o descanso insuficiente).
- Un supervisor asignado exclusivamente a la Sede Norte no puede acceder a los borradores ni aprobar correcciones de la Sede Centro (`403 ACCESS_DENIED`).

---

### 3.7 Módulo 7: Asignación Asistida Determinista de Cuadrantes

#### Requisito No Negociable de Transparencia y Rigor:
> [!IMPORTANT]
> **Determinismo y Prohibición de Relajación Silenciosa:**  
> La asignación asistida es un algoritmo determinista (dadas las mismas entradas produce exactamente el mismo borrador, sin azar ni modelos opacos). Si para una franja horaria requerida no existen suficientes colaboradores que satisfagan **todas las reglas**, el algoritmo **NO relaja descansos, ni asigna a personal sin certificaciones, ni omite solapamientos**. Informa la necesidad como déficit no cubierto en un reporte estructurado.

#### Diseño Funcional y Reglas Operativas:
1. **Entradas del Motor de Asignación:**
   - Requisitos de dotación de la semana (`schedule_staffing_requirements`, `V34`): puesto, día, franja horaria $[inicio, fin)$ y cantidad mínima requerida de personas simultáneas.
   - Catálogo de colaboradores habilitados para el puesto en la sede correspondiente.
   - Certificaciones obligatorias vigentes del puesto.
   - Disponibilidad semanal preferida declarada por el personal (`V21`/`V22`).
   - Indisponibilidades activas, ausencias formales y vacaciones aprobadas.
   - Turnos ya consolidados en publicaciones de frontera (domingo anterior y lunes posterior) y en otras sedes de la organización.
   - Política operativa vigente: descanso mínimo entre jornadas (`RN-018`) y tope de minutos semanales (`RN-023`).
2. **Algoritmo Determinista de Selección:**
   - Ordenación determinista y canónica de requisitos (por prioridad horaria y criticidad de puesto).
   - Filtrado estricto de candidatos elegibles para cada franja:
     - Habilitación de puesto y sede.
     - Certificaciones obligatorias vigentes.
     - Disponibilidad horaria compatible sin ausencias ni indisponibilidades.
     - Cumplimiento estricto de descansos mínimos antes y después del turno propuesto.
     - Ausencia de solapamientos horarios.
   - Ponderación determinista de selección entre candidatos aptos:
     - 1. Mayor coincidencia con la disponibilidad preferida declarada por el colaborador.
     - 2. Menor cantidad de minutos semanales acumulados en la semana (balanceo equitativo).
     - 3. Criterio de desempate determinista estable (ej. orden alfabético por código de colaborador).
3. **Generación del Borrador y Reporte de Inconsistencias:**
   - El resultado del algoritmo se inserta en un **borrador de trabajo estándar (`ScheduleDraft`)** de la semana y sede seleccionadas.
   - Si una necesidad no puede ser satisfecha por falta de candidatos aptos, la franja se registra en un reporte de necesidades no cubiertas (`AssistedAssignmentReport`: tramo, cantidad requerida, cantidad lograda, déficit y causa del bloqueo de candidatos descartados).
   - **Revisión obligatoria del supervisor:** El borrador generado se presenta en la cuadrícula de planificación para revisión humana. El supervisor analiza los déficits, realiza modificaciones manuales celda por celda si lo considera pertinente y ejecuta la publicación oficial.

#### Actores y Recorrido:
- **Supervisor:** En `/app/planificacion`, tras definir sus requisitos de dotación, pulsa *"Generar Propuesta Asistida"*. El sistema ejecuta el cálculo determinista y puebla el borrador, desplegando un resumen con el porcentaje de cobertura alcanzado y la lista de franjas no cubiertas con su justificación. El supervisor revisa y publica.

#### Criterios Observables de Aceptación:
- Dadas las mismas entradas de dotación, personal y disponibilidades, dos ejecuciones consecutivas producen exactamente las mismas asignaciones celda por celda.
- Si para cubrir un turno nocturno el único colaborador disponible violaría su descanso mínimo de 11 horas respecto al turno del día anterior, el algoritmo deja la plaza vacante y reporta el déficit por descanso insuficiente en lugar de violar la regla.
- El borrador generado no se publica automáticamente: requiere la revisión, reconocimiento de advertencias y confirmación expresa del supervisor.

---

## 4. El Recorrido Operativo Completo en el MVP Ampliado

Con la integración de los 7 módulos, el flujo de trabajo diario de la empresa piloto se articula de la siguiente manera:

```mermaid
sequenceDiagram
    autonumber
    actor Admin as Administrador
    actor Sup as Supervisor
    actor Colab as Colaborador
    participant Sys as TurnoShift Platform

    Note over Admin, Sys: Fase 1: Estructura, Sedes y Personal
    Admin->>Sys: Da de alta Sedes Múltiples y Puestos con Certificaciones Obligatorias
    Admin->>Sys: Importa Nómina vía Excel y asigna saldos de Vacaciones
    Admin->>Sys: Aprovisiona Cuentas (despacho automático de correo SMTP #token=...)

    Note over Sup, Sys: Fase 2: Configuración Operativa y Cuadrantes
    Colab->>Sys: Declara Disponibilidad Semanal Preferida en Mi Horario
    Sup->>Sys: Define Requisitos de Dotación (Personal mínimo por franja y puesto)
    Sup->>Sys: Proyecta Ciclos Rotativos o ejecuta Asignación Asistida Determinista
    Sys-->>Sup: Borrador generado + Reporte de Franjas no Cubiertas (sin relajar reglas)
    Sup->>Sys: Revisa en cuadrícula, define pausas, reconoce advertencias y Publica

    Note over Colab, Sys: Fase 3: Operación en Vivo, Asistencia e Intercambios
    Colab->>Sys: Consulta turnos en Mi Horario (detallando sede y pausas)
    Colab->>Sys: Ficha Entrada, Inicio/Fin de Pausas y Salida en Asistencia
    Colab->>Sys: Solicita Cesión Unilateral de turno publicado (mantiene responsabilidad)
    Sys-->>Colab: Expone turno en bolsa de cobertura a personal elegible con certificaciones
    actor Colab2 as Colaborador 2
    Colab2->>Sys: Se postula para cubrir el turno
    Sup->>Sys: Aprueba la cesión y el sistema emite nueva revisión oficial del cuadrante

    Note over Sup, Sys: Fase 4: Auditoría y Cierre
    Colab->>Sys: Solicita corrección de marcaje de entrada con motivo
    Sup->>Sys: Aplica corrección autorizada con historial inmutable
    Admin->>Sys: Consulta Reporte de Horas efectivas netas y exporta a Excel
```

---

## 5. Impacto sobre Decisiones y Restricciones Arquitectónicas Anteriores

La incorporación de estas 7 capacidades impacta de forma directa sobre decisiones y supuestos documentados previamente:

### 5.1 Modificación de Sede Única (`DEC-01`, `V2`, `V3`)
- **Estado anterior:** `max_active_sites = 1` forzado por restricción CHECK en `organizations` e índice filtrado en `sites`.
- **Nuevo alcance:** Se retira la restricción mono-sede. Se admite `max_active_sites > 1`.
- **Impacto arquitectónico:** Los casos de uso que resolvían la sede implícitamente mediante `findActiveSiteByOrganizationId` ahora requieren `siteId` explícito en las consultas de planificación y dotación, manteniendo fallback a la sede principal solo cuando aplique.

### 5.2 Semántica de Pausas frente a Descanso Mínimo (`RN-018`)
- **Estado anterior:** No existía modelado de pausas intrajornada; los turnos eran bloques atómicos continuos. Se había evaluado la posibilidad de fraccionar jornadas en dos turnos independientes.
- **Nuevo alcance:** Se rechaza categóricamente fraccionar una jornada en dos turnos para modelar una pausa, ya que dispararía la infracción de descanso interjornada `RN-018`.
- **Impacto arquitectónico:** Las pausas se modelan como entidades internas subordinadas al intervalo del turno, deduciendo únicamente su duración del tiempo neto registrado cuando sean no computables.

### 5.3 Disponibilidad: De Indicador Orientativo a Insumo Algorítmico
- **Estado anterior:** Las disponibilidades semanales preferidas (`V21`/`V22`) eran registros pasivos consultables por el planificador.
- **Nuevo alcance:** La asignación asistida determinista utiliza la disponibilidad como criterio formal de ponderación para seleccionar entre candidatos igualmente aptos.

### 5.4 Cómputo de Horas Registradas: Deducción Neta sin Cálculos Salariales
- **Estado anterior:** La duración de una jornada de asistencia cerrada era estrictamente $clockOut - clockIn$.
- **Nuevo alcance:** La duración efectiva neta descuenta las pausas no computables debidamente registradas o planificadas.
- **Límite inviolable:** TurnoShift calcula horas efectivas de presencia operativa; no realiza cálculos de recargos nocturnos, horas extras remunerables ni liquidaciones salariales.

### 5.5 Inmutabilidad de Publicaciones frente a Rotaciones y Cesiones
- **Estado anterior:** Toda alteración de turnos requería un nuevo borrador manual o un intercambio bilateral 1 a 1 (`V20`).
- **Nuevo alcance:** Las rotaciones y la asignación asistida únicamente crean o actualizan borradores de trabajo mutables; la cesión unilateral genera una nueva revisión de publicación formal atómica con trazabilidad completa de auditoría. Se mantiene intacto el principio de que los colaboradores nunca visualizan asignaciones en borrador.

---

## 6. Secuencia de Implementación y Dependencias Técnicas

> [!NOTE]
> **Numeración Provisional de Migraciones:** Las referencias a versiones como `V35`, `V36`, etc., en este plan de bloques son estrictamente orientativas y provisionales. Cada bloque se subdividirá en entregas incrementales y atómicas según su propio diseño técnico, asignando números correlativos definitivos de migración Flyway únicamente en el momento de su implementación efectiva.

El desarrollo se organiza en siete bloques secuenciales guiados estrictamente por las dependencias del modelo relacional y de dominio:

```mermaid
flowchart LR
    Blk1["Bloque 1:\nMultisede Operativa"] --> Blk2["Bloque 2:\nCertificaciones"]
    Blk2 --> Blk3["Bloque 3:\nPausas en Turnos"]
    Blk1 --> Blk4["Bloque 4:\nVacaciones y Saldos"]
    Blk3 --> Blk5["Bloque 5:\nCesión Unilateral"]
    Blk3 --> Blk6["Bloque 6:\nRotaciones Cíclicas"]
    Blk1 --> Blk7["Bloque 7:\nAsignación Asistida"]
    Blk2 --> Blk7
    Blk3 --> Blk7
    Blk4 --> Blk7
    Blk6 --> Blk7
```

### Bloque 1: Multisede Operativa y Gobernanza por Sede
- **Propósito:** Permitir múltiples sedes activas por empresa y habilitar la supervisión y validación cruzada de personal entre sedes.
- **Diseño Detallado:** Especificado formalmente en el [Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md).
- **Dependencias:** Migraciones `V1`–`V3` (desmantelamiento de checks mono-sede), `sites`, `employees`.
- **Entregables:**
  - Migración `V35`: eliminación de `chk_organizations_max_active_sites_one` y ajuste de índices en `sites`. Tabla `employee_site_authorizations` y tabla `supervisor_site_scopes`.
  - Dominio y Casos de Uso: Adscripción de colaboradores a múltiples sedes, filtro de permisos de supervisor por sede.
  - Validación cross-site en `ScheduleValidationEngine`: detección de solapamientos (`SHIFT_OVERLAP`) y descansos mínimos (`MINIMUM_REST_VIOLATION`) evaluando turnos de todas las sedes de la organización.
  - Frontend: Selector de sede activa en cabecera de la aplicación y gestión de sedes en `/app/configuracion`.

### Bloque 2: Certificaciones y Acreditaciones de Personal
- **Propósito:** Controlar qué puestos exigen certificaciones obligatorias y validar su vigencia al programar turnos.
- **Diseño Detallado:** Especificado formalmente en el [Documento 38](38%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%202%20Certificaciones%20y%20Acreditaciones.md).
- **Dependencias:** Bloque 1, `positions`, `employees`.
- **Entregables:**
  - Migración `V36`: tablas `certifications`, `position_certification_requirements`, `employee_certifications`.
  - Dominio y Casos de Uso: CRUD de certificaciones corporativas, asociación de requisitos a puestos, registro de vigencias por colaborador.
  - Validación en `ScheduleValidationEngine`: emisión de errores bloqueantes `CERTIFICATION_MISSING` y `CERTIFICATION_EXPIRED`.
  - Frontend: Pestaña de certificaciones en `/app/puestos` y registro de acreditaciones con semáforo de vigencia en el detalle del colaborador (`/app/equipo`).

### Bloque 3: Pausas en Turnos y Registro en Asistencia
- **Propósito:** Modelar pausas planificadas dentro de un turno continuo y permitir el fichaje de pausas en asistencia física deduciendo tiempo no computable.
- **Dependencias:** `draft_assignments`, `publication_assignments`, `attendance_records` (`V30`).
- **Entregables:**
  - Migración `V37`: tabla `draft_assignment_breaks`, `publication_assignment_breaks`, y tabla `attendance_record_breaks`.
  - Dominio y Casos de Uso: Validación de pausas contenidas sin solapamiento, cálculo de duración neta de turno, casos de uso de inicio y fin de pausa en asistencia.
  - Regla de horas registradas: Reporte de horas deduce pausas no computables en jornadas cerradas.
  - Frontend: Modales de planificación con sub-formulario de pausas programadas; botones *"Iniciar Pausa"* y *"Finalizar Pausa"* en la vista de asistencia del colaborador.

### Bloque 4: Vacaciones con Saldos y Consumo
- **Propósito:** Gestionar la bolsa de días de vacaciones por colaborador, la reserva en solicitudes y el consumo atómico con generación de indisponibilidad.
- **Dependencias:** `employees`, `employee_unavailabilities` (`V17`), `absence_requests` (`V25`).
- **Entregables:**
  - Migración `V38`: tabla `employee_vacation_balances` e historial de movimientos de saldo.
  - Dominio y Casos de Uso: Asignación de días anuales por administrador, solicitud de vacaciones con reserva de saldo, aprobación con deducción definitiva e inserción de indisponibilidad con motivo `VACACIONES`.
  - Frontend: Indicador de saldo de vacaciones en el portal del colaborador y formulario de solicitud de vacaciones con validación de saldo disponible.

### Bloque 5: Cesión Unilateral de Turnos y Bolsa de Cobertura
- **Propósito:** Permitir que un colaborador solicite liberar un turno publicado y que otro compañero elegible lo cubra con aprobación del supervisor, manteniendo la responsabilidad del titular hasta la resolución.
- **Dependencias:** Bloque 1 (Multisede), Bloque 2 (Certificaciones), `V20` (Swaps), `V23`/`V24` (Open Shifts).
- **Entregables:**
  - Migración `V39`: tabla `shift_drop_requests` y postulaciones de cobertura.
  - Dominio y Casos de Uso: Publicación de turno en bolsa de cobertura, validación determinista de postulantes (aptitud, descansos, certificaciones), aprobación del supervisor con reasignación en publicación y actualización de auditoría.
  - Frontend: Acción *"Solicitar Cesión"* en `/app/mi-horario`, bandeja de turnos disponibles para cobertura y panel de aprobación para supervisores.

### Bloque 6: Patrones y Ciclos Rotativos Configurables
- **Propósito:** Parametrizar ciclos de turnos y descansos (ej. 5x2, 6x1, rotativo 3 turnos) y proyectarlos hacia borradores de semanas futuras.
- **Dependencias:** Bloque 1 (Multisede), Bloque 3 (Pausas), `V18`/`V19` (Planificación).
- **Entregables:**
  - Migración `V40`: tablas `rotation_patterns`, `rotation_pattern_days`, `employee_rotation_subscriptions`.
  - Dominio y Casos de Uso: Creación de patrones cíclicos, suscripción de empleados con fecha de anclaje y desfase, proyección determinista a `ScheduleDraft`.
  - Frontend: Catálogo de rotaciones en configuración y botón *"Proyectar Rotación"* en `/app/planificacion`.

### Bloque 7: Motor de Asignación Asistida Determinista
- **Propósito:** Generar una propuesta determinista de borrador semanal a partir de requisitos de dotación, disponibilidades, certificaciones y restricciones, informando necesidades no cubiertas.
- **Dependencias:** Bloques 1 a 6 concluidos, `V34` (Requisitos de Dotación y Cobertura).
- **Entregables:**
  - Dominio y Servicio de Aplicación: `AssistedScheduleAssignmentEngine` con ordenación determinista, filtrado exhaustivo de candidatos elegibles (certificaciones, sedes, descansos) y reporte estructurado de déficits no cubiertos sin relajación silenciosa.
  - Caso de Uso: `GenerateAssistedScheduleDraftUseCase`, que puebla `ScheduleDraft` y retorna `AssistedAssignmentReport`.
  - Frontend: Acción *"Generar Asignación Asistida"* en `/app/planificacion` y modal de informe de cobertura y plazas no cubiertas.

---

## 7. Criterios Observables de Aceptación por Bloque

1. **Multisede (Bloque 1):**
   - El sistema permite tener 2 o más sedes activas en la misma organización.
   - El intento de programar a un colaborador en la Sede B en un horario que colisione o no respete el descanso mínimo respecto a un turno de la Sede A es rechazado con error `SHIFT_OVERLAP` o `MINIMUM_REST_VIOLATION`.
2. **Certificaciones (Bloque 2):**
   - Al intentar asignar a un colaborador a un puesto que exige carné de sanidad vigente, si su certificación está vencida en la fecha del turno, el sistema emite el error bloqueante `CERTIFICATION_EXPIRED`.
3. **Pausas (Bloque 3):**
   - Un turno de 8 horas con una pausa no computable de 1 hora refleja 7 horas netas en el cálculo de horas registradas.
   - La pausa intrajornada no dispara la infracción de descanso interjornada `RN-018`.
4. **Vacaciones (Bloque 4):**
   - Un colaborador con 10 días disponibles no puede solicitar un período de 12 días (rechazo con `INSUFFICIENT_VACATION_BALANCE`).
   - Al aprobarse una solicitud, el supervisor no puede programarlo en esas fechas en ningún borrador semanal.
5. **Cesión Unilateral (Bloque 5):**
   - El colaborador que solicita liberar un turno sigue apareciendo como titular responsable en la publicación oficial hasta que otro compañero calificado se postule y el supervisor apruebe la cesión.
   - Al aprobarse, el horario oficial refleja al nuevo titular con una nueva versión de publicación.
6. **Rotaciones (Bloque 6):**
   - La proyección de un ciclo rotativo puebla un borrador editable en `/app/planificacion`, permitiendo al supervisor editar o eliminar turnos antes de publicar.
7. **Asignación Asistida (Bloque 7):**
   - Dadas las mismas entradas, la ejecución produce exactamente las mismas asignaciones.
   - Si no hay personal apto para cubrir un turno nocturno respetando el descanso mínimo, la plaza queda vacante y se emite un reporte de déficit explicando la causa del descarte, sin relajar las reglas.

---

## 8. Decisiones de Negocio Pendientes y Opciones Recomendadas

Para iniciar la especificación técnica de cada bloque, se recomienda adoptar las siguientes definiciones de negocio:

1. **Régimen de Asignación de Vacaciones:**
   - *Opción Recomendada:* Configuración de bolsa anual fija por colaborador ingresada manualmente por el administrador (ej. saldo anual asignado), sin acumulación mensual algorítmica. Esto evita modelar devengos laborales complejos y otorga máxima flexibilidad a la empresa piloto.
2. **Margen de Traslado entre Sedes Distintas:**
   - *Opción Recomendada:* Margen de descanso estándar idéntico al descanso interjornada de la política corporativa (ej. 11 horas). Si se requiere programar turnos el mismo día en distintas sedes, requeriría un parámetro configurable de "tiempo mínimo de traslado entre sedes" (ej. 60 minutos).
3. **Plazo Límite para Solicitar Cesión de Turno:**
   - *Opción Recomendada:* Exigir que la solicitud de cesión unilateral se realice con una antelación mínima (ej. 24 o 48 horas antes del inicio del turno) para garantizar que la bolsa de cobertura tenga tiempo hábil de postulación y revisión.
4. **Cálculo de Pausas No Computables en Asistencia:**
   - *Opción Recomendada:* Deducir el tiempo real registrado de la pausa si el colaborador fichó inicio y fin; si el colaborador olvidó fichar la pausa pero estaba programada, el supervisor puede aplicar la corrección correspondiente mediante el módulo de auditoría de asistencia.

---

## 9. Desacoplamiento: Desarrollo Local frente a Despliegue de Preproducción

El trabajo técnico de implementación de los Bloques 1 a 7 se desarrollará **íntegramente en el entorno de desarrollo local**:
- Motor SQL Server en contenedor Docker local (`turnoshift-sqldev`).
- Migraciones Flyway acumulativas (`V35` a `V41`).
- Pruebas unitarias con JUnit 5 y pruebas de integración con Testcontainers.
- Frontend React con Vite y tipos TypeScript estrictos.

La contratación de hosting VPS, dominio DNS y cuentas SMTP de producción se gestionará en paralelo o al finalizar la construcción de los bloques, **sin bloquear ni retrasar en ningún momento el progreso del desarrollo local**.
