import { DatePicker } from '../../components/common/DatePicker';
import { useState, useRef, useEffect, useMemo, useCallback } from 'react';
import { createPortal } from 'react-dom';
import { absenceApi } from '../../api/absenceApi';
import { vacationApi } from '../../api/vacationApi';
import { ApiProblemError } from '../../types/api';
import type { AbsenceRequestResponse, AbsenceReasonCode } from '../../types/absence';
import { ABSENCE_REASON_LABELS } from '../../types/absence';
import type { VacationBalanceResponse } from '../../types/vacation';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/absenceUtils';
import {
  calculateVacationDays,
  formatVacationDays
} from '../../utils/vacationUtils';
import { localDateTimeToUtcIso, addDays } from '../../utils/dateUtils';
import {
  IconClose,
  IconAlertTriangle,
  IconCalendar,
  IconRefresh
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './Absences.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface CreateAbsenceModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly onCreated: (created: AbsenceRequestResponse) => void;
  readonly timeZone?: string;
}

type BalanceStatus = VacationBalanceResponse | 'NOT_FOUND' | 'ERROR' | null;

export function CreateAbsenceModal({
  isOpen,
  onClose,
  onCreated,
  timeZone = 'America/Bogota'
}: CreateAbsenceModalProps) {
  const [reasonCode, setReasonCode] = useState<AbsenceReasonCode>('VACACIONES');
  const [startDate, setStartDate] = useState<string>('');
  const [startTime, setStartTime] = useState<string>('08:00');
  const [endDate, setEndDate] = useState<string>('');
  const [endTime, setEndTime] = useState<string>('17:00');
  const [explanation, setExplanation] = useState<string>('');

  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  // Estados de balance para vacaciones
  const [yearlyBalances, setYearlyBalances] = useState<Record<number, BalanceStatus>>({});
  const [isLoadingBalances, setIsLoadingBalances] = useState<boolean>(false);

  const pendingRef = useRef<IdempotentRequestState | null>(null);

  const isVacation = reasonCode === 'VACACIONES';

  // Resetear formulario al abrir el modal
  useEffect(() => {
    if (isOpen) {
      const tomorrow = new Date();
      tomorrow.setDate(tomorrow.getDate() + 1);
      const dateStr = tomorrow.toISOString().split('T')[0];
      setStartDate(dateStr);
      setEndDate(dateStr);
      setStartTime('08:00');
      setEndTime('17:00');
      setReasonCode('VACACIONES');
      setExplanation('');
      setErrorMsg(null);
      setYearlyBalances({});
      pendingRef.current = null;
    }
  }, [isOpen]);

  // Manejar tecla Escape
  useEffect(() => {
    if (!isOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !isSubmitting) {
        onClose();
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, isSubmitting, onClose]);

  // Cálculo de días y desglose si es vacaciones
  const vacationCalculation = useMemo(() => {
    if (!isVacation || !startDate || !endDate) {
      return null;
    }
    return calculateVacationDays(startDate, endDate);
  }, [isVacation, startDate, endDate]);

  // Consulta de saldos para los años involucrados
  const fetchBalancesForYears = useCallback(async (years: number[]) => {
    if (years.length === 0) return;
    setIsLoadingBalances(true);

    const updated: Record<number, BalanceStatus> = {};

    await Promise.all(
      years.map(async (year) => {
        try {
          const res = await vacationApi.getMyVacationBalance(year);
          updated[year] = res;
        } catch (err) {
          if (err instanceof ApiProblemError && (err.status === 404 || err.code === 'VACATION_BALANCE_NOT_FOUND')) {
            updated[year] = 'NOT_FOUND';
          } else {
            updated[year] = 'ERROR';
          }
        }
      })
    );

    setYearlyBalances((prev) => ({ ...prev, ...updated }));
    setIsLoadingBalances(false);
  }, []);

  // Efecto para consultar saldos cuando cambien las fechas de vacaciones
  useEffect(() => {
    if (!isVacation || !vacationCalculation || !vacationCalculation.isValid) {
      return;
    }
    const neededYears = vacationCalculation.daysByYear.map((b) => b.periodYear);
    // Filtrar los que no tengamos aún
    const toFetch = neededYears.filter((y) => yearlyBalances[y] === undefined);
    if (toFetch.length > 0) {
      fetchBalancesForYears(toFetch);
    }
  }, [isVacation, vacationCalculation, yearlyBalances, fetchBalancesForYears]);

  // Reintento manual por año individual
  const handleRetryYear = useCallback((year: number) => {
    setYearlyBalances((prev) => {
      const copy = { ...prev };
      delete copy[year];
      return copy;
    });
    fetchBalancesForYears([year]);
  }, [fetchBalancesForYears]);

  // Reintento de todos los años con error
  const handleRetryFailedYears = useCallback((failedYears: number[]) => {
    if (failedYears.length === 0) return;
    setYearlyBalances((prev) => {
      const copy = { ...prev };
      failedYears.forEach((y) => delete copy[y]);
      return copy;
    });
    fetchBalancesForYears(failedYears);
  }, [fetchBalancesForYears]);

  // Evaluación integral de saldos para vacaciones
  const vacationBalanceEvaluation = useMemo(() => {
    if (!isVacation || !vacationCalculation || !vacationCalculation.isValid) {
      return {
        canSubmit: !isVacation,
        hasLoading: false,
        hasError: false,
        hasUnconfigured: false,
        hasInsufficient: false,
        failedYears: [] as number[],
        unconfiguredYears: [] as number[],
        insufficientYears: [] as { year: number; available: number; requested: number; missing: number }[]
      };
    }

    let hasLoading = isLoadingBalances;
    let hasError = false;
    let hasUnconfigured = false;
    let hasInsufficient = false;
    const failedYears: number[] = [];
    const unconfiguredYears: number[] = [];
    const insufficientYears: { year: number; available: number; requested: number; missing: number }[] = [];

    for (const b of vacationCalculation.daysByYear) {
      const bal = yearlyBalances[b.periodYear];
      if (bal === undefined) {
        hasLoading = true;
      } else if (bal === 'ERROR') {
        hasError = true;
        failedYears.push(b.periodYear);
      } else if (bal === 'NOT_FOUND') {
        hasUnconfigured = true;
        unconfiguredYears.push(b.periodYear);
      } else if (bal && typeof bal === 'object') {
        if (bal.availableDays < b.daysRequested) {
          hasInsufficient = true;
          insufficientYears.push({
            year: b.periodYear,
            available: bal.availableDays,
            requested: b.daysRequested,
            missing: b.daysRequested - bal.availableDays
          });
        }
      }
    }

    const canSubmit =
      !hasLoading &&
      !hasError &&
      !hasUnconfigured &&
      !hasInsufficient &&
      vacationCalculation.daysByYear.length > 0;

    return {
      canSubmit,
      hasLoading,
      hasError,
      hasUnconfigured,
      hasInsufficient,
      failedYears,
      unconfiguredYears,
      insufficientYears
    };
  }, [isVacation, vacationCalculation, yearlyBalances, isLoadingBalances]);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    setErrorMsg(null);

    let startIso: string;
    let endIso: string;

    if (isVacation) {
      if (!startDate || !endDate) {
        setErrorMsg('Debe especificar la fecha de inicio y de fin de las vacaciones.');
        return;
      }
      if (endDate < startDate) {
        setErrorMsg('La fecha de fin debe ser igual o posterior a la de inicio.');
        return;
      }
      if (!vacationCalculation || !vacationCalculation.isValid) {
        setErrorMsg('El rango de fechas de vacaciones no es válido.');
        return;
      }

      if (vacationBalanceEvaluation.hasLoading) {
        setErrorMsg('Espera a que finalice la verificación de saldos de todos los períodos.');
        return;
      }
      if (vacationBalanceEvaluation.hasError) {
        setErrorMsg(
          `No se pudo verificar el saldo del período (${vacationBalanceEvaluation.failedYears.join(', ')}). Reintenta la consulta.`
        );
        return;
      }
      if (vacationBalanceEvaluation.hasUnconfigured) {
        setErrorMsg(
          `La bolsa de vacaciones del período ${vacationBalanceEvaluation.unconfiguredYears.join(', ')} no está configurada.`
        );
        return;
      }
      if (vacationBalanceEvaluation.hasInsufficient) {
        const details = vacationBalanceEvaluation.insufficientYears
          .map((item) => `en ${item.year} solicitas ${item.requested} d pero dispones de ${item.available} d (faltan ${item.missing.toFixed(1)} d)`)
          .join('; ');
        setErrorMsg(`Saldo de vacaciones insuficiente: ${details}.`);
        return;
      }
      if (!vacationBalanceEvaluation.canSubmit) {
        setErrorMsg('Los saldos de todos los períodos del rango deben estar confirmados y ser suficientes para enviar la solicitud.');
        return;
      }

      try {
        // En la zona horaria organizacional:
        // startsAt = 00:00 del día inicial
        // endsAt = 00:00 del día siguiente al día final (intervalo cerrado en días)
        startIso = localDateTimeToUtcIso(startDate, '00:00', timeZone);
        const nextDayStr = addDays(endDate, 1);
        endIso = localDateTimeToUtcIso(nextDayStr, '00:00', timeZone);
      } catch (err) {
        setErrorMsg(err instanceof Error ? err.message : 'Error al convertir fechas a la zona horaria organizacional.');
        return;
      }
    } else {
      if (!startDate || !startTime || !endDate || !endTime) {
        setErrorMsg('Debe especificar fecha y hora de inicio y fin.');
        return;
      }
      try {
        startIso = localDateTimeToUtcIso(startDate, startTime, timeZone);
        endIso = localDateTimeToUtcIso(endDate, endTime, timeZone);
      } catch (err) {
        setErrorMsg(err instanceof Error ? err.message : 'Error al convertir fechas a la zona horaria organizacional.');
        return;
      }

      if (new Date(endIso) <= new Date(startIso)) {
        setErrorMsg('La fecha y hora de fin debe ser posterior a la de inicio.');
        return;
      }
    }

    if (new Date(startIso) <= new Date()) {
      setErrorMsg('El período de ausencia debe iniciar en el futuro.');
      return;
    }

    const payload = {
      startsAt: startIso,
      endsAt: endIso,
      reasonCode,
      explanation: explanation.trim() || undefined
    };

    const signature = JSON.stringify(payload);
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const created = await absenceApi.createMyAbsenceRequest(payload, key);
      pendingRef.current = null;
      onCreated(created);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setErrorMsg(err.detail || `Error (${err.code}): No se pudo registrar la solicitud.`);
      } else {
        setErrorMsg('Error de conexión al registrar la solicitud de ausencia.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return createPortal(
    <ModalBackdrop tone="violet"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog catalog-dialog--md"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="create-absence-title"
      >
        <div className="catalog-dialog__header">
          <div className="catalog-dialog__header-title">
            <span className="catalog-dialog__icon" aria-hidden="true">
              <IconCalendar size={20} />
            </span>
            <div style={{ flex: 1, minWidth: 0 }}>
              <h2 id="create-absence-title">Solicitar ausencia</h2>
              <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
                {isVacation
                  ? `Días completos de vacaciones en la zona horaria oficial (${timeZone}).`
                  : `Indica el motivo y las fechas para registrar tu permiso (${timeZone}).`}
              </p>
            </div>
          </div>
          <button
            type="button"
            className="catalog-dialog__close-btn modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="catalog-dialog__form">
          {errorMsg && (
            <div className="alert-banner alert-banner--error" role="alert">
              <IconAlertTriangle size={16} />
              <span>{errorMsg}</span>
            </div>
          )}

          <div className="form-group">
            <label htmlFor="absence-reason" className="form-label">
              Motivo de la ausencia <span className="form-required">*</span>
            </label>
            <select
              id="absence-reason"
              className="form-select"
              value={reasonCode}
              onChange={(e) => setReasonCode(e.target.value as AbsenceReasonCode)}
              disabled={isSubmitting}
              required
            >
              {Object.entries(ABSENCE_REASON_LABELS).map(([code, label]) => (
                <option key={code} value={code}>
                  {label}
                </option>
              ))}
            </select>
          </div>

          {/* Si es VACACIONES: selección de fechas de inicio y fin (días calendario completos) */}
          {isVacation ? (
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-3)' }}>
              <div className="form-group">
                <label htmlFor="vacation-start-date" className="form-label">
                  Fecha de inicio (primer día) <span className="form-required">*</span>
                </label>
                <DatePicker timeZone={timeZone}
                  id="vacation-start-date"
                  className="form-input"
                  value={startDate}
                  onSelectDate={(value) => setStartDate(value)}
                  disabled={isSubmitting}
                  required
                />
              </div>

              <div className="form-group">
                <label htmlFor="vacation-end-date" className="form-label">
                  Fecha de fin (último día inclusive) <span className="form-required">*</span>
                </label>
                <DatePicker timeZone={timeZone}
                  id="vacation-end-date"
                  className="form-input"
                  value={endDate}
                  onSelectDate={(value) => setEndDate(value)}
                  disabled={isSubmitting}
                  required
                />
              </div>
            </div>
          ) : (
            <>
              {/* Para otros motivos (médico, permiso personal, etc.): fecha y hora */}
              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-3)' }}>
                <div className="form-group">
                  <label htmlFor="absence-start-date" className="form-label">
                    Fecha de inicio <span className="form-required">*</span>
                  </label>
                  <DatePicker timeZone={timeZone}
                    id="absence-start-date"
                    className="form-input"
                    value={startDate}
                    onSelectDate={(value) => setStartDate(value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>

                <div className="form-group">
                  <label htmlFor="absence-start-time" className="form-label">
                    Hora de inicio <span className="form-required">*</span>
                  </label>
                  <input
                    id="absence-start-time"
                    type="time"
                    className="form-input"
                    value={startTime}
                    onChange={(e) => setStartTime(e.target.value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>
              </div>

              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-3)' }}>
                <div className="form-group">
                  <label htmlFor="absence-end-date" className="form-label">
                    Fecha de fin <span className="form-required">*</span>
                  </label>
                  <DatePicker timeZone={timeZone}
                    id="absence-end-date"
                    className="form-input"
                    value={endDate}
                    onSelectDate={(value) => setEndDate(value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>

                <div className="form-group">
                  <label htmlFor="absence-end-time" className="form-label">
                    Hora de fin <span className="form-required">*</span>
                  </label>
                  <input
                    id="absence-end-time"
                    type="time"
                    className="form-input"
                    value={endTime}
                    onChange={(e) => setEndTime(e.target.value)}
                    disabled={isSubmitting}
                    required
                  />
                </div>
              </div>
            </>
          )}

          {/* Banner de Cómputo y Verificación de Saldo en Vacaciones */}
          {isVacation && vacationCalculation && vacationCalculation.isValid && (
            <div
              style={{
                background: '#f8fafc',
                border: '1px solid #e2e8f0',
                borderRadius: 'var(--radius-md, 8px)',
                padding: 'var(--space-3, 12px)',
                marginBottom: 'var(--space-3, 12px)'
              }}
            >
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '8px' }}>
                <div style={{ fontWeight: 600, fontSize: '13px', color: '#1e293b' }}>
                  Días calendario solicitados: {formatVacationDays(vacationCalculation.totalDays)}
                </div>
                {isLoadingBalances && (
                  <span style={{ fontSize: '11px', color: '#64748b', display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                    <IconRefresh size={12} className="vacation-btn__spinner--active" />
                    Verificando saldos...
                  </span>
                )}
              </div>

              {/* Desglose por Año con distinción clara de estados */}
              <div style={{ display: 'flex', flexDirection: 'column', gap: '6px' }}>
                {vacationCalculation.daysByYear.map((b) => {
                  const bal = yearlyBalances[b.periodYear];
                  const isCross = vacationCalculation.daysByYear.length > 1;

                  let statusNode: React.ReactNode = null;

                  if (bal === undefined) {
                    statusNode = (
                      <span style={{ color: '#64748b', fontSize: '11px', display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                        <IconRefresh size={12} className="vacation-btn__spinner--active" />
                        Consultando saldo...
                      </span>
                    );
                  } else if (bal === 'NOT_FOUND') {
                    statusNode = (
                      <span style={{ color: '#b91c1c', fontSize: '11px', fontWeight: 600 }}>
                        ⚠️ Bolsa {b.periodYear} sin configurar (requiere asignación administrativa)
                      </span>
                    );
                  } else if (bal === 'ERROR') {
                    statusNode = (
                      <span style={{ color: '#b45309', fontSize: '11px', display: 'inline-flex', alignItems: 'center', gap: '6px' }}>
                        <span>⚠️ Error al consultar el saldo de {b.periodYear}</span>
                        <button
                          type="button"
                          onClick={() => handleRetryYear(b.periodYear)}
                          disabled={isLoadingBalances}
                          className="btn btn--secondary"
                          style={{ padding: '2px 6px', fontSize: '10.5px', height: 'auto', lineHeight: 1.2 }}
                          title="Reintentar consulta de este año"
                        >
                          Reintentar
                        </button>
                      </span>
                    );
                  } else if (bal != null && typeof bal === 'object') {
                    const isDeficit = bal.availableDays < b.daysRequested;
                    if (isDeficit) {
                      statusNode = (
                        <span style={{ color: '#b91c1c', fontSize: '11px', fontWeight: 600 }}>
                          ⚠️ Saldo insuficiente en {b.periodYear}: disponibles {bal.availableDays} d, solicitados {b.daysRequested} d (faltan {(b.daysRequested - bal.availableDays).toFixed(1)} d)
                        </span>
                      );
                    } else {
                      statusNode = (
                        <span style={{ color: '#15803d', fontSize: '11px', fontWeight: 500 }}>
                          ✓ Saldo suficiente en {b.periodYear} ({bal.availableDays} disp. · quedarán {(bal.availableDays - b.daysRequested).toFixed(1)} d)
                        </span>
                      );
                    }
                  }

                  return (
                    <div
                      key={b.periodYear}
                      style={{
                        display: 'flex',
                        justifyContent: 'space-between',
                        alignItems: 'center',
                        flexWrap: 'wrap',
                        gap: '6px',
                        padding: '6px 10px',
                        background: '#ffffff',
                        border: '1px solid #e2e8f0',
                        borderRadius: '6px'
                      }}
                    >
                      <span style={{ fontSize: '12px', color: '#334155' }}>
                        {isCross ? `Período ${b.periodYear}: ` : `Año ${b.periodYear}: `}
                        <strong>{formatVacationDays(b.daysRequested)}</strong>
                      </span>
                      {statusNode}
                    </div>
                  );
                })}
              </div>

              {/* Botón para reintentar todas las consultas fallidas */}
              {vacationBalanceEvaluation.hasError && (
                <div style={{ marginTop: '8px', display: 'flex', justifyContent: 'flex-end' }}>
                  <button
                    type="button"
                    onClick={() => handleRetryFailedYears(vacationBalanceEvaluation.failedYears)}
                    disabled={isLoadingBalances}
                    className="btn btn--secondary"
                    style={{ fontSize: '11px', padding: '3px 8px', display: 'inline-flex', alignItems: 'center', gap: '4px' }}
                  >
                    <IconRefresh size={12} className={isLoadingBalances ? 'vacation-btn__spinner--active' : ''} />
                    Reintentar consultas con error
                  </button>
                </div>
              )}

              <div style={{ marginTop: '8px', fontSize: '10.5px', color: '#64748b', fontStyle: 'italic' }}>
                Nota: El cálculo se realiza en días completos en {timeZone}. El servidor conserva la validación definitiva al registrar la solicitud.
              </div>
            </div>
          )}

          <div className="form-group">
            <label htmlFor="absence-explanation" className="form-label">
              Explicación u observaciones (opcional)
            </label>
            <textarea
              id="absence-explanation"
              className="form-textarea"
              rows={3}
              maxLength={500}
              placeholder="Indica cualquier detalle relevante sobre tu solicitud..."
              value={explanation}
              onChange={(e) => setExplanation(e.target.value)}
              disabled={isSubmitting}
            />
            <span className="form-hint" style={{ fontSize: '11px', color: 'var(--muted)' }}>
              Máximo 500 caracteres ({500 - explanation.length} restantes)
            </span>
          </div>

          <div className="catalog-dialog__footer">
            <button
              type="button"
              className="btn btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="btn btn--primary"
              disabled={
                isSubmitting ||
                (isVacation ? !vacationBalanceEvaluation.canSubmit : false)
              }
              title={
                isVacation && !vacationBalanceEvaluation.canSubmit
                  ? vacationBalanceEvaluation.hasLoading
                    ? 'Verificando saldos...'
                    : vacationBalanceEvaluation.hasError
                    ? 'Error al consultar saldos de vacaciones. Reintenta la consulta.'
                    : vacationBalanceEvaluation.hasUnconfigured
                    ? 'Una o más bolsas de vacaciones no están configuradas.'
                    : vacationBalanceEvaluation.hasInsufficient
                    ? 'Saldo insuficiente para cubrir los días solicitados.'
                    : 'Los saldos de todos los períodos deben confirmarse y ser suficientes.'
                  : undefined
              }
            >
              {isSubmitting ? 'Enviando...' : 'Enviar solicitud'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
