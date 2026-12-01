import { useState, useEffect, useCallback } from 'react';
import { vacationApi } from '../../api/vacationApi';
import { ApiProblemError } from '../../types/api';
import type { VacationBalanceResponse } from '../../types/vacation';
import {
  IconCalendar,
  IconRefresh,
  IconAlertTriangle,
  IconCheck,
  IconClock
} from '../common/Icons';
import './VacationBalanceWidget.css';

interface VacationBalanceWidgetProps {
  /**
   * Si se especifica un employeeId, consulta ese colaborador (para vistas de supervisor/admin);
   * si se omite, consulta el saldo propio (/me/vacation-balance).
   */
  readonly employeeId?: string;
  readonly initialYear?: number;
  readonly showYearSelector?: boolean;
  readonly onBalanceLoaded?: (balance: VacationBalanceResponse | null) => void;
  /**
   * Trigger numérico opcional: al cambiar de valor, recarga automáticamente el saldo.
   */
  readonly refreshTrigger?: number;
}

export function VacationBalanceWidget({
  employeeId,
  initialYear,
  showYearSelector = true,
  onBalanceLoaded,
  refreshTrigger
}: VacationBalanceWidgetProps) {
  const currentYear = new Date().getFullYear();
  const [selectedYear, setSelectedYear] = useState<number>(initialYear ?? currentYear);
  const [balance, setBalance] = useState<VacationBalanceResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [isNotConfigured, setIsNotConfigured] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const availableYears = [currentYear - 1, currentYear, currentYear + 1, currentYear + 2];

  const fetchBalance = useCallback(async () => {
    setIsLoading(true);
    setErrorMsg(null);
    setIsNotConfigured(false);

    try {
      const data = employeeId
        ? await vacationApi.getEmployeeVacationBalance(employeeId, selectedYear)
        : await vacationApi.getMyVacationBalance(selectedYear);

      setBalance(data);
      setIsNotConfigured(false);
      onBalanceLoaded?.(data);
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.status === 404 || err.code === 'VACATION_BALANCE_NOT_FOUND') {
          setIsNotConfigured(true);
          setBalance(null);
          onBalanceLoaded?.(null);
        } else {
          setErrorMsg(err.detail || `Error (${err.code}): No se pudo cargar el saldo de vacaciones.`);
          setBalance(null);
        }
      } else {
        setErrorMsg('Error de conexión al consultar el saldo de vacaciones.');
        setBalance(null);
      }
    } finally {
      setIsLoading(false);
    }
  }, [employeeId, selectedYear, onBalanceLoaded]);

  useEffect(() => {
    fetchBalance();
  }, [fetchBalance, refreshTrigger]);

  return (
    <section className="vacation-widget" aria-label="Saldo de Vacaciones">
      <div className="vacation-widget__header">
        <div className="vacation-widget__title-box">
          <span className="vacation-widget__icon" aria-hidden="true">
            <IconCalendar size={18} />
          </span>
          <div>
            <h2 className="vacation-widget__title">
              {employeeId ? 'Saldo de Vacaciones del Colaborador' : 'Mi Saldo de Vacaciones'}
            </h2>
            <p className="vacation-widget__subtitle">
              Bolsa anual y cómputo de días en días calendario completos.
            </p>
          </div>
        </div>

        <div className="vacation-widget__controls">
          {showYearSelector && (
            <div className="vacation-widget__year-selector" role="group" aria-label="Seleccionar año">
              {availableYears.map((y) => (
                <button
                  key={y}
                  type="button"
                  className={`vacation-widget__year-btn ${selectedYear === y ? 'vacation-widget__year-btn--active' : ''}`}
                  onClick={() => setSelectedYear(y)}
                  aria-pressed={selectedYear === y}
                >
                  {y}
                </button>
              ))}
            </div>
          )}

          <button
            type="button"
            className="vacation-widget__refresh-btn"
            onClick={fetchBalance}
            disabled={isLoading}
            aria-label="Actualizar saldo de vacaciones"
            title="Recargar saldo"
          >
            <IconRefresh size={14} className={isLoading ? 'vacation-btn__spinner--active' : ''} />
          </button>
        </div>
      </div>

      {/* Estado de Carga */}
      {isLoading && (
        <div className="vacation-widget__loading" role="status" aria-live="polite">
          <IconRefresh size={18} className="vacation-btn__spinner--active" />
          <span>Consultando saldo del período {selectedYear}...</span>
        </div>
      )}

      {/* Estado de Error */}
      {!isLoading && errorMsg && (
        <div className="vacation-widget__error" role="alert">
          <IconAlertTriangle size={18} />
          <div className="vacation-widget__error-content">
            <p className="vacation-widget__error-text">{errorMsg}</p>
            <button
              type="button"
              className="vacation-widget__retry-btn"
              onClick={fetchBalance}
            >
              Reintentar consulta
            </button>
          </div>
        </div>
      )}

      {/* Estado Bolsa Sin Configurar (404) */}
      {!isLoading && !errorMsg && isNotConfigured && (
        <div className="vacation-widget__not-configured" role="status">
          <div className="vacation-widget__not-configured-header">
            <span className="vacation-widget__badge vacation-widget__badge--warning">
              Bolsa no configurada
            </span>
            <span className="vacation-widget__year-tag">Año {selectedYear}</span>
          </div>
          <p className="vacation-widget__not-configured-desc">
            No existe una bolsa de vacaciones asignada para el año <strong>{selectedYear}</strong>.
            Para poder solicitar o consumir vacaciones en este período, el administrador debe realizar la asignación inicial de días.
          </p>
        </div>
      )}

      {/* Estado Configurado (Métricas) */}
      {!isLoading && !errorMsg && !isNotConfigured && balance && (
        <div className="vacation-widget__metrics-grid">
          {/* Disponibles */}
          <div className="vacation-metric-card vacation-metric-card--highlight">
            <span className="vacation-metric-card__label">Días Disponibles</span>
            <div className="vacation-metric-card__value-row">
              <span className="vacation-metric-card__value">
                {balance.availableDays.toFixed(1)}
              </span>
              <span className="vacation-metric-card__unit">días</span>
            </div>
            <span className="vacation-metric-card__hint">
              {balance.availableDays > 0 ? (
                <span className="vacation-metric-status--ok">
                  <IconCheck size={12} /> Saldo disponible para solicitar
                </span>
              ) : (
                <span className="vacation-metric-status--zero">
                  Saldo disponible agotado
                </span>
              )}
            </span>
          </div>

          {/* Asignados */}
          <div className="vacation-metric-card">
            <span className="vacation-metric-card__label">Total Asignado</span>
            <div className="vacation-metric-card__value-row">
              <span className="vacation-metric-card__value">
                {balance.totalDaysAllocated.toFixed(1)}
              </span>
              <span className="vacation-metric-card__unit">días</span>
            </div>
            <span className="vacation-metric-card__hint">
              Asignación anual {selectedYear}
            </span>
          </div>

          {/* Cargados por Aprobación */}
          <div className="vacation-metric-card">
            <span className="vacation-metric-card__label">Cargados (Aprobados)</span>
            <div className="vacation-metric-card__value-row">
              <span className="vacation-metric-card__value">
                {balance.daysUsed.toFixed(1)}
              </span>
              <span className="vacation-metric-card__unit">días</span>
            </div>
            <span className="vacation-metric-card__hint" title="Días cargados formalmente al aprobar solicitudes, incluso para fechas futuras">
              Descontados por solicitudes aprobadas
            </span>
          </div>

          {/* Reservados en Solicitudes Pendientes */}
          <div className="vacation-metric-card">
            <span className="vacation-metric-card__label">Reservados (Pendientes)</span>
            <div className="vacation-metric-card__value-row">
              <span className="vacation-metric-card__value">
                {balance.daysPendingApproval.toFixed(1)}
              </span>
              <span className="vacation-metric-card__unit">días</span>
            </div>
            <span className="vacation-metric-card__hint">
              {balance.daysPendingApproval > 0 ? (
                <span className="vacation-metric-status--pending">
                  <IconClock size={12} /> Bloqueados en revisión
                </span>
              ) : (
                'Sin solicitudes pendientes'
              )}
            </span>
          </div>
        </div>
      )}
    </section>
  );
}
