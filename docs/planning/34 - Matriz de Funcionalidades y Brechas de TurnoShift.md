# 34 - Matriz de Funcionalidades y Brechas de TurnoShift

**Fecha:** 2026-11-03  
**Estado:** Documento Maestro de Capacidades, Brechas y Roadmap Tecnológico (Revisado)  
**Propósito:** Catalogar exhaustivamente las capacidades funcionales, arquitectónicas y operativas de TurnoShift organizadas por módulos y subfunciones. Identifica con rigor técnico el estado real de cada ítem (implementado y comprobado, parcial, planificado, propuesta futura o pendiente de decisión de producto), sus dependencias críticas y su prioridad orientativa entre el **MVP actual**, la **siguiente etapa** y la **evolución posterior**, conforme a las evidencias existentes en el código y la arquitectura aprobada.

$$\text{Alta Asistida} \longrightarrow \text{Configuración y Políticas} \longrightarrow \text{Personal y Cuentas} \longrightarrow \text{Importación Excel} \longrightarrow \text{Planificación} \longrightarrow \text{Publicación} \longrightarrow \text{Consulta} \longrightarrow \text{Intercambios (I4)}$$

---

## 1. Principios de Clasificación y Límites de la Arquitectura

### 1.1 Leyenda de Estados y Criterios de Evaluación
Para preservar la integridad del diagnóstico y evitar atribuir operatividad a componentes teóricos o en desarrollo, se utiliza la siguiente tipificación estricta:
- **Implementada y comprobada:** Capacidad construida en sus capas correspondientes (backend, API, frontend según aplique) y respaldada por evidencia verificable en código y comprobaciones puntuales automatizadas (unitarias, de integración Failsafe o componentes React).
- **Parcial:** Capacidad con soporte parcial en una o más capas (ej. modelo relacional existente pero sin endpoints de mutación, o lógica de backend sin interfaz visual, o alcance acotado a un subconjunto de criterios). Se detalla explícitamente qué parte existe y cuál falta.
- **Planificada:** Capacidad formalmente especificada y aprobada en los documentos de alcance del sistema, con diseño técnico previo, pero pendiente de implementación activa.
- **Propuesta futura:** Capacidad identificada en análisis funcional o benchmarking de mercado, viable técnicamente pero situada fuera del alcance inicial y sujeta a priorización posterior.
- **Pendiente de decidir:** Capacidad que requiere una definición formal de producto o de marco regulatorio laboral antes de abordar su arquitectura y persistencia.

### 1.2 Límites Arquitectónicos y Clarificaciones Conceptuales Críticas
1. **Diferenciación entre Planificación y Asistencia Real:**
   TurnoShift es un **motor de planificación de turnos y cumplimiento preventivo**, no un sistema de control de presencia ni fichaje. Los cuadrantes representan turnos *planificados* y *publicados*; no existe captura ni conciliación de marcajes de asistencia física en tiempo real.
2. **Diferenciación entre Alerta de Minutos Planificados y Horas Extra Remunerables:**
   La advertencia por exceso de minutos semanales planificados (`RN-023`) es un mecanismo de control preventivo en la cuadrícula de planificación frente al umbral fijado en la política operativa. No constituye ni debe confundirse con el cálculo o liquidación de **horas extra remunerables**, proceso que depende de la asistencia real registrada, tramos legales y reglas salariales de nómina.
3. **Borradores Editables frente a Instantáneas de Publicación:**
   El borrador semanal (`schedule_drafts`, `draft_assignments`) es una entidad de trabajo mutable y editable por el planificador. La publicación oficial (`schedule_publications`, `publication_assignments`) genera y conserva una **instantánea inmutable (*snapshot*)** del horario vigente con huella digital SHA-256. Las modificaciones en borrador no alteran la publicación activa ni son visibles para los colaboradores hasta que se ejecute una nueva publicación formal.
4. **Exportación de Planificación frente a Pre-Nómina:**
   La exportación a Excel (`.xlsx`) disponible en el sistema corresponde exclusivamente a la **descarga y visualización del cuadrante de planificación publicado** en la sede. No constituye una implementación parcial de pre-nómina ni contiene agregaciones de haberes o conceptos salariales.
5. **Diferenciación de Ausencias e Indisponibilidad:**
   - *Indisponibilidad puntual por fechas:* Bloqueo operativo por fechas específicas gestionado administrativamente para evitar que el planificador asigne turnos en periodos de ausencia conocidos (implementado en I2.4).
   - *Disponibilidad recurrente semanal:* Patrones fijos declarados por día de la semana (ej. franjas fijas de estudio).
   - *Gestión formal de vacaciones y permisos:* Proceso laboral con cálculo de saldos acumulados/disfrutados, subida de justificantes médicos y circuito jerárquico de aprobación.
6. **Configurabilidad de Reglas Laborales:**
   Límites de jornada, descansos interjornada (ej. descanso mínimo entre jornadas, como 11h o 12h continuas) y techos semanales de horas no son constantes universales fijas: se tratan como parámetros **configurables por política operativa** en función de la normativa legal y los convenios colectivos aplicables.
7. **Aislamiento Multiempresa y Opciones de Arquitectura:**
   El aislamiento multi-inquilino de TurnoShift está plenamente implementado y comprobado mediante **particionamiento lógico por `organization_id`** en todas las consultas y tablas transaccionales de la base de datos relacional. La separación por esquemas dedicados o bases de datos aisladas se concibe como una **opción arquitectónica futura** para requerimientos corporativos específicos de despliegue Enterprise, no como una condición faltante ni un requisito del aislamiento multiempresa del producto.

---

## 2. Matriz Exhaustiva de Capacidades por Módulos

```mermaid
flowchart LR
    M1["1. Planificación\ny Cuadrantes"] --> M2["2. Reglas y\nCumplimiento"]
    M2 --> M3["3. Optimización\ny Asignación"]
    M1 --> M5["5. Portal ESS y\nAutoservicio"]
    M4["4. Control Asistencia\n(Time & Attendance)"] -.-> M6["6. Pre-Nómina\ny Finanzas"]
    M1 --> M7["7. Comunicación\ny Alertas"]
    M8["8. Arquitectura SaaS\ny Multitenant"] --- M1
```

---

### Módulo 1: Motor de Planificación y Cuadrantes (Scheduling Engine)

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **1.1 Vistas matriciales multicriterio**<br>• Vista semanal por colaborador y puesto<br>• Vistas por día, quincena y mes<br>• Agrupación por departamento o sucursal | **Parcial** | **Existe:** Matriz visual semanal (lunes a domingo) interactiva en `/app/planificacion`, agrupada por puesto de trabajo y colaborador, con filtrado y selector semanal para la sede activa.<br>**Falta:** Vistas por día, quincena o mes; agrupación por departamentos jerárquicos o múltiples sucursales concurrentes (restringido a sede única activa por DEC-01). | `frontend/src/pages/planning/PlanningPage.tsx`<br>`SchedulePlanningController.java`<br>`DEC-01` | `SchedulePlanningController`, `PlanningPage.tsx` | **MVP actual** (Semanal mono-sede);<br>Siguiente etapa (Día/Mes);<br>Evolución posterior (Multisede/Dpto) |
| **1.2 Interacción visual avanzada**<br>• Creación/edición contextual por celda<br>• Copiado de semana anterior<br>• Drag & Drop entre celdas<br>• Redimensionamiento de bloques y atajos | **Parcial** | **Existe:** Modales contextuales para agregar, editar y eliminar turnos por celda; modal de copia íntegra de la semana anterior con prevención de sobreescritura y candados de concurrencia.<br>**Falta:** Arrastrar y soltar (*Drag & Drop*) directo de asignaciones, redimensionamiento interactivo de bloques horarios en cuadrícula y atajos de teclado para copiado/pegado masivo. | `frontend/src/pages/planning/PlanningPage.tsx`<br>`CreateDraftModal.tsx`<br>`CreateScheduleDraftUseCase.java` | `PlanningPage.tsx` | **MVP actual** (Modales + Copia semanal);<br>Siguiente etapa (Atajos de teclado);<br>Evolución posterior (Drag & Drop) |
| **1.3 Sistema de estados de publicación**<br>• Borrador de trabajo editable y mutable<br>• Publicación oficial con instantánea inmutable (*snapshot*)<br>• Ciclo de vida: EMPTY, INITIAL_DRAFT, PUBLISHED, etc.<br>• Publicación de semana vacía justificada | **Implementada y comprobada** | **Completa:** Separación relacional estricta entre borradores y publicaciones oficiales. El borrador (`schedule_drafts`, `draft_assignments`) es un espacio de trabajo mutable y editable por el planificador. La publicación oficial (`schedule_publications`, `publication_assignments`) genera y conserva una **instantánea inmutable (*snapshot* con huella SHA-256)** de los turnos de la semana. Ciclo de vida: `EMPTY`, `INITIAL_DRAFT`, `PUBLISHED`, `PUBLISHED_WITH_DRAFT`. Los cambios en borrador no alteran la publicación vigente ni se notifican a los colaboradores en `MySchedulePage.tsx` hasta que se ejecuta una nueva publicación atómica transaccional (`PublishScheduleUseCase`). Soporta publicación justificada de semana vacía (`DEC-03`). | `V18__schedule_planning_tables.sql`<br>`V19__schedule_planning_circular_fks.sql`<br>`PublishScheduleUseCase.java`<br>`JdbcSchedulePublicationRepository.java`<br>`DEC-03` | `PlanningOperationalLockPort`, `ScheduleValidationEngine` | **MVP actual** |
| **1.4 Patrones y ciclos rotativos**<br>• Plantillas recurrentes (4x3, 5x2, 6x1)<br>• Ciclos rotativos 24/7 (M/T/N)<br>• Proyección a semanas futuras en lote | **Propuesta futura** | **Existe:** Reutilización semanal mediante copia de la publicación anterior.<br>**Falta:** Entidades de plantillas rotativas cíclicas parametrizables y asignación automática en bloque sobre horizontes futuros. | Benchmarking: When I Work | Módulo 1.3, Modelo de plantillas | Siguiente etapa |
| **1.5 Turnos partidos y de guardia**<br>• Jornadas fraccionadas con descanso intermedio no remunerado<br>• Turnos de disponibilidad/guardia pasiva | **Pendiente de decidir** | **Existe:** Un colaborador puede recibir dos turnos independientes el mismo día si no se solapan y respetan los descansos de política.<br>**Falta:** Decisión de producto sobre cómputo de horas remuneradas frente a guardias pasivas y soporte de turnos fraccionados vinculados a una sola jornada contractual. | `ScheduleValidationEngine.java` | Modelo de turnos, Marco legal aplicable | Evolución posterior |
| **1.6 Gestión de descansos operativos**<br>• Pausas activas y refrigerios intreturno<br>• Descansos técnicos obligatorios | **Propuesta futura** | **Existe:** Turnos definidos por intervalo continuo `starts_at` y `ends_at` en UTC.<br>**Falta:** Tabla y submódulo de descansos intreturno (no existen `shift_breaks`) y descuento automático de pausas no remuneradas. | `V18__schedule_planning_tables.sql` | Modelo relacional, Motor de cálculo de horas | Evolución posterior |
| **1.7 Turnos huérfanos/abiertos (Open Shifts)**<br>• Publicación de turnos vacantes<br>• Auto-postulación de personal apto<br>• Asignación por orden o supervisor | **Propuesta futura** | **Existe:** Cada turno requiere obligatoriamente `employee_id NOT NULL` en borradores y publicaciones.<br>**Falta:** Turnos sin empleado asignado (`employee_id NULL`), bolsa de postulación libre y adjudicación supervisada. | `draft_assignments`, `publication_assignments` | Módulo 1.3, Módulo 5 (ESS) | Siguiente etapa |
| **1.8 Bloqueo y congelamiento de cuadrantes**<br>• Cierre administrativo de periodos pasados<br>• Candados de concurrencia en edición | **Parcial** | **Existe:** Candado operacional atómico `sp_getapplock` (`TurnoShift_OrgPlanning_<orgId>`) que serializa mutaciones concurrentes e impide inconsistencias.<br>**Falta:** Congelamiento administrativo formal por fecha de corte para bloquear definitivamente la creación de borradores o republicaciones sobre semanas ya pagadas o cerradas. | `JdbcPlanningOperationalLockAdapter.java`<br>`CreateScheduleDraftUseCase.java` | `PlanningOperationalLockPort` | **MVP actual** (Candados de concurrencia);<br>Siguiente etapa (Cierre de periodo) |
| **1.9 Exportación de cuadrante semanal a Excel (.xlsx)**<br>• Descarga oficial del horario publicado<br>• Matriz estructurada de turnos de la sede<br>• Verificación de versión y control concurrente | **Implementada y comprobada** | **Completa:** Descarga del horario oficial publicado en formato Excel (`.xlsx`) estructurado mediante `scheduleApi.exportWeeklySchedule` en `PlanningPage.tsx`, con validación de versión y control concurrente (`PUBLICATION_CHANGED`). Es una herramienta de difusión y visualización operativa de la **planificación de turnos**, independiente de cualquier procesamiento salarial. | `PlanningPage.tsx:806`<br>`scheduleApi.ts:160`<br>`poi-ooxml` | `SchedulePlanningController`, `poi-ooxml` | **MVP actual** |

---

### Módulo 2: Motor de Reglas, Restricciones y Cumplimiento Legal (Compliance & Rules Engine)

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **2.1 Hard Constraints (Bloqueos estrictos):**<br>• Validación de solapamientos horarios<br>• Descanso interjornada obligatorio<br>• Límite de jornada máxima diaria y semanal<br>• Descanso semanal obligatorio continuo | **Parcial** | **Existe:**<br>1. Solapamiento horario estrictamente bloqueado en dominio (`RN-017` / `OVERLAPPING_SHIFTS`).<br>2. Descanso mínimo obligatorio entre jornadas contiguas e intrajornada (`RN-018` / `INSUFFICIENT_REST_BETWEEN_SHIFTS`), evaluado también en turnos de frontera con semanas adyacentes; el descanso (ej. 11h o 12h) es **configurable por política operativa** y no un valor fijo universal.<br>3. Tope semanal de minutos parametrizable por política con advertencia no bloqueante y acuse obligatorio (`RN-023`/`DEC-04`).<br>**Falta:** Bloqueo estricto como hard constraint por jornada máxima diaria (ej. máx 8h o 10h/día según normativa local) y garantía de descanso semanal acumulado continuo (ej. 24h/48h continuas tras ciclo semanal). | `ScheduleValidationEngine.java`<br>`ShiftInterval.java`<br>`OperationalPolicy.java`<br>`DEC-04` | `OperationalPolicy`, `ScheduleValidationEngine` | **MVP actual** (Solapamientos, Descanso interjornada configurable y Fronteras);<br>Siguiente etapa (Límite diario y descanso semanal de 24/48h) |
| **2.2 Soft Constraints (Alertas y penalizaciones):**<br>• Preferencias horarias declaradas<br>• Equidad en turnos no deseados (noches/festivos)<br>• Continuidad en el puesto | **Propuesta futura** | **Existe:** No hay motor de penalizaciones blandas ni ponderación heurística.<br>**Falta:** Módulo de preferencias horarias de colaboradores, algoritmos de balanceo de cargas indeseadas y métricas de continuidad funcional. | `ScheduleValidationEngine.java` | Módulo 3, Módulo 5 (ESS) | Evolución posterior |
| **2.3 Habilidades y certificaciones:**<br>• Bloqueo por falta de acreditación en puesto<br>• Control de vencimiento de credenciales | **Parcial** | **Existe:** Validación estricta de que el colaborador esté activo en nómina y habilitado para el puesto correspondiente (`RN-010` / `EMPLOYEE_NOT_QUALIFIED_FOR_POSITION`).<br>**Falta:** Modelo relacional de certificaciones con fechas de vigencia (licencias de conducir, carnés de sanidad, acreditaciones técnicas) y alertas/bloqueos por vencimiento. | `ScheduleValidationEngine.java:140`<br>`EmployeeSnapshot.java` | `positions`, `employees` | **MVP actual** (Aptitud por puesto);<br>Siguiente etapa (Certificaciones y vigencias) |
| **2.4 Alerta preventiva por exceso de minutos semanales planificados**<br>• Detección preventiva en tiempo real antes de confirmar<br>• Resaltado visual en cuadrícula por umbral de política<br>• Distinción frente a horas extra remunerables | **Implementada y comprobada** | **Completa:** Detección preventiva en tiempo real por `ScheduleValidationEngine` (`RN-023` / `WEEKLY_HOURS_EXCEEDED`). La cuadrícula (`PlanningPage.tsx`) resalta con aviso visual la columna "Total Horas" cuando el acumulado planificado excede el umbral de política configurado y exige reconocimiento formal de advertencias (`planning_warning_acknowledgements`) antes de autorizar la publicación. Opera exclusivamente como **control preventivo de planificación** y se distingue expresamente del cálculo de **horas extra remunerables** (cuestión vinculada a la ejecución real de asistencia y reglas salariales en Módulo 6). | `ScheduleValidationEngine.java`<br>`PlanningPage.tsx`<br>`DEC-04` | `OperationalPolicy`, `PlanningPage.tsx` | **MVP actual** |

---

### Módulo 3: Motor de Optimización y Asignación Automatizada (Auto-Scheduling)

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **3.1 Generación algorítmica de cuadrantes**<br>• Solvers ILP (Programación Lineal Entera)<br>• Solvers CSP (Satisfacción de Restricciones)<br>• Optimización de costo laboral mínimo | **Propuesta futura**<br>*(Fuera de alcance MVP)* | **Existe:** Validación determinista basada en reglas explícitas de dominio.<br>**Falta:** Solvers matemáticos automáticos. Excluidos deliberadamente del MVP en los Documentos 03 y 35 para garantizar previsibilidad operativa y trazabilidad legal sin algoritmos opacos. | `03 - Alcance MVP y Roadmap Comercial.md:315`<br>`Documento 35: §A.2` | Módulo 1, Módulo 2, Solvers externos | Evolución posterior |
| **3.2 Dimensionamiento basado en demanda**<br>• Curvas de requerimiento de personal por hora<br>• Ingestión de variables externas (tickets, ventas) | **Propuesta futura** | **Existe:** No hay modelado de demanda variable ni curvas de dotación por franja horaria.<br>**Falta:** Parametrización de requerimientos mínimos de personal por puesto/hora e integraciones con fuentes de aforo o tráfico. | Documento 03 | Módulo 1, Módulo 8 (APIs) | Evolución posterior |
| **3.3 Relleno inteligente de ausencias**<br>• Sugerencia automática de reemplazos óptimos<br>• Clasificación por afinidad y menor sobrecoste | **Propuesta futura** | **Existe:** Consulta determinista de candidatos aptos del mismo puesto libres de solapamiento para intercambios supervisados (`GET /me/swap-candidates`).<br>**Falta:** Sugerencia automática de relevos ante ausencias sobrevenidas priorizando menor coste financiero y orden de rotación. | `GetSwapCandidatesUseCase.java`<br>`SwapCandidateRecord.java` | Módulo 2, Módulo 5 (Intercambios) | Siguiente etapa |

---

### Módulo 4: Control de Asistencia y Tiempo Real (Time & Attendance)

> [!WARNING]
> **Diferenciación Operativa Fundamental:** Este módulo abarca la captura y reconciliación de la asistencia física realmente trabajada. Todas las capacidades de este bloque representan desarrollos posteriores o integraciones externas; TurnoShift en su estado actual opera exclusivamente sobre la **planificación preventiva de turnos**.

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **4.1 Fichaje multidispositivo contextual:**<br>• App móvil con Geofencing (GPS)<br>• Modo Kiosco en tablet (PIN, QR dinámico)<br>• Integración con hardware biométrico/torniquetes | **Propuesta futura**<br>*(Fuera de alcance MVP)* | **Existe:** No existe captura de fichajes ni marcajes.<br>**Falta:** App móvil con geolocalización de sede, frontend para tableta quiosco con PIN/QR y controladores para dispositivos biométricos de acceso físico. Excluidos explícitamente en el Documento 35 (§A.2). | `Documento 35: §A.2` | App móvil / Kiosco, Hardware externo | Evolución posterior |
| **4.2 Monitoreo en vivo (Real-Time Dashboard)**<br>• Presentes, retrasados, ausentes en tiempo real<br>• Detección de sobretiempo en ejecución | **Propuesta futura** | **Existe:** Panel de control de inicio (`HomePage.tsx`) con indicadores de turnos *planificados*, personal activo e intercambios pendientes de supervisión.<br>**Falta:** Monitor de presencia en tiempo real que contraste el cuadrante del día con entradas/salidas físicas efectivas. | `HomePage.tsx` | Módulo 4.1, WebSockets / Ingestión | Siguiente etapa |
| **4.3 Políticas de tolerancia y redondeo**<br>• Minutos de gracia de entrada/salida<br>• Reglas de redondeo a 15/30 min | **Propuesta futura** | **Existe:** Parámetros de política (`OperationalPolicy`) acotados exclusivamente a descansos mínimos y horas semanales planificadas.<br>**Falta:** Reglas de tolerancia horaria y redondeo para marcajes reales de reloj checador. | `OperationalPolicy.java` | Módulo 4.1 | Siguiente etapa |
| **4.4 Resolución de discrepancias (Timesheets)**<br>• Aprobación de excepciones de marcaje<br>• Reconciliación turno previsto vs ejecutado | **Propuesta futura** | **Existe:** Publicaciones inmutables oficiales de cuadrante.<br>**Falta:** Hojas de tiempo (*timesheets*) efectivas y bandeja de aprobación de horas reales desviadas frente a la programación. | `schedule_publications` | Módulo 4.1, Módulo 4.2 | Siguiente etapa |

---

### Módulo 5: Portal y Autoservicio del Colaborador (Employee Self-Service - ESS)

> [!NOTE]
> **Diferenciación de Ausencias:** Las indisponibilidades operativas puntuales (días específicos sin disponibilidad para planificar) están implementadas administrativamente. La disponibilidad recurrente (patrones fijos semanales) y la gestión formal de vacaciones (con saldos, comprobantes y aprobación) constituyen etapas posteriores.

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **5.1 Gestión de disponibilidad personal**<br>• Declaración de ventanas de indisponibilidad puntual<br>• Declaración de disponibilidad recurrente semanal | **Parcial** | **Existe:** Módulo administrativo de indisponibilidades puntuales por fechas (`UnavailabilitiesPage.tsx`, `CreateUnavailabilityUseCase`) gestionado por supervisor/admin para bloquear asignaciones.<br>**Falta:** Portal de autoservicio donde el colaborador declare sus propias indisponibilidades puntuales o patrones recurrentes semanales (ej. lunes mañana indisponible por estudios) para el siguiente ciclo. | `frontend/src/pages/unavailabilities/`<br>`CreateUnavailabilityUseCase.java`<br>`RN-014` | `employees`, `AuthContext` | **MVP actual** (Gestión administrativa);<br>Siguiente etapa (Autoservicio y recurrencia) |
| **5.2 Intercambio de turnos entre pares (Shift Swapping):**<br>• Solicitud peer-to-peer con selección de turno<br>• Validación automática de solapamiento y descansos<br>• Aprobación final por supervisor independiente | **Implementada y comprobada** | **Completa:** Incremento I4 / MVP-07 con comprobaciones de extremo a extremo:<br>1. El colaborador consulta compañeros aptos del mismo puesto (`GET /me/swap-candidates`) y propone intercambio (`POST /swaps`).<br>2. El destinatario acepta (`POST /swaps/{id}/accept`).<br>3. `ScheduleValidationEngine` valida automáticamente descansos mínimos configurables (ej. 12h) y solapamientos para ambos.<br>4. El supervisor independiente aprueba (`POST /swaps/{id}/approve` en `SwapsPage.tsx`), consolidando atómicamente la permuta en la publicación oficial. RN-039 prohíbe auto-aprobación del supervisor participante. | `V20__shift_exchanges.sql`<br>`SwapController.java`<br>`CreateSwapRequestUseCase.java`<br>`ApproveSwapRequestUseCase.java`<br>`MySchedulePage.tsx`<br>`SwapsPage.tsx`<br>`RN-039` | `ScheduleValidationEngine`, `MyScheduleController`, `IdempotentOperationManager` | **MVP actual** |
| **5.3 Cesión / Abandono de turno (Shift Drop)**<br>• Liberación voluntaria a bolsa de trabajo<br>• Reclamación por otro colaborador apto | **Propuesta futura** | **Existe:** Intercambio simétrico 1 a 1 de turnos en la misma semana entre colaboradores del mismo puesto.<br>**Falta:** Cesión unilateral donde un colaborador libera un turno sin recibir otro a cambio, quedando vacante para cobertura voluntaria. | Benchmarking: Homebase | Módulo 1.7, Módulo 5.2 | Siguiente etapa |
| **5.4 Ausencias, licencias y vacaciones formales**<br>• Solicitud de vacaciones con cómputo de saldo<br>• Carga de comprobantes médicos<br>• Flujo de aprobación jerárquica | **Parcial** | **Existe:** Registro de ausencias operativas puntuales con motivos tipificados (`VACACIONES`, `MEDICO`, `PERMISO_PERSONAL`, `FORMACION`, `OTRO`) para evitar asignaciones erróneas.<br>**Falta:** Control de saldos acumulados/disfrutados de vacaciones, adjuntos documentales (justificantes médicos) y circuito formal de aprobación por jefatura. | `employee_unavailabilities`<br>`UnavailabilityReason.java` | `UnavailabilityController` | **MVP actual** (Ausencia operativa);<br>Siguiente etapa (Saldos y justificantes) |
| **5.5 Exportación y suscripción de calendario**<br>• Enlaces iCal/WebCal para calendarios personales<br>• Sincronización con Google/Apple/Outlook | **Propuesta futura** | **Existe:** Consulta personal en pantalla `/app/mi-horario` en tiempo real proyectada estrictamente en la zona horaria de la empresa.<br>**Falta:** Generador de feeds iCal/WebCal protegidos por token para suscripción externa a calendarios corporativos. | `MySchedulePage.tsx`<br>`MyScheduleController.java` | `MyScheduleController` | Siguiente etapa |

---

### Módulo 6: Pre-Nómina, Costos y Finanzas Operativas

> [!WARNING]
> **Delimitación Salarial:** TurnoShift no es un motor de nómina ni liquida pagos. Las funcionalidades de este módulo representan proyecciones operativas y exportaciones de horas categorizadas conforme a la legislación laboral aplicable.

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **6.1 Cálculo dinámico de recargos laborales**<br>• Horas ordinarias vs horas extra remunerables<br>• Recargos por horas extra (primer/segundo tramo)<br>• Recargo nocturno configurable por franja<br>• Recargos por domingos y festivos nacionales | **Pendiente de decidir** | **Existe:** Cómputo semanal de horas totales planificadas por colaborador en la cuadrícula de planificación (`PlanningPage.tsx`).<br>**Falta:** Decisión de producto sobre el marco normativo laboral/convenio aplicable y construcción de un motor de categorización salarial para liquidar horas ordinarias, horas extra remunerables por tramos, recargos nocturnos (franjas configurables) y festivos. | `PlanningPage.tsx:1426`<br>`ScheduleValidationEngine.java` | Marco legal por país/convenio, Control de asistencia | Siguiente etapa |
| **6.2 Presupuestación en vivo (Labor Cost Tracking)**<br>• Costo estimado de nómina en diseño de cuadrante<br>• Comparativa en tiempo real vs presupuesto de sede | **Propuesta futura** | **Existe:** No existe modelado de costes salariales monetizados.<br>**Falta:** Asignación de tarifas/costes horarios por colaborador o puesto y comparación en vivo contra el presupuesto financiero asignado a la sede. | Documento 03 | Modelo salarial, Módulo 1 | Siguiente etapa |
| **6.3 Exportación y sincronización de pre-nómina**<br>• Archivos estructurados con desglose de conceptos (CSV, TXT, Excel)<br>• Conexión directa vía API con ERPs de nómina (SAP, Workday, etc.) | **Planificada** | **Existe:** No existe exportación de conceptos de nómina.<br>**Falta:** Generación de archivos de pre-nómina agregados por conceptos salariales y conectores API específicos para sistemas de nómina de terceros.<br>*Nota de clasificación:* La descarga en Excel existente en el sistema pertenece al Módulo 1 (Capacidad 1.9) como **exportación de la planificación/cuadrante semanal**, y no constituye una implementación parcial de pre-nómina. | Documento 03 | Módulo 6.1, Control de asistencia | Siguiente etapa |

---

### Módulo 7: Comunicación y Notificaciones

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **7.1 Canales omnicanal**<br>• Correo electrónico transaccional (SMTP)<br>• Notificaciones push móviles<br>• Mensajería SMS / WhatsApp para avisos críticos | **Propuesta futura** | **Existe:** Alertas y notificaciones contextuales en interfaz web y respuestas RFC 9457 Problem Details.<br>**Falta:** Integración de servidor SMTP para correos transaccionales; pasarelas de SMS/WhatsApp y notificaciones push móviles (excluidas en Documento 35 por costes de infraestructura). | `Documento 35: §A.2` | Infraestructura SMTP / SMS | Siguiente etapa (Email);<br>Evolución posterior (Push / WhatsApp) |
| **7.2 Disparadores automáticos de eventos:**<br>• Aviso de nueva publicación de cuadrante<br>• Alerta por modificación de turno < 24/48h<br>• Recordatorio preventivo de inicio de turno<br>• Alerta al supervisor por retraso o inasistencia | **Propuesta futura** | **Existe:** Registro transaccional de publicaciones y modificaciones en base de datos.<br>**Falta:** Despacho de notificaciones automáticas por publicación, avisos de alteraciones de última hora, tareas programadas para recordatorios de inicio de jornada y alertas de inasistencia (estas últimas sujetas a control de asistencia real). | `schedule_publications`<br>`V18__schedule_planning_tables.sql` | Módulo 7.1, Workers / Cron | Siguiente etapa (Publicación/Modificación);<br>Evolución posterior (Recordatorios/No-show) |
| **7.3 Muro de avisos y confirmación de lectura**<br>• Canal de comunicados operativos<br>• Confirmación obligatoria de lectura | **Propuesta futura** | **Existe:** No existe módulo de comunicación unidireccional ni confirmación de recepción.<br>**Falta:** Tablón de anuncios operativos con acuse de recibo obligatorio previo al inicio de jornada. | Documento 03 | Modelo relacional de avisos | Evolución posterior |

---

### Módulo 8: Arquitectura SaaS, Seguridad y Gestión Multitenant

> [!IMPORTANT]
> **Rigor en Aislamiento y Autenticación:** El aislamiento multi-inquilino de TurnoShift está plenamente implementado y comprobado mediante **particionamiento lógico por `organization_id` en esquema unificado**. La segregación por esquemas dedicados se presenta como una opción futura para escenarios Enterprise específicos, no como una condición o requisito faltante del aislamiento multiempresa. La autenticación opera por sesión web segura (Spring Session JDBC + Argon2id); el SSO federado se contempla en fases posteriores.

| Capacidad / Subfunción | Estado | Detalle de lo Existente y Faltante | Evidencia en Código | Dependencias | Prioridad |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **8.1 Aislamiento Multitenant estricto**<br>• Particionamiento lógico por `organization_id` (Implementado)<br>• Aislamiento por esquemas dedicados (Opción futura) | **Implementada y comprobada** | **Completa en aislamiento lógico:** Particionamiento lógico riguroso y verificado por columna `organization_id` en todas las tablas de negocio y consultas JDBC parametrizadas (`V1` a `V20`), avalado por pruebas de integración multitenant sobre SQL Server.<br>**Opción futura:** La segregación física mediante esquemas dedicados (*multi-schema*) o bases de datos por tenant se contempla como una alternativa arquitectónica opcional para clientes Enterprise con requisitos especiales, no como un requisito necesario para el aislamiento multiempresa de la plataforma. | Repositorios JDBC del backend<br>`V1` a `V20`<br>`SessionRevalidationFilter.java` | Spring Security, Repositorios JDBC | **MVP actual** (Aislamiento lógico comprobado);<br>Evolución posterior (Esquemas dedicados opcionales) |
| **8.2 Estructura jerárquica organizacional**<br>• Empresa y Sede única activa<br>• Puestos de trabajo operativos<br>• Múltiples divisiones, departamentos y sedes | **Parcial** | **Existe:** Entidades de Organización (`organizations`), Sede única activa (`sites`), Puestos de trabajo (`positions`) y Personal (`employees`).<br>**Falta:** Soporte de sedes múltiples concurrentes bajo una misma empresa (acotado a mono-sede activa por DEC-01) y divisiones departamentales intermedias. | `V1__organizations.sql`<br>`V2__sites.sql`<br>`V12__positions.sql`<br>`DEC-01` | Módulo 8.1 | **MVP actual** (Mono-sede activa comprobada);<br>Siguiente etapa (Multisede / Departamentos) |
| **8.3 Control de acceso basado en roles (RBAC)**<br>• Operador de plataforma (incorporación B2B)<br>• Administrador de empresa (gestión total)<br>• Supervisor de sede (planificación/aprobación)<br>• Colaborador (consulta personal/intercambios) | **Implementada y comprobada** | **Completa:** Implementación estricta de roles y autoridades en backend y frontend:<br>1. `ROLE_PLATFORM_OPERATOR`: Alta asistida B2B de organizaciones (`/api/v1/operator/`).<br>2. `ADMINISTRADOR`: Configuración, puestos, personal, importación Excel, planificación y políticas.<br>3. `SUPERVISOR`: Planificación semanal, aprobación de intercambios, consulta de personal y puestos.<br>4. `COLABORADOR`: Portal "Mi Horario" y tramitación de intercambios de turnos. Restricciones verificadas por `SessionRevalidationFilter` y rutas protegidas React. | `V4__roles.sql`<br>`V10__platform_operators.sql`<br>`SecurityConfig.java`<br>`AppSidebar.tsx`<br>`AuthContext.tsx` | Spring Security 7.0, Spring Session JDBC | **MVP actual** |
| **8.4 Pista de auditoría inmutable (Audit Log)**<br>• Registro de eventos de autenticación y seguridad<br>• Snapshot criptográfico SHA-256 de publicación<br>• Auditoría de cambios en borradores (campo/IP) | **Parcial** | **Existe:** Tablas inmutables `security_audit_events` y `platform_operator_audit_events` (`V10`) para eventos de acceso; huella digital SHA-256 inmutable de validación en cada publicación (`schedule_publications.validation_fingerprint`).<br>**Falta:** Registro de auditoría campo por campo de modificaciones en borradores (quién cambió cada turno, valores anteriores/nuevos e IP) con consola de consulta visual. | `V10__platform_operators.sql`<br>`SecurityAuditService.java`<br>`ValidationFingerprintCalculator.java` | Repositorios de auditoría | **MVP actual** (Auditoría de seguridad y SHA-256);<br>Siguiente etapa (Auditoría de turnos con UI) |
| **8.5 Single Sign-On (SSO Corporativo)**<br>• Federación SAML 2.0 / OpenID Connect<br>• Integración con Entra ID, Google, Okta | **Propuesta futura** | **Existe:** Autenticación propia multi-tenant mediante credenciales gestionadas con hash Argon2id, tokens seguros de un solo uso Base64 URL-safe (43 chars) y verificación Have I Been Pwned.<br>**Falta:** Protocolos federados SSO (SAML 2.0 / OIDC). | `Argon2PasswordService.java`<br>`HibpPasswordBlocklist.java`<br>`CompleteInitialPasswordSetup.java` | Spring Security SAML/OAuth2 | Siguiente etapa |
| **8.6 API pública y Webhooks**<br>• Endpoints públicos documentados (API Keys)<br>• Emisión de Webhooks ante altas o publicaciones | **Parcial** | **Existe:** API REST interna estructurada y documentada en `docs/api/openapi.yaml`, protegida por sesión web y CSRF.<br>**Falta:** Gestión de claves de API (*API Keys*) para consumo M2M por terceros y sistema de suscripción/despacho de Webhooks para eventos externos. | `docs/api/openapi.yaml`<br>Controladores Spring MVC | `openapi.yaml`, `api_operations` | **MVP actual** (API REST interna documentada);<br>Siguiente etapa (API pública y Webhooks) |

---

## 3. Matriz Sintética de Priorización por Horizontes

```mermaid
flowchart TD
    subgraph H1 ["Horizonte 1: Alcance Central del MVP (Entregable Aprobado)"]
        H1A["Planificación semanal mono-sede por puesto/colaborador"]
        H1B["Estados de publicación: Borrador editable vs Instantánea publicada inmutable"]
        H1C["Alerta preventiva de horas planificadas y reglas deterministas"]
        H1D["Exportación de cuadrante semanal a Excel (.xlsx)"]
        H1E["Copia de semana anterior con candados de concurrencia"]
        H1F["Intercambios supervisados (I4 / MVP-07) con validación cruzada"]
        H1G["Portal del Colaborador (Mi Horario en zona horaria oficial)"]
        H1H["Importación masiva Excel con parser protegido y atomicidad"]
        H1I["Aislamiento lógico por organization_id y RBAC de 4 roles"]
    end

    subgraph H2 ["Horizonte 2: Siguiente Etapa (Consolidación Operativa)"]
        H2A["Cierre y congelamiento administrativo de periodos"]
        H2B["Notificaciones por correo transaccional (SMTP)"]
        H2C["Exportación de pre-nómina con conceptos salariales y recargos"]
        H2D["Autoservicio de disponibilidad y vacaciones con saldos"]
        H2E["Turnos abiertos (Open Shifts) y cesión de turno (Drop Shift)"]
        H2F["Single Sign-On (SSO) y API pública para integraciones"]
    end

    subgraph H3 ["Horizonte 3: Evolución Posterior (Escala Empresarial)"]
        H3A["Control de asistencia multidispositivo (Fichaje/Geofencing)"]
        H3B["Solvers de optimización matemática (ILP / CSP)"]
        H3C["Cálculo dinámico de recargos laborales por convenio"]
        H3D["Multi-sede activa concurrente y jerarquías departamentales"]
        H3E["Esquemas dedicados opcionales por cliente Enterprise"]
    end

    H1 --> H2
    H2 --> H3
```

---

## 4. Estado del Recorrido Principal hacia el Ensayo del MVP

### 4.1 Estado Actual de Implementación
El recorrido operacional principal de TurnoShift se encuentra **implementado en código y respaldado por comprobaciones puntuales** en pruebas unitarias y de integración sobre componentes aislados. La validación integral de extremo a extremo de todo el flujo unificado queda **sujeta al ensayo integrado final** (Días 19 a 21 del [Documento 35](35%20-%20Plan%20de%20Entrega%20del%20MVP%20en%20Tres%20Semanas.md)):
1. **Incorporación y Acceso Inicial:** Alta asistida por operador B2B (`POST /operator/setup/organizations`), emisión de enlace seguro de activación y configuración de primera contraseña por el Administrador en `/setup#token=...`.
2. **Configuración y Estructura Organizativa:** Parametrización de la empresa y confirmación de sede única activa en `/app/configuracion`; catálogo de puestos en `/app/puestos`.
3. **Gestión de Personal y Carga Masiva:** Catálogo de colaboradores en `/app/equipo`, importación masiva atómica desde archivo Excel `.xlsx` (con validación ZIP streaming y reporte de errores por fila), y aprovisionamiento seguro de cuentas de acceso para colaboradores.
4. **Indisponibilidades Operativas:** Registro y cancelación por fechas en `/app/indisponibilidades` para evitar asignaciones erróneas.
5. **Planificación y Publicación Semanal:** Cuadrícula visual en `/app/planificacion`, asignación de turnos en borrador editable, copia íntegra de la semana previa publicada con candado `sp_getapplock` (`TurnoShift_OrgPlanning_<orgId>`), validación determinista de descansos e indisponibilidades, exportación de la planificación a Excel (`.xlsx`) y publicación atómica que conserva una instantánea inmutable (*snapshot* con huella SHA-256).
6. **Portal del Colaborador:** Consulta de turnos publicados en `/app/mi-horario` proyectada estrictamente en la zona horaria del tenant.
7. **Intercambios Supervisados (Incremento I4 / MVP-07):** Solicitud peer-to-peer en Mi Horario, prevalidación de descansos y colisiones, y resolución supervisada en `/app/intercambios` con actualización atómica de la publicación.
8. **Panel de Control Operativo:** Inicio en `/app/inicio` con módulos de Planificación e Intercambios integrados, 4 KPIs operativos (puestos, colaboradores, indisponibilidades e intercambios pendientes de supervisión) y accesos directos.

### 4.2 Tareas Pendientes Inmediatas para el Cierre de la Entrega
Conforme al [Documento 35](35%20-%20Plan%20de%20Entrega%20del%20MVP%20en%20Tres%20Semanas.md) (Días 19 a 21):
- **Verificación de migración limpia V1–V20:** Ejecutar el levantamiento del esquema relacional completo sobre una instancia efímera de SQL Server para certificar que no existen discrepancias de migraciones antes del congelamiento.
- **Congelamiento de código y ensayo general:** Ejecución guiada de la demostración de extremo a extremo sin modificaciones estructurales adicionales para comprobar el comportamiento consolidado del sistema.
