# 43 - Diseño Técnico y Plan de Implementación: Bloque 7 - Motor de Asignación Asistida Determinista

**Fecha:** 13 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental  
**Referencia:** Complementa y detalla la Sección 3.2 y el Bloque 7 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md), integrándose con los requisitos de dotación [V34](file:///d:/Proyectos/TurnoShift/backend/src/main/resources/db/migration/V34__schedule_staffing_requirements.sql), el cálculo de cobertura por intervalos (`IntervalCoverageCalculator`), el motor puro de validación (`ScheduleValidationEngine`), la gobernanza multisede ([Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md)), las certificaciones obligatorias ([Documento 38](38%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%202%20Certificaciones%20y%20Acreditaciones.md)), las pausas relativas ([Documento 39](39%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%203%20Pausas%20y%20Descansos%20Intrajornada.md)), las vacaciones con saldos ([Documento 40](40%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%204%20Vacaciones%20con%20Saldos.md)), la cesión unilateral ([Documento 41](41%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%205%20Cesion%20Unilateral%20y%20Bolsa%20de%20Cobertura.md)), la proyección de rotaciones cíclicas ([Documento 42](42%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%206%20Patrones%20y%20Ciclos%20Rotativos.md)) y el candado de planificación (`PlanningOperationalLockPort`).  
**Siguiente Migración Flyway:** `V43__assisted_schedule_assignment_support.sql`.

---

## 1. Visión General, Invariantes y Principios de Diseño

El **Bloque 7 (Motor de Asignación Asistida Determinista)** resuelve la necesidad operativa de transformar requerimientos de dotación mínima de personal en turnos de trabajo asignados a colaboradores idóneos, minimizando el esfuerzo manual del supervisor sin comprometer la rigidez de las reglas laborales ni la trazabilidad del cuadrante.

A diferencia de optimizadores estocásticos o solvers de caja negra que generan resultados impredecibles o mutan turnos preexistentes, TurnoShift adopta un **motor constructivo voraz determinista con propagación dinámica de restricciones**. Este motor evalúa la demanda residual insatisfecha de un borrador, sintetiza turnos canónicos respetando las políticas operativas, selecciona colaboradores aptos mediante scoring determinista multinivel (preferencias habituales, carga acumulada y desempate estable) y emite un informe estructurado que desglosa la cobertura conseguida y los motivos normativos de descarte de cada candidato.

```mermaid
flowchart TD
    subgraph E1["1. Entrada: Borrador Existente + Requisitos V34"]
        Borrador["ScheduleDraft (Turnos MANUAL, ROTATION, TEMPLATE)"]
        Reqs["Requisitos de Dotación V34 (Fecha, Puesto, Franja, MinEmployees)"]
    end

    subgraph E2["2. Análisis de Cobertura y Presencia Efectiva"]
        Calc["IntervalCoverageCalculator.computeEffectivePresences<br/>(Deducción estricta de pausas con reducesCoverage == true)"]
        Segments["CoverageSegments: Detección de tramos con déficit"]
    end

    subgraph E3["3. Síntesis Canónica de Turnos"]
        Synth["Conversión de tramos deficitarios en turnos legales<br/>(Expansión de intervalos cortos, cruce de medianoche, pausas de ley)"]
    end

    subgraph E4["4. Motor de Asignación Asistida"]
        OrderReq["Ordenación de Requisitos (Most Constrained First)"]
        OrderCand["Filtrado Duro + Scoring Determinista de Candidatos<br/>(Disponibilidad declarada V21/V22, Carga semanal, UUID estable)"]
        Reval["Propagación y Revalidación Dinámica Inmediata"]
    end

    subgraph E5["5. Salida en Dos Fases (Preview / Apply)"]
        Report["AssistedAssignmentReport (Déficit, Conseguida, Descartes)"]
        Preview["Previsualización con Huella SHA-256 + lock_version"]
        Apply["Aplicación atómica bajo candado de planificación<br/>(PRESERVE_EXISTING: solo añade turnos con origin = 'ASSISTED')"]
    end

    E1 --> E2 --> E3 --> E4 --> E5
```

### 1.1 Invariantes Críticas del Bloque 7

1. **Invariante de Determinismo Absoluto:**  
   Dadas exactamente las mismas entradas (requisitos de dotación, turnos del borrador, políticas operativas, disponibilidades declaradas, ausencias, certificaciones y estado del personal), el algoritmo genera **exactamente la misma propuesta de asignación**, con las mismas horas, colaboradores y huella digital SHA-256, con total independencia del orden físico en que los registros sean leídos de la base de datos o de la concurrencia del entorno.
2. **Invariante de Conservación No Destructiva (`PRESERVE_EXISTING`):**  
   El motor **jamás altera, fragmenta, solapa ni elimina turnos preexistentes** en el borrador (sean manuales `MANUAL`, proyectados de rotaciones cíclicas `ROTATION`, procedentes de plantillas `TEMPLATE` o copiados `COPIED`). La asignación asistida únicamente añade nuevos turnos con origen `ASSISTED` en las plazas desiertas.
3. **Invariante de Soberanía del Supervisor y Publicación Inmutable:**  
   La asignación asistida opera **exclusivamente sobre borradores editables (`schedule_drafts`, `draft_assignments`)**. Nunca escribe ni muta publicaciones oficiales vigentes (`schedule_publications`). La potestad de aprobar, mover, borrar turnos asistidos y publicar el cuadrante permanece 100% bajo control del supervisor mediante el flujo existente de publicación (`PublishScheduleUseCase`).
4. **Invariante de No Relajación Silenciosa:**  
   Si una plaza requerida no puede cubrirse sin vulnerar una restricción normativa bloqueante (falta de certificación obligatoria, descanso interjornada inferior al mínimo, solapamiento o indisponibilidad activa), **la plaza queda vacante como déficit** y el motor documenta explícitamente en el reporte el motivo formal de descarte de todos los colaboradores no elegibles. No existe tolerancia ni relajación implícita de reglas.
5. **Invariante de Verificación en Dos Fases con Candado Exclusivo:**  
   Al previsualizar, el sistema calcula y entrega una huella criptográfica SHA-256 (`previewFingerprintHex`) asociada a `expectedDraftLockVersion`. Al aplicar, el caso de uso adquiere el candado operativo exclusivo de la organización (`PlanningOperationalLockPort.acquirePlanningLock(organizationId)`), recalcula en caliente la propuesta contra el estado operativo actual y aborta con `409 Conflict` si la huella o la versión del borrador discrepan.

---

## 2. Cálculo del Déficit y Síntesis de Turnos Válidos

### 2.1 Cálculo del Déficit a partir de Turnos Existentes y Pausas

Para calcular las necesidades insatisfechas sin sesgos, el motor interactúa con el borrador existente considerando la presencia efectiva de los colaboradores en el puesto requerido:

1. **Desacoplamiento de Computabilidad y Reducción de Cobertura (Bloque 3):**  
   Siguiendo el diseño del Bloque 3 y la implementación en `IntervalCoverageCalculator`:
   - La computabilidad laboral (`isComputable`) afecta el cómputo de horas remuneradas/trabajadas del empleado.
   - La cobertura operativa se rige **únicamente por la bandera `reducesCoverage`**.
   - Si una pausa planificada tiene `reducesCoverage == false` (e.g. descansos breves de pantalla o pausas con cobertura interna), el colaborador se computa como presente en el puesto.
   - Si una pausa tiene `reducesCoverage == true` (e.g. pausa de almuerzo no atendida de 60 minutos), el colaborador **deja de cubrir el puesto** en el intervalo exacto $[t_{\text{breakStart}}, t_{\text{breakEnd}})$.

2. **Cálculo de Subintervalos de Presencia Efectiva:**  
   Para cada turno $A_k$ ya existente en el borrador con puesto coincidente al del requisito ($da.\text{positionId} == req.\text{positionId}$):
   $$\text{presences}(A_k) = \text{IntervalCoverageCalculator.computeEffectivePresences}(e_k, \text{name}_k, s_k, e_k, da.\text{plannedBreaks})$$
   Esto divide el turno en tramos disjuntos continuos donde el empleado está efectivamente operativo.

3. **Segmentación por Intervalos Semiabiertos $[t_{\text{start}}, t_{\text{end}})$:**  
   Para un requisito de dotación de V34 con ventana local $[T_{\text{start}}, T_{\text{end}})$ en fecha $D$, proyectado a UTC $[w_{\text{start}}, w_{\text{end}})$ en la zona de la sede (`orgZone`):
   - Se compilan todos los puntos de cambio temporal dentro de la ventana:
     $$\mathcal{C} = \{ w_{\text{start}}, w_{\text{end}} \} \cup \left( \bigcup_{e} \{ t \in [w_{\text{start}}, w_{\text{end}}) \mid t \in \{ \text{start}, \text{end} \text{ de presencia de } e \} \} \right)$$
   - Para cada tramo elemental $[\tau_i, \tau_{i+1})$:
     - Se computa la cantidad de colaboradores distintos presentes simultáneamente:
       $$N_{\text{planned}}(\tau_i, \tau_{i+1}) = | \{ e \in \text{Employees} \mid \text{presente}(e, [\tau_i, \tau_{i+1})) \} |$$
     - Se calcula el déficit puntual:
       $$\text{deficit}(\tau_i, \tau_{i+1}) = \max\left(0, \text{min\_employees} - N_{\text{planned}}(\tau_i, \tau_{i+1})\right)$$
   - Se consolidan tramos adyacentes homogéneos mediante `IntervalCoverageCalculator.calculateSegments(...)`.

```
Escenario: Requisito de 2 camareros de 12:00 a 16:00 (Ventana de 4 horas).
Turno Existente 1: 12:00 a 16:00 (Pausa almuerzo 13:30-14:30 con reducesCoverage = true)
Turno Existente 2: 12:00 a 14:00 (Sin pausas)

Tramos Elementales de Cobertura:
- [12:00, 13:30): 2 presentes -> Déficit = 0 (CUBIERTO)
- [13:30, 14:00): 1 presente  -> Déficit = 1 (DEFICIT)
- [14:00, 14:30): 0 presentes -> Déficit = 2 (DEFICIT)
- [14:30, 16:00): 1 presente  -> Déficit = 1 (DEFICIT)
```

---

### 2.2 Conversión de Tramos Deficitarios en Turnos Válidos

Los tramos de déficit resultantes del cálculo matemático anterior no siempre constituyen turnos de trabajo legales o comercialmente viables (pueden ser de 30 minutos, solaparse con otros requerimientos o atravesar la medianoche). El motor aplica las siguientes reglas de **síntesis canónica de turnos**:

#### A. Manejo de Tramos Cortos y Límites de ShiftInterval
- **Límites Operativos de ShiftInterval:** Todo turno en el dominio de TurnoShift está acotado por los límites estructurales de `ShiftInterval`: duración mínima de 15 minutos (`MIN_DURATION_MINUTES = 15`) y duración máxima de 960 minutos / 16 horas (`MAX_DURATION_MINUTES = 960`).
- **Validez de Tramos Cortos (ej. 45 minutos):** Un tramo deficitario de 45 minutos, por ejemplo un refuerzo puntual o cobertura parcial, constituye en sí mismo un intervalo válido dentro de los límites de `ShiftInterval` y puede convertirse directamente en un turno si se ajusta a los requisitos operativos del puesto.
- **Tramos Menores al Mínimo Operativo (< 15 minutos):** Para tramos de déficit residual extremadamente cortos (estrictamente inferiores a 15 minutos, como desfases de 5 o 10 minutos provocados por pausas o redondeos), la decisión técnica sobre si expandirlos canónicamente, absorberlos o descartarlos documentando la causa en el reporte de cobertura queda formalmente diferida a la especificación detallada del motor en la **Entrega 7.2**.

#### B. Manejo de Intervalos Solapados
- Cuando coexisten requerimientos solapados (ej. un requerimiento base de 08:00 a 16:00 con 2 personas y un requerimiento de refuerzo de 12:00 a 16:00 con 2 personas adicionales, sumando 4 personas en el tramo central):
  - El motor no genera turnos superpuestos caóticos para el mismo colaborador.
  - La demanda se descompone en **plazas unitarias de turnos completos o de refuerzo**:
    - Plaza 1 y 2: Turno continuo de 08:00 a 16:00 (Turno Base).
    - Plaza 3 y 4: Turno de 12:00 a 16:00 (Turno Refuerzo, duración 4h $\ge$ mínimo).

#### C. Manejo de Cruces de Medianoche y Turnos Nocturnos
- Para requisitos que cruzan la medianoche local (ej. 22:00 a 06:00 del día siguiente):
  - El inicio local ocurre en fecha civil $D$ a las 22:00; el fin local ocurre en $D+1$ a las 06:00 (`end_day_offset = 1`).
  - La conversión a UTC genera instantes absolutos continuos:
    $$s = \text{ZonedDateTime.of}(D, 22:00, \text{zoneId}).\text{toInstant()}$$
    $$e = \text{ZonedDateTime.of}(D+1, 06:00, \text{zoneId}).\text{toInstant()}$$
  - Duración bruta: $\text{Duration.between}(s, e).\text{toMinutes()} = 480\text{ minutos}$.
  - El descanso interjornada (RN-018) posterior comienza a computar a partir de las 06:00 del día $D+1$. Ningún turno podrá asignarse a ese colaborador antes de $06:00 + \text{minimumRestMinutes}$ (ej. 17:00 del día $D+1$ para descanso de 11h).

#### D. Inyección Automática de Pausas Reglamentarias
- Si la duración del turno sintetizado supera el umbral continuo legal fijado por la política (ej. $> 360$ minutos = 6 horas):
  - El motor inserta automáticamente en la propuesta una pausa planificada reglamentaria en el baricentro del turno (ej. a las 4 horas de iniciada la jornada, duración 30 min, `isComputable = false`, `reducesCoverage = true` o `false` según la configuración de la sede).

---

## 3. Priorización, Scoring Determinista y Revalidación Acumulativa

```mermaid
flowchart TD
    subgraph S1["1. Ordenación de Demandas (Requisitos)"]
        R1["Cronológico: startsAt ASC"] --> R2["Escasez del Puesto: Certificaciones exigidas ASC"]
        R2 --> R3["Magnitud del Déficit: deficit DESC"]
        R3 --> R4["Desempate: requirementId ASC"]
    end

    subgraph S2["2. Filtrado Duro de Candidatos (Hard Filters)"]
        H1["Sede autorizada (authorizedSiteIds)"]
        H2["Puesto principal coincidente (currentPositionId)"]
        H3["Certificaciones obligatorias vigentes 100% de la ventana"]
        H4["Sin indisponibilidades ni vacaciones aprobadas"]
        H5["Sin solapamiento (Borrador + Cross-Site + Asignados en corrida)"]
        H6["Descanso interjornada mínimo (Previo y Posterior >= minRest)"]
    end

    subgraph S3["3. Scoring Determinista de Selección (Soft Constraints)"]
        C1["Criterio 1: Preferencia / Disponibilidad Declarada (V21/V22)"]
        C2["Criterio 2: Equidad y Carga Semanal Acumulada ASC"]
        C3["Criterio 3: Holgura ante Límite de Advertencia Semanal (RN-023)"]
        C4["Criterio 4: Desempate Estable (displayName ASC, employeeId ASC)"]
    end

    subgraph S4["4. Propagación Dinámica Inmediata"]
        Assigned["Añadir turno a currentAssignments en memoria"]
        UpdateLoad["Actualizar horas acumuladas del colaborador"]
        NextDemand["Pasar a la siguiente demanda con restricciones actualizadas"]
    end

    S1 --> S2 --> S3 --> S4
```

### 3.1 Ordenación de Requisitos (Demand Ordering)

Para maximizar la cobertura global sin backtracking exhaustivo, los requerimientos se ordenan según el principio **Most Constrained First (Mayor Restricción Primero)**:

1. **Orden Cronológico Primario (`startsAt ASC`):** Resuelve la semana de forma secuencial hacia adelante (lunes a domingo), garantizando que las cadenas de turnos y descansos se evalúen en su flujo causal natural.
2. **Índice de Escasez y Especialización del Puesto (`scarcityIndex ASC`):** Los puestos que exigen certificaciones regulatorias obligatorias (ej. manipulador de alimentos, socorrista, operador habilitado) disponen de un subconjunto restringido de candidatos. Tienen prioridad de asignación sobre puestos generales para evitar que los colaboradores certificados sean asignados anticipadamente a puestos comunes.
3. **Severidad del Déficit (`deficitCount DESC`):** Franjas con mayor carencia de personal se atienden antes que franjas con déficit residual.
4. **Desempate Determinista Estable (`requirementId ASC`):** Ordenación lexicográfica por UUID del requisito para garantizar repetibilidad estricta.

---

### 3.2 Filtrado y Validación de Candidatos (Hard Constraints)

Para cada plaza a cubrir, se descartan rigurosamente los colaboradores que incumplan cualquiera de las siguientes reglas de negocio vigentes:

| Regla | Código de Validación / Descarte | Descripción de la Restricción |
| :--- | :--- | :--- |
| **Sede Autorizada** | `EMPLOYEE_SITE_UNAUTHORIZED` | El colaborador debe estar adscrito o autorizado explícitamente para la sede del turno en `employee_site_authorizations` (Bloque 1). |
| **Puesto Coincidente** | `POSITION_MISMATCH` | El puesto principal del colaborador (`currentPositionId`) debe coincidir con el puesto del requisito (`RN-010`). |
| **Certificaciones Vigentes** | `CERTIFICATION_MISSING` / `CERTIFICATION_EXPIRED` | Para cada certificación obligatoria del puesto, el colaborador debe poseer una certificación activa cuyo intervalo de validez cubra el $100\%$ del turno: $[\text{validFromUtc}, \text{validUntilUtcExclusive}) \supseteq [s, e)$ (Bloque 2 / `ScheduleValidationEngine`). |
| **Ausencias e Indisponibilidad** | `EMPLOYEE_UNAVAILABLE` / `VACATION_APPROVED` | El intervalo del turno no puede intersectar ninguna indisponibilidad activa (`employee_unavailabilities`, `RN-019`) ni períodos de vacaciones aprobados (`vacation_requests`, Bloque 4). |
| **Sin Solapamiento** | `SHIFT_OVERLAP` / `CROSS_SITE_SCHEDULE_CONFLICT` | El colaborador no puede tener ningún turno que se solape con el propuesto: ni en el borrador actual, ni en compromisos de otras sedes (cross-site), ni en asignaciones ya añadidas por el algoritmo en la misma ejecución (`RN-017`). |
| **Descanso Mínimo Interjornada** | `MINIMUM_REST_VIOLATION` | La separación temporal con el turno inmediatamente anterior y con el inmediatamente posterior debe ser $\ge \text{minimumRestMinutes}$ (ej. 660 min / 11h), considerando turnos de frontera de la semana previa y posterior (`RN-018`). |

---

### 3.3 Función de Scoring y Priorización de Candidatos Aptos

Entre los colaboradores que superan todos los filtros duros, la selección del candidato óptimo se rige por un comparador lexicográfico multinivel:

$$\text{Comparator}(A, B) = \text{cmp}(P_1) \parallel \text{cmp}(P_2) \parallel \text{cmp}(P_3) \parallel \text{cmp}(P_4)$$

1. **Nivel 1: Compatibilidad con Preferencias Declaradas ($P_1$):**
   - Se consulta la disponibilidad habitual recurrente (`employee_weekly_availabilities`, V21/V22).
   - $P_1 = 2$ (Preferencia Alta): Si el colaborador ha declarado disponibilidad para el día ISO de la semana (`dayOfWeek`) y el turno propuesto se encuentra totalmente contenido en alguna de sus franjas habituales declaradas:
     $$[t_{\text{shiftStartLocal}}, t_{\text{shiftEndLocal}}] \subseteq [t_{\text{availStart}}, t_{\text{availEnd}}]$$
   - $P_1 = 1$ (Preferencia Neutra): El colaborador no ha registrado disponibilidad habitual (no tiene preferencias cargadas).
   - $P_1 = 0$ (Fuera de Preferencia): El colaborador declaró disponibilidad para el día pero el turno cae fuera de su franja preferida (es legal y apto, pero se priorizará a quien prefiera el horario).
   - **Orden:** $P_1 \text{ DESC}$.

2. **Nivel 2: Equidad y Carga Semanal Acumulada ($P_2$ en minutos):**
   - Computa la suma total de minutos brutos ya planificados en la semana:
     $$\text{accumulatedMinutes}(e) = \sum_{A \in \text{Borrador Existente}} \text{duración}(A) + \sum_{T \in \text{Asignados en Corrida}} \text{duración}(T)$$
   - Se prioriza al colaborador con **menor carga acumulada en la semana** para promover una distribución homogénea de la jornada y evitar la sobrecarga prematura de personal.
   - **Orden:** $P_2 \text{ ASC}$.

3. **Nivel 3: Holgura respecto al Límite Semanal de Advertencia ($P_3$):**
   - Evalúa si sumar el nuevo turno mantendría al colaborador dentro del umbral de jornada semanal de la política (`weeklyWarningMinutes`, ej. 2400 min / 40h):
     $$P_3 = \begin{cases} 1 & \text{si } \text{accumulatedMinutes}(e) + \text{shiftDuration} \le \text{threshold} \\ 0 & \text{si excede el umbral (alerta RN-023)} \end{cases}$$
   - **Orden:** $P_3 \text{ DESC}$.

4. **Nivel 4: Desempate Determinista Invariable ($P_4$):**
   - Para garantizar reproducibilidad absoluta ante igualdad de horas y preferencias:
     $$P_4 = \text{employee.displayName.compareToIgnoreCase}(other.displayName) \parallel \text{employee.id.compareTo}(other.id)$$
   - **Orden:** $P_4 \text{ ASC}$.

---

### 3.4 Revalidación Dinámica Inmediata

El motor mantiene una colección mutable en memoria `currentAssignments` inicializada con las asignaciones presentes en el borrador.

En el instante exacto en que un candidato $e^*$ es seleccionado para un turno sintetizado $T_k$:
1. $T_k$ se registra en `currentAssignments`.
2. Las horas acumuladas de $e^*$ se incrementan en $\text{duration}(T_k)$.
3. Al procesar la demanda $T_{k+1}$, el motor revalida contra `currentAssignments`:
   - $e^*$ no podrá ser seleccionado para un turno que solape con $T_k$.
   - $e^*$ no podrá ser seleccionado si no dispone de al menos $\text{minimumRestMinutes}$ respecto a $T_k$.

Esta propagación dinámica en memoria previene por construcción cualquier conflicto de solapamiento o descanso interno entre los turnos generados por el propio algoritmo.

---

## 4. Estructura del Reporte por Tramo, Privacidad y Límites de la Heurística

### 4.1 Estructura del Reporte Estructurado (`AssistedAssignmentReport`)

El motor produce un reporte exhaustivo que permite al supervisor comprender el estado de la cobertura y las causas exactas de cualquier vacante no cubierta:

```json
{
  "draftId": "b1b51e44-d8a2-4a4b-9b4e-28b9f1d04e5a",
  "siteId": "8f8c9b20-6d4f-4a0b-8d5c-9c7a2e8f1a3b",
  "weekStart": "2026-11-23",
  "executedAt": "2026-11-13T22:00:00Z",
  "summary": {
    "totalRequirements": 14,
    "totalRequiredSlots": 42,
    "initiallyCoveredSlots": 28,
    "assignedByEngineSlots": 10,
    "finalCoveredSlots": 38,
    "remainingDeficitSlots": 4,
    "coveragePercentage": 90.47
  },
  "segments": [
    {
      "requirementId": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
      "positionId": "a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d",
      "positionName": "Cocinero Principal",
      "date": "2026-11-23",
      "startTime": "20:00:00",
      "endTime": "00:00:00",
      "requiredCount": 2,
      "initiallyCoveredCount": 0,
      "assignedCount": 1,
      "finalCoveredCount": 1,
      "remainingDeficit": 1,
      "status": "PARCIALMENTE_CUBIERTO",
      "assignedEmployees": [
        {
          "employeeId": "7c9e6679-7425-40de-944b-e07fc1f90ae7",
          "displayName": "Carlos Mendoza",
          "shiftStartsAt": "2026-11-23T19:00:00Z",
          "shiftEndsAt": "2026-11-23T23:00:00Z",
          "preferenceMatched": true
        }
      ],
      "discardedCandidates": [
        {
          "employeeId": "4a5b6c7d-8e9f-0a1b-2c3d-4e5f6a7b8c9d",
          "displayName": "Ana Gómez",
          "reason": "CERTIFICATION_EXPIRED",
          "detail": "El carné de manipulador de alimentos venció el 2026-11-20."
        },
        {
          "employeeId": "1a2b3c4d-5e6f-7a8b-9c0d-1e2f3a4b5c6e",
          "displayName": "Luis Torres",
          "reason": "MINIMUM_REST_VIOLATION",
          "detail": "Descanso insuficiente (480 min < 660 min) con turno finalizado a las 12:00."
        },
        {
          "employeeId": "9f8e7d6c-5b4a-3a2b-1c0d-9e8f7a6b5c4d",
          "displayName": "Sofía Castro",
          "reason": "CROSS_SITE_SCHEDULE_CONFLICT",
          "detail": "El colaborador presenta un compromiso oficial o descanso obligatorio con otra sede de la organización."
        }
      ]
    }
  ]
}
```

### 4.2 Gobernanza Multisede y Preservación de Privacidad

En cumplimiento estricto con la arquitectura multisede (Bloque 1 / Documento 37):
- Si un colaborador es descartado debido a una colisión horaria o descanso interjornada con un turno programado en otra sede de la organización (`otherShift.siteId != currentSiteId`):
  - Se verifica si el usuario autenticado tiene permisos sobre la otra sede (`isGlobal || actorAuthorizedSiteIds.contains(otherShift.siteId)`).
  - **Si no tiene permisos sobre la otra sede:** El sistema enmascara la información técnica. El motivo devuelto es `CROSS_SITE_SCHEDULE_CONFLICT` y el texto explicativo no revela el nombre de la otra sede, el puesto asignado allí, las notas ni los horarios exactos del otro centro de trabajo.

---

### 4.3 Límites de la Estrategia de Selección Propuesta (Trade-offs de Complejidad)

La planificación de horarios con restricciones múltiples pertenece a la clase de complejidad **NP-Hard** (equivalente al problema de cobertura de conjuntos con ventanas de tiempo y recursos restringidos).

| Dimensión | Enfoque TurnoShift: Voraz Determinista con Lookahead Local | Enfoque Alternativo: Solver MILP / SAT / Branch & Bound |
| :--- | :--- | :--- |
| **Determinismo y Repetibilidad** | **$100\%$ Garantizado:** Mismas entradas producen exactamente la misma huella SHA-256 en todo momento. | Vulnerable a límites de iteración, semillas aleatorias y heurísticas de parada no deterministas. |
| **Tiempo de Respuesta** | **Rendimiento por Medir:** Complejidad teórica $O(R \cdot E \log E)$ donde $R$ son las demandas y $E$ los empleados. La latencia real debe medirse empíricamente en pruebas de carga y no asumirse como garantía fija a priori. | Impredecible: puede oscilar entre 2 segundos y minutos, con riesgo de timeout en HTTP. |
| **Explicabilidad y Diagnóstico** | **Transparencia Total:** Cada plaza no cubierta lista exactamente por qué cada empleado fue descartado. | Opaco: devuelve estado "Infeasible" sin explicar qué combinación de reglas causó el bloqueo. |
| **Preservación del Borrador** | **Incondicional (`PRESERVE_EXISTING`):** Respeta turnos manuales y de rotación sin alterarlos. | Tiende a mover o alterar turnos existentes para buscar un óptimo matemático global. |
| **Riesgo de Óptimo Local** | **Existente:** Una asignación voraz temprana puede agotar al único candidato apto para un turno crítico posterior. | Evita óptimos locales mediante exploración combinatoria completa del espacio de estados. |

**Justificación de Negocio:** Para TurnoShift, la velocidad de ejecución interactiva en el navegador, la explicabilidad ante el supervisor y la estabilidad de los turnos ya acordados superan ampliamente el beneficio teórico de una optimización global que alteraría el cuadrante sin previsibilidad.

---

## 5. Previsualización, Aplicación Atómica, Huella y Candado

El ciclo de vida de la asignación asistida se estructura en dos fases obligatorias para evitar mutaciones accidentales o sobreescrituras concurrentes:

```mermaid
sequenceDiagram
    autonumber
    actor Sup as Supervisor (/app/planificacion)
    participant Ctrl as AssistedAssignmentController
    participant PrevUC as PreviewAssistedAssignmentUseCase
    participant Engine as AssistedScheduleAssignmentEngine
    participant ApplyUC as ApplyAssistedAssignmentUseCase
    participant Lock as PlanningOperationalLockPort
    participant Val as ScheduleValidationEngine
    participant Repo as ScheduleDraftRepository

    Note over Sup,Ctrl: Fase 1: Previsualización (Solo Lectura)
    Sup->>Ctrl: POST /preview (draftId o siteId + weekStart)
    Ctrl->>PrevUC: execute(organizationId, draftId, user)
    PrevUC->>Engine: computeProposal(draft, requirements, snapshots)
    Engine-->>PrevUC: AssistedAssignmentProposal + Report
    PrevUC->>PrevUC: AssistedAssignmentFingerprintCalculator.calculateHex(...)
    PrevUC->>Val: validate(combinedAssignments)
    PrevUC-->>Ctrl: PreviewAssistedAssignmentResponse (Fingerprint, LockVersion, Report)
    Ctrl-->>Sup: Muestra Diff Visual, Turnos Propuestos y Reporte de Déficit

    Note over Sup,Ctrl: Fase 2: Aplicación Atómica
    Sup->>Ctrl: POST /apply (Idempotency-Key, expectedLockVersion, previewFingerprintHex)
    Ctrl->>ApplyUC: execute(...)
    ApplyUC->>Lock: acquirePlanningLock(organizationId) [Candado Exclusivo]
    ApplyUC->>Repo: findById(organizationId, draftId)
    Note over ApplyUC: Verificar draft.status == BORRADOR<br/>Verificar draft.lockVersion == expectedLockVersion
    ApplyUC->>Engine: computeProposal(...) [Re-cálculo en Caliente]
    ApplyUC->>ApplyUC: Recalcular huella actual
    Note over ApplyUC: Verificar currentFingerprint == previewFingerprintHex<br/>Verificar canPublish (sin bloqueos nuevos)
    ApplyUC->>Repo: insertAssistedAssignments(draftId, projectedAssignments, expectedVersion)
    Note over Repo: Inserta draft_assignments con origin = 'ASSISTED'<br/>Incrementa draft.lock_version atómicamente
    ApplyUC-->>Ctrl: ScheduleDraftDetailResponse actualizado
    Ctrl-->>Sup: Cuadrante actualizado con nuevos turnos asistidos (Editable)
```

### 5.1 Huella Estable de Previsualización (`previewFingerprintHex`)

Para verificar que el estado operativo no ha variado entre la previsualización y la aplicación, se calcula un resumen criptográfico SHA-256 canónico mediante `AssistedAssignmentFingerprintCalculator`:

```java
public final class AssistedAssignmentFingerprintCalculator {
    public static String calculateHex(
            UUID organizationId,
            UUID siteId,
            LocalDate weekStart,
            long draftLockVersion,
            List<DraftAssignment> proposedAssignments,
            int preservedExistingCount,
            int newlyAssignedCount
    ) {
        // Ordenación canónica estricta de las asignaciones propuestas
        List<DraftAssignment> sorted = proposedAssignments.stream()
                .sorted(Comparator.comparing(DraftAssignment::employeeId)
                        .thenComparing(DraftAssignment::startsAt)
                        .thenComparing(DraftAssignment::endsAt)
                        .thenComparing(DraftAssignment::positionId))
                .toList();

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        updateUuid(digest, organizationId);
        updateUuid(digest, siteId);
        updateString(digest, weekStart.toString());
        updateLong(digest, draftLockVersion);
        updateInt(digest, preservedExistingCount);
        updateInt(digest, newlyAssignedCount);

        for (DraftAssignment a : sorted) {
            updateUuid(digest, a.employeeId());
            updateUuid(digest, a.positionId());
            updateLong(digest, a.startsAt().toEpochMilli());
            updateLong(digest, a.endsAt().toEpochMilli());
            // Hash determinista de las pausas asociadas
            if (a.plannedBreaks() != null) {
                for (PlannedBreak b : a.plannedBreaks()) {
                    updateString(digest, b.breakType());
                    updateLong(digest, b.breakStart().toEpochMilli());
                    updateLong(digest, b.breakEnd().toEpochMilli());
                    digest.update((byte) (b.reducesCoverage() ? 1 : 0));
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
```

### 5.2 Recálculo Bajo Candado de Planificación y Control de Concurrencia

Al invocar `POST /apply`:
1. **Adquisición del Candado Exclusivo:** Se invoca `PlanningOperationalLockPort.acquirePlanningLock(organizationId)`. Esto serializa cualquier mutación de planificación en la organización (evita carreras con publicaciones, intercambios o proyecciones rotativas).
2. **Validación de Versión y Estado:**
   - Si `draft.status() != DraftStatus.BORRADOR`: Lanza `DraftNotEditableException` (`409 Conflict`).
   - Si `draft.lockVersion() != expectedDraftLockVersion`: Lanza `DraftOutdatedException` (`409 Conflict`).
3. **Re-cálculo en Caliente:** El motor recalcula la propuesta con las instantáneas vivas de la base de datos bajo el candado.
4. **Verificación de Huella Criptográfica:** Si `currentFingerprintHex` no coincide exactamente con `previewFingerprintHex`, significa que en el ínterin se alteró una indisponibilidad, una certificación o un turno. Se aborta con `ProposalFingerprintMismatchException` (`409 Conflict`).
5. **Idempotencia HTTP:** La operación utiliza `BusinessIdempotentOperationExecutor` con la clave provista en el encabezado `Idempotency-Key`, impidiendo duplicaciones por reintentos de red.
6. **Inserción No Destructiva:**
   - Se ejecuta `draftRepository.insertAssistedAssignments(draftId, assignments, expectedLockVersion)`.
   - Las nuevas filas se insertan con `origin = 'ASSISTED'`.
   - La versión del borrador (`lock_version`) se incrementa atómicamente en 1.

---

## 6. Modelo de Datos, Esquema Relacional y Migración Flyway V43

### 6.1 Justificación Técnica de la Migración `V43`

En la migración `V42__rotation_patterns_and_subscriptions.sql` se incorporó a la tabla `draft_assignments` la columna `origin` con una restricción de verificación estricta:

```sql
CONSTRAINT chk_draft_assignments_origin CHECK (origin IN ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED'))
```

Para registrar la trazabilidad de los turnos asignados por el motor del Bloque 7 sin recurrir a hacks ni desvirtuar el origen como `'MANUAL'`, es estrictamente necesario actualizar la restricción de base de datos para admitir `'ASSISTED'`.

### 6.2 Script SQL de Migración (`V43__assisted_schedule_assignment_support.sql`)

```sql
-- =============================================================================
-- V43: assisted_schedule_assignment_support
-- =============================================================================
-- Amplía la restricción de verificación de la columna 'origin' en draft_assignments
-- para admitir el valor 'ASSISTED', generado por el motor de asignación asistida.
-- Conserva el 100% de los datos de demostración y registros preexistentes.
-- =============================================================================

ALTER TABLE draft_assignments
    DROP CONSTRAINT chk_draft_assignments_origin;
GO

ALTER TABLE draft_assignments
    ADD CONSTRAINT chk_draft_assignments_origin
        CHECK (origin IN ('MANUAL', 'ROTATION', 'TEMPLATE', 'COPIED', 'ASSISTED'));
GO
```

> [!NOTE]
> La gestión de idempotencia para la aplicación asistida reutiliza la infraestructura transversal provista por `api_operations` (creada en `V11__api_operations.sql`) a través del componente existente `BusinessIdempotentOperationExecutor`. No se requieren tablas adicionales de idempotencia.

---

## 7. Plan de Implementación por Entregas

```mermaid
flowchart LR
    E71["Entrega 7.1<br/>Persistencia V43 + Modelos de Dominio<br/>draft_assignments.origin='ASSISTED'"]
    E72["Entrega 7.2<br/>Motor Determinista de Asignación<br/>Síntesis, Scoring multinivel y Reporte"]
    E73["Entrega 7.3<br/>Casos de Uso y API HTTP<br/>Candado + Huella SHA-256 + Idempotencia"]
    E74["Entrega 7.4<br/>Frontend y Experiencia de Usuario<br/>Botón en Planner + Modal de Diagnóstico"]

    E71 --> E72 --> E73 --> E74
```

### Entrega 7.1: Persistencia Relacional y Modelos de Dominio
- Migración Flyway `V43__assisted_schedule_assignment_support.sql`.
- Actualización de los métodos de inserción masiva en `JdbcScheduleDraftRepository` (`insertAssistedAssignments`).
- Creación de los modelos inmutables de dominio: `AssistedAssignmentProposal`, `StaffingSegmentReport`, `AssistedAssignmentReport`, `DiscardReason`, `CandidateEvaluationResult`.

### Entrega 7.2: Motor de Síntesis y Asignación Determinista
- Creación de `AssistedScheduleAssignmentEngine`.
- Implementación de la síntesis de turnos canónicos a partir de segmentos de cobertura con deducción estricta de pausas (`reducesCoverage == true`).
- Implementación del comparador de candidatos determinista multinivel (preferencias `employee_weekly_availabilities` V21/V22, horas acumuladas, desempate estable).
- Integración del generador de reportes estructurados con motivos de descarte y enmascaramiento de privacidad multisede.

### Entrega 7.3: Casos de Uso, Concurrencia y API HTTP
- Implementación de `AssistedAssignmentSupportService` para la construcción de instantáneas operativas y `ValidationContext`.
- Implementación de `PreviewAssistedAssignmentUseCase` con cálculo de huella SHA-256 `AssistedAssignmentFingerprintCalculator` y validación en `ScheduleValidationEngine`.
- Implementación de `ApplyAssistedAssignmentUseCase` con adquisición de candado exclusivo de planificación (`PlanningOperationalLockPort.acquirePlanningLock`), verificación de versión y huella, e inserción bajo política `PRESERVE_EXISTING`.
- Controladores REST en `AssistedAssignmentController` exponiendo:
  - `POST /api/v1/planning/assisted-assignment/preview`
  - `POST /api/v1/planning/assisted-assignment/apply` (con soporte de `Idempotency-Key`).

### Entrega 7.4: Interfaz de Usuario y Experiencia en Frontend
- Integración en la pantalla `/app/planificacion`: botón *"Asignación Asistida"* en la barra de herramientas del cuadrante.
- Modal de Previsualización:
  - Resumen gráfico de cobertura (porcentaje cubierto vs. déficit remanente).
  - Selector de desglose por tramos con acordeón de motivos de descarte por candidato.
  - Diff visual en cuadrícula destacando en tono distintivo los turnos sugeridos (`ASSISTED`) respecto a los turnos preservados (`MANUAL`, `ROTATION`).
- Flujo de confirmación que invoca la aplicación y refresca reactivamente el borrador editable para permitir al supervisor publicar cuando lo estime conveniente.

---

## 8. Estrategia de Pruebas Focalizadas

| Área de Prueba | Escenario Focalizado | Comportamiento Esperado y Aserción Crítica |
| :--- | :--- | :--- |
| **Determinismo Estricto** | 100 ejecuciones idénticas consecutivas del motor con la misma base de datos. | La huella `previewFingerprintHex` y la lista de asignaciones resultan idénticas bit a bit en el 100% de las ejecuciones. Permutar el orden de los colaboradores en la consulta no altera el resultado. |
| **Cálculo de Déficit con Pausas** | Turno existente con pausa de comida de 60 min con `reducesCoverage = true` vs. pausa de pantalla de 15 min con `reducesCoverage = false`. | La pausa con `reducesCoverage = true` genera una ventana de déficit exacta de 60 minutos en el tramo; la pausa con `reducesCoverage = false` mantiene la cobertura continua. |
| **Síntesis de Turnos Cortos** | Déficit de 45 minutos (dentro de los límites de `ShiftInterval` [15, 960] min). | El motor reconoce el tramo de 45 min como un turno válido admisible. El tratamiento de microtramos inferiores a 15 min se evalúa según la decisión de 7.2. |
| **Cruces de Medianoche** | Requerimiento nocturno de 22:00 a 06:00 del día siguiente. | El turno sintetizado tiene `end_day_offset = 1`, 480 minutos y bloquea al colaborador asignado durante las 11 horas posteriores a las 06:00 por descanso obligatorio. |
| **Preservación de Turnos Existentes** | Borrador previo con 3 turnos manuales y 4 turnos rotativos proyectados. | Ninguno de los 7 turnos preexistentes es modificado, borrado o solapado. Las nuevas asignaciones tienen exclusivamente `origin = 'ASSISTED'`. |
| **Concurrencia y Huella (Preview vs Apply)** | Modificación de un turno manual en el borrador por otro usuario entre el preview y el apply. | `draft.lockVersion` incrementa; la aplicación es rechazada atómicamente con `409 Conflict (DraftOutdatedException)`. |
| **Divergencia Operativa en Caliente** | Modificación de una certificación o baja médica entre preview y apply sin alterar el borrador. | El recálculo bajo candado detecta discrepancia en `currentFingerprintHex` vs `previewFingerprintHex` y aborta con `409 Conflict (ProposalFingerprintMismatchException)`. |
| **Idempotencia HTTP** | Envío duplicado del request de aplicación con la misma cabecera `Idempotency-Key`. | La segunda invocación devuelve la respuesta almacenada sin reinsertar turnos ni provocar error de clave duplicada. |
| **Privacidad Multisede** | Colaborador descartado por descanso interjornada con turno de una sede ajena. | El supervisor sin permisos en la sede ajena recibe `CROSS_SITE_SCHEDULE_CONFLICT` sin detalles de horario, nombre de sede ni notas de la otra localización. |
