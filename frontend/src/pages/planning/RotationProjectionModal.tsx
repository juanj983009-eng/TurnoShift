/**
 * TurnoShift — Rotation Projection Preview & Apply Modal (Bloque 6 - Entrega 6.4)
 * Previsualización determinista con PRESERVE_EXISTING y aplicación bajo candado e idempotencia.
 */

import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, type KeyboardEvent } from 'react';
import { rotationApi } from '../../api/rotationApi';
import type { PreviewRotationProjectionResponse } from '../../types/rotation';
import type { ScheduleDraftDetailResponse, ValidationBlockingErrorResponse } from '../../types/schedule';
import type { EmployeeResponse } from '../../types/employee';
import type { PositionResponse } from '../../types/position';
import { ApiProblemError } from '../../types/api';
import {
  formatDateReadable,
  formatTimeRange,
  formatDurationMinutes
} from '../../utils/dateUtils';
import {
  IconClose,
  IconRefresh,
  IconAlertTriangle,
  IconCheck,
  IconShieldAlert
} from '../../components/common/Icons';
import './RotationProjectionModal.css';

interface RotationProjectionModalProps {
  readonly isOpen: boolean;
  readonly draftId: string;
  readonly siteId: string;
  readonly weekStart: string;
  readonly timeZone: string;
  readonly employees: readonly EmployeeResponse[];
  readonly positions: readonly PositionResponse[];
  readonly onClose: () => void;
  readonly onApplied: (detail: ScheduleDraftDetailResponse) => void;
}

type ViewTab = 'proposed' | 'preserved';

export function formatShiftOriginLabel(origin: string): { label: string; className: string } {
  switch (origin) {
    case 'MANUAL':
      return { label: 'Manual', className: 'rotation-proj-origin--manual' };
    case 'ROTATION':
      return { label: 'Rotación', className: 'rotation-proj-origin--rotation' };
    case 'ASSISTED':
      return { label: 'Asistido', className: 'rotation-proj-origin--assisted' };
    default:
      return { label: origin, className: 'rotation-proj-origin--manual' };
  }
}

export interface FormattedBlockingConflict {
  readonly title: string;
  readonly employeeLabel: string | null;
  readonly summary: string;
  readonly scheduleDetails: string[];
  readonly resolutionHint: string;
}

function formatLocalTimeOnly(iso: string, timeZone: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat('es-PE', {
    timeZone,
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  }).format(date);
}

function formatMinutesLabel(minutes: number): string {
  const hrs = Math.floor(minutes / 60);
  const mins = minutes % 60;
  if (hrs === 0) return `${mins} min`;
  if (mins === 0) return `${hrs} h (${minutes} min)`;
  return `${hrs} h ${mins} min (${minutes} min)`;
}

export function formatBlockingErrorForDisplay(
  err: ValidationBlockingErrorResponse,
  employeeName: string | null,
  timeZone: string
): FormattedBlockingConflict {
  const details = err.details ?? {};

  switch (err.code) {
    case 'SHIFT_OVERLAP': {
      const startIso = typeof details.conflictStartsAt === 'string' ? details.conflictStartsAt : null;
      const endIso = typeof details.conflictEndsAt === 'string' ? details.conflictEndsAt : null;
      const scheduleDetails: string[] = [];
      if (startIso && endIso) {
        scheduleDetails.push(
          `Cruce detectado el ${formatDateReadable(startIso, timeZone)} · ${formatTimeRange(startIso, endIso, timeZone)}.`
        );
      }
      return {
        title: 'Solapamiento de turnos',
        employeeLabel: employeeName,
        summary: err.message || 'El colaborador tiene dos turnos que se superponen en el mismo horario.',
        scheduleDetails,
        resolutionHint:
          'Edita o elimina uno de los turnos superpuestos en el borrador para que no coincidan en ese intervalo.'
      };
    }

    case 'MINIMUM_REST_VIOLATION': {
      const prevEndIso = typeof details.precedingShiftEnd === 'string' ? details.precedingShiftEnd : null;
      const nextStartIso = typeof details.followingShiftStart === 'string' ? details.followingShiftStart : null;
      const restMinutes = typeof details.restMinutes === 'number' ? details.restMinutes : null;
      const requiredMinutes = typeof details.requiredRestMinutes === 'number' ? details.requiredRestMinutes : null;
      const siteName = typeof details.conflictingSiteName === 'string' ? details.conflictingSiteName : null;

      const scheduleDetails: string[] = [];
      if (prevEndIso) {
        scheduleDetails.push(
          `Turno anterior finaliza: ${formatDateReadable(prevEndIso, timeZone)} a las ${formatLocalTimeOnly(prevEndIso, timeZone)}${siteName ? ` (${siteName})` : ''}.`
        );
      }
      if (nextStartIso) {
        scheduleDetails.push(
          `Turno siguiente inicia: ${formatDateReadable(nextStartIso, timeZone)} a las ${formatLocalTimeOnly(nextStartIso, timeZone)}.`
        );
      }
      if (restMinutes !== null && requiredMinutes !== null) {
        scheduleDetails.push(
          `Descanso disponible: ${formatMinutesLabel(restMinutes)} · Mínimo requerido: ${formatMinutesLabel(requiredMinutes)}.`
        );
      }

      let resolutionHint =
        'Ajusta el horario de inicio del turno siguiente o reasígnalo a otro colaborador para cumplir el descanso mínimo obligatorio.';
      if (prevEndIso && requiredMinutes !== null) {
        const earliestMs = Date.parse(prevEndIso) + requiredMinutes * 60_000;
        if (Number.isFinite(earliestMs)) {
          const earliestIso = new Date(earliestMs).toISOString();
          resolutionHint = `Ajusta el turno siguiente para que inicie el ${formatDateReadable(earliestIso, timeZone)} desde las ${formatLocalTimeOnly(earliestIso, timeZone)} o más tarde, o reasigna ese turno.`;
        }
      }

      return {
        title: 'Descanso mínimo entre turnos insuficiente',
        employeeLabel: employeeName,
        summary: err.message || 'El tiempo de descanso entre dos turnos consecutivos no alcanza el mínimo requerido.',
        scheduleDetails,
        resolutionHint
      };
    }

    case 'CERTIFICATION_MISSING':
    case 'CERTIFICATION_EXPIRED':
    case 'CERTIFICATION_NOT_YET_VALID':
      return {
        title:
          err.code === 'CERTIFICATION_MISSING'
            ? 'Certificación obligatoria faltante'
            : err.code === 'CERTIFICATION_EXPIRED'
              ? 'Certificación obligatoria vencida'
              : 'Certificación aún no vigente',
        employeeLabel: employeeName,
        summary: err.message,
        scheduleDetails: [],
        resolutionHint:
          'Registra o actualiza la acreditación vigente del colaborador en Equipo, o asigna el turno a un colaborador habilitado.'
      };

    case 'PAST_SHIFT_MODIFICATION':
      return {
        title: 'Turno en fecha u hora pasada',
        employeeLabel: employeeName,
        summary: err.message,
        scheduleDetails: [],
        resolutionHint: 'Elimina o reprograma los turnos cuya hora de inicio ya transcurrió.'
      };

    case 'EMPLOYEE_UNAVAILABLE':
    case 'VACATION_APPROVED':
      return {
        title: err.code === 'VACATION_APPROVED' ? 'Vacaciones aprobadas' : 'Colaborador no disponible',
        employeeLabel: employeeName,
        summary: err.message,
        scheduleDetails: [],
        resolutionHint: 'Reasigna el turno a otro colaborador disponible en esa fecha y horario.'
      };

    case 'CROSS_SITE_SCHEDULE_CONFLICT':
      return {
        title: 'Conflicto con horario en otra sede',
        employeeLabel: employeeName,
        summary: err.message,
        scheduleDetails: [],
        resolutionHint: 'Ajusta el horario en este borrador o reasigna el turno a otro colaborador.'
      };

    default:
      return {
        title: 'Conflicto de validación operativa',
        employeeLabel: employeeName,
        summary: err.message,
        scheduleDetails: [],
        resolutionHint: 'Revisa el borrador y ajusta los turnos involucrados antes de aplicar la proyección.'
      };
  }
}

export function canApplyRotationProjection(
  previewData: Pick<PreviewRotationProjectionResponse, 'canApply' | 'proposedShifts'> | null,
  isLoading: boolean,
  isApplying: boolean,
  isConflict409: boolean
): boolean {
  if (!previewData || isLoading || isApplying || isConflict409) {
    return false;
  }
  return previewData.canApply && previewData.proposedShifts.length > 0;
}

export function RotationProjectionModal({
  isOpen,
  draftId,
  siteId,
  weekStart,
  timeZone,
  employees,
  positions,
  onClose,
  onApplied
}: RotationProjectionModalProps) {
  if (!isOpen) return null;

  const [activeTab, setActiveTab] = useState<ViewTab>('proposed');
  const [previewData, setPreviewData] = useState<PreviewRotationProjectionResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [isConflict409, setIsConflict409] = useState<boolean>(false);
  const [isApplying, setIsApplying] = useState<boolean>(false);

  // Cargar Previsualización
  const loadPreview = async () => {
    setIsLoading(true);
    setGeneralError(null);
    setIsConflict409(false);
    try {
      const data = await rotationApi.previewRotationProjection({ draftId });
      setPreviewData(data);
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No se pudo generar la previsualización de la proyección rotativa.');
      }
    } finally {
      setIsLoading(false);
    }
  };

  useEffect(() => {
    loadPreview();
  }, [draftId]);

  // Mapas auxiliares para nombres
  const empMap = new Map<string, EmployeeResponse>();
  employees.forEach((e) => empMap.set(e.id, e));

  const posMap = new Map<string, PositionResponse>();
  positions.forEach((p) => posMap.set(p.id, p));

  const getEmployeeName = (empId: string): string => {
    return empMap.get(empId)?.displayName || `Colaborador (${empId.slice(0, 8)})`;
  };

  const getPositionName = (posId: string): string => {
    return posMap.get(posId)?.name || 'Puesto estándar';
  };

  const applyAllowed = canApplyRotationProjection(previewData, isLoading, isApplying, isConflict409);

  // Aplicar Proyección
  const handleApply = async () => {
    if (!applyAllowed || !previewData) return;

    setIsApplying(true);
    setGeneralError(null);
    setIsConflict409(false);

    try {
      const updatedDraft = await rotationApi.applyRotationProjection({
        draftId,
        siteId,
        weekStart,
        expectedDraftLockVersion: previewData.draftLockVersion,
        previewFingerprintHex: previewData.previewFingerprintHex
      });

      onApplied(updatedDraft);
      onClose();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409) {
          setIsConflict409(true);
          setGeneralError(
            err.detail ||
              'El borrador o las condiciones operativas cambiaron en el servidor (409 Conflict). Por favor vuelve a previsualizar la proyección para obtener los datos actualizados.'
          );
        } else {
          setGeneralError(err.detail || err.title);
        }
      } else {
        setGeneralError('Ocurrió un error inesperado al aplicar la proyección.');
      }
    } finally {
      setIsApplying(false);
    }
  };

  const handleTabKeyDown = (e: KeyboardEvent<HTMLButtonElement>, current: ViewTab) => {
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      e.preventDefault();
      setActiveTab(current === 'proposed' ? 'preserved' : 'proposed');
    }
  };

  const applyDisabledReason = !previewData
    ? 'Esperando previsualización'
    : isConflict409
      ? 'La previsualización quedó desactualizada. Actualízala antes de aplicar.'
      : !previewData.canApply
        ? 'No se puede aplicar debido a errores bloqueantes de validación'
        : previewData.proposedShifts.length === 0
          ? 'No hay nuevos turnos proyectados para aplicar'
          : 'Aplicar la proyección sobre el borrador actual';

  return (
    <ModalBackdrop
      tone="violet"
      className="planning-modal-backdrop"
      onClose={!isApplying ? onClose : undefined}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isApplying) onClose();
      }}
    >
      <div
        className="planning-modal planning-modal--wide rotation-proj-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="rot-proj-title"
      >
        {/* Cabecera */}
        <div className="planning-modal__header rotation-proj-modal__header">
          <div className="modal-header__heading">
            <ModalHeaderIcon>
              <IconRefresh size={18} />
            </ModalHeaderIcon>
            <div>
              <h2 id="rot-proj-title" className="planning-modal__title">
                Proyección de Ciclos Rotativos
              </h2>
              <p className="rotation-proj-modal__subtitle">
                Se conservarán los turnos existentes (los turnos manuales y asignaciones previas del borrador no se sobrescriben).
              </p>
            </div>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn rotation-proj-modal__close"
            onClick={onClose}
            aria-label="Cerrar modal"
            disabled={isApplying}
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Cuerpo */}
        <div className="planning-modal__body rotation-proj-modal__body">
          {/* Mensaje de conflicto 409 o Error */}
          {generalError && (
            <div
              className={`planning-alert planning-alert--${isConflict409 ? 'warning' : 'error'}`}
              role="alert"
            >
              <div className="planning-alert__icon">
                <IconAlertTriangle size={20} />
              </div>
              <div className="planning-alert__content">
                <div className="planning-alert__title">
                  {isConflict409 ? 'Previsualización desactualizada (409 Conflict)' : 'Error de validación'}
                </div>
                <div>{generalError}</div>
                {isConflict409 && (
                  <button
                    type="button"
                    className="planning-btn planning-btn--secondary"
                    style={{ marginTop: '8px', fontSize: '12px', padding: '4px 10px' }}
                    onClick={loadPreview}
                    disabled={isLoading}
                  >
                    <IconRefresh size={14} />
                    Volver a previsualizar ahora
                  </button>
                )}
              </div>
            </div>
          )}

          {isLoading ? (
            <div className="rotation-proj-modal__loading" aria-busy="true">
              <span className="app-loading-spinner" aria-hidden="true" />
              <div>Calculando proyección determinista de ciclos rotativos...</div>
            </div>
          ) : previewData ? (
            <>
              {/* Tarjeta de resumen */}
              <div className="rotation-proj-modal__summary">
                <div className="rotation-proj-stat rotation-proj-stat--violet">
                  <div className="rotation-proj-stat__label">Turnos proyectados</div>
                  <div className="rotation-proj-stat__value">{previewData.projectedCount}</div>
                  <div className="rotation-proj-stat__hint">Nuevos turnos del ciclo</div>
                </div>

                <div className="rotation-proj-stat rotation-proj-stat--green">
                  <div className="rotation-proj-stat__label">Turnos preservados</div>
                  <div className="rotation-proj-stat__value">{previewData.preservedCount}</div>
                  <div className="rotation-proj-stat__hint">Se mantienen sin cambios</div>
                </div>

                <div className="rotation-proj-stat">
                  <div className="rotation-proj-stat__label">Versión del borrador</div>
                  <div className="rotation-proj-stat__value">v{previewData.draftLockVersion}</div>
                  <div className="rotation-proj-stat__hint">Control de concurrencia</div>
                </div>
              </div>

              {/* Alertas Bloqueantes de la API */}
              {previewData.blockingErrors.length > 0 && (
                <div className="rotation-proj-alert rotation-proj-alert--error" role="alert">
                  <div className="rotation-proj-alert__title">
                    <IconShieldAlert size={18} />
                    <span>Conflictos bloqueantes en el borrador ({previewData.blockingErrors.length})</span>
                  </div>
                  <p style={{ margin: '0 0 8px 0' }}>
                    La proyección no se puede aplicar hasta resolver los siguientes conflictos en la semana seleccionada:
                  </p>
                  <ul className="rotation-proj-conflict-list">
                    {previewData.blockingErrors.map((err, idx) => {
                      const empName = err.employeeId ? getEmployeeName(err.employeeId) : null;
                      const formatted = formatBlockingErrorForDisplay(err, empName, timeZone);
                      return (
                        <li key={idx} className="rotation-proj-conflict-card" title={`Código diagnóstico: ${err.code}`}>
                          <div className="rotation-proj-conflict-card__head">
                            <strong>{formatted.title}</strong>
                            {formatted.employeeLabel && (
                              <span className="rotation-proj-conflict-card__emp">{formatted.employeeLabel}</span>
                            )}
                          </div>
                          {formatted.scheduleDetails.length > 0 ? (
                            <ul className="rotation-proj-conflict-card__details">
                              {formatted.scheduleDetails.map((line, dIdx) => (
                                <li key={dIdx}>{line}</li>
                              ))}
                            </ul>
                          ) : (
                            <p className="rotation-proj-conflict-card__summary">{formatted.summary}</p>
                          )}
                          <p className="rotation-proj-conflict-card__hint">
                            <strong>Cómo resolver:</strong> {formatted.resolutionHint}
                          </p>
                        </li>
                      );
                    })}
                  </ul>
                </div>
              )}

              {/* Advertencias de la API */}
              {previewData.warnings.length > 0 && (
                <div className="rotation-proj-alert rotation-proj-alert--warning" role="status">
                  <div className="rotation-proj-alert__title">
                    <IconAlertTriangle size={18} />
                    <span>Advertencias de planificación ({previewData.warnings.length})</span>
                  </div>
                  <ul className="rotation-proj-alert__list">
                    {previewData.warnings.map((warn, idx) => (
                      <li key={idx}>
                        {warn.employeeName}: {warn.code} ({warn.plannedMinutes} min planificados de {warn.thresholdMinutes} min).
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Pestañas de Turnos */}
              <div className="rotation-proj-tabs" role="tablist" aria-label="Turnos de la proyección">
                <button
                  id="rot-tab-proposed"
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'proposed'}
                  aria-controls="rot-panel-proposed"
                  className={`rotation-proj-tab ${activeTab === 'proposed' ? 'rotation-proj-tab--active' : ''}`}
                  onClick={() => setActiveTab('proposed')}
                  onKeyDown={(e) => handleTabKeyDown(e, 'proposed')}
                >
                  Turnos Proyectados ({previewData.proposedShifts.length})
                </button>
                <button
                  id="rot-tab-preserved"
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'preserved'}
                  aria-controls="rot-panel-preserved"
                  className={`rotation-proj-tab ${activeTab === 'preserved' ? 'rotation-proj-tab--active' : ''}`}
                  onClick={() => setActiveTab('preserved')}
                  onKeyDown={(e) => handleTabKeyDown(e, 'preserved')}
                >
                  Turnos Preservados ({previewData.preservedShifts.length})
                </button>
              </div>

              {/* Lista según pestaña */}
              {activeTab === 'proposed' ? (
                <div id="rot-panel-proposed" role="tabpanel" aria-labelledby="rot-tab-proposed">
                  {previewData.proposedShifts.length === 0 ? (
                    <div className="rotation-proj-empty" role="status">
                      No hay nuevos turnos proyectados para esta semana (todos los días del ciclo están cubiertos, en descanso o ya tienen turnos asignados).
                    </div>
                  ) : (
                    <div className="rotation-proj-table-wrap">
                      <table className="rotation-proj-table">
                        <thead>
                          <tr>
                            <th>Colaborador</th>
                            <th>Puesto</th>
                            <th>Fecha y horario</th>
                            <th>Duración</th>
                            <th>Pausas planificadas</th>
                          </tr>
                        </thead>
                        <tbody>
                          {previewData.proposedShifts.map((s, idx) => (
                            <tr key={idx}>
                              <td>
                                <strong>{getEmployeeName(s.employeeId)}</strong>
                              </td>
                              <td>{getPositionName(s.positionId)}</td>
                              <td>
                                <div>{formatDateReadable(s.startsAt, timeZone)}</div>
                                <div className="rotation-proj-time">
                                  {formatTimeRange(s.startsAt, s.endsAt, timeZone)}
                                </div>
                              </td>
                              <td>{formatDurationMinutes(s.durationMinutes)}</td>
                              <td>
                                {s.plannedBreaks.length === 0 ? (
                                  <span style={{ color: 'var(--muted)' }}>Sin pausas</span>
                                ) : (
                                  <div className="rotation-proj-breaks">
                                    {s.plannedBreaks.map((b, bIdx) => (
                                      <span key={bIdx}>
                                        {b.breakType}: {formatTimeRange(b.breakStart, b.breakEnd, timeZone)}
                                      </span>
                                    ))}
                                  </div>
                                )}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>
              ) : (
                <div id="rot-panel-preserved" role="tabpanel" aria-labelledby="rot-tab-preserved">
                  {previewData.preservedShifts.length === 0 ? (
                    <div className="rotation-proj-empty" role="status">
                      No hay turnos preexistentes en este borrador.
                    </div>
                  ) : (
                    <div className="rotation-proj-table-wrap">
                      <table className="rotation-proj-table">
                        <thead>
                          <tr>
                            <th>Colaborador</th>
                            <th>Puesto</th>
                            <th>Fecha y horario</th>
                            <th>Origen</th>
                            <th>Pausas</th>
                          </tr>
                        </thead>
                        <tbody>
                          {previewData.preservedShifts.map((s, idx) => {
                            const originInfo = formatShiftOriginLabel(s.origin);
                            return (
                              <tr key={idx}>
                                <td>
                                  <strong>{getEmployeeName(s.employeeId)}</strong>
                                </td>
                                <td>{getPositionName(s.positionId)}</td>
                                <td>
                                  <div>{formatDateReadable(s.startsAt, timeZone)}</div>
                                  <div className="rotation-proj-time">
                                    {formatTimeRange(s.startsAt, s.endsAt, timeZone)}
                                  </div>
                                </td>
                                <td>
                                  <span className={`rotation-proj-origin ${originInfo.className}`}>
                                    {originInfo.label}
                                  </span>
                                </td>
                                <td>
                                  {s.plannedBreaks.length === 0 ? (
                                    <span style={{ color: 'var(--muted)' }}>Sin pausas</span>
                                  ) : (
                                    <span>
                                      {s.plannedBreaks.length} {s.plannedBreaks.length === 1 ? 'pausa' : 'pausas'}
                                    </span>
                                  )}
                                </td>
                              </tr>
                            );
                          })}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>
              )}
            </>
          ) : null}
        </div>

        {/* Pie */}
        <div className="planning-modal__footer rotation-proj-modal__footer">
          <div className="rotation-proj-modal__footer-left">
            {previewData && (
              <button
                type="button"
                className="planning-btn planning-btn--secondary"
                onClick={loadPreview}
                disabled={isLoading || isApplying}
                title="Volver a previsualizar la proyección"
              >
                <IconRefresh size={14} className={isLoading ? 'planning-btn__spinner--active' : ''} />
                Actualizar previsualización
              </button>
            )}
            {previewData && (
              <span
                className="rotation-proj-modal__fingerprint"
                title={`Huella SHA-256: ${previewData.previewFingerprintHex}`}
              >
                Huella: <code>{previewData.previewFingerprintHex.slice(0, 10)}...</code>
              </span>
            )}
          </div>

          <div className="rotation-proj-modal__footer-actions">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isApplying}
            >
              Cancelar
            </button>
            <button
              type="button"
              className="planning-btn planning-btn--primary"
              onClick={handleApply}
              disabled={!applyAllowed}
              title={applyDisabledReason}
            >
              {isApplying ? (
                <>
                  <span className="app-loading-spinner" aria-hidden="true" />
                  <span>Aplicando...</span>
                </>
              ) : (
                <>
                  <IconCheck size={16} />
                  <span>Aplicar Proyección</span>
                </>
              )}
            </button>
          </div>
        </div>
      </div>
    </ModalBackdrop>
  );
}
