/**
 * TurnoShift — Assisted Assignment Preview & Apply Modal (Bloque 7 - Entrega 7.4)
 * Previsualización determinista de cobertura y aplicación con política PRESERVE_EXISTING,
 * candado operativo de planificación e idempotencia estricta.
 */

import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef, type KeyboardEvent } from 'react';
import { assistedApi } from '../../api/assistedApi';
import type {
  PreviewAssistedAssignmentResponse,
  DiscardReason,
  SegmentCoverageStatus
} from '../../types/assisted';
import type { ScheduleDraftDetailResponse } from '../../types/schedule';
import type { EmployeeResponse } from '../../types/employee';
import type { PositionResponse } from '../../types/position';
import { ApiProblemError } from '../../types/api';
import { generateIdempotencyKey } from '../../utils/idempotency';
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
  IconSparkles
} from '../../components/common/Icons';
import './AssistedAssignmentModal.css';

interface AssistedAssignmentModalProps {
  readonly isOpen: boolean;
  readonly draftId: string;
  readonly siteId: string;
  readonly weekStart: string;
  readonly timeZone: string;
  readonly employees: readonly EmployeeResponse[];
  readonly positions: readonly PositionResponse[];
  readonly onClose: () => void;
  readonly onApplied: (detail: ScheduleDraftDetailResponse) => void;
  readonly onReloadDraft?: () => void;
}

type ModalTab = 'segments' | 'proposed';

export type AssistedCoverageState =
  | 'no_requirements'
  | 'already_covered'
  | 'deficit_with_proposals'
  | 'deficit_no_proposals';

export function getAssistedCoverageState(
  previewData: Pick<PreviewAssistedAssignmentResponse, 'newlyAssignedCount' | 'report'>
): AssistedCoverageState {
  const { totalRequirements, totalRequiredSlots, remainingDeficitSlots } = previewData.report.summary;
  if (totalRequirements <= 0 || totalRequiredSlots <= 0) {
    return 'no_requirements';
  }
  if (previewData.newlyAssignedCount > 0) {
    return 'deficit_with_proposals';
  }
  if (remainingDeficitSlots === 0) {
    return 'already_covered';
  }
  return 'deficit_no_proposals';
}

export function formatDiscardReason(reason: DiscardReason): string {
  switch (reason) {
    case 'EMPLOYEE_INACTIVE':
      return 'Colaborador inactivo en la organización';
    case 'EMPLOYEE_SITE_UNAUTHORIZED':
      return 'Sede no autorizada para el colaborador';
    case 'POSITION_MISMATCH':
      return 'Puesto no coincide con su puesto principal (RN-010)';
    case 'CERTIFICATION_MISSING':
      return 'Certificación obligatoria ausente para el puesto';
    case 'CERTIFICATION_EXPIRED':
      return 'Certificación obligatoria vencida';
    case 'CERTIFICATION_NOT_YET_VALID':
      return 'Certificación aún no vigente al inicio del turno';
    case 'EMPLOYEE_UNAVAILABLE':
      return 'Indisponibilidad activa o permiso en el intervalo (RN-019)';
    case 'VACATION_APPROVED':
      return 'Vacaciones aprobadas en la fecha del turno';
    case 'SHIFT_OVERLAP':
      return 'Solapamiento con otro turno en el borrador (RN-017)';
    case 'MINIMUM_REST_VIOLATION':
      return 'Descanso entre turnos inferior al mínimo obligatorio (RN-018)';
    case 'CROSS_SITE_SCHEDULE_CONFLICT':
      return 'Compromiso oficial o descanso en otra sede (confidencial)';
    default:
      return reason;
  }
}

export function formatSegmentStatus(status: SegmentCoverageStatus): { label: string; color: string; bg: string } {
  switch (status) {
    case 'TOTALMENTE_CUBIERTO':
      return { label: 'Cubierto', color: '#15803d', bg: '#f0fdf4' };
    case 'PARCIALMENTE_CUBIERTO':
      return { label: 'Déficit parcial', color: '#b45309', bg: '#fefce8' };
    case 'DEFICIT_TOTAL':
      return { label: 'Déficit total', color: '#b91c1c', bg: '#fef2f2' };
  }
}

export function AssistedAssignmentModal({
  isOpen,
  draftId,
  siteId,
  weekStart,
  timeZone,
  employees,
  positions,
  onClose,
  onApplied,
  onReloadDraft
}: AssistedAssignmentModalProps) {
  if (!isOpen) return null;

  const [activeTab, setActiveTab] = useState<ModalTab>('segments');
  const [previewData, setPreviewData] = useState<PreviewAssistedAssignmentResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [isConflict409, setIsConflict409] = useState<boolean>(false);
  const [isApplying, setIsApplying] = useState<boolean>(false);

  // Clave de idempotencia única por propuesta activa. Se conserva ante reintentos de red.
  const [activeIdempotencyKey, setActiveIdempotencyKey] = useState<string>(() => generateIdempotencyKey());

  // Seguimiento de acordeones de motivos de descarte expandidos por requirementId
  const [expandedDiscards, setExpandedDiscards] = useState<Set<string>>(new Set());

  // Referencia para evitar respuestas tardías de contextos anteriores
  const activeContextRef = useRef<{ draftId: string; siteId: string; weekStart: string }>({
    draftId,
    siteId,
    weekStart
  });

  useEffect(() => {
    activeContextRef.current = { draftId, siteId, weekStart };
  }, [draftId, siteId, weekStart]);

  // Carga determinista de previsualización
  const loadPreview = async () => {
    setIsLoading(true);
    setGeneralError(null);
    setIsConflict409(false);

    // Al generar o recargar una propuesta nueva, se genera una clave nueva de idempotencia
    const newKey = generateIdempotencyKey();
    setActiveIdempotencyKey(newKey);

    try {
      const data = await assistedApi.previewAssistedAssignment({ draftId });

      // Verificar que el contexto siga vigente al responder la API
      if (
        activeContextRef.current.draftId !== draftId ||
        activeContextRef.current.siteId !== siteId ||
        activeContextRef.current.weekStart !== weekStart
      ) {
        return;
      }

      setPreviewData(data);
    } catch (err: unknown) {
      if (
        activeContextRef.current.draftId !== draftId ||
        activeContextRef.current.siteId !== siteId ||
        activeContextRef.current.weekStart !== weekStart
      ) {
        return;
      }

      if (err instanceof ApiProblemError) {
        setGeneralError(err.detail || err.title);
      } else {
        setGeneralError('No se pudo generar la previsualización de la asignación asistida.');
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

  const toggleDiscardAccordion = (requirementId: string) => {
    setExpandedDiscards((prev) => {
      const next = new Set(prev);
      if (next.has(requirementId)) {
        next.delete(requirementId);
      } else {
        next.add(requirementId);
      }
      return next;
    });
  };

  // Aplicación con idempotencia y manejo de conflictos 409
  const handleApply = async () => {
    if (!previewData || !previewData.canApply || previewData.newlyAssignedCount === 0 || isApplying) {
      return;
    }

    setIsApplying(true);
    setGeneralError(null);
    setIsConflict409(false);

    try {
      const updatedDraft = await assistedApi.applyAssistedAssignment(
        {
          draftId,
          siteId,
          weekStart,
          expectedDraftLockVersion: previewData.draftLockVersion,
          previewFingerprintHex: previewData.previewFingerprintHex
        },
        activeIdempotencyKey
      );

      onApplied(updatedDraft);
      onClose();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409) {
          setIsConflict409(true);
          if (err.code === 'DRAFT_OUTDATED') {
            setGeneralError(
              'El borrador fue modificado por otro proceso en el servidor (versión desactualizada). Es necesario recargar el borrador y volver a previsualizar.'
            );
          } else if (err.code === 'PROPOSAL_FINGERPRINT_MISMATCH') {
            setGeneralError(
              'Las condiciones operativas (disponibilidades, turnos o certificaciones) cambiaron respecto a la previsualización vigente. Vuelve a previsualizar para recalcular la propuesta.'
            );
          } else if (err.code === 'DRAFT_NOT_EDITABLE') {
            setGeneralError('El borrador ya no se encuentra en estado editable (puede haber sido publicado o descartado).');
          } else if (err.code === 'ASSISTED_ASSIGNMENT_BLOCKED') {
            setGeneralError('La propuesta presenta errores bloqueantes de validación y no puede ser aplicada.');
          } else {
            setGeneralError(err.detail || 'Conflicto de concurrencia al aplicar la propuesta (409 Conflict).');
          }
        } else if (err.status === 403) {
          setGeneralError(err.detail || 'No tienes permisos suficientes para aplicar asignaciones en esta sede.');
        } else {
          setGeneralError(err.detail || err.title || 'Error al aplicar la asignación asistida.');
        }
      } else {
        // En caso de fallo de red, se mantiene la misma activeIdempotencyKey para un reintento seguro
        setGeneralError(
          'Fallo de conexión o error de red. Puedes reintentar la aplicación; se conservará la misma clave de idempotencia para evitar duplicaciones.'
        );
      }
    } finally {
      setIsApplying(false);
    }
  };

  const handleReloadAndPreview = () => {
    if (onReloadDraft) {
      onReloadDraft();
    }
    loadPreview();
  };

  const summary = previewData?.report?.summary;
  const coverageState = previewData ? getAssistedCoverageState(previewData) : null;
  const initialSlots = summary?.initiallyCoveredSlots ?? 0;
  const totalSlots = summary?.totalRequiredSlots ?? 0;
  const initialCoveragePct = totalSlots > 0 ? (initialSlots * 100) / totalSlots : 0;

  const handleTabKeyDown = (e: KeyboardEvent<HTMLButtonElement>, current: ModalTab) => {
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      e.preventDefault();
      setActiveTab(current === 'segments' ? 'proposed' : 'segments');
    }
  };

  const footerNoApplyReason =
    coverageState === 'no_requirements'
      ? 'Sin requisitos de dotación para aplicar'
      : coverageState === 'already_covered'
        ? 'Cobertura completa: no se requieren nuevos turnos'
        : coverageState === 'deficit_no_proposals'
          ? 'Sin propuestas viables para el déficit'
          : null;

  return (
    <ModalBackdrop
      tone="blue"
      className="planning-modal-backdrop"
      onClose={!isApplying ? onClose : undefined}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isApplying) onClose();
      }}
    >
      <div
        className="planning-modal planning-modal--wide assisted-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="assisted-modal-title"
      >
        {/* Cabecera */}
        <div className="planning-modal__header">
          <div className="modal-header__heading">
            <ModalHeaderIcon>
              <IconSparkles size={18} />
            </ModalHeaderIcon>
            <div>
              <h2 id="assisted-modal-title" className="planning-modal__title">
                Asignación Asistida Determinista
              </h2>
              <p className="assisted-modal__subtitle">
                Cobertura automatizada de déficits de dotación respetando turnos existentes, pausas y políticas operativas.
              </p>
            </div>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            aria-label="Cerrar modal"
            disabled={isApplying}
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Contenido con scroll */}
        <div className="planning-modal__body assisted-modal__body">
          {/* Mensajes de Error y Conflicto */}
          {generalError && (
            <div
              className={`planning-alert planning-alert--${isConflict409 ? 'warning' : 'error'}`}
              role="alert"
              style={{ display: 'flex', alignItems: 'flex-start', gap: '10px', margin: 0 }}
            >
              <span style={{ display: 'inline-flex', flexShrink: 0, marginTop: '2px' }}>
                <IconAlertTriangle size={18} />
              </span>
              <div style={{ flex: 1, fontSize: '13px' }}>
                <strong>{isConflict409 ? 'Propuesta o borrador desactualizado (409 Conflict)' : 'Error operativo'}:</strong>{' '}
                {generalError}
              </div>
              {isConflict409 && (
                <button
                  type="button"
                  className="planning-btn planning-btn--secondary"
                  style={{ fontSize: '12px', padding: '4px 10px', height: 'auto', alignSelf: 'center' }}
                  onClick={handleReloadAndPreview}
                  disabled={isLoading || isApplying}
                >
                  <IconRefresh size={13} /> Recargar y previsualizar
                </button>
              )}
            </div>
          )}

          {isLoading ? (
            <div className="assisted-modal__loading" aria-busy="true">
              <div className="assisted-modal__spinner" aria-hidden="true" />
              <p className="assisted-modal__loading-title">
                Analizando déficits reales de cobertura y evaluando colaboradores...
              </p>
              <p className="assisted-modal__loading-desc">
                Deduciendo pausas intrajornada, verificando descansos continuos y aplicando scoring determinista.
              </p>
            </div>
          ) : previewData && summary && coverageState === 'no_requirements' ? (
            <div className="assisted-modal__empty-card" role="status">
              <div className="assisted-modal__empty-icon" aria-hidden="true">
                <IconSparkles size={20} />
              </div>
              <div>
                <h3 className="assisted-modal__empty-title">Sin requisitos de dotación configurados</h3>
                <p className="assisted-modal__empty-desc">
                  No hay requisitos de dotación definidos para esta sede y semana, por lo que no se puede evaluar cobertura ni generar asignaciones asistidas. Configura los requisitos de cobertura primero y vuelve a previsualizar.
                </p>
                <p className="assisted-modal__empty-meta">
                  0 requisitos analizados · 0 plazas requeridas · {previewData.preservedExistingCount} turnos existentes en el borrador
                </p>
              </div>
            </div>
          ) : previewData && summary ? (
            <>
              {/* Tarjetas de Resumen Compacto de Cobertura */}
              <div className="assisted-modal__metrics">
                {/* 1. Cobertura Inicial */}
                <div className="assisted-metric">
                  <span className="assisted-metric__label">Cobertura Inicial</span>
                  <div className="assisted-metric__value-row">
                    <span className="assisted-metric__value">{initialCoveragePct.toFixed(1)}%</span>
                    <span className="assisted-metric__sub">
                      ({summary.initiallyCoveredSlots} de {summary.totalRequiredSlots} plazas)
                    </span>
                  </div>
                  <span className="assisted-metric__foot">Turnos previos en borrador</span>
                </div>

                {/* 2. Asignación Asistida */}
                <div className="assisted-metric assisted-metric--accent">
                  <span className="assisted-metric__label">Turnos Propuestos</span>
                  <div className="assisted-metric__value-row">
                    <span className="assisted-metric__value">+{summary.assignedByEngineSlots}</span>
                    <span className="assisted-metric__sub">
                      {summary.assignedByEngineSlots === 1 ? 'plaza' : 'plazas'} ({previewData.newlyAssignedCount} {previewData.newlyAssignedCount === 1 ? 'turno' : 'turnos'})
                    </span>
                  </div>
                  <span className="assisted-metric__foot">Asignaciones sugeridas</span>
                </div>

                {/* 3. Cobertura Proyectada */}
                <div
                  className={`assisted-metric ${
                    summary.coveragePercentage >= 100
                      ? 'assisted-metric--success'
                      : summary.coveragePercentage >= 80
                        ? 'assisted-metric--warning'
                        : 'assisted-metric--danger'
                  }`}
                >
                  <span className="assisted-metric__label">Cobertura Proyectada</span>
                  <div className="assisted-metric__value-row">
                    <span className="assisted-metric__value">{summary.coveragePercentage.toFixed(1)}%</span>
                    <span className="assisted-metric__sub">
                      ({summary.finalCoveredSlots} de {summary.totalRequiredSlots})
                    </span>
                  </div>
                  <span className="assisted-metric__foot">Conseguida con la propuesta</span>
                </div>

                {/* 4. Déficit Restante */}
                <div
                  className={`assisted-metric ${
                    summary.remainingDeficitSlots === 0 ? 'assisted-metric--success' : 'assisted-metric--danger'
                  }`}
                >
                  <span className="assisted-metric__label">Déficit Restante</span>
                  <div className="assisted-metric__value-row">
                    <span className="assisted-metric__value">{summary.remainingDeficitSlots}</span>
                    <span className="assisted-metric__sub">plaza(s) pendiente(s)</span>
                  </div>
                  <span className="assisted-metric__foot">
                    {summary.remainingDeficitSlots === 0 ? 'Sin déficits pendientes' : 'Vacantes sin colaborador apto'}
                  </span>
                </div>
              </div>

              {/* Barra de progreso de cobertura apilada */}
              <div className="assisted-progress">
                <div
                  className="assisted-progress__track"
                  title={`Inicial: ${initialCoveragePct.toFixed(1)}% | Incremento asistido: +${(
                    (summary.assignedByEngineSlots * 100) /
                    Math.max(1, totalSlots)
                  ).toFixed(1)}%`}
                >
                  <div
                    className="assisted-progress__bar-initial"
                    style={{
                      width: `${Math.min(100, (summary.initiallyCoveredSlots * 100) / Math.max(1, totalSlots))}%`
                    }}
                  />
                  <div
                    className="assisted-progress__bar-assisted"
                    style={{
                      width: `${Math.min(
                        100,
                        (summary.assignedByEngineSlots * 100) / Math.max(1, totalSlots)
                      )}%`
                    }}
                  />
                </div>
                <div className="assisted-progress__legend">
                  <div className="assisted-progress__legend-items">
                    <span className="assisted-progress__legend-item">
                      <span className="assisted-progress__dot" style={{ backgroundColor: '#10b981' }} />
                      Preexistente ({summary.initiallyCoveredSlots})
                    </span>
                    <span className="assisted-progress__legend-item">
                      <span className="assisted-progress__dot" style={{ backgroundColor: 'var(--violet-600, #5d5fef)' }} />
                      Incremento asistido (+{summary.assignedByEngineSlots} {summary.assignedByEngineSlots === 1 ? 'plaza' : 'plazas'})
                    </span>
                    {summary.remainingDeficitSlots > 0 && (
                      <span className="assisted-progress__legend-item">
                        <span className="assisted-progress__dot" style={{ backgroundColor: '#cbd5e1' }} />
                        Déficit remanente ({summary.remainingDeficitSlots})
                      </span>
                    )}
                  </div>
                  <span>{summary.totalRequirements} requisitos analizados</span>
                </div>
              </div>

              {/* Banner explicativo si NO hay propuestas generadas */}
              {coverageState === 'already_covered' && (
                <div className="assisted-status-banner assisted-status-banner--success" role="status">
                  <div className="assisted-status-banner__icon">
                    <IconCheck size={20} />
                  </div>
                  <div>
                    <strong>Dotación cubierta con turnos existentes</strong>
                    <p className="assisted-status-banner__desc">
                      Todos los requisitos de dotación ({summary.totalRequirements} tramos, {summary.totalRequiredSlots} plazas) están cubiertos por los turnos preexistentes del borrador. No se necesitan turnos adicionales.
                    </p>
                  </div>
                </div>
              )}

              {coverageState === 'deficit_no_proposals' && (
                <div className="assisted-status-banner assisted-status-banner--warning" role="status">
                  <div className="assisted-status-banner__icon">
                    <IconAlertTriangle size={20} />
                  </div>
                  <div>
                    <strong>No se pudieron generar asignaciones para el déficit</strong>
                    <p className="assisted-status-banner__desc">
                      Se detectaron {summary.remainingDeficitSlots} plaza(s) con déficit, pero ningún colaborador disponible cumple simultáneamente con las reglas operativas (puesto principal, descansos mínimos, ausencias, certificaciones vigentes o compromisos en otra sede). Revisa los motivos de descarte en el desglose inferior.
                    </p>
                  </div>
                </div>
              )}

              {/* Advertencias Operativas (Avisos Semanales) */}
              {previewData.warnings && previewData.warnings.length > 0 && (
                <div
                  style={{
                    padding: '10px 14px',
                    borderRadius: '8px',
                    backgroundColor: '#fefce8',
                    border: '1px solid #fef08a',
                    fontSize: '12px',
                    color: '#854d0e',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '6px', fontWeight: 600 }}>
                    <IconAlertTriangle size={15} />
                    <span>Advertencias operativas ({previewData.warnings.length})</span>
                  </div>
                  <ul style={{ margin: '2px 0 0 16px', padding: 0 }}>
                    {previewData.warnings.map((w, idx) => (
                      <li key={idx}>
                        {w.employeeName || 'Colaborador'}: aviso de jornada semanal ({w.plannedMinutes} min planificados, umbral: {w.thresholdMinutes} min, exceso: +{w.excessMinutes} min)
                      </li>
                    ))}
                  </ul>
                  <span style={{ fontSize: '11px', color: '#a16207' }}>
                    * De acuerdo con la política operativa de la empresa, estas advertencias no bloquean la aplicación del turno.
                  </span>
                </div>
              )}

              {/* Errores Bloqueantes de Validación */}
              {previewData.blockingErrors && previewData.blockingErrors.length > 0 && (
                <div
                  style={{
                    padding: '10px 14px',
                    borderRadius: '8px',
                    backgroundColor: '#fef2f2',
                    border: '1px solid #fecaca',
                    fontSize: '12px',
                    color: '#991b1b',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '6px', fontWeight: 600 }}>
                    <IconAlertTriangle size={15} />
                    <span>Errores bloqueantes de validación ({previewData.blockingErrors.length})</span>
                  </div>
                  <ul style={{ margin: '2px 0 0 16px', padding: 0 }}>
                    {previewData.blockingErrors.map((e, idx) => (
                      <li key={idx}>{e.message}</li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Selector de Pestañas: Desglose por tramo vs Turnos propuestos */}
              <div className="assisted-tabs" role="tablist" aria-label="Detalle de asignación asistida">
                <button
                  id="assisted-tab-segments"
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'segments'}
                  aria-controls="assisted-panel-segments"
                  className={`assisted-tab ${activeTab === 'segments' ? 'assisted-tab--active' : ''}`}
                  onClick={() => setActiveTab('segments')}
                  onKeyDown={(e) => handleTabKeyDown(e, 'segments')}
                >
                  Desglose por tramos ({previewData.report.segments.length})
                </button>
                <button
                  id="assisted-tab-proposed"
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'proposed'}
                  aria-controls="assisted-panel-proposed"
                  className={`assisted-tab ${activeTab === 'proposed' ? 'assisted-tab--active' : ''}`}
                  onClick={() => setActiveTab('proposed')}
                  onKeyDown={(e) => handleTabKeyDown(e, 'proposed')}
                >
                  Turnos propuestos ({previewData.proposedAssignments.length})
                </button>
              </div>

              {/* Pestaña 1: Desglose por tramo */}
              {activeTab === 'segments' && (
                <div
                  id="assisted-panel-segments"
                  role="tabpanel"
                  aria-labelledby="assisted-tab-segments"
                  className="assisted-segments"
                >
                  {previewData.report.segments.map((seg) => {
                    const st = formatSegmentStatus(seg.status);
                    const isDiscardsExpanded = expandedDiscards.has(seg.requirementId);

                    return (
                      <div key={seg.requirementId} className="assisted-segment-card">
                        {/* Cabecera del tramo */}
                        <div className="assisted-segment-card__head">
                          <div>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                              <span style={{ fontWeight: 600, fontSize: '14px', color: 'var(--ink)' }}>
                                {seg.positionName}
                              </span>
                              <span
                                style={{
                                  fontSize: '11px',
                                  fontWeight: 600,
                                  padding: '2px 8px',
                                  borderRadius: '12px',
                                  backgroundColor: st.bg,
                                  color: st.color
                                }}
                              >
                                {st.label}
                              </span>
                            </div>
                            <div style={{ fontSize: '12px', color: 'var(--muted)', marginTop: '2px' }}>
                              {formatDateReadable(seg.date, timeZone)} · {seg.startTime.slice(0, 5)} - {seg.endTime.slice(0, 5)}
                            </div>
                          </div>

                          <div style={{ textAlign: 'right', fontSize: '12px' }}>
                            <span style={{ fontWeight: 600 }}>
                              {seg.finalCoveredCount} de {seg.requiredCount} {seg.requiredCount === 1 ? 'plaza' : 'plazas'}
                            </span>
                            <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                              (Inicial: {seg.initiallyCoveredCount} · Incremento: +{Math.max(0, seg.finalCoveredCount - seg.initiallyCoveredCount)} {Math.max(0, seg.finalCoveredCount - seg.initiallyCoveredCount) === 1 ? 'plaza' : 'plazas'} · {seg.assignedCount} {seg.assignedCount === 1 ? 'turno' : 'turnos'} · Déficit: {seg.remainingDeficit})
                            </div>
                          </div>
                        </div>

                        {/* Asignados en este tramo */}
                        {seg.assignedEmployees.length > 0 && (
                          <div style={{ fontSize: '12px' }}>
                            <span style={{ color: 'var(--muted)', fontWeight: 500 }}>Colaboradores asignados:</span>
                            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px', marginTop: '4px' }}>
                              {seg.assignedEmployees.map((slot) => (
                                <span
                                  key={slot.employeeId}
                                  style={{
                                    display: 'inline-flex',
                                    alignItems: 'center',
                                    gap: '4px',
                                    backgroundColor: '#eff6ff',
                                    color: '#1e40af',
                                    border: '1px solid #bfdbfe',
                                    borderRadius: '4px',
                                    padding: '2px 8px',
                                    fontSize: '11px'
                                  }}
                                  title={slot.preferenceMatched ? 'Disponibilidad habitual coincidente' : 'Disponibilidad general'}
                                >
                                  <strong>{slot.displayName}</strong>
                                  {slot.preferenceMatched && <span title="Preferencia habitual satisfecha">★</span>}
                                </span>
                              ))}
                            </div>
                          </div>
                        )}

                        {/* Acordeón de motivos de descarte */}
                        {seg.discardedCandidates.length > 0 && (
                          <div style={{ borderTop: '1px dashed #e2e8f0', paddingTop: '8px', marginTop: '2px' }}>
                            <button
                              type="button"
                              style={{
                                border: 'none',
                                background: 'none',
                                color: '#4f46e5',
                                cursor: 'pointer',
                                padding: 0,
                                fontSize: '12px',
                                fontWeight: 500,
                                display: 'flex',
                                alignItems: 'center',
                                gap: '4px'
                              }}
                              onClick={() => toggleDiscardAccordion(seg.requirementId)}
                              aria-expanded={isDiscardsExpanded}
                            >
                              <span>{isDiscardsExpanded ? '▼ Ocultar' : '▶ Ver'} motivos de descarte ({seg.discardedCandidates.length} candidatos no aptos)</span>
                            </button>

                            {isDiscardsExpanded && (
                              <div
                                style={{
                                  marginTop: '8px',
                                  display: 'flex',
                                  flexDirection: 'column',
                                  gap: '6px',
                                  backgroundColor: '#f8fafc',
                                  padding: '10px',
                                  borderRadius: '6px'
                                }}
                              >
                                {seg.discardedCandidates.map((c) => (
                                  <div key={c.employeeId} className="assisted-discard-row">
                                    <span style={{ fontWeight: 600, color: 'var(--ink)' }}>{c.displayName}</span>
                                    <span style={{ color: '#b91c1c', fontWeight: 500 }}>{formatDiscardReason(c.reason)}</span>
                                    <span style={{ color: 'var(--muted)' }}>{c.detail}</span>
                                  </div>
                                ))}
                              </div>
                            )}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}

              {/* Pestaña 2: Turnos propuestos */}
              {activeTab === 'proposed' && (
                <div
                  id="assisted-panel-proposed"
                  role="tabpanel"
                  aria-labelledby="assisted-tab-proposed"
                >
                  {previewData.proposedAssignments.length === 0 ? (
                    <div style={{ textAlign: 'center', padding: '32px 16px', color: 'var(--muted)', fontSize: '13px' }}>
                      No hay turnos propuestos en esta ejecución.
                    </div>
                  ) : (
                    <div className="assisted-table-wrap">
                      <table className="assisted-table">
                        <thead>
                          <tr>
                            <th>Colaborador</th>
                            <th>Puesto</th>
                            <th>Horario</th>
                            <th>Duración</th>
                            <th>Pausas</th>
                            <th>Origen</th>
                          </tr>
                        </thead>
                        <tbody>
                          {previewData.proposedAssignments.map((a) => {
                            const durationMinutes = Math.round(
                              (new Date(a.endsAt).getTime() - new Date(a.startsAt).getTime()) / 60000
                            );

                            return (
                              <tr key={a.id || a.assignmentId}>
                                <td style={{ fontWeight: 500 }}>{getEmployeeName(a.employeeId)}</td>
                                <td style={{ color: 'var(--muted)' }}>{getPositionName(a.positionId)}</td>
                                <td>{formatTimeRange(a.startsAt, a.endsAt, timeZone)}</td>
                                <td>{formatDurationMinutes(durationMinutes)}</td>
                                <td>
                                  {a.plannedBreaks && a.plannedBreaks.length > 0 ? (
                                    <span style={{ color: 'var(--muted)' }}>
                                      {a.plannedBreaks.length} {a.plannedBreaks.length === 1 ? 'pausa' : 'pausas'}
                                    </span>
                                  ) : (
                                    <span style={{ color: 'var(--muted)' }}>Sin pausas</span>
                                  )}
                                </td>
                                <td>
                                  <span
                                    className="planning-shift-badge planning-shift-badge--assisted"
                                    style={{
                                      backgroundColor: '#eff6ff',
                                      color: '#2563eb',
                                      border: '1px solid #bfdbfe',
                                      padding: '1px 6px',
                                      borderRadius: '4px',
                                      fontSize: '10px',
                                      fontWeight: 600
                                    }}
                                  >
                                    Asistido
                                  </span>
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

        {/* Pie del modal */}
        <div className="planning-modal__footer assisted-modal__footer">
          <div className="assisted-modal__footer-meta">
            {previewData && (
              <span>
                Versión borrador: <strong>v{previewData.draftLockVersion}</strong> · Huella: <code>{previewData.previewFingerprintHex.slice(0, 10)}...</code>
                {footerNoApplyReason && <> · {footerNoApplyReason}</>}
              </span>
            )}
          </div>

          <div className="assisted-modal__footer-actions">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isApplying}
            >
              {previewData && previewData.newlyAssignedCount > 0 ? 'Cancelar' : 'Cerrar'}
            </button>

            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={handleReloadAndPreview}
              disabled={isLoading || isApplying}
            >
              <IconRefresh size={14} /> Revalidar
            </button>

            {previewData && previewData.newlyAssignedCount > 0 && (
              <button
                type="button"
                className="planning-btn planning-btn--primary"
                onClick={handleApply}
                disabled={!previewData.canApply || isApplying || isLoading}
                title="Aplicar turnos asistidos e insertarlos en el borrador editable"
              >
                {isApplying ? (
                  <>
                    <IconRefresh size={14} className="spinning" />
                    Aplicando...
                  </>
                ) : (
                  <>
                    <IconCheck size={14} />
                    Aplicar Asignación Asistida ({previewData.newlyAssignedCount})
                  </>
                )}
              </button>
            )}
          </div>
        </div>
      </div>
    </ModalBackdrop>
  );
}
