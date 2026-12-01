package com.turnoshift.vacation.domain;

import java.util.List;
import java.util.UUID;

/**
 * Puerto de repositorio para los desgloses de vacaciones por solicitud y período.
 */
public interface VacationRequestBreakdownRepository {

    /**
     * Inserta un desglose individual de solicitud.
     */
    void insert(VacationRequestBreakdown breakdown);

    /**
     * Inserta en lote los desgloses de una solicitud multi-período.
     */
    void insertBatch(List<VacationRequestBreakdown> breakdowns);

    /**
     * Consulta los desgloses vinculados a una solicitud de ausencia.
     */
    List<VacationRequestBreakdown> findByAbsenceRequest(UUID organizationId, UUID absenceRequestId);

    /**
     * Consulta los desgloses que afectan a una bolsa anual específica.
     */
    List<VacationRequestBreakdown> findByVacationBalance(UUID organizationId, UUID vacationBalanceId);
}
