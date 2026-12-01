package com.turnoshift.team.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeLicenseLimitExceededException;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.ImportBatchResult;
import com.turnoshift.team.domain.ImportValidationException;
import com.turnoshift.team.domain.NoActiveSiteException;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Pruebas unitarias de ImportEmployeesUseCase (Fase 2)")
class ImportEmployeesUseCaseTest {

    private EmployeeRepository employeeRepository;
    private PositionRepository positionRepository;
    private OrganizationConfigurationRepository organizationConfigurationRepository;
    private Clock clock;
    private ImportEmployeesUseCase useCase;

    private final UUID orgId = UUID.randomUUID();
    private final UUID siteId = UUID.randomUUID();
    private final UUID positionId1 = UUID.randomUUID();
    private final UUID positionId2 = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-11-01T10:00:00Z");

    @BeforeEach
    void setUp() {
        employeeRepository = mock(EmployeeRepository.class);
        positionRepository = mock(PositionRepository.class);
        organizationConfigurationRepository = mock(OrganizationConfigurationRepository.class);
        clock = Clock.fixed(now, ZoneId.of("UTC"));

        useCase = new ImportEmployeesUseCase(
                employeeRepository,
                positionRepository,
                organizationConfigurationRepository,
                clock
        );
    }

    @Test
    @DisplayName("Lote válido persiste todos los colaboradores y devuelve importedCount exacto")
    void execute_validBatch_success() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-002", "Ana Gomez", "ENF-GEN")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position pos1 = Position.reconstruct(positionId1, orgId, "MED-URG", "Médico de Urgencias", true, 0L, now, now);
        Position pos2 = Position.reconstruct(positionId2, orgId, "ENF-GEN", "Enfermero General", true, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(pos1, pos2));

        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of());
        when(employeeRepository.getMaxActiveEmployees(orgId)).thenReturn(50);
        when(employeeRepository.countActiveEmployees(orgId)).thenReturn(10L);

        ImportBatchResult result = useCase.execute(command);

        assertThat(result.importedCount()).isEqualTo(2);
        verify(employeeRepository).batchInsert(any());
    }

    @Test
    @DisplayName("Lote vacío lanza IllegalArgumentException")
    void execute_emptyBatch_throwsIllegalArgumentException() {
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, List.of());

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no puede estar vacío");

        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Lote superior a 500 elementos lanza IllegalArgumentException")
    void execute_batchTooLarge_throwsIllegalArgumentException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = new ArrayList<>();
        for (int i = 0; i < 501; i++) {
            items.add(new ImportEmployeesCommand.ImportEmployeeItem(i + 2, "EMP-" + i, "Nombre " + i, "MED-01"));
        }
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("500");

        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Elementos con campos inválidos lanzan ImportValidationException antes de invocar la BD")
    void execute_invalidElements_throwsValidationExceptionBeforeDb() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "emp_minusc", "Carlos Mendoza", "MED-01"), // minúsculas
                new ImportEmployeesCommand.ImportEmployeeItem(3, "E", "Ana Gomez", "MED-01"), // longitud < 2
                new ImportEmployeesCommand.ImportEmployeeItem(4, "EMP-003", "", "MED-01"), // nombre vacío
                new ImportEmployeesCommand.ImportEmployeeItem(5, "EMP-004", "Luis Perez", "P") // puesto longitud < 2
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).hasSize(4);
                    assertThat(ive.errors()).anyMatch(e -> e.row() == 2 && "codigo".equals(e.column()) && "CODE_INVALID_FORMAT".equals(e.code()));
                    assertThat(ive.errors()).anyMatch(e -> e.row() == 3 && "codigo".equals(e.column()) && "CODE_LENGTH_INVALID".equals(e.code()));
                    assertThat(ive.errors()).anyMatch(e -> e.row() == 4 && "nombre".equals(e.column()) && "FIELD_REQUIRED".equals(e.code()));
                    assertThat(ive.errors()).anyMatch(e -> e.row() == 5 && "codigo_puesto".equals(e.column()) && "POSITION_CODE_INVALID_FORMAT".equals(e.code()));
                });

        verify(organizationConfigurationRepository, never()).findActiveSiteByOrganizationIdWithLock(any());
        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Códigos duplicados dentro del mismo lote lanzan ImportValidationException")
    void execute_duplicateCodesInBatch_throwsValidationException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG"),
                new ImportEmployeesCommand.ImportEmployeeItem(5, "EMP-001", "Otro Carlos", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 5 &&
                                    "codigo".equals(e.column()) &&
                                    "DUPLICATE_CODE_IN_FILE".equals(e.code())
                    );
                });

        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Código preexistente en base de datos lanza ImportValidationException")
    void execute_duplicateCodeInDatabase_throwsValidationException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position pos = Position.reconstruct(positionId1, orgId, "MED-URG", "Médico", true, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(pos));

        // Código ya existe en base de datos
        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of("EMP-001"));

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 2 &&
                                    "codigo".equals(e.column()) &&
                                    "EMPLOYEE_CODE_ALREADY_EXISTS".equals(e.code())
                    );
                });

        verify(employeeRepository).acquireOrganizationLicenseLock(orgId);
        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Puesto no encontrado o inactivo lanza ImportValidationException")
    void execute_positionNotFoundOrInactive_throwsValidationException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "PUESTO-INEXISTENTE"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-002", "Ana Gomez", "PUESTO-INACTIVO")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position posInactive = Position.reconstruct(positionId1, orgId, "PUESTO-INACTIVO", "Inactivo", false, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(posInactive));
        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of());

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(ImportValidationException.class)
                .satisfies(ex -> {
                    ImportValidationException ive = (ImportValidationException) ex;
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 2 &&
                                    "codigo_puesto".equals(e.column()) &&
                                    "POSITION_NOT_FOUND".equals(e.code())
                    );
                    assertThat(ive.errors()).anyMatch(e ->
                            e.row() == 3 &&
                                    "codigo_puesto".equals(e.column()) &&
                                    "POSITION_INACTIVE".equals(e.code())
                    );
                });

        verify(employeeRepository).acquireOrganizationLicenseLock(orgId);
        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Ausencia de sede activa lanza NoActiveSiteException")
    void execute_noActiveSite_throwsNoActiveSiteException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(NoActiveSiteException.class);

        verify(employeeRepository).acquireOrganizationLicenseLock(orgId);
        verify(positionRepository, never()).findByCodesWithLock(any(), any());
        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Capacidad exacta (currentActive + batch == maxActive) es admitida con éxito")
    void execute_exactCapacity_success() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-002", "Ana Gomez", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position pos = Position.reconstruct(positionId1, orgId, "MED-URG", "Médico", true, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(pos));
        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of());

        // Capacidad: 8 activos + 2 del lote = 10 (exactamente el máximo de 10)
        when(employeeRepository.getMaxActiveEmployees(orgId)).thenReturn(10);
        when(employeeRepository.countActiveEmployees(orgId)).thenReturn(8L);

        ImportBatchResult result = useCase.execute(command);

        assertThat(result.importedCount()).isEqualTo(2);
        verify(employeeRepository).batchInsert(any());
    }

    @Test
    @DisplayName("Capacidad excedida (currentActive + batch > maxActive) lanza EmployeeLicenseLimitExceededException")
    void execute_capacityExceeded_throwsLicenseException() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG"),
                new ImportEmployeesCommand.ImportEmployeeItem(3, "EMP-002", "Ana Gomez", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position pos = Position.reconstruct(positionId1, orgId, "MED-URG", "Médico", true, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(pos));
        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of());

        // Capacidad: 9 activos + 2 del lote = 11 > 10
        when(employeeRepository.getMaxActiveEmployees(orgId)).thenReturn(10);
        when(employeeRepository.countActiveEmployees(orgId)).thenReturn(9L);

        assertThatThrownBy(() -> useCase.execute(command))
                .isInstanceOf(EmployeeLicenseLimitExceededException.class);

        verify(employeeRepository, never()).batchInsert(any());
    }

    @Test
    @DisplayName("Candado de licencia empresarial se adquiere estrictamente antes de contar cupo")
    void execute_verifiesLockAcquisitionOrder() {
        List<ImportEmployeesCommand.ImportEmployeeItem> items = List.of(
                new ImportEmployeesCommand.ImportEmployeeItem(2, "EMP-001", "Carlos Mendoza", "MED-URG")
        );
        ImportEmployeesCommand command = new ImportEmployeesCommand(orgId, items);

        when(organizationConfigurationRepository.findActiveSiteByOrganizationIdWithLock(orgId))
                .thenReturn(Optional.of(new ActiveSiteView(siteId, "SEDE-CENTRAL", "Sede Central", 0L)));

        Position pos = Position.reconstruct(positionId1, orgId, "MED-URG", "Médico", true, 0L, now, now);
        when(positionRepository.findByCodesWithLock(eq(orgId), any())).thenReturn(List.of(pos));
        when(employeeRepository.findExistingCodes(eq(orgId), any())).thenReturn(Set.of());
        when(employeeRepository.getMaxActiveEmployees(orgId)).thenReturn(10);
        when(employeeRepository.countActiveEmployees(orgId)).thenReturn(0L);

        useCase.execute(command);

        InOrder inOrder = inOrder(employeeRepository, organizationConfigurationRepository, positionRepository);
        inOrder.verify(employeeRepository).acquireOrganizationLicenseLock(orgId);
        inOrder.verify(organizationConfigurationRepository).findActiveSiteByOrganizationIdWithLock(orgId);
        inOrder.verify(positionRepository).findByCodesWithLock(eq(orgId), any());
        inOrder.verify(employeeRepository).findExistingCodes(eq(orgId), any());
        inOrder.verify(employeeRepository).getMaxActiveEmployees(orgId);
        inOrder.verify(employeeRepository).countActiveEmployees(orgId);
        inOrder.verify(employeeRepository).batchInsert(any());
    }
}
