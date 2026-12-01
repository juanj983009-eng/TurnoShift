package com.turnoshift.vacation.application;

import com.turnoshift.unavailability.domain.EmployeeValidationPort;
import com.turnoshift.unavailability.domain.exceptions.EmployeeNotFoundException;
import com.turnoshift.vacation.domain.EmployeeVacationBalance;
import com.turnoshift.vacation.domain.EmployeeVacationBalanceRepository;
import com.turnoshift.vacation.domain.VacationBalanceTransaction;
import com.turnoshift.vacation.domain.VacationBalanceTransactionRepository;
import com.turnoshift.vacation.domain.VacationTransactionType;
import com.turnoshift.vacation.domain.exceptions.DuplicateVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InsufficientVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.InvalidVacationBalanceException;
import com.turnoshift.vacation.domain.exceptions.VacationBalanceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Casos de Uso: Asignación y Ajuste Administrativo de Bolsas de Vacaciones")
class VacationAllocationAndAdjustmentUseCaseTest {

    private final Instant now = Instant.parse("2026-11-12T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneId.of("UTC"));

    private final UUID orgId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID adminUserId = UUID.randomUUID();

    private InMemoryVacationBalanceRepository balanceRepo;
    private InMemoryVacationBalanceTransactionRepository transactionRepo;
    private StubEmployeeValidationPort employeeValidationPort;

    private AssignVacationBalanceUseCase assignUseCase;
    private AdjustVacationBalanceUseCase adjustUseCase;

    @BeforeEach
    void setUp() {
        balanceRepo = new InMemoryVacationBalanceRepository();
        transactionRepo = new InMemoryVacationBalanceTransactionRepository();
        employeeValidationPort = new StubEmployeeValidationPort();
        employeeValidationPort.setActive(orgId, employeeId, true);

        assignUseCase = new AssignVacationBalanceUseCase(
                balanceRepo,
                transactionRepo,
                employeeValidationPort,
                clock
        );

        adjustUseCase = new AdjustVacationBalanceUseCase(
                balanceRepo,
                transactionRepo,
                clock
        );
    }

    @Nested
    @DisplayName("Asignación de bolsa de saldo anual (AssignVacationBalanceUseCase)")
    class AssignTests {

        @Test
        @DisplayName("Asigna exitosamente una bolsa anual y asienta la transacción ASIGNACION_INICIAL en el libro mayor")
        void assignSuccessfully() {
            BigDecimal totalDays = new BigDecimal("15.00");
            EmployeeVacationBalance result = assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    totalDays,
                    "Asignación inicial de vacaciones por contrato laboral",
                    adminUserId
            );

            assertThat(result).isNotNull();
            assertThat(result.getOrganizationId()).isEqualTo(orgId);
            assertThat(result.getEmployeeId()).isEqualTo(employeeId);
            assertThat(result.getPeriodYear()).isEqualTo(2026);
            assertThat(result.getTotalDaysAllocated()).isEqualByComparingTo(totalDays);
            assertThat(result.getDaysUsed()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(result.getDaysPendingApproval()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(result.getAvailableDays()).isEqualByComparingTo(totalDays);

            // Validar asiento en el libro mayor
            List<VacationBalanceTransaction> txs = transactionRepo.findByBalance(orgId, result.getId());
            assertThat(txs).hasSize(1);
            VacationBalanceTransaction tx = txs.getFirst();
            assertThat(tx.getOrganizationId()).isEqualTo(orgId);
            assertThat(tx.getEmployeeId()).isEqualTo(employeeId);
            assertThat(tx.getVacationBalanceId()).isEqualTo(result.getId());
            assertThat(tx.getPeriodYear()).isEqualTo(2026);
            assertThat(tx.getAbsenceRequestId()).isNull();
            assertThat(tx.getTransactionType()).isEqualTo(VacationTransactionType.ASIGNACION_INICIAL);
            assertThat(tx.getAmount()).isEqualByComparingTo(totalDays);
            assertThat(tx.getBalanceAfterAllocated()).isEqualByComparingTo(totalDays);
            assertThat(tx.getBalanceAfterUsed()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(tx.getBalanceAfterPending()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(tx.getBalanceAfterAvailable()).isEqualByComparingTo(totalDays);
            assertThat(tx.getNotes()).isEqualTo("Asignación inicial de vacaciones por contrato laboral");
            assertThat(tx.getCreatedByUserId()).isEqualTo(adminUserId);
        }

        @Test
        @DisplayName("Rechaza la asignación si el colaborador está inactivo o no existe en la organización")
        void rejectWhenEmployeeInactiveOrNotFound() {
            employeeValidationPort.setActive(orgId, employeeId, false);

            assertThatThrownBy(() -> assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Asignación fallida",
                    adminUserId
            )).isInstanceOf(EmployeeNotFoundException.class)
              .hasMessageContaining("Colaborador no encontrado o inactivo");

            assertThat(balanceRepo.findByEmployee(orgId, employeeId)).isEmpty();
            assertThat(transactionRepo.transactions).isEmpty();
        }

        @Test
        @DisplayName("Rechaza la asignación si el colaborador ya cuenta con una bolsa para el mismo año")
        void rejectWhenDuplicatePeriodYear() {
            assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Primera asignación",
                    adminUserId
            );

            assertThatThrownBy(() -> assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("20.00"),
                    "Segunda asignación duplicada",
                    adminUserId
            )).isInstanceOf(DuplicateVacationBalanceException.class)
              .hasMessageContaining("ya tiene asignada una bolsa de vacaciones para el año 2026");

            // Solo existe la primera asignación
            assertThat(balanceRepo.findByEmployee(orgId, employeeId)).hasSize(1);
            assertThat(transactionRepo.transactions).hasSize(1);
        }

        @Test
        @DisplayName("Rechaza importes negativos o menores a cero")
        void rejectNegativeOrZeroAllocation() {
            assertThatThrownBy(() -> assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("-5.00"),
                    "Importe negativo",
                    adminUserId
            )).isInstanceOf(InvalidVacationBalanceException.class)
              .hasMessageContaining("no puede ser negativo");
        }
    }

    @Nested
    @DisplayName("Ajuste administrativo de bolsa (AdjustVacationBalanceUseCase)")
    class AdjustTests {

        @Test
        @DisplayName("Aumenta el total asignado, asienta el delta en el libro mayor y registra el motivo")
        void adjustIncreaseSuccessfully() {
            EmployeeVacationBalance initial = assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Asignación base",
                    adminUserId
            );

            EmployeeVacationBalance adjusted = adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("18.50"),
                    "Reconocimiento por antigüedad laboral acordado",
                    adminUserId
            );

            assertThat(adjusted.getTotalDaysAllocated()).isEqualByComparingTo(new BigDecimal("18.50"));
            assertThat(adjusted.getAvailableDays()).isEqualByComparingTo(new BigDecimal("18.50"));
            assertThat(adjusted.getLockVersion()).isEqualTo(initial.getLockVersion() + 1);

            List<VacationBalanceTransaction> txs = transactionRepo.findByBalance(orgId, adjusted.getId());
            assertThat(txs).hasSize(2);
            VacationBalanceTransaction adjustTx = txs.get(1);
            assertThat(adjustTx.getTransactionType()).isEqualTo(VacationTransactionType.AJUSTE_ADMINISTRATIVO);
            assertThat(adjustTx.getAmount()).isEqualByComparingTo(new BigDecimal("3.50"));
            assertThat(adjustTx.getBalanceAfterAllocated()).isEqualByComparingTo(new BigDecimal("18.50"));
            assertThat(adjustTx.getNotes()).isEqualTo("Reconocimiento por antigüedad laboral acordado");
        }

        @Test
        @DisplayName("Reduce el total asignado cuando no compromete días reservados ni consumidos")
        void adjustDecreaseSuccessfully() {
            assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Asignación base",
                    adminUserId
            );

            EmployeeVacationBalance adjusted = adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("12.00"),
                    "Corrección de cálculo administrativo de ingreso tardío",
                    adminUserId
            );

            assertThat(adjusted.getTotalDaysAllocated()).isEqualByComparingTo(new BigDecimal("12.00"));
            assertThat(adjusted.getAvailableDays()).isEqualByComparingTo(new BigDecimal("12.00"));

            List<VacationBalanceTransaction> txs = transactionRepo.findByBalance(orgId, adjusted.getId());
            assertThat(txs).hasSize(2);
            VacationBalanceTransaction adjustTx = txs.get(1);
            assertThat(adjustTx.getTransactionType()).isEqualTo(VacationTransactionType.AJUSTE_ADMINISTRATIVO);
            assertThat(adjustTx.getAmount()).isEqualByComparingTo(new BigDecimal("-3.00"));
            assertThat(adjustTx.getBalanceAfterAllocated()).isEqualByComparingTo(new BigDecimal("12.00"));
        }

        @Test
        @DisplayName("Rechaza ajuste administrativo si el motivo es nulo o vacío")
        void rejectBlankReason() {
            assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Asignación base",
                    adminUserId
            );

            assertThatThrownBy(() -> adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("18.00"),
                    "   ",
                    adminUserId
            )).isInstanceOf(InvalidVacationBalanceException.class)
              .hasMessageContaining("motivo del ajuste administrativo es obligatorio");
        }

        @Test
        @DisplayName("Rechaza ajuste administrativo si no existe bolsa para el colaborador y año especificado")
        void rejectNotFoundBalance() {
            assertThatThrownBy(() -> adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("18.00"),
                    "Ajuste a período inexistente",
                    adminUserId
            )).isInstanceOf(VacationBalanceNotFoundException.class)
              .hasMessageContaining("No existe una bolsa de vacaciones");
        }

        @Test
        @DisplayName("Rechaza ajuste administrativo que deje el total asignado por debajo de los días ya comprometidos (usados + pendientes)")
        void rejectAdjustmentBelowCommittedDays() {
            EmployeeVacationBalance initial = assignUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("15.00"),
                    "Asignación base",
                    adminUserId
            );

            // Simular reserva de 5 días y consumo de 3 días (total comprometido = 5 días: 3 usados + 2 pendientes)
            initial.reserve(new BigDecimal("5.00"), adminUserId, now);
            initial.consumeReservation(new BigDecimal("3.00"), adminUserId, now);
            // Más otra reserva de 4 días: usados = 3, pendientes = 6. Total comprometido = 9 días.
            initial.reserve(new BigDecimal("4.00"), adminUserId, now);
            balanceRepo.update(initial, initial.getLockVersion());

            // Intentar ajustar a 8 días (< 9 comprometidos) debe fallar
            assertThatThrownBy(() -> adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("8.00"),
                    "Ajuste restrictivo excesivo",
                    adminUserId
            )).isInstanceOf(InsufficientVacationBalanceException.class)
              .hasMessageContaining("Sobregiro de vacaciones no permitido");

            // En cambio, ajustar a 10 días (>= 9 comprometidos) es válido
            EmployeeVacationBalance validAdjusted = adjustUseCase.execute(
                    orgId,
                    employeeId,
                    2026,
                    new BigDecimal("10.00"),
                    "Ajuste válido a 10 días",
                    adminUserId
            );
            assertThat(validAdjusted.getTotalDaysAllocated()).isEqualByComparingTo(new BigDecimal("10.00"));
            assertThat(validAdjusted.getAvailableDays()).isEqualByComparingTo(new BigDecimal("1.00")); // 10 - 3 - 6 = 1
        }
    }

    // --- Repositorios y Stubs en memoria ---

    private static class InMemoryVacationBalanceRepository implements EmployeeVacationBalanceRepository {
        private final Map<UUID, EmployeeVacationBalance> store = new HashMap<>();

        @Override
        public Optional<EmployeeVacationBalance> findById(UUID organizationId, UUID balanceId) {
            EmployeeVacationBalance b = store.get(balanceId);
            if (b != null && b.getOrganizationId().equals(organizationId)) {
                return Optional.of(b);
            }
            return Optional.empty();
        }

        @Override
        public Optional<EmployeeVacationBalance> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear) {
            return store.values().stream()
                    .filter(b -> b.getOrganizationId().equals(organizationId)
                            && b.getEmployeeId().equals(employeeId)
                            && b.getPeriodYear() == periodYear)
                    .findFirst();
        }

        @Override
        public Optional<EmployeeVacationBalance> findByEmployeeAndYearWithLock(UUID organizationId, UUID employeeId, int periodYear) {
            return findByEmployeeAndYear(organizationId, employeeId, periodYear);
        }

        @Override
        public List<EmployeeVacationBalance> findByEmployee(UUID organizationId, UUID employeeId) {
            return store.values().stream()
                    .filter(b -> b.getOrganizationId().equals(organizationId) && b.getEmployeeId().equals(employeeId))
                    .sorted((b1, b2) -> Integer.compare(b1.getPeriodYear(), b2.getPeriodYear()))
                    .toList();
        }

        @Override
        public List<EmployeeVacationBalance> findByEmployeeAndYearsWithLock(UUID organizationId, UUID employeeId, List<Integer> periodYears) {
            return store.values().stream()
                    .filter(b -> b.getOrganizationId().equals(organizationId)
                            && b.getEmployeeId().equals(employeeId)
                            && periodYears.contains(b.getPeriodYear()))
                    .sorted((b1, b2) -> Integer.compare(b1.getPeriodYear(), b2.getPeriodYear()))
                    .toList();
        }

        @Override
        public List<EmployeeVacationBalance> findByOrganizationAndYear(UUID organizationId, int periodYear) {
            return store.values().stream()
                    .filter(b -> b.getOrganizationId().equals(organizationId) && b.getPeriodYear() == periodYear)
                    .toList();
        }

        @Override
        public EmployeeVacationBalance insert(EmployeeVacationBalance balance) {
            store.put(balance.getId(), balance);
            return balance;
        }

        @Override
        public EmployeeVacationBalance update(EmployeeVacationBalance balance, long expectedLockVersion) {
            EmployeeVacationBalance updated = EmployeeVacationBalance.reconstruct(
                    balance.getId(),
                    balance.getOrganizationId(),
                    balance.getEmployeeId(),
                    balance.getPeriodYear(),
                    balance.getTotalDaysAllocated(),
                    balance.getDaysUsed(),
                    balance.getDaysPendingApproval(),
                    balance.getNotes(),
                    balance.getCreatedByUserId(),
                    balance.getUpdatedByUserId(),
                    balance.getCreatedAt(),
                    balance.getUpdatedAt(),
                    expectedLockVersion + 1
            );
            store.put(updated.getId(), updated);
            return updated;
        }
    }

    private static class InMemoryVacationBalanceTransactionRepository implements VacationBalanceTransactionRepository {
        private final List<VacationBalanceTransaction> transactions = new ArrayList<>();

        @Override
        public VacationBalanceTransaction insert(VacationBalanceTransaction transaction) {
            transactions.add(transaction);
            return transaction;
        }

        @Override
        public List<VacationBalanceTransaction> findByBalance(UUID organizationId, UUID balanceId) {
            return transactions.stream()
                    .filter(tx -> tx.getOrganizationId().equals(organizationId) && tx.getVacationBalanceId().equals(balanceId))
                    .toList();
        }

        @Override
        public List<VacationBalanceTransaction> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear) {
            return transactions.stream()
                    .filter(tx -> tx.getOrganizationId().equals(organizationId)
                            && tx.getEmployeeId().equals(employeeId)
                            && tx.getPeriodYear() == periodYear)
                    .toList();
        }

        @Override
        public List<VacationBalanceTransaction> findByAbsenceRequest(UUID organizationId, UUID absenceRequestId) {
            return transactions.stream()
                    .filter(tx -> tx.getOrganizationId().equals(organizationId) && absenceRequestId.equals(tx.getAbsenceRequestId()))
                    .toList();
        }
    }

    private static class StubEmployeeValidationPort implements EmployeeValidationPort {
        private final Map<String, Boolean> activeMap = new HashMap<>();

        public void setActive(UUID orgId, UUID empId, boolean active) {
            activeMap.put(orgId + ":" + empId, active);
        }

        @Override
        public boolean isEmployeeActive(UUID organizationId, UUID employeeId) {
            return activeMap.getOrDefault(organizationId + ":" + employeeId, false);
        }
    }
}
