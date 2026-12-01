package com.turnoshift.team.application;

import com.turnoshift.organization.domain.ActiveSiteView;
import com.turnoshift.organization.domain.OrganizationConfigurationRepository;
import com.turnoshift.team.domain.Employee;
import com.turnoshift.team.domain.EmployeeLicenseLimitExceededException;
import com.turnoshift.team.domain.EmployeeRepository;
import com.turnoshift.team.domain.ImportBatchResult;
import com.turnoshift.team.domain.ImportRowError;
import com.turnoshift.team.domain.ImportValidationException;
import com.turnoshift.team.domain.NoActiveSiteException;
import com.turnoshift.team.domain.Position;
import com.turnoshift.team.domain.PositionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Caso de uso para la importación atómica y masiva de colaboradores desde un lote validado.
 *
 * <p>Invariantes arquitectónicas y orden de bloqueos:
 * <ul>
 *   <li>Mono-transaccional estricto: {@code @Transactional(propagation = Propagation.REQUIRED)}.</li>
 *   <li>Completamente desacoplado de POI y del parser de infraestructura.</li>
 *   <li>Revalidación sintáctica en memoria antes de tocar la base de datos o adquirir bloqueos.</li>
 *   <li>Orden jerárquico de adquisición de bloqueos:
 *     <ol>
 *       <li>Candado de Idempotencia futuro (gestionado externamente por {@code BusinessIdempotentOperationExecutor}).</li>
 *       <li>Candado exclusivo de Licencia empresarial: {@code sp_getapplock} sobre {@code TurnoShift:Employees:Org:{orgId}}.</li>
 *       <li>Bloqueo de Sede activa: {@code sites WITH (UPDLOCK, HOLDLOCK)}.</li>
 *       <li>Bloqueo de Puestos: {@code positions WITH (UPDLOCK, HOLDLOCK)}.</li>
 *       <li>Comprobación de Códigos existentes: {@code employees WITH (HOLDLOCK)}.</li>
 *       <li>Comprobación de cupo de licencias e Inserciones masivas atómicas.</li>
 *     </ol>
 *   </li>
 *   <li>Interacción con operaciones existentes: tanto el alta individual ({@code CreateEmployeeUseCase})
 *       como la activación ({@code ActivateEmployeeUseCase}) adquieren el candado exclusivo de licencia bajo
 *       su propia transacción. El orden jerárquico serializa el acceso al cupo entre importación y altas concurrentes.
 *       No se afirma una inmunidad matemática absoluta a deadlocks en SQL Server ante planes de ejecución o accesos
 *       arbitrarios a otros recursos, sino una jerarquía uniforme que minimiza sistemáticamente los escenarios de interbloqueo.</li>
 *   <li>Atomicidad total: cualquier excepción revierte el 100% de las inserciones.</li>
 *   <li>Cero eco de datos personales en errores.</li>
 * </ul>
 */
@Service
public class ImportEmployeesUseCase {

    public static final int MAX_BATCH_SIZE = 500;
    public static final int MAX_ERRORS_REPORTED = 50;

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9-]+$");
    private static final int CODE_MIN_LENGTH = 2;
    private static final int CODE_MAX_LENGTH = 32;

    private static final int NAME_MIN_LENGTH = 1;
    private static final int NAME_MAX_LENGTH = 100;

    private static final int POSITION_CODE_MIN_LENGTH = 2;
    private static final int POSITION_CODE_MAX_LENGTH = 32;

    private final EmployeeRepository employeeRepository;
    private final PositionRepository positionRepository;
    private final OrganizationConfigurationRepository organizationConfigurationRepository;
    private final Clock clock;

    public ImportEmployeesUseCase(
            EmployeeRepository employeeRepository,
            PositionRepository positionRepository,
            OrganizationConfigurationRepository organizationConfigurationRepository,
            Clock clock
    ) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository no puede ser nulo");
        this.positionRepository = Objects.requireNonNull(positionRepository, "positionRepository no puede ser nulo");
        this.organizationConfigurationRepository = Objects.requireNonNull(organizationConfigurationRepository, "organizationConfigurationRepository no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
    }

    /**
     * Ejecuta la importación atómica del lote de colaboradores bajo una única transacción Spring.
     *
     * @param command comando con el identificador de la organización y los elementos a importar.
     * @return {@link ImportBatchResult} con el conteo de colaboradores persistidos exitosamente.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public ImportBatchResult execute(ImportEmployeesCommand command) {
        Objects.requireNonNull(command, "command no puede ser nulo");

        if (command.items().isEmpty()) {
            throw new IllegalArgumentException("El lote de importación no puede estar vacío.");
        }

        if (command.items().size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "El lote de importación excede el límite máximo permitido de " + MAX_BATCH_SIZE + " colaboradores."
            );
        }

        List<ImportRowError> errorList = new ArrayList<>();
        int[] totalErrorsCounter = new int[1];

        // 1. Revalidación defensiva y detección de duplicados dentro del lote (en memoria)
        Map<String, Integer> seenCodesInBatch = new HashMap<>();
        Set<String> uniquePositionCodes = new HashSet<>();
        Set<String> uniqueEmployeeCodes = new HashSet<>();

        for (ImportEmployeesCommand.ImportEmployeeItem item : command.items()) {
            int row = item.rowNumber();

            // Código de colaborador
            String rawCode = item.code();
            String code = rawCode != null ? rawCode.trim() : "";
            if (code.isEmpty()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "codigo", "FIELD_REQUIRED", "El código del colaborador es obligatorio."
                ));
            } else if (code.length() < CODE_MIN_LENGTH || code.length() > CODE_MAX_LENGTH) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "codigo", "CODE_LENGTH_INVALID", "El código debe tener entre 2 y 32 caracteres."
                ));
            } else if (!CODE_PATTERN.matcher(code).matches()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "codigo", "CODE_INVALID_FORMAT", "El código solo puede contener mayúsculas, dígitos y guiones."
                ));
            } else {
                if (seenCodesInBatch.containsKey(code)) {
                    int prevRow = seenCodesInBatch.get(code);
                    addError(errorList, totalErrorsCounter, new ImportRowError(
                            row, "codigo", "DUPLICATE_CODE_IN_FILE", "El código está duplicado en el lote (coincide con la fila " + prevRow + ")."
                    ));
                } else {
                    seenCodesInBatch.put(code, row);
                    uniqueEmployeeCodes.add(code);
                }
            }

            // Nombre del colaborador
            String rawName = item.displayName();
            String name = rawName != null ? rawName.trim() : "";
            if (name.isEmpty()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "nombre", "FIELD_REQUIRED", "El nombre del colaborador es obligatorio."
                ));
            } else if (name.length() < NAME_MIN_LENGTH || name.length() > NAME_MAX_LENGTH) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "nombre", "NAME_LENGTH_EXCEEDED", "El nombre debe tener entre 1 y 100 caracteres."
                ));
            }

            // Código de puesto
            String rawPos = item.positionCode();
            String pos = rawPos != null ? rawPos.trim() : "";
            if (pos.isEmpty()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "codigo_puesto", "FIELD_REQUIRED", "El código de puesto es obligatorio."
                ));
            } else if (pos.length() < POSITION_CODE_MIN_LENGTH || pos.length() > POSITION_CODE_MAX_LENGTH || !CODE_PATTERN.matcher(pos).matches()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        row, "codigo_puesto", "POSITION_CODE_INVALID_FORMAT", "El código de puesto debe tener entre 2 y 32 caracteres y contener solo mayúsculas, dígitos y guiones."
                ));
            } else {
                uniquePositionCodes.add(pos);
            }
        }

        // Si existen errores en la validación sintáctica del comando, abortar antes de invocar la BD
        if (totalErrorsCounter[0] > 0) {
            throw new ImportValidationException(
                    errorList,
                    totalErrorsCounter[0],
                    totalErrorsCounter[0] > MAX_ERRORS_REPORTED
            );
        }

        // 2. Adquisición del candado de licencia empresarial antes de las consultas bloqueantes
        //    Orden: [Idempotencia previa] -> Candado Licencia -> Sede -> Puestos -> Códigos -> Inserciones
        employeeRepository.acquireOrganizationLicenseLock(command.organizationId());

        // 3. Consulta de sede activa con bloqueo (UPDLOCK, HOLDLOCK)
        ActiveSiteView activeSite = organizationConfigurationRepository
                .findActiveSiteByOrganizationIdWithLock(command.organizationId())
                .orElseThrow(() -> new NoActiveSiteException(command.organizationId()));

        // 4. Resolución de puestos con retención de bloqueo (UPDLOCK, HOLDLOCK)
        List<Position> positions = positionRepository.findByCodesWithLock(command.organizationId(), uniquePositionCodes);
        Map<String, Position> positionMap = positions.stream()
                .collect(Collectors.toMap(Position::code, Function.identity()));

        for (ImportEmployeesCommand.ImportEmployeeItem item : command.items()) {
            String posCode = item.positionCode().trim();
            Position pos = positionMap.get(posCode);
            if (pos == null) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        item.rowNumber(),
                        "codigo_puesto",
                        "POSITION_NOT_FOUND",
                        "El puesto de trabajo especificado no existe en la organización."
                ));
            } else if (!pos.isActive()) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        item.rowNumber(),
                        "codigo_puesto",
                        "POSITION_INACTIVE",
                        "El puesto de trabajo especificado se encuentra inactivo."
                ));
            }
        }

        // 5. Verificación de duplicados preexistentes en base de datos con bloqueo (HOLDLOCK)
        Set<String> existingCodesInDb = employeeRepository.findExistingCodes(command.organizationId(), uniqueEmployeeCodes);
        for (ImportEmployeesCommand.ImportEmployeeItem item : command.items()) {
            String empCode = item.code().trim();
            if (existingCodesInDb.contains(empCode)) {
                addError(errorList, totalErrorsCounter, new ImportRowError(
                        item.rowNumber(),
                        "codigo",
                        "EMPLOYEE_CODE_ALREADY_EXISTS",
                        "El código del colaborador ya existe en la organización."
                ));
            }
        }

        // Si hay puestos inexistentes/inactivos o colisiones de código en BD, abortar antes de persistir
        if (totalErrorsCounter[0] > 0) {
            throw new ImportValidationException(
                    errorList,
                    totalErrorsCounter[0],
                    totalErrorsCounter[0] > MAX_ERRORS_REPORTED
            );
        }

        // 6. Verificación de capacidad bajo el candado de licencia ya adquirido
        int maxActiveEmployees = employeeRepository.getMaxActiveEmployees(command.organizationId());
        long currentActive = employeeRepository.countActiveEmployees(command.organizationId());

        if (currentActive + command.items().size() > maxActiveEmployees) {
            throw new EmployeeLicenseLimitExceededException(command.organizationId(), maxActiveEmployees);
        }

        // 7. Persistencia masiva atómica
        Instant now = clock.instant();
        List<Employee> employeesToInsert = new ArrayList<>(command.items().size());
        for (ImportEmployeesCommand.ImportEmployeeItem item : command.items()) {
            Position pos = positionMap.get(item.positionCode().trim());
            Employee emp = Employee.create(
                    command.organizationId(),
                    item.code().trim(),
                    item.displayName().trim(),
                    pos.id(),
                    activeSite.id(),
                    now
            );
            employeesToInsert.add(emp);
        }

        employeeRepository.batchInsert(employeesToInsert);

        return new ImportBatchResult(employeesToInsert.size());
    }

    private void addError(List<ImportRowError> errorList, int[] counter, ImportRowError error) {
        counter[0]++;
        if (errorList.size() < MAX_ERRORS_REPORTED) {
            errorList.add(error);
        }
    }
}
