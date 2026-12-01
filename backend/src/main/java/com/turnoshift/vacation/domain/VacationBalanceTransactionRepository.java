package com.turnoshift.vacation.domain;

import java.util.List;
import java.util.UUID;

/**
 * Puerto de repositorio para el libro mayor de movimientos de vacaciones (append-only).
 */
public interface VacationBalanceTransactionRepository {

    /**
     * Registra un nuevo movimiento inmutable en el libro mayor.
     */
    VacationBalanceTransaction insert(VacationBalanceTransaction transaction);

    /**
     * Obtiene el historial de movimientos de una bolsa específica en orden cronológico descendente.
     */
    List<VacationBalanceTransaction> findByBalance(UUID organizationId, UUID balanceId);

    /**
     * Obtiene el historial de movimientos de un colaborador para un año en orden cronológico descendente.
     */
    List<VacationBalanceTransaction> findByEmployeeAndYear(UUID organizationId, UUID employeeId, int periodYear);

    /**
     * Obtiene los movimientos asociados a una solicitud de ausencia específica.
     */
    List<VacationBalanceTransaction> findByAbsenceRequest(UUID organizationId, UUID absenceRequestId);
}
