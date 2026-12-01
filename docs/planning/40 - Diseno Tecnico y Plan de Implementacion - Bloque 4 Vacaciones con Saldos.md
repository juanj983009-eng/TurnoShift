# 40 - Diseño Técnico y Plan de Implementación: Bloque 4 - Vacaciones con Saldos (Asignación, Reserva y Consumo)

**Fecha:** 11 de noviembre de 2026  
**Estado:** Documento de Diseño Técnico y Plan de Implementación Incremental (Propuesta de Arquitectura)  
**Referencia:** Complementa y detalla el Bloque 4 del [Documento 36](36%20-%20Plan%20de%20Alcance%20y%20Secuencia%20de%20Implementaci%C3%B3n%20del%20MVP%20Ampliado.md), y se integra con la gobernanza multisede del [Documento 37](37%20-%20Diseno%20Tecnico%20y%20Plan%20de%20Implementacion%20-%20Bloque%201%20Multisede%20Operativa.md), el motor de validación de cuadrantes (`ScheduleValidationEngine`), el subsistema de indisponibilidades (`V17`) y el flujo de solicitudes de ausencia (`V25`).  
**Propósito:** Especificar con rigor técnico, arquitectónico y relacional la gestión de bolsas anuales de vacaciones por colaborador, la reserva atómica al solicitar, el consumo definitivo y generación de indisponibilidad al aprobar, la liberación íntegra al rechazar o cancelar, la resolución matemática de solicitudes que cruzan períodos, la protección absoluta contra carreras concurrentes (doble reserva sin sobregiro), la gobernanza frente a turnos publicados preexistentes y el plan de entregas incrementales con sus pruebas focalizadas.

---

## 1. Visión General y Principios de Diseño

En organizaciones con esquemas de turnos continuos, rotativos o de atención al público, la gestión de vacaciones es un proceso crítico de alta sensibilidad humana y operativa:
1. **Riesgo de sobreventa de días (Overdraft):** Si dos solicitudes concurrentes del mismo trabajador se evalúan en paralelo sin serialización pesimista, el colaborador puede terminar reservando más días de los que legal o contractualmente tiene asignados.
2. **Impacto en cuadrantes y compromisos oficiales (`RN-031`):** Aprobar unas vacaciones en un período donde el colaborador ya tiene turnos oficiales publicados sin alertar al supervisor o desmantelar silenciosamente dichos turnos vulnera la inmutabilidad de compromisos adquiridos y genera huecos imprevistos de dotación en los puestos de trabajo.
3. **Fronteras temporales entre años/períodos:** Solicitudes navideñas o de año nuevo que inician a finales de diciembre y concluyen a inicios de enero no pueden imputarse de manera ambigua a un único ejercicio sin desvirtuar los saldos y auditorías de ambos años.
4. **Tentación de invasión salarial:** Intentar calcular devengos proporcionales por días trabajados, retenciones impositivas, remuneraciones vacacionales o compensaciones en dinero complejiza el sistema de turnos y lo ata a legislaciones laborales volátiles por país.

Para responder a estos desafíos con estabilidad empresarial, el **Bloque 4** se estructura bajo los siguientes principios inviolables:

```mermaid
flowchart TD
    subgraph P1["1. Aislamiento Multi-Tenant"]
        M1["Partición estricta por organization_id<br/>en saldos, movimientos y solicitudes"]
    end
    subgraph P2["2. Delimitación Estrictamente Operativa"]
        M2["Gestión de saldo de días y disponibilidad<br/>CERO cálculo salarial o liquidación de nómina"]
    end
    subgraph P3["3. Integridad Ledger de Doble Entrada"]
        M3["Libro mayor inmutable de movimientos<br/>(vacation_balance_transactions)"]
    end
    subgraph P4["4. Anti-Sobregiro y Concurrencia"]
        M4["UPDLOCK en BD + Restricción CHECK<br/>Idempotency-Key obligatoria en HTTP"]
    end
    subgraph P5["5. Respeto a Compromisos Oficiales"]
        M5["Aprobación vinculada a Indisponibilidad<br/>Bloqueo HTTP 409 si hay turnos publicados"]
    end
    subgraph P6["6. Partición Determinista Cross-Period"]
        M6["Desglose diario por año calendario<br/>Reserva multi-período atómica todo-o-nada"]
    end

    P1 --- P2 --- P3 --- P4 --- P5 --- P6
```

1. **Aislamiento Multi-Tenant Absoluto:**
   - La tabla de saldos (`employee_vacation_balances`) y el libro mayor de movimientos (`vacation_balance_transactions`) están particionados por `organization_id`.
   - Todas las claves foráneas hacia `employees`, `absence_requests` y `app_users` son compuestas con `organization_id`. Jamás existe visibilidad ni afectación de saldo entre organizaciones diferentes.
2. **Delimitación Operativa Estricta (Cero Cálculo Salarial):**
   - TurnoShift modela la **disponibilidad física y la bolsa de días acordada** entre la empresa y el colaborador (días asignados, días en reserva, días consumidos, saldo disponible).
   - No liquida nóminas, no calcula devengos automáticos por día trabajado, no computa retenciones fiscales ni procesa indemnizaciones económicas sustitutivas de vacaciones. La gestión de devengo es potestad de la administración mediante asignaciones y ajustes manuales auditados.
3. **Principio de Doble Entrada y Auditoría Inmutable (Ledger de Movimientos):**
   - Cada alteración del saldo (asignación inicial, ajuste correctivo, reserva por solicitud, liberación por rechazo, liberación por cancelación o consumo por aprobación) genera obligatoriamente un registro histórico inmutable en `vacation_balance_transactions`.
   - El saldo actual en `employee_vacation_balances` representa el estado proyectado consolidado para consultas de alto rendimiento, validado contra el libro mayor.
4. **Garantía Anti-Sobregiro y Serialización Concurrente (Zero Overdraft):**
   - El saldo disponible se define matemáticamente como:
     $$\text{Saldo Disponible} = \text{total\_days\_allocated} - (\text{days\_used} + \text{days\_pending\_approval})$$
   - Se impone una triple barrera técnica contra condiciones de carrera:
     1. Bloqueo pesimista `SELECT ... WITH (UPDLOCK, ROWLOCK)` en transacciones de reserva/consumo.
     2. Restricción física en base de datos: `CHECK (total_days_allocated >= days_used + days_pending_approval)`.
     3. Idempotencia en capa API mediante cabecera `Idempotency-Key` obligatoria.
5. **Inmutabilidad de Cuadrantes Oficiales y Gobernanza de Publicaciones (`RN-031`):**
   - La aprobación de vacaciones crea atómicamente una indisponibilidad de personal (`employee_unavailabilities`) con motivo `VACACIONES`.
   - Si el intervalo de vacaciones solicitado se solapa con turnos ya publicados del colaborador en cualquier sede de la organización, la aprobación **se bloquea preventivamente devolviendo HTTP 409 (`PUBLISHED_ASSIGNMENT_CONFLICT`)**. TurnoShift jamás desmantela ni borra silenciosamente turnos de compromisos oficiales publicados.
6. **Partición Determinista en Solicitudes que Cruzan Períodos:**
   - Si una solicitud inicia en un año (ej. 28 de diciembre de 2026) y culmina en el siguiente (ej. 5 de enero de 2027), el sistema descompone los días solicitados por período calendario según la zona horaria organizacional (`organizations.timezone_id`).
   - La reserva y el consumo se aplican de forma atómica (todo-o-nada) contra los saldos de cada ejercicio correspondiente.
7. **Control de Acceso RBAC y Privacidad Multisede:**
   - El `ADMINISTRADOR` gestiona la asignación y ajustes de saldos con alcance global sobre toda la organización.
   - El `SUPERVISOR` puede consultar el saldo y tramitar aprobaciones/rechazos **únicamente de los colaboradores adscritos a sus sedes autorizadas** (`supervisor_site_scopes`).
   - El `COLABORADOR` solo puede consultar su propio saldo, solicitar vacaciones y cancelar solicitudes que permanezcan en estado `PENDIENTE`.

---

## 2. Modelo de Datos y Esquema Relacional

El Bloque 4 amplía el esquema relacional de TurnoShift mediante la creación de dos nuevas tablas multi-tenant especializadas (`employee_vacation_balances` y `vacation_balance_transactions`), la adición de una tabla intermedia de imputación multi-período (`absence_request_vacation_breakdowns`) y la vinculación estrecha con las tablas existentes `absence_requests` (`V25`) y `employee_unavailabilities` (`V17`).

```mermaid
erDiagram
    organizations ||--o{ employees : "emplea"
    organizations ||--o{ employee_vacation_balances : "define bolsas"
    organizations ||--o{ vacation_balance_transactions : "audita movimientos"
    organizations ||--o{ absence_requests : "registra solicitudes"
    organizations ||--o{ employee_unavailabilities : "registra indisponibilidades"

    employees ||--o{ employee_vacation_balances : "posee saldos por período"
    employees ||--o{ absence_requests : "solicita"

    employee_vacation_balances ||--o{ vacation_balance_transactions : "registra historial"
    employee_vacation_balances ||--o{ absence_request_vacation_breakdowns : "imputa días"

    absence_requests ||--o{ absence_request_vacation_breakdowns : "desglosa por período"
    absence_requests ||--o{ vacation_balance_transactions : "motiva movimientos"
    absence_requests ||--o| employee_unavailabilities : "genera al aprobar"

    employee_vacation_balances {
        UUID id PK
        UUID organization_id FK
        UUID employee_id FK
        INT period_year "Año de vigencia (ej. 2026)"
        DECIMAL total_days_allocated "Días asignados en bolsa"
        DECIMAL days_used "Días aprobados y gozados"
        DECIMAL days_pending_approval "Días en reserva activa"
        NVARCHAR notes "Notas de administración"
        DATETIMEOFFSET created_at
        DATETIMEOFFSET updated_at
        BIGINT lock_version
    }

    absence_request_vacation_breakdowns {
        UUID organization_id FK
        UUID absence_request_id FK
        UUID vacation_balance_id FK
        INT period_year
        DECIMAL days_requested "Días reservados en este período"
    }

    vacation_balance_transactions {
        UUID id PK
        UUID organization_id FK
        UUID vacation_balance_id FK
        UUID employee_id FK
        INT period_year
        UUID absence_request_id "Nullable"
        VARCHAR transaction_type "ASIGNACION, RESERVA, CONSUMO, etc."
        DECIMAL amount "Delta de días"
        DECIMAL balance_after_allocated
        DECIMAL balance_after_used
        DECIMAL balance_after_pending
        DECIMAL balance_after_available
        NVARCHAR notes
        UUID created_by_user_id FK
        DATETIMEOFFSET created_at
    }
```

### 2.1 Definición DDL Flyway (`V40__vacation_balances_and_ledger.sql`)

```sql
-- =============================================================================
-- V40: GESTIÓN DE VACACIONES CON SALDOS Y MOVIMIENTOS AUDITADOS (BLOQUE 4)
-- =============================================================================

-- 1. Tabla de Bolsas de Saldo de Vacaciones por Colaborador y Período Anual
CREATE TABLE employee_vacation_balances (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    period_year             INT                 NOT NULL,

    total_days_allocated    DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,
    days_used               DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,
    days_pending_approval   DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,

    notes                   NVARCHAR(500)       NULL,

    created_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    updated_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    lock_version            BIGINT              NOT NULL    DEFAULT 0,

    -- Clave Primaria y Candidata Multi-Tenant
    CONSTRAINT pk_employee_vacation_balances
        PRIMARY KEY (id),

    CONSTRAINT uq_vacation_balances_org_id
        UNIQUE (organization_id, id),

    -- Una única bolsa por colaborador y año en la organización
    CONSTRAINT uq_vacation_balances_employee_period
        UNIQUE (organization_id, employee_id, period_year),

    -- Claves Foráneas
    CONSTRAINT fk_vacation_balances_organization
        FOREIGN KEY (organization_id)
        REFERENCES organizations (id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_balances_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_balances_creator
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_balances_updater
        FOREIGN KEY (organization_id, updated_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    -- Restricciones de Dominio y Barrera Física Anti-Sobregiro
    CONSTRAINT chk_vacation_balances_period_year
        CHECK (period_year BETWEEN 2000 AND 2100),

    CONSTRAINT chk_vacation_balances_allocated_non_negative
        CHECK (total_days_allocated >= 0.00),

    CONSTRAINT chk_vacation_balances_used_non_negative
        CHECK (days_used >= 0.00),

    CONSTRAINT chk_vacation_balances_pending_non_negative
        CHECK (days_pending_approval >= 0.00),

    -- BARRERA INVIOLABLE: La suma de días gozados y reservados no puede superar los asignados
    CONSTRAINT chk_vacation_balances_no_overdraft
        CHECK (total_days_allocated >= (days_used + days_pending_approval)),

    CONSTRAINT chk_vacation_balances_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_vacation_balances_org_emp
    ON employee_vacation_balances (organization_id, employee_id, period_year);
GO

-- 2. Desglose de Imputación de Vacaciones por Período para Solicitudes de Ausencia
-- Permite que una solicitud asigne días a múltiples ejercicios si cruza el fin de año
CREATE TABLE absence_request_vacation_breakdowns (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    absence_request_id      UNIQUEIDENTIFIER    NOT NULL,
    vacation_balance_id     UNIQUEIDENTIFIER    NOT NULL,
    period_year             INT                 NOT NULL,
    days_requested          DECIMAL(5, 2)       NOT NULL,

    CONSTRAINT pk_absence_request_vacation_breakdowns
        PRIMARY KEY (organization_id, absence_request_id, period_year),

    CONSTRAINT fk_breakdowns_absence_request
        FOREIGN KEY (organization_id, absence_request_id)
        REFERENCES absence_requests (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_breakdowns_vacation_balance
        FOREIGN KEY (organization_id, vacation_balance_id)
        REFERENCES employee_vacation_balances (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_breakdowns_days_positive
        CHECK (days_requested > 0.00)
);

CREATE INDEX ix_breakdowns_balance_lookup
    ON absence_request_vacation_breakdowns (organization_id, vacation_balance_id);
GO

-- 3. Libro Mayor Inmutable de Movimientos de Saldo (Vacation Balance Ledger)
CREATE TABLE vacation_balance_transactions (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    vacation_balance_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    period_year                 INT                 NOT NULL,

    absence_request_id          UNIQUEIDENTIFIER    NULL,

    transaction_type            VARCHAR(32)         NOT NULL,
    amount                      DECIMAL(5, 2)       NOT NULL,

    -- Instantánea de saldos posterior al movimiento (para trazabilidad forense)
    balance_after_allocated     DECIMAL(5, 2)       NOT NULL,
    balance_after_used          DECIMAL(5, 2)       NOT NULL,
    balance_after_pending       DECIMAL(5, 2)       NOT NULL,
    balance_after_available     DECIMAL(5, 2)       NOT NULL,

    notes                       NVARCHAR(500)       NULL,

    created_by_user_id          UNIQUEIDENTIFIER    NOT NULL,
    created_at                  DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    CONSTRAINT pk_vacation_balance_transactions
        PRIMARY KEY (id),

    CONSTRAINT uq_vacation_tx_org_id
        UNIQUE (organization_id, id),

    CONSTRAINT fk_vacation_tx_balance
        FOREIGN KEY (organization_id, vacation_balance_id)
        REFERENCES employee_vacation_balances (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_tx_employee
        FOREIGN KEY (organization_id, employee_id)
        REFERENCES employees (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_tx_request
        FOREIGN KEY (organization_id, absence_request_id)
        REFERENCES absence_requests (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT fk_vacation_tx_creator
        FOREIGN KEY (organization_id, created_by_user_id)
        REFERENCES app_users (organization_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_vacation_tx_type
        CHECK (transaction_type IN (
            'ASIGNACION_INICIAL',
            'AJUSTE_ADMINISTRATIVO',
            'RESERVA_SOLICITUD',
            'LIBERACION_RECHAZO',
            'LIBERACION_CANCELACION',
            'CONSUMO_APROBACION',
            'REVERSION_CONSUMO'
        ))
);

CREATE INDEX ix_vacation_tx_org_balance
    ON vacation_balance_transactions (organization_id, vacation_balance_id, created_at DESC);

CREATE INDEX ix_vacation_tx_org_request
    ON vacation_balance_transactions (organization_id, absence_request_id);
GO
```

---

## 3. Lógica de Dominio y Reglas Operativas

### 3.1 Entidad `EmployeeVacationBalance` y Estados de Saldo

Una bolsa anual de vacaciones gestiona tres variables de saldo:
- $D_{asignados}$: Días totales acreditados en el período.
- $D_{consumidos}$: Días pertenecientes a vacaciones aprobadas formalmente.
- $D_{reservados}$: Días comprometidos en solicitudes de vacaciones en estado `PENDIENTE`.

La métrica nuclear de disponibilidad se calcula deterministamente:
$$\text{Saldo Disponible} = D_{asignados} - (D_{consumidos} + D_{reservados})$$

Las transiciones de estado de saldo siguen la siguiente matriz de operaciones:

| Operación | Estado Solicitud | Afectación $D_{asignados}$ | Afectación $D_{reservados}$ | Afectación $D_{consumidos}$ | Saldo Disponible | Tipo de Transacción Ledger |
| :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **Asignación Inicial** | N/A | $+N$ | $0$ | $0$ | $+N$ | `ASIGNACION_INICIAL` |
| **Ajuste Manual** | N/A | $\pm N$ | $0$ | $0$ | $\pm N$ | `AJUSTE_ADMINISTRATIVO` |
| **Creación Solicitud** | `PENDIENTE` | $0$ | $+K$ | $0$ | $-K$ | `RESERVA_SOLICITUD` |
| **Aprobación Solicitud**| `APROBADA` | $0$ | $-K$ | $+K$ | $0$ (ya retenido) | `CONSUMO_APROBACION` |
| **Rechazo Solicitud** | `RECHAZADA` | $0$ | $-K$ | $0$ | $+K$ | `LIBERACION_RECHAZO` |
| **Cancelación / Retiro** | `CANCELADA` | $0$ | $-K$ | $0$ | $+K$ | `LIBERACION_CANCELACION` |
| **Anulación Aprobada** | `CANCELADA` | $0$ | $0$ | $-K$ | $+K$ | `REVERSION_CONSUMO` |

```mermaid
stateDiagram-v2
    [*] --> SinBolsa : Empleado creado
    SinBolsa --> ConSaldo : Asignación Anual (+N días)
    
    state "Gestión de Solicitudes" as SolicitudState {
        ConSaldo --> SaldoReservado : Colaborador solicita (-K disponible / +K reservado)
        SaldoReservado --> ConSaldo : Rechazo o Cancelación (+K disponible / -K reservado)
        SaldoReservado --> SaldoConsumido : Aprobación (-K reservado / +K consumido)
        SaldoConsumido --> ConSaldo : Anulación de vacaciones (+K disponible / -K consumido)
    }

    ConSaldo --> ConSaldo : Ajuste Administrativo (+/- Delta)
```

---

## 4. Algoritmo de Cómputo de Días y Partición Cross-Period

### 4.1 Cómputo de Días de Vacaciones Solicitados

En TurnoShift, toda solicitud de ausencia define un intervalo semiabierto en instantes UTC $[startsAt, endsAt)$. Para solicitudes con `reason_code = 'VACACIONES'`, el sistema opera bajo las siguientes reglas de conversión temporal:

1. **Conversión a Días Calendario en Zona Horaria del Tenant:**
   - Se obtiene la zona horaria oficial (`organizations.timezone_id`, ej. `Europe/Madrid` o `America/Lima`).
   - Se calculan las fechas de calendario local de inicio $D_{inicio} = LocalDate(startsAt, \text{zone})$ y fin $D_{fin} = LocalDate(endsAt, \text{zone})$.
   - Si la solicitud abarca jornadas completas convencionales (desde medianoche local del primer día hasta la medianoche local del día posterior a la fecha final), el conjunto de fechas de vacaciones es:
     $$\mathcal{D} = \{ D_{inicio}, D_{inicio} + 1, \dots, D_{fin} \}$$
   - El número total de días calendario solicitados es $|\mathcal{D}| = \text{ChronoUnit.DAYS.between}(D_{inicio}, D_{fin}) + 1$.

2. **Desglose Determinista Multi-Período (Cross-Period Split):**
   - Para cada fecha $d \in \mathcal{D}$, se evalúa su año calendario $Y(d) = Year(d)$.
   - Se agrupan los días por año en un mapa acumulador:
     $$\mathcal{M}: Y \mapsto \text{count}(d \mid Year(d) = Y)$$
   - *Ejemplo práctico:*
     - Rango solicitado: del **28 de diciembre de 2026** al **6 de enero de 2027** inclusive (total 10 días).
     - Días 2026: 28, 29, 30, 31 de diciembre $\rightarrow 4\text{ días}$.
     - Días 2027: 1, 2, 3, 4, 5, 6 de enero $\rightarrow 6\text{ días}$.
     - El mapa resultante es $\{ 2026: 4.00, 2027: 6.00 \}$.

```mermaid
sequenceDiagram
    autonumber
    actor Colab as Colaborador
    participant API as AbsenceRequestController
    participant Split as CrossPeriodSplitEngine
    participant BalRepo as VacationBalanceRepository
    participant ReqRepo as AbsenceRequestRepository
    participant DB as SQL Server (UPDLOCK)

    Colab->>API: POST /api/v1/me/absence-requests (28-Dic-2026 a 06-Ene-2027, VACACIONES)
    API->>Split: partitionByYear(startsAt, endsAt, timezone)
    Split-->>API: Map: {2026: 4 días, 2027: 6 días}
    API->>DB: BEGIN TRANSACTION
    API->>BalRepo: findByEmployeeAndYearWithLock(empId, 2026) [UPDLOCK, ROWLOCK]
    BalRepo-->>API: Saldo 2026 (disp: 5 días >= 4) OK
    API->>BalRepo: findByEmployeeAndYearWithLock(empId, 2027) [UPDLOCK, ROWLOCK]
    BalRepo-->>API: Saldo 2027 (disp: 6 días >= 6) OK
    API->>BalRepo: updatePending(2026, +4), updatePending(2027, +6)
    API->>ReqRepo: insert(AbsenceRequest PENDIENTE)
    API->>ReqRepo: insertBreakdowns([{2026, 4}, {2027, 6}])
    API->>BalRepo: insertLedger(RESERVA 2026), insertLedger(RESERVA 2027)
    API->>DB: COMMIT TRANSACTION
    API-->>Colab: HTTP 201 Created (Solicitud registrada y saldo reservado)
```

3. **Invariante de Atomicidad Todo-o-Nada:**
   - La reserva de saldo se evalúa para todos los períodos involucrados. Si el colaborador tiene saldo suficiente para 2026 (ej. le quedan 5 días y pide 4), pero para 2027 no tiene saldo suficiente (ej. período aún no asignado o le quedan 2 días y requiere 6):
     - **Toda la transacción se aborta de inmediato**.
     - No se realiza reserva parcial para 2026.
     - Se emite una excepción de dominio explicativa `InsufficientVacationBalanceException` indicando el ejercicio deficitario.

---

## 5. Prevención de Condiciones de Carrera (Concurrencia Estricta)

### 5.1 Escenario de Amenaza: Doble Reserva Simultánea

Un colaborador con **5 días disponibles** abre dos navegadores o emite dos peticiones concurrentes de 4 días cada una. Si el sistema realizara lecturas no bloqueantes:
- Hilo A lee: `disponible = 5`. Pide 4. $5 \ge 4 \rightarrow$ Aprobable.
- Hilo B lee: `disponible = 5`. Pide 4. $5 \ge 4 \rightarrow$ Aprobable.
- Hilo A guarda: `reservados = 4`.
- Hilo B guarda: `reservados = 4` (o `reservados = 8`).
- Resultado: El colaborador comprometió **8 días** teniendo únicamente 5 disponibles, provocando sobregiro y corrupción de saldos.

### 5.2 Triple Barrera de Protección Técnica

TurnoShift implementa una arquitectura de contención multicapa que imposibilita matemáticamente esta inconsistencia:

```mermaid
flowchart TD
    Req1["Petición A (4 días)"] --> C1["1. Idempotency-Key en HTTP<br/>Evita doble clic idéntico"]
    Req2["Petición B (4 días)"] --> C1

    C1 --> C2["2. Bloqueo Pesimista en BD<br/>SELECT ... WITH (UPDLOCK, ROWLOCK)"]
    
    subgraph Serializacion ["Transacción Serializada en SQL Server"]
        C2 --> Hilo1["Hilo 1: Obtiene UPDLOCK<br/>Lee saldo: 5 disp<br/>Aplica reserva: disp = 1<br/>COMMIT y libera bloqueo"]
        Hilo1 -.->|Bloqueado en espera| Hilo2["Hilo 2: Obtiene UPDLOCK posterior<br/>Lee saldo actualizado: 1 disp<br/>Requiere 4 disp &lt; 4<br/>Lanza INSUFFICIENT_BALANCE"]
    end

    Hilo1 --> C3["3. Barrera Física de Esquema<br/>CONSTRAINT chk_no_overdraft<br/>total_allocated &gt;= used + pending"]
    Hilo2 -.->|Si fallara lógica| C3
```

1. **Idempotencia HTTP en el Edge (`BusinessIdempotentOperationExecutor`):**
   - Todo endpoint de mutación (`/api/v1/me/absence-requests`, `/approve`, `/reject`, `/cancel`) exige la cabecera `Idempotency-Key: <UUID>`.
   - Si el usuario hace doble clic o el cliente reenvía la petición ante un retardo de red, la segunda petición es reconocida como duplicada y devuelve la respuesta registrada original (`Idempotency-Replayed: true`), sin ejecutar una segunda reserva.
2. **Serialización Transaccional Pesimista (`UPDLOCK, ROWLOCK`):**
   - Al procesar la solicitud, el repositorio consulta la bolsa de vacaciones mediante:
     ```sql
     SELECT id, total_days_allocated, days_used, days_pending_approval, lock_version
     FROM employee_vacation_balances WITH (UPDLOCK, ROWLOCK)
     WHERE organization_id = ? AND employee_id = ? AND period_year = ?
     ```
   - `UPDLOCK` retiene un bloqueo de actualización sobre la fila física durante toda la transacción, forzando a que cualquier otra petición concurrente para el mismo colaborador espere a que la primera concluya.
   - Cuando la segunda transacción obtiene el bloqueo, lee el registro con el saldo ya descontado (`available_days = 1`) y aborta con `INSUFFICIENT_VACATION_BALANCE`.
3. **Restricción de Esquema en Base de Datos (Última Línea de Defensa):**
   - La tabla posee la restricción incondicional:
     `CONSTRAINT chk_vacation_balances_no_overdraft CHECK (total_days_allocated >= (days_used + days_pending_approval))`
   - Si por un defecto de software imprevisto o acceso directo a la base de datos se intentara asentar un sobregiro, el motor de SQL Server aborta la transacción con error de violación de restricción física.

---

## 6. Aprobación, Indisponibilidad y Colisiones con Turnos Publicados

### 6.1 Flujo Atómico de Aprobación

Al aprobar una solicitud de vacaciones, se desencadenan tres acciones que deben ejecutarse en una **única transacción atómica**:
1. Deducción definitiva de saldo: los días reservados pasan a días consumidos en cada período involucrado.
2. Generación automática de indisponibilidad de personal (`employee_unavailabilities`, `V17`) con motivo `VACACIONES` para el intervalo $[startsAt, endsAt)$.
3. Registro de eventos de auditoría en `vacation_balance_transactions` (`CONSUMO_APROBACION`).

```mermaid
sequenceDiagram
    autonumber
    actor Sup as Supervisor / Administrador
    participant API as AbsenceRequestController
    participant ApprUC as ApproveAbsenceRequestUseCase
    participant Lock as PlanningOperationalLockPort (L2)
    participant Query as PublishedAssignmentCommitmentQueryPort
    participant UnavUC as CreateUnavailabilityUseCase
    participant BalRepo as VacationBalanceRepository

    Sup->>API: POST /api/v1/absence-requests/{id}/approve
    API->>ApprUC: execute(orgId, reqId, reviewerUserId)
    ApprUC->>Lock: acquirePlanningLock(orgId) [sp_getapplock L2]
    ApprUC->>Query: findFuturePublishedAssignmentsOverlapping(orgId, empId, startsAt, endsAt)
    alt Existen Turnos Publicados Vigentes
        Query-->>ApprUC: List<PublishedShiftRecord> (1 o más turnos en conflicto)
        ApprUC-->>API: throw PublishedAssignmentConflictException
        API-->>Sup: HTTP 409 Conflict (PUBLISHED_ASSIGNMENT_CONFLICT)
    else Sin Turnos Publicados en Conflicto
        Query-->>ApprUC: Lista vacía
        ApprUC->>UnavUC: createUnavailability(VACACIONES, interval, ...)
        UnavUC-->>ApprUC: Unavailability creada (UUID)
        ApprUC->>BalRepo: transferPendingToUsed(empId, breakdowns)
        ApprUC->>BalRepo: insertLedger(CONSUMO_APROBACION)
        ApprUC-->>API: Solicitud APROBADA + UnavailabilityId
        API-->>Sup: HTTP 200 OK
    end
```

### 6.2 Qué Debe Ocurrir si el Rango Tiene Turnos Publicados Vigentes

De acuerdo con la invariante `RN-031` y las reglas de gobernanza del Documento 37 y 38:
> [!IMPORTANT]
> **Prohibición de Destrucción Silenciosa de Publicaciones Oficiales:**  
> Un compromiso oficial publicado (`schedule_publications`) respaldado por huella criptográfica SHA-256 es vinculante. El sistema **jamás eliminará ni desasignará turnos automáticamente al aprobar una ausencia o vacación**. Si se eliminaran turnos de fondo, se violaría la huella de publicación y se crearían descubrimientos de dotación imprevistos en la sede sin que el supervisor haya reorganizado el servicio.

Por consiguiente, el comportamiento del sistema ante colisiones con turnos publicados se rige por:

1. **Rechazo Bloqueante Transaccional con Código HTTP 409 (`PUBLISHED_ASSIGNMENT_CONFLICT`):**
   - El caso de uso consulta `PublishedAssignmentCommitmentQueryPort.findFuturePublishedAssignmentsOverlapping(...)`.
   - Si el colaborador ya tiene asignados turnos publicados en la semana del cuadrante, la aprobación se interrumpe y la base de datos realiza rollback completo. El saldo permanece en estado de reserva (`days_pending_approval`) sin alterarse.
2. **Respuesta Estructurada RFC 9457 (Problem Details):**
   - El backend devuelve un error detallado que incluye la lista de turnos en colisión para que el supervisor comprenda exactamente qué turnos impiden la aprobación:
   ```json
   {
     "type": "/problems/published-assignment-conflict",
     "title": "Conflicto con turnos publicados vigentes",
     "status": 409,
     "code": "PUBLISHED_ASSIGNMENT_CONFLICT",
     "detail": "No se pueden aprobar las vacaciones porque el colaborador tiene 2 turnos publicados en ese intervalo. Debe reorganizar o desasignar los turnos en el planificador antes de autorizar la ausencia.",
     "conflictingShifts": [
       {
         "shiftId": "b1a2c3d4-0000-0000-0000-000000000001",
         "startsAt": "2026-12-28T08:00:00Z",
         "endsAt": "2026-12-28T16:00:00Z",
         "siteName": "Sede Principal Centro",
         "positionName": "Cajero Polivalente"
       }
     ]
   }
   ```
3. **Flujo de Resolución en Interfaz:**
   - La ventana modal de aprobación despliega un panel de advertencia bloqueante:
     - Informa al supervisor los turnos afectados y la sede correspondiente.
     - Proporciona un enlace directo al cuadrante semanal (`/app/planificacion?siteId=...&week=...`) para que el supervisor abra una nueva versión de borrador, reasigne el turno a un sustituto (o lo abra en bolsa de turnos abiertos) y republique el cuadrante.
     - Una vez desasignado el turno en la publicación oficial, el supervisor retorna a la bandeja de ausencias y completa la aprobación sin conflicto.

---

## 7. Permisos, Autorización RBAC y Privacidad Multisede

El subsistema de vacaciones reutiliza estrictamente el modelo de roles (`V4`), la adscripción de personal (`employees.site_id`, `employee_site_authorizations`, `V35`) y el alcance de supervisión (`supervisor_site_scopes`, `V35`):

```mermaid
flowchart TD
    subgraph Roles ["Matriz de Autorización RBAC"]
        A["ADMINISTRADOR"]
        S["SUPERVISOR"]
        C["COLABORADOR"]
    end

    subgraph Acciones ["Acciones Operativas"]
        Mgt["Crear / Ajustar Bolsa de Saldo"]
        ViewOrg["Consultar Saldos de la Organización"]
        ViewOwn["Consultar Mi Saldo Personal"]
        Req["Solicitar Vacaciones Personales"]
        Cancel["Cancelar Mi Solicitud Pendiente"]
        Approve["Aprobar / Rechazar Vacaciones"]
    end

    A -->|Global| Mgt
    A -->|Todas las sedes| ViewOrg
    A -->|Todas las sedes| Approve

    S -->|Prohibido| Mgt
    S -->|Solo sedes autorizadas| ViewOrg
    S -->|Solo sedes autorizadas| Approve

    C -->|Solo propias| ViewOwn
    C -->|Solo propias| Req
    C -->|Solo propias| Cancel
```

### 7.1 Reglas por Rol

1. **ADMINISTRADOR:**
   - Alcance organizacional global irrestricto.
   - Es el **único rol autorizado para crear bolsas de vacaciones anuales y aplicar ajustes administrativos** manuales en el libro mayor.
   - Puede consultar, aprobar y rechazar solicitudes de vacaciones de colaboradores de cualquier sede.
2. **SUPERVISOR:**
   - **Gobernanza Multisede Estricta:** Un supervisor solo tiene potestad sobre colaboradores que tengan como sede principal (`employees.site_id`) o sede secundaria autorizada (`employee_site_authorizations`) una de las sedes asignadas al supervisor en `supervisor_site_scopes`.
   - Si un supervisor intenta aprobar o consultar las vacaciones de un colaborador adscrito a una sede fuera de su alcance, el backend responde de forma segura con `HTTP 404 NOT FOUND` o `HTTP 403 FORBIDDEN` (sin revelar la existencia ni los datos del empleado en otra sede).
   - El supervisor **no tiene permiso para crear ni alterar saldos anuales** asignados (función exclusiva de RRHH / Administrador).
3. **COLABORADOR:**
   - Puede consultar en tiempo real su propia tarjeta de saldo de vacaciones (`/api/v1/me/vacation-balance`).
   - Puede emitir solicitudes de vacaciones personales (`/api/v1/me/absence-requests` con motivo `VACACIONES`), reservando su saldo.
   - Puede cancelar sus solicitudes pendientes, liberando automáticamente el saldo reservado.
   - No puede ver saldos ni solicitudes de terceros.

---

## 8. Separación Estricta: Reglas Operativas vs. Cálculos Salariales

A fin de garantizar que TurnoShift conserve su foco de producto, estabilidad y aplicabilidad internacional, se define una separación estricta de responsabilidades:

| Ámbito | Gestionado por TurnoShift (Bloque 4) | Excluido de TurnoShift (Sistema Externo de Nómina / RRHH) |
| :--- | :--- | :--- |
| **Bolsa de Vacaciones** | Saldo de días acordado por período anual (número decimal). | Fórmulas legales de devengo diario, proporcionalidad por horas trabajadas o tablas de antigüedad laboral. |
| **Ciclo de Solicitud** | Validación de saldo disponible, reserva atómica, imputación cross-period. | Trámites administrativos ante ministerios de trabajo o entidades de seguridad social. |
| **Planificación** | Detección de solapamiento de turnos, inserción de indisponibilidad y bloqueo preventivo de cuadrante (`EMPLOYEE_UNAVAILABLE`). | Liquidación de retribución ordinaria en nómina durante el goce de vacaciones. |
| **Ajustes de Saldo** | Libro mayor auditado de incrementos/decrementos manuales ingresados por el administrador. | Cálculo de indemnizaciones por vacaciones no gozadas al cese contractual (finiquito). |
| **Cómputo Temporal** | Recuento de días de calendario según la zona horaria de la organización. | Cómputo de complementos salariales, pluses festivos devengados o cotizaciones previsionales. |

---

## 9. Decisiones de Negocio Pendientes de Acuerdo

Para culminar la implantación en la empresa piloto, se someten a consideración las siguientes decisiones estratégicas de negocio:

### Decisión 1: Criterio de Cómputo de Días de Vacaciones
- **Opción A (Recomendada para MVP Ampliado): Cómputo por Días Calendario (Naturales).**
  - Cada día de calendario contenido entre la fecha de inicio y fin cuenta como 1.0 día de vacaciones, con independencia de si es fin de semana o feriado.
  - *Ventaja:* Algoritmo 100% determinista, universal, sin dependencia de calendarios laborales regionales ni supuestos de jornada.
- **Opción B: Cómputo por Días Hábiles (Lunes a Viernes).**
  - Se omiten sábados y domingos en el cómputo de la bolsa.
  - *Requisito:* Exigiría definir feriados oficiales por sede para no penalizar días no laborables.
- **Opción C: Cómputo según Turnos Planificados.**
  - Solo se deducen días si el colaborador tenía turnos programados en el cuadrante.
  - *Inconveniente:* Invierte la lógica operativa, ya que el cuadrante se planifica típicamente *después* de conocer las vacaciones autorizadas.
- **Recomendación:** Adoptar **Opción A (Días Calendario)** como comportamiento base, estructurando el código de dominio con una interfaz extensible `VacationDayCalculationStrategy` para admitir en el futuro calendarios de días hábiles mediante configuración del tenant.

### Decisión 2: Política de Vencimiento y Arrastre (*Carry-Over*)
- **Opción A (Recomendada): Períodos Anuales Estancos con Ajuste Administrativo Manual.**
  - Cada año natural dispone de su propia bolsa. Al concluir el año, el saldo no disfrutado no se traslada automáticamente, evitando acumulación infinita de pasivos de descanso.
  - Si la dirección pacta trasladar días a un colaborador, el Administrador ejecuta un ajuste manual auditado en la bolsa del nuevo año (`AJUSTE_ADMINISTRATIVO`).
- **Opción B: Ventana de Gracia Automática (Arrastre hasta 31 de marzo).**
  - Permite consumir saldo del año anterior en solicitudes gozadas durante el primer trimestre del año siguiente.
- **Recomendación:** Iniciar con **Opción A**, garantizando simplicidad, control administrativo explícito y trazabilidad inmutable en el ledger.

### Decisión 3: Resolución de Turnos Publicados al Aprobar Vacaciones
- **Opción A (Recomendada): Bloqueo Preventivo 409 Estricto.**
  - Obliga al supervisor a entrar al cuadrante, reasignar los turnos o desasignarlos en una nueva publicación oficial, y posteriormente aprobar las vacaciones.
  - *Ventaja:* Preserva al 100% la inmutabilidad de compromisos (`RN-031`) y asegura que la dotación de la sede nunca quede descubierta por omisión.
- **Opción B: Acción Compuesta "Aprobar y Generar Borrador de Sustitución".**
  - El sistema crea automáticamente un nuevo borrador de revisión en el cuadrante con el colaborador desasignado y alerta al supervisor para que designe reemplazos.
- **Recomendación:** **Opción A** para el Bloque 4, manteniendo la seguridad de cuadrantes ya probada.

---

## 10. Plan de Implementación Incremental por Etapas

La implementación técnica del Bloque 4 se estructura en 4 entregas incrementales y desacopladas:

```mermaid
timeline
    title Hoja de Ruta de Implementación del Bloque 4
    section Etapa 4.1 : Persistencia y Ledger : Migración V40 : Repositorios JDBC con UPDLOCK : Tests Testcontainers
    section Etapa 4.2 : Dominio y Concurrencia : Casos de uso de saldo : Partición Cross-Period : Tests unitarios y multi-hilo
    section Etapa 4.3 : API HTTP y RBAC : Endpoints REST : Control por sede : Pruebas de integración MockMvc
    section Etapa 4.4 : Interfaz de Usuario : Widget en Portal Colaborador : Formulario con validación en vivo : Panel de administración
```

### 10.1 Etapa 4.1: Modelo de Datos, Saldos y Ledger de Movimientos (Persistencia y Migraciones)
- **Cambios en Datos:**
  - Creación de script Flyway `V40__vacation_balances_and_ledger.sql` con las tablas `employee_vacation_balances`, `absence_request_vacation_breakdowns` y `vacation_balance_transactions`.
  - Configuración de índices optimizados y restricciones `CHECK` anti-sobregiro.
- **Componentes Backend:**
  - Entidades de persistencia: `VacationBalanceRecord`, `VacationBalanceTransactionRecord`, `VacationBreakdownRecord`.
  - Puerto e implementación JDBC: `EmployeeVacationBalanceRepository` con métodos atómicos `findByEmployeeAndYearWithLock(...)`, `updateBalances(...)`, `insertTransaction(...)`.
- **Pruebas Focalizadas:**
  - `FlywayMigrationTest`: Validación de sintaxis en SQL Server 2022 y backward-compatibility sin impacto en datos existentes.
  - `JdbcVacationBalanceRepositoryTest`: Verificación de aislamiento transaccional con `UPDLOCK, ROWLOCK` y verificación de fallo ante violación de restricción `chk_vacation_balances_no_overdraft`.

### 10.2 Etapa 4.2: Lógica de Dominio, Reserva, Consumo y Cruce de Períodos
- **Componentes Backend:**
  - Modelo de Dominio: Objeto de valor `VacationPeriodAllocation`, entidad `EmployeeVacationBalance` con métodos mutadores de ciclo de vida (`allocate`, `reserve`, `consume`, `releaseReservation`, `revertConsumption`).
  - Servicios de Dominio: `CrossPeriodSplitEngine` para partición determinista por año según zona horaria corporativa.
  - Integración de Casos de Uso:
    - `AssignVacationBalanceUseCase`: Creación o incremento de bolsa anual por Administrador.
    - `AdjustVacationBalanceUseCase`: Ajuste manual con nota explicativa obligatoria.
    - Actualización de `CreateAbsenceRequestUseCase`: Cuando `reasonCode == 'VACACIONES'`, invoca `CrossPeriodSplitEngine`, verifica saldos con bloqueo pesimista y genera la reserva atómica en `absence_request_vacation_breakdowns` y el ledger.
    - Actualización de `ApproveAbsenceRequestUseCase`: Transfiere saldo de reserva a consumido bajo candado L2, valida colisión con turnos publicados (`PUBLISHED_ASSIGNMENT_CONFLICT`) y crea indisponibilidad oficial `VACACIONES`.
    - Actualización de `RejectAbsenceRequestUseCase` y `CancelAbsenceRequestUseCase`: Liberan íntegramente los días reservados devolviéndolos al disponible.
- **Pruebas Focalizadas:**
  - `CrossPeriodSplitEngineTest`: Pruebas de borde con rangos intra-año, cruce de fin de año, años bisiestos y husos horarios extremos.
  - `VacationBalanceDomainTest`: Validación unitaria de estados de saldo e invariantes.
  - `ConcurrentVacationReservationTest`: Test multi-hilo con Testcontainers simulando 2 peticiones concurrentes de reserva que superan el saldo, confirmando que una triunfa y la otra falla limpiamente sin sobregiro.

### 10.3 Etapa 4.3: Contratos API HTTP, Control RBAC Multisede e Idempotencia
- **Contratos API y Endpoints:**
  - `GET /api/v1/me/vacation-balance?year=2026`: Consulta de saldo personal del colaborador logueado.
  - `GET /api/v1/employees/{id}/vacation-balance?year=2026`: Consulta de saldo por Administrador o Supervisor de la sede autorizada.
  - `POST /api/v1/employees/{id}/vacation-balance`: Asignación / Ajuste administrativo de saldo (solo `ADMINISTRADOR`, requiere `Idempotency-Key`).
  - `GET /api/v1/employees/{id}/vacation-balance/transactions?year=2026`: Consulta del libro mayor de movimientos (auditoría).
  - Actualización de `AbsenceRequestController`: Integración de respuestas con desglose de días de vacaciones y captura de `PUBLISHED_ASSIGNMENT_CONFLICT` con payload enriquecido de turnos afectados.
- **Gobernanza de Acceso Multisede:**
  - Filtro en `VacationBalanceController` que intercepta accesos de supervisores y valida pertenencia mediante `SupervisorSiteScopeService`.
- **Pruebas Focalizadas:**
  - `VacationBalanceSecurityTest`: Verificación de acceso denegado (403) a supervisores sobre empleados de sedes no asignadas.
  - `VacationRequestApiIntegrationTest`: Flujo completo de solicitud, reserva, aprobación y rechazo vía MockMvc con cabeceras `Idempotency-Key`.
  - `PublishedShiftConflictResponseTest`: Simulación de aprobación de vacaciones con turno publicado existente, validando emisión de 409 con detalle de turnos en conflicto.

### 10.4 Etapa 4.4: Interfaz de Usuario y Experiencia de Operación (Frontend)
- **Portal del Colaborador (`/app/ausencias` y `/app/mi-horario`):**
  - **Tarjeta de Saldo de Vacaciones:** Widget visual superior con barra de progreso circular o de barras mostrando: Días Asignados, Días Consumidos, Días en Espera de Aprobación y Días Disponibles.
  - **Formulario de Solicitud Adaptativo:**
    - Al seleccionar motivo *"Vacaciones"*, el modal calcula automáticamente los días solicitados en tiempo real al seleccionar las fechas de inicio y fin.
    - Si los días solicitados superan el saldo disponible del año, el botón de envío se desactiva y se muestra un mensaje reactivo de advertencia: *"Saldo insuficiente: solicitas 10 días pero solo tienes 8 disponibles"*.
    - Si la solicitud cruza de año, desglosa visualmente el impacto: *"4 días de 2026 y 6 días de 2027"*.
- **Panel de Administración y Supervisión:**
  - **Pestaña de Gestión de Vacaciones en `/app/equipo`:** Vista tabular del personal con su saldo del año, filtros por sede y botón *"Ajustar Saldo"* (solo administradores).
  - **Modal de Aprobación con Alerta de Conflicto:** En caso de recibir error 409, despliega la alerta interactiva con los turnos publicados en conflicto y botón con enlace directo para revisar el cuadrante en el Planner.
- **Pruebas Focalizadas:**
  - Pruebas de renderizado de componentes y cálculo de días con React Testing Library / Vitest.
  - Pruebas de accesibilidad y validaciones en formularios modales.

---

## 11. Estrategia de Migración y Conservación de Datos

1. **Cero Impacto en Datos de Demostración Existentes:**
   - La migración `V40` es puramente aditiva (nuevas tablas e índices).
   - No se alteran las tablas `employees`, `absence_requests` ni `employee_unavailabilities`.
   - Las solicitudes de ausencia históricas registradas en las empresas de demostración conservan su estado inalterado.
2. **Poblado Inicial Amigable (Zero Seed Ficticio Forzado):**
   - No se inventan saldos automáticos ficticios en la migración de base de datos. Los colaboradores existentes inician con saldo cero hasta que el Administrador configure su bolsa anual en la interfaz, o bien mediante un script de inicialización opcional que asigne la bolsa por defecto de la política de la empresa (ej. 30 días para el año en curso).
3. **Compatibilidad con Ausencias Existentes:**
   - Si existe una solicitud previa con `reason_code = 'VACACIONES'` sin desglose en `absence_request_vacation_breakdowns`, el sistema la trata como registro histórico de ausencia general sin intentar deducir saldo retrospectivo, garantizando que ninguna consulta o reporte falle por falta de transacciones previas.

---

## 12. Resumen de Entregables de la Propuesta

```markdown
### Componentes Técnicos Previstos por Etapa:
- **Etapa 4.1:**
  - Migración SQL: `V40__vacation_balances_and_ledger.sql`
  - Clases Repositorio: `JdbcEmployeeVacationBalanceRepository`, `VacationBalanceRecord`, `VacationBalanceTransactionRecord`
- **Etapa 4.2:**
  - Clases Dominio: `EmployeeVacationBalance`, `CrossPeriodSplitEngine`, `VacationPeriodAllocation`
  - Clases Aplicación: `AssignVacationBalanceUseCase`, `AdjustVacationBalanceUseCase`, `GetEmployeeVacationBalanceUseCase`
  - Refactor Casos de Uso Ausencias: `CreateAbsenceRequestUseCase`, `ApproveAbsenceRequestUseCase`, `RejectAbsenceRequestUseCase`, `CancelAbsenceRequestUseCase`
- **Etapa 4.3:**
  - Controlador HTTP: `VacationBalanceController`
  - DTOs REST: `VacationBalanceResponse`, `AdjustVacationBalanceDto`, `VacationTransactionResponse`
  - Excepciones API: `InsufficientVacationBalanceException` (HTTP 400), `VacationPeriodNotFoundException` (HTTP 404)
- **Etapa 4.4:**
  - Tipos Frontend: `src/types/vacation.ts`
  - API Client: `src/api/vacationApi.ts`
  - Componentes UI: `VacationBalanceWidget.tsx`, `VacationAdjustmentModal.tsx`, `VacationConflictBanner.tsx`
  - Modificación de Páginas: `AbsencesPage.tsx`, `CreateAbsenceModal.tsx`, `ApproveAbsenceModal.tsx`
```
