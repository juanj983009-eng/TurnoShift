-- =============================================================================
-- V40: GESTIÓN DE VACACIONES CON SALDOS Y MOVIMIENTOS AUDITADOS (BLOQUE 4)
-- =============================================================================
-- 1. absence_requests:
--    - Añadir restricción UNIQUE compuesta (organization_id, employee_id, id)
--      para permitir claves foráneas compuestas que impidan cruces de colaborador.
--
-- 2. employee_vacation_balances:
--    - Bolsa de saldo de vacaciones por colaborador y período anual (period_year).
--    - Una sola bolsa por organización, colaborador y año.
--    - Cantidades decimales exactas DECIMAL(5, 2).
--    - NOTA DE DISEÑO: days_used representa días cargados al aprobar la solicitud,
--      incluso cuando las fechas de las vacaciones pertenezcan a un período futuro.
--    - Restricciones anti-negativos y anti-sobregiro:
--      total_days_allocated >= (days_used + days_pending_approval).
--
-- 3. absence_request_vacation_breakdowns:
--    - Desglose de imputación de días por período para solicitudes de vacaciones.
--    - Claves foráneas compuestas con (organization_id, employee_id) que rechazan
--      estrictamente vincular solicitudes de un colaborador con bolsas de otro.
--
-- 4. vacation_balance_transactions:
--    - Libro mayor inmutable (append-only) de movimientos de saldo.
--    - Registra el delta (amount) y los saldos resultantes tras el movimiento.
--    - Claves foráneas compuestas con (organization_id, employee_id) que garantizan
--      que cualquier solicitud vinculada pertenezca al mismo colaborador de la bolsa.
-- =============================================================================

-- 1. Reforzar clave candidata en absence_requests para claves foráneas compuestas
ALTER TABLE absence_requests
    ADD CONSTRAINT uq_absence_requests_org_emp_id
    UNIQUE (organization_id, employee_id, id);
GO

-- 2. Tabla de Bolsas de Saldo de Vacaciones por Colaborador y Período Anual
CREATE TABLE employee_vacation_balances (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    id                      UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    period_year             INT                 NOT NULL,

    -- Cantidades decimales exactas para gestión de días
    total_days_allocated    DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,
    -- days_used representa los días cargados y comprometidos definitivamente al aprobar
    -- la solicitud de vacaciones, con independencia de que el disfrute sea en una fecha futura
    days_used               DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,
    days_pending_approval   DECIMAL(5, 2)       NOT NULL    DEFAULT 0.00,

    notes                   NVARCHAR(500)       NULL,

    created_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    updated_by_user_id      UNIQUEIDENTIFIER    NOT NULL,
    created_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),
    updated_at              DATETIMEOFFSET(3)   NOT NULL    DEFAULT SYSUTCDATETIME(),

    lock_version            BIGINT              NOT NULL    DEFAULT 0,

    -- Clave Primaria y Candidatas Multi-Tenant
    CONSTRAINT pk_employee_vacation_balances
        PRIMARY KEY (id),

    CONSTRAINT uq_vacation_balances_org_id
        UNIQUE (organization_id, id),

    -- Una sola bolsa por organización, colaborador y año
    CONSTRAINT uq_vacation_balances_org_emp_year
        UNIQUE (organization_id, employee_id, period_year),

    -- Claves candidatas compuestas para habilitar FKs de integridad por colaborador
    CONSTRAINT uq_vacation_balances_org_emp_id
        UNIQUE (organization_id, employee_id, id),

    CONSTRAINT uq_vacation_balances_org_emp_id_year
        UNIQUE (organization_id, employee_id, id, period_year),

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

    -- BARRERA INVIOLABLE: La suma de días cargados (utilizados) y reservados no puede exceder los asignados
    CONSTRAINT chk_vacation_balances_no_overdraft
        CHECK (total_days_allocated >= (days_used + days_pending_approval)),

    CONSTRAINT chk_vacation_balances_lock_version
        CHECK (lock_version >= 0)
);

CREATE INDEX ix_vacation_balances_org_emp
    ON employee_vacation_balances (organization_id, employee_id, period_year);
GO

-- 3. Desglose de Imputación de Vacaciones por Período para Solicitudes de Ausencia
CREATE TABLE absence_request_vacation_breakdowns (
    organization_id         UNIQUEIDENTIFIER    NOT NULL,
    absence_request_id      UNIQUEIDENTIFIER    NOT NULL,
    employee_id             UNIQUEIDENTIFIER    NOT NULL,
    vacation_balance_id     UNIQUEIDENTIFIER    NOT NULL,
    period_year             INT                 NOT NULL,
    days_requested          DECIMAL(5, 2)       NOT NULL,

    CONSTRAINT pk_absence_request_vacation_breakdowns
        PRIMARY KEY (organization_id, absence_request_id, period_year),

    -- FK compuesta que garantiza que la solicitud pertenece al mismo colaborador y organización
    CONSTRAINT fk_breakdowns_absence_request_emp
        FOREIGN KEY (organization_id, employee_id, absence_request_id)
        REFERENCES absence_requests (organization_id, employee_id, id)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    -- FK compuesta que garantiza que la bolsa pertenece al mismo colaborador, organización y año
    CONSTRAINT fk_breakdowns_vacation_balance_emp
        FOREIGN KEY (organization_id, employee_id, vacation_balance_id, period_year)
        REFERENCES employee_vacation_balances (organization_id, employee_id, id, period_year)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    CONSTRAINT chk_breakdowns_days_positive
        CHECK (days_requested > 0.00)
);

CREATE INDEX ix_breakdowns_balance_lookup
    ON absence_request_vacation_breakdowns (organization_id, vacation_balance_id);

CREATE INDEX ix_breakdowns_emp_lookup
    ON absence_request_vacation_breakdowns (organization_id, employee_id, period_year);
GO

-- 4. Libro Mayor Inmutable de Movimientos de Saldo (Vacation Balance Transactions)
CREATE TABLE vacation_balance_transactions (
    organization_id             UNIQUEIDENTIFIER    NOT NULL,
    id                          UNIQUEIDENTIFIER    NOT NULL    DEFAULT NEWID(),

    vacation_balance_id         UNIQUEIDENTIFIER    NOT NULL,
    employee_id                 UNIQUEIDENTIFIER    NOT NULL,
    period_year                 INT                 NOT NULL,

    -- Nullable para asignaciones iniciales o ajustes administrativos directos
    absence_request_id          UNIQUEIDENTIFIER    NULL,

    transaction_type            VARCHAR(32)         NOT NULL,
    amount                      DECIMAL(5, 2)       NOT NULL,

    -- Instantánea obligatoria de los saldos resultantes tras el movimiento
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

    -- FK compuesta que garantiza que la bolsa pertenece al colaborador en la organización y año
    CONSTRAINT fk_vacation_tx_balance_emp
        FOREIGN KEY (organization_id, employee_id, vacation_balance_id, period_year)
        REFERENCES employee_vacation_balances (organization_id, employee_id, id, period_year)
        ON DELETE NO ACTION ON UPDATE NO ACTION,

    -- FK compuesta que garantiza que la solicitud (si está presente) pertenece al mismo colaborador y organización
    CONSTRAINT fk_vacation_tx_absence_request_emp
        FOREIGN KEY (organization_id, employee_id, absence_request_id)
        REFERENCES absence_requests (organization_id, employee_id, id)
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
        )),

    CONSTRAINT chk_vacation_tx_allocated_non_negative
        CHECK (balance_after_allocated >= 0.00),

    CONSTRAINT chk_vacation_tx_used_non_negative
        CHECK (balance_after_used >= 0.00),

    CONSTRAINT chk_vacation_tx_pending_non_negative
        CHECK (balance_after_pending >= 0.00),

    CONSTRAINT chk_vacation_tx_available_non_negative
        CHECK (balance_after_available >= 0.00),

    CONSTRAINT chk_vacation_tx_no_overdraft
        CHECK (balance_after_allocated >= (balance_after_used + balance_after_pending)),

    CONSTRAINT chk_vacation_tx_available_calc
        CHECK (balance_after_available = (balance_after_allocated - (balance_after_used + balance_after_pending)))
);

CREATE INDEX ix_vacation_tx_org_balance
    ON vacation_balance_transactions (organization_id, vacation_balance_id, created_at DESC);

CREATE INDEX ix_vacation_tx_org_emp_year
    ON vacation_balance_transactions (organization_id, employee_id, period_year, created_at DESC);

CREATE INDEX ix_vacation_tx_org_request
    ON vacation_balance_transactions (organization_id, absence_request_id);
GO
