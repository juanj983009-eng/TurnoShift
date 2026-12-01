package com.turnoshift.vacation.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de repositorio para bolsas de saldo de vacaciones.
 */
public interface EmployeeVacationBalanceRepository {

    /**
     * Inserta una nueva bolsa de vacaciones.
     */
    EmployeeVacationBalance insert(EmployeeVacationBalance balance);

    /**
     * Actualiza una bolsa de vacaciones verificando la versión optimista esperada.
     */
    EmployeeVacationBalance update(EmployeeVacationBalance balance, long expectedLockVersion);

    /**
     * Consulta una bolsa por su identificador primario.
     */
    Optional<EmployeeVacationBalance> findById(UUID organizationId, UUID id);

    /**
     * Consulta una bolsa por colaborador y año sin bloqueo.
     */
    Optional<EmployeeVacationBalance> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear);

    /**
     * Consulta una bolsa por colaborador y año adquiriendo un bloqueo pesimista UPDLOCK/ROWLOCK.
     * Debe ejecutarse obligatoriamente dentro de una transacción activa.
     */
    Optional<EmployeeVacationBalance> findByEmployeeAndYearWithLock(UUID organizationId, UUID employeeId, int periodYear);

    /**
     * Consulta y bloquea múltiples bolsas de vacaciones para los períodos indicados,
     * garantizando un orden de adquisición estrictamente ascendente por period_year.
     * Debe ejecutarse obligatoriamente dentro de una transacción activa.
     */
    List<EmployeeVacationBalance> findByEmployeeAndYearsWithLock(UUID organizationId, UUID employeeId, List<Integer> periodYears);

    /**
     * Lista todas las bolsas históricas y vigentes de un colaborador ordenadas por año descendente.
     */
    List<EmployeeVacationBalance> findByEmployee(UUID organizationId, UUID employeeId);

    /**
     * Lista todas las bolsas de una organización para un año determinado.
     */
    List<EmployeeVacationBalance> findByOrganizationAndYear(UUID organizationId, int periodYear);
}
