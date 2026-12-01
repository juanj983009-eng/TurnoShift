# 35 - Plan de Entrega del MVP en Tres Semanas

**Fecha:** 2026-11-01  
**Estado:** Plan Operativo de Entrega (Compromiso a 21 Días)  
**Propósito:** Definir el plan de ejecución detallado, ordenado y reproducible para completar el recorrido operativo aprobado del MVP de TurnoShift y presentarlo funcionalmente en una demostración dentro de 21 días calendario.

$$\text{Alta Asistida} \longrightarrow \text{Configuración y Políticas} \longrightarrow \text{Personal y Cuentas} \longrightarrow \text{Importación Excel} \longrightarrow \text{Planificación} \longrightarrow \text{Publicación} \longrightarrow \text{Consulta} \longrightarrow \text{Intercambios (I4)}$$

---

## A. Alcance Comprometido y Exclusiones para la Presentación

### 1. Alcance Comprometido (Recorrido Completo del MVP)
El compromiso de esta entrega abarca la ejecución fluida, consistente y segura del ciclo de vida operativo aprobado para el MVP (entregable R1):
1. **Alta e Incorporación Asistida:** Operador de plataforma incorpora la organización mediante API y genera enlace de acceso inicial.
2. **Activación y Configuración:** El primer `ADMINISTRADOR` activa su contraseña en `/setup#token=...`, define nombre comercial, confirma su sede única activa en `/app/configuracion` y verifica la política operativa activa.
3. **Estructura Organizativa y Puestos:** Creación y mantenimiento de puestos de trabajo en `/app/puestos`.
4. **Incorporación Masiva de Personal (Excel):** Carga atómica de colaboradores desde plantilla `.xlsx` en `/app/equipo` (con parser protegido, validación de licencias y reporte de errores por fila).
5. **Aprovisionamiento Seguro de Cuentas de Personal:** El administrador genera enlaces seguros de configuración inicial para supervisores y colaboradores sin contraseñas predeterminadas ni envíos por correo no configurados.
6. **Planificación Semanal (I3.1-c y Planner UI):** Creación de borrador de horario semanal, asignación de turnos, evaluación determinista de descansos mínimos (intradía y frontera) e indisponibilidades, y reconocimiento de advertencias por horas semanales (`DEC-04`).
7. **Publicación Atómica:** Publicación inmutable del horario semanal mediante transacción en base de datos.
8. **Portal del Colaborador ("Mi Horario"):** Consulta en `/app/mi-horario` exclusiva para los turnos asignados al colaborador autenticado en la zona horaria de la organización.
9. **Intercambios Supervisados (Incremento I4 / MVP-07):** Solicitud de intercambio entre colaboradores del mismo puesto, aceptación por el compañero, validación determinista de descansos y colisiones, y aprobación final por el supervisor con actualización del horario publicado.

### 2. Exclusiones Explícitas (Evolución Posterior / Fuera de Alcance)
Para proteger la integridad y el plazo de la entrega, los siguientes módulos se mantienen estrictamente fuera de la demostración:
* **Control de Asistencia y Presencia:** Marcaje de reloj checador, fichaje en tiempo real (*clock-in / clock-out*), biometría y geofencing.
* **Nómina y Pagos:** Cálculo salarial, recargos nocturnos, horas extras monetizadas y exportaciones a sistemas de nómina (*payroll*).
* **Generación Automática con Optimización Heurística/IA:** Asignación automática de turnos mediante solvers NP-completos o algoritmos opacos (la validación es 100% determinista basada en reglas explícitas).
* **Multi-sede Concurrente:** Operación simultánea en múltiples sedes bajo la misma empresa (la arquitectura MVP está acotada a una única sede activa por organización).
* **Autoservicio Público de Registro (*Self-signup*):** El modelo validado es venta B2B asistida por operador de plataforma.
* **Mensajería Interna y Chat no Estructurado.**
* **Notificaciones Push y Mensajería SMS:** Sujetas a costos de infraestructura y desarrollo de app móvil nativa.

---

## B. Dependencias y Camino Crítico

### 1. Diagrama del Camino Crítico
El siguiente diagrama detalla la secuencia obligatoria de dependencias técnicas y funcionales:

```mermaid
flowchart TD
    subgraph S1 ["Semana 1: Incorporación, Identidad y Políticas"]
        E3["Excel Fase 3:\nEndpoint HTTP POST /import"] --> E4["Excel Fase 4-5:\nPruebas IT + Modal UI"]
        E4 --> ACC["Aprovisionamiento de Cuentas:\nCasos de uso app_users + Enlace inicial"]
        POL["Políticas Operativas:\nSección UI en Configuración"]
    end

    subgraph S2 ["Semana 2: Planificación Semanal y Consulta"]
        ACC --> I3C["I3.1-c Backend y API:\nCasos de uso Draft/Shift/Publish + Lock OrgPlanning"]
        POL --> I3C
        I3C --> PUI["Planner UI (Frontend):\nCuadrícula semanal interactiva"]
        I3C --> MHI["Portal del Colaborador (Frontend):\n/app/mi-horario conectado a API"]
    end

    subgraph S3 ["Semana 3: Intercambios y Estabilización"]
        PUI --> I4B["Incremento I4 Backend:\nMigración V20, dominio ShiftExchange y validación"]
        MHI --> I4B
        I4B --> I4UI["Incremento I4 Frontend:\nSolicitar en Mi Horario + Aprobación Supervisor"]
        I4UI --> TEST["Días 19 a 21: Ensayos, Verificación Integrada\ny Congelamiento de Código"]
    end
```

### 2. Análisis del Camino Crítico
* **Punto de Partida Inmediato:** Concluir la importación Excel de extremo a extremo. Es la base para poblar el personal sin fricción manual.
* **Eslabón de Identidad:** Sin la creación de `app_users` para colaboradores, el sistema no puede demostrar la consulta personal en `/app/mi-horario` ni la solicitud de intercambios en I4.
* **Núcleo de Planificación (I3.1-c):** Es el componente de mayor densidad transaccional. Debe serializar mutaciones con `sp_getapplock` (`TurnoShift_OrgPlanning_<orgId>`) y reutilizar los adaptadores existentes (`JdbcPlanningOperationalLockAdapterIT` y `JdbcPublishedAssignmentCommitmentAdapterIT`).
* **Reserva de Estabilización:** Los últimos 3 días (Días 19, 20 y 21) no admiten desarrollo de nuevas características. Son exclusivos para verificación cruzada, pruebas de regresión, carga de datos de demostración y ensayo.

---

## C. Plan de Entregas Pequeñas por Semana

### Semana 1 (Días 1 a 7): Importación Excel, Aprovisionamiento de Cuentas y Políticas

#### Día 1 y 2: Importación Excel — Fase 3 (Controlador HTTP y OpenAPI)
* **Objetivo:** Exponer la capacidad de ingestión masiva mediante endpoint REST seguro.
* **Tareas Técnicas:**
  * Implementar `EmployeeImportController` atendiendo `POST /api/v1/employees/import` (`multipart/form-data`).
  * Validación de cabecera CSRF, autenticación de sesión y rol `ADMINISTRADOR`.
  * Invocar `EmployeeExcelParser` e `ImportEmployeesUseCase`.
  * Mapeo de errores estructurados de fila a RFC 9457 Problem Details (`400 VALIDATION_FAILED` con array de `errors: [{ row, code, field, message }]`).
  * Documentar endpoint y DTOs en `docs/api/openapi.yaml`.

#### Día 3: Importación Excel — Fases 4 y 5 (Pruebas HTTP y Modal en Frontend)
* **Objetivo:** Poner a disposición del usuario final la carga masiva en la pantalla de Equipo.
* **Tareas Técnicas:**
  * Implementar pruebas de integración HTTP en `EmployeeImportControllerIT` con MockMvc y Testcontainers SQL Server (archivos válidos, errores de validación, archivo corrupto, archivo mayor a 2 MiB, concurrencia).
  * Crear componente `EmployeeImportModal.tsx` en `frontend/src/pages/employees/`:
    * Botón de descarga de plantilla limpia `.xlsx`.
    * Selector de archivo con validación local de extensión y tamaño (máx 2 MiB).
    * Advertencia explícita de atomicidad (todas las filas se insertan o ninguna).
    * Confirmación previa y tabla de presentación de errores por fila devueltos por el backend.
* **Resultado Utilizable Semana 1 (Hito 1):** El Administrador puede descargar la plantilla, completarla y cargar hasta 500 colaboradores con reporte inmediato de inconsistencias.

#### Día 4 y 5: Aprovisionamiento Seguro de Cuentas para Personal
* **Objetivo:** Permitir que los colaboradores incorporados tengan cuenta de acceso al sistema.
* **Diseño Propuesto (Pendiente de Aprobación Formal):**
  * Reutilizar la tabla existente `app_users` vinculando `employee_id` (`V14`).
  * Propuesta de emisión de credenciales: reutilizar la tabla `password_reset_tokens` (`V6`) para generar tokens de activación de un solo uso entregados por el Administrador (vigencia temporal propuesta a definir, ej. 48h o 72h).
  * Caso de uso backend propuesto (`ProvisionEmployeeUserUseCase`): crea registro en `app_users` con `is_active = 1`, `password_hash = NULL`, y rol asignado (por defecto `COLABORADOR`, o `SUPERVISOR` según decisión del administrador).
  * Endpoint propuesto (`POST /api/v1/employees/{employeeId}/user-account`): genera el enlace de activación inicial (`https://.../setup#token=...`) y lo retorna en la respuesta al Administrador sin enviar correos ni fijar contraseñas temporales inseguras.
  * En `EmployeesPage.tsx`: Botón "Generar Enlace de Acceso" en la fila del colaborador para copiar el enlace y entregarlo por canal interno seguro.
  * El colaborador abre el enlace en `/setup#token=...` (reutilizando `SetupPage.tsx`) y define su propia contraseña bajo las políticas corporativas.

#### Día 6 y 7: Interfaz de Políticas Operativas de Planificación
* **Objetivo:** Permitir la visualización y parametrización de la política operativa activa requerida por el motor de horarios.
* **Diseño Propuesto:**
  * En `frontend/src/pages/configuration/ConfigurationPage.tsx`, incorporar una pestaña o sección "Políticas de Planificación".
  * Conectar con los endpoints existentes de `I2.3`: `GET /api/v1/policies/current` y `POST /api/v1/policies/activate`.
  * Visualizar parámetros clave: descanso mínimo entre jornadas (ej. 11h o 12h) y tope de minutos semanales por colaborador.
  * Permitir al Administrador activar una nueva versión de política con previsualización de impacto.
* **Criterios de Aceptación Semana 1:**
  * Importación Excel funcional en UI, rechazando atómicamente archivos inválidos sin inserciones parciales.
  * Colaborador creado puede recibir enlace de acceso, definir contraseña en `/setup` e iniciar sesión en `/acceso`.
  * Política operativa activa visible y configurable desde `/app/configuracion`.

---

### Semana 2 (Días 8 a 14): Núcleo de Planificación Semanal (I3.1-c) y Cuadrícula Visual

#### Día 8 a 10: Casos de Uso Transaccionales y Endpoints de Planificación (I3.1-c)
* **Objetivo:** Implementar la lógica de aplicación de horarios según el Documento 32.
* **Tareas Técnicas:**
  * Implementar casos de uso transaccionales en `com.turnoshift.schedule.application`:
    * `GetWeeklyScheduleUseCase`: consulta de borrador, publicaciones vigentes y compromisos.
    * `CreateScheduleDraftUseCase`: inicializa o reabre borrador semanal.
    * `AddDraftAssignmentUseCase`, `UpdateDraftAssignmentUseCase`, `RemoveDraftAssignmentUseCase`.
    * `ValidateScheduleDraftUseCase`: invoca `ScheduleValidationEngine`.
    * `PublishScheduleUseCase`: orquesta la llamada atómica a `JdbcSchedulePublicationRepository` con validación de huella SHA-256 y reconocimiento de advertencias (`DEC-04`).
  * Adquirir candado `sp_getapplock` `TurnoShift_OrgPlanning_<orgId>` mediante `PlanningOperationalLockPort`.
  * Implementar `SchedulePlanningController` exponiendo los endpoints REST correspondientes documentados en OpenAPI.
  * Implementar `MyScheduleController` (`GET /api/v1/my-schedule`) filtrando por `employee_id` de la sesión.
  * Pruebas unitarias de casos de uso y pruebas de integración Failsafe con SQL Server real.

#### Día 11 a 13: Interfaz de Cuadrícula Semanal (Planner UI - Frontend)
* **Objetivo:** Construir la interfaz de usuario donde el supervisor planifica visualmente los turnos.
* **Tareas Técnicas:**
  * Crear la vista de planificación semanal en `/app/planificacion`:
    * Selector de semana operativa (Lunes a Domingo).
    * Selector de sede activa (confirmada mono-sede).
    * Matriz visual: filas agrupadas por puesto y colaborador, columnas correspondientes a los 7 días de la semana.
    * Bloques de asignación de turnos (hora de inicio y hora de fin).
    * Modal para agregar/editar turno con validación inmediata contra el backend.
    * Panel reactivo de inconsistencias: muestra errores bloqueantes (solapamientos, descanso insuficiente) y advertencias no bloqueantes (exceso de horas semanales).
    * Botón de acción principal: "Publicar Horario Semanal", con diálogo de confirmación y justificación en caso de semana vacía (`DEC-03`).

#### Día 14: Portal del Colaborador ("Mi Horario")
* **Objetivo:** Sustituir el marcador de posición por la agenda real del colaborador.
* **Tareas Técnicas:**
  * Reemplazar `PlaceholderPage.tsx` en la ruta `/app/mi-horario` por un componente funcional `MySchedulePage.tsx`.
  * Consumir `GET /api/v1/my-schedule`.
  * Renderizar los turnos publicados del usuario en formato de tarjeta semanal y mensual, proyectados estrictamente en la zona horaria de la empresa.
  * Mostrar insignias de estado (Publicado / Modificado) y horas totales de la semana.
* **Resultado Utilizable Semana 2 (Hito 2):** El Administrador y Supervisor pueden crear turnos en una cuadrícula semanal, validar descansos, publicar el horario y el colaborador puede ingresar con su cuenta a ver sus turnos asignados.

---

### Semana 3 (Días 15 a 21): Intercambios Supervisados (I4) y Estabilización Final

#### Día 15 y 16: Incremento I4 — Backend y API de Intercambios (`MVP-07`)
* **Objetivo:** Construir la persistencia y lógica de dominio de intercambios de turnos (diseño técnico detallado pendiente de elaboración formal).
* **Propuesta Arquitectónica Pendiente de Especificación:**
  * Esquema de persistencia para intercambios (propuesta sujeta a diseño técnico formal de I4, sin fijar número de migración ni alterar publicaciones históricas de forma destructiva).
  * Dominio y casos de uso previstos:
    * `RequestShiftExchangeUseCase` (Rol `COLABORADOR`): valida turnos en la misma semana publicada y colaboradores en el mismo puesto.
    * `AcceptShiftExchangeUseCase` (Rol `COLABORADOR` destino): confirma aceptación del compañero.
    * `ApproveShiftExchangeUseCase` (Rol `SUPERVISOR` o `ADMINISTRADOR`): revalida con `ScheduleValidationEngine` descansos mínimos y solapamientos antes de consolidar el cambio de manera atómica y consistente con el modelo de versiones.
  * Endpoints REST en `ShiftExchangeController` y documentación en `openapi.yaml`.
  * Pruebas unitarias y de integración Failsafe.

#### Día 17 y 18: Incremento I4 — Frontend de Intercambios
* **Objetivo:** Permitir al personal tramitar y supervisar los intercambios en pantalla.
* **Tareas Técnicas:**
  * En `/app/mi-horario`: botón "Solicitar Intercambio" en el turno publicado, seleccionando a un compañero disponible del mismo puesto. Bandeja de "Solicitudes Recibidas" para aceptar o declinar.
  * En la vista de supervisión (`/app/intercambios` o pestaña en la cuadrícula): bandeja de solicitudes pendientes de resolución, con semáforo de validación del motor y botón "Aprobar Intercambio".

#### Día 19 a 21: Congelamiento, Verificación Integrada y Ensayo de Demostración
* **Objetivo:** Estabilizar el sistema completo, verificar los 7 escenarios críticos de auditoría y ensayar la presentación.
* **Restricción Estricta:** Prohibido agregar nuevas funcionalidades o refactorizaciones estructurales. Solo corrección de bugs bloqueantes.
* **Agenda:**
  * **Día 19:** Ejecución de la suite completa de pruebas (Surefire + Failsafe IT sobre SQL Server). Verificación de aislamiento multi-empresa con 2 organizaciones creadas desde cero.
  * **Día 20:** Prueba de resiliencia ante reinicio del servidor, verificación de caducidad de cookies y ensayo completo del guion de presentación de extremo a extremo.
  * **Día 21:** Pulido final de detalles visuales, congelamiento del entorno y ensayo general con cronómetro.

---

## D. Estimación de Esfuerzo, Capacidad y Supuestos

### 1. Modelo de Capacidad
* **Recurso Disponible:** 1 desarrollador full-stack sénior con dedicación completa.
* **Capacidad Neta Diaria:** 7 a 8 horas netas de trabajo enfocado.
* **Ventana Total:** 21 días calendario continuos.
* **Distribución de Días:**
  * Días 1 al 18: 18 días calendario de desarrollo, con disponibilidad todavía por confirmar.
  * Días 19 al 21: 3 días reservados para integración, pruebas de estrés de demostración y ensayo.

### 2. Tabla de Desglose de Esfuerzo Estimado

| Componente / Módulo | Alcance de Trabajo | Esfuerzo Estimado (Días Ideales) | Ventana Calendario Asignada |
| :--- | :--- | :---: | :---: |
| **Excel Fases 3, 4 y 5** | Endpoint HTTP, DTOs de error, Failsafe IT y Modal React en `/app/equipo`. | 2.5 - 3.0 d | Días 1 a 3 |
| **Cuentas de Personal** | Inserción en `app_users`, tokens de activación y UI en `/app/equipo` + `/setup` (diseño propuesto). | 2.0 - 2.5 d | Días 4 a 5 |
| **Políticas Operativas UI** | Sección en `/app/configuracion` consumiendo `GET/POST /policies/...`. | 1.0 - 1.5 d | Días 6 a 7 |
| **I3.1-c Planificación Backend** | Casos de uso transaccionales, bloqueo `TurnoShift_OrgPlanning_<orgId>`, REST API. | 3.5 - 4.0 d | Días 8 a 10 |
| **Planner UI (Frontend)** | Cuadrícula semanal interactiva, asignación, alertas y modal de publicar. | 2.5 - 3.0 d | Días 11 a 13 |
| **Portal "Mi Horario" UI** | `/app/mi-horario` real conectado a `GET /my-schedule`. | 1.0 - 1.5 d | Día 14 |
| **I4 Intercambios Backend** | Especificación técnica, persistencia, dominio y API (propuesta pendiente). | 2.0 - 2.5 d | Días 15 a 16 |
| **I4 Intercambios Frontend** | Flujo de solicitud en Mi Horario y aprobación de supervisor. | 1.5 - 2.0 d | Días 17 a 18 |
| **Buffer y Ensayos** | Pruebas integradas de 7 puntos, aislamiento, reinicio y ensayo general. | 3.0 d | Días 19 a 21 |
| **TOTAL** | **Recorrido Completo del MVP Aprobado** | **19.0 - 21.0 d** | **21 Días** |

---

## E. Riesgos de Plazo, Déficit Potencial y Decisiones Inmediatas

### 1. Análisis del Balance de Capacidad y Déficit Potencial
* **Evaluación:** El esfuerzo de desarrollo suma entre 16.0 y 18.0 días ideales frente a una ventana disponible de 18 días antes de la fase de ensayo.
* **Diagnóstico de Holgura:** La holgura es **prácticamente nula (0 a 2 días de contingencia)**. Cualquier desviación técnica imprevista (por ejemplo, problemas de concurrencia en el candado de planificación de I3.1-c o complejidad en el renderizado de la cuadrícula React) consumirá la holgura y amenazará el período de ensayo de los días 19 a 21.

### 2. Opciones Estratégicas ante Desviaciones

Para no recortar unilateralmente el MVP ni comprometer la seguridad o la integridad de los datos, se establecen tres alternativas claras para decisión gerencial:

* **Alternativa 1 (Recomendada — Cumplimiento Total con Alcance Acotado en I4):**
  * Mantener el compromiso completo del MVP (incluyendo I4).
  * Acotar el incremento I4 a su mínima expresión funcional válida: intercambio directo 1 a 1 de turnos completos de la misma semana entre colaboradores del mismo puesto, sin turnos abiertos ni solicitudes multilaterales. Esto garantiza que I4 insuma como máximo 3.5 días.
* **Alternativa 2 (Escalonamiento con Checkpoint al Día 14):**
  * Establecer un punto de control formal al finalizar el Día 14.
  * Si al Día 14 la cuadrícula visual de planificación o la consulta en `/app/mi-horario` presentan demoras, la presentación presencial del Día 21 se focaliza en el recorrido completo hasta la publicación y consulta del horario, reservando I4 para la siguiente entrega inmediata sin poner en riesgo la estabilidad del recorrido central.
* **Alternativa 3 (Refuerzo o Dedicación Extraordinaria):**
  * Asignar soporte puntual para maquetación de componentes React o extender jornadas para absorber eventuales desviaciones sin alterar el alcance de I4.

### 3. Decisiones que Deben Resolverse Pronto

| Código | Decisión Pendiente | Propuesta Recomendada | Impacto si se Posterga |
| :--- | :--- | :--- | :--- |
| **DEC-ID-01** | **Entrega de Enlaces de Acceso Inicial a Colaboradores:**<br>¿Cómo recibe el colaborador su enlace para activar contraseña? | El Administrador genera el enlace con un clic en `/app/equipo` (token seguro de 48h en `password_reset_tokens`) y lo copia para entregarlo por canal interno (WhatsApp/Slack/presencial). No depender de servidor de correo SMTP en esta fase. | Bloquea el desarrollo del aprovisionamiento de cuentas (Días 4-5). |
| **DEC-ID-02** | **Asignación de Roles al Personal Incorporado:**<br>¿Cómo se define si un empleado es Colaborador o Supervisor? | Todo empleado importado o creado es por defecto `ROLE_COLABORADOR`. En la UI de `/app/equipo`, un interruptor o selector permite promoverlo a `ROLE_SUPERVISOR`. | Define la matriz de autorización en endpoints y tokens. |
| **DEC-POL-01** | **Interfaz de Políticas Operativas:**<br>¿Dónde se muestra la configuración de política en frontend? | Pestaña "Políticas" dentro de `/app/configuracion`. Muestra la versión activa y permite activar una nueva versión validada previamente con preview. | Necesario para que el planificador entienda por qué el motor bloquea o emite advertencias. |
| **DEC-EX-01** | **Comportamiento ante Reintentos de Importación:**<br>¿Debe integrarse `Idempotency-Key` en el modal de importación? | Sí, el modal genera un UUID como `Idempotency-Key` por cada intento de subida para evitar que un doble clic accidental duplique la validación en el servidor. | Protege la integridad de la base de datos ante reintentos de red. |

---

## F. Protocolo de Verificación Integrada y Preparación de Demostración (Días 19 a 21)

La fase de ensayo y estabilización ejecutará un guion estricto de 7 verificaciones obligatorias:

### 1. Verificación de Aislamiento Multi-inquilino Real (Multi-tenant)
* Crear dos organizaciones independientes mediante API de operador: `ACME Retail` y `Globex Health`.
* Cada empresa tendrá su propia sede, puestos y colaboradores distintos.
* Iniciar sesión en navegadores o perfiles separados y verificar que ninguna consulta de puestos, colaboradores, horarios o indisponibilidades exponga datos de la otra organización (aislamiento estricto por `organization_id`).

### 2. Verificación de Roles y Matriz de Acceso
* Demostrar acceso con tres identidades diferenciadas:
  * `ADMINISTRADOR`: Acceso total a configuración, puestos, equipo, indisponibilidades, cuadrícula y publicación.
  * `SUPERVISOR`: Acceso a consulta de puestos/equipo, registro de indisponibilidades, cuadrícula de turnos y aprobación de intercambios. Bloqueado en configuración corporativa.
  * `COLABORADOR`: Acceso restringido exclusivamente a `/app/mi-horario` y solicitudes de intercambio. Bloqueado con `403 ACCESS_DENIED` ante cualquier intento de acceso a `/app/inicio`, `/app/equipo`, `/app/configuracion` o `/app/planificacion`.

### 3. Prueba de Carga Masiva y Atomicidad de Excel
* Caso Exitoso: Importación limpia de un archivo con 50 colaboradores y puestos válidos. Verificación inmediata en la lista de Equipo.
* Caso Fallido: Importación de un archivo con 50 registros donde la fila 35 contiene un código de puesto inexistente y la fila 48 un código de colaborador duplicado.
* Comprobación: El sistema responde `400 VALIDATION_FAILED` con detalle exacto de las filas conflictivas y la base de datos demuestra **cero inserciones parciales** (rollback total verificado).

### 4. Planificación con Conflictos y Advertencias Reales
* En la cuadrícula semanal:
  * Asignar un turno que intersecte una indisponibilidad activa del colaborador: el motor bloquea la acción con error `RN-019`.
  * Asignar turnos consecutivos que dejen un descanso de 8 horas cuando la política exige 11 horas: el motor bloquea con error `RN-018`.
  * Asignar turnos que sumen 45 horas semanales cuando la política define tope de 40 horas: el motor emite una advertencia no bloqueante (`RN-023`). El supervisor reconoce la advertencia (`DEC-04`) y continúa.

### 5. Publicación Atómica y Consulta Personal Exclusiva
* Ejecutar la publicación del horario semanal.
* Iniciar sesión como `Colaborador A`: ingresar en `/app/mi-horario` y constatar que visualiza únicamente sus turnos asignados en la zona horaria correcta de la sede.
* Iniciar sesión como `Colaborador B`: constatar que no visualiza los turnos del Colaborador A.

### 6. Flujo de Intercambio Supervisado (Incremento I4)
* Desde la cuenta de `Colaborador A` en `/app/mi-horario`, solicitar intercambio de su turno del miércoles con el turno del jueves de `Colaborador B` (mismo puesto).
* Iniciar sesión como `Colaborador B`: aceptar la solicitud en su portal.
* Iniciar sesión como `Supervisor`: revisar la solicitud en la bandeja de intercambios, verificar que el motor determinista valida el intercambio sin conflictos de descanso y pulsar "Aprobar Intercambio".
* Comprobar que en `/app/mi-horario` de ambos colaboradores y en la cuadrícula general los turnos aparecen reasignados coherentemente.

### 7. Resiliencia ante Reinicio del Sistema
* Con sesiones activas, borradores y publicaciones existentes, reiniciar completamente el servicio backend y el servidor web frontend.
* Comprobar que:
  * Las sesiones en base de datos (`SPRING_SESSION`) persisten y los usuarios continúan autenticados sin deslogueos intempestivos.
  * Todos los turnos publicados, borradores e intercambios conservan su estado exacto sin corrupción de datos.

---

## G. Próximo Prompt de Implementación

Para iniciar de inmediato la ejecución del plan respetando la secuencia del camino crítico, el siguiente paso debe enfocarse exclusivamente en la Fase 3 de Importación Excel conforme al Documento 33:

```markdown
Implementa únicamente la Fase 3 del Documento 33: Descarga de plantilla, controlador HTTP y contrato OpenAPI de importación masiva de colaboradores desde Excel.

No uses skills, agentes ni herramientas innecesarias.
Respeta las instrucciones aplicables del repositorio.
No ejecutes Git ni publiques cambios.
No implementes frontend, cuentas de personal, políticas ni planificación.
No modifiques Employee.java, migraciones ni las reglas del parser/caso de uso.

Requisitos técnicos de la Fase 3:
1. Descarga de plantilla:
   - Endpoint GET /api/v1/employees/import/template (solo ADMINISTRADOR).
   - Archivo .xlsx limpio con encabezados exactos: codigo, nombre, codigo_puesto.
   - Columnas configuradas como texto ("@"), sin personas ni filas de ejemplo.
   - Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.
   - Content-Disposition: attachment; filename="plantilla-colaboradores.xlsx"; Cache-Control: no-store.
2. Importación y seguridad:
   - Endpoint POST /api/v1/employees/import, multipart con parte 'file'.
   - Solo ADMINISTRADOR, con cabecera Idempotency-Key (UUID) obligatoria y validación CSRF.
   - En SecurityConfig, la regla GET de plantilla debe preceder a la regla general de consulta de empleados.
   - Reutilizar BusinessIdempotentOperationExecutor respetando la huella canónica normalizada.
   - El replay debe devolver 201 Created {"importedCount": N} con cabecera Idempotency-Replayed: true sin repetir inserciones.
   - Si la importación falla, la transacción debe revertirse por completo sin registrar éxito en api_operations.
3. Límites y respuestas de error RFC 9457:
   - Límite de archivo de 2 MiB (rechazo con 413 IMPORT_FILE_TOO_LARGE).
   - Respuestas Problem Details: IMPORT_FILE_REQUIRED (400), IMPORT_FILE_INVALID_FORMAT (400), IMPORT_TEMPLATE_STRUCTURE_INVALID (400), IMPORT_FILE_EMPTY (400), IMPORT_ROW_LIMIT_EXCEEDED (400), IMPORT_VALIDATION_FAILED (400 con máx 50 errores, totalErrorsCount y hasMoreErrors), IDEMPOTENCY_KEY_REUSED (409), IDEMPOTENCY_KEY_EXPIRED (409), NO_ACTIVE_SITE (409), EMPLOYEE_LICENSE_LIMIT_REACHED (409).
4. Contrato OpenAPI (docs/api/openapi.yaml):
   - Documentar /employees/import/template y /employees/import bajo los prefijos de servidor existentes.
5. Pruebas de controlador/seguridad:
   - Crear EmployeeImportControllerTest con MockMvc verificando la cadena de seguridad, respuestas de plantilla, validaciones, límites y replay.
```
