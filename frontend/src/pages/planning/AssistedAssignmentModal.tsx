/**
 * TurnoShift — Assisted Assignment Preview & Apply Modal (Bloque 7 - Entrega 7.4)
 * Previsualización determinista de cobertura y aplicación con política PRESERVE_EXISTING,
 * candado operativo de planificación e idempotencia estricta.
 */

import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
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
  const initialSlots = summary?.initiallyCoveredSlots ?? 0;
  const totalSlots = summary?.totalRequiredSlots ?? 0;
  const initialCoveragePct = totalSlots > 0 ? (initialSlots * 100) / totalSlots : 100;

  return (
    <ModalBackdrop className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="assisted-modal-title">
      <div
        className="planning-modal-card"
        style={{
          maxWidth: '920px',
          maxHeight: '92vh',
          display: 'flex',
          flexDirection: 'column',
          width: '100%'
        }}
      >
        {/* Cabecera */}
        <div className="planning-modal-header" style={{ padding: '16px 20px', borderBottom: '1px solid var(--border)' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
            <div
              style={{
                width: '38px',
                height: '38px',
                borderRadius: '8px',
                backgroundColor: '#eff6ff',
                color: '#2563eb',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                flexShrink: 0
              }}
            >
              <IconSparkles size={22} />
            </div>
            <div>
              <h2 id="assisted-modal-title" className="planning-modal-title" style={{ margin: 0, fontSize: '18px' }}>
                Asignación Asistida Determinista
              </h2>
              <p style={{ margin: '2px 0 0 0', fontSize: '13px', color: 'var(--muted)' }}>
                Cobertura automatizada de déficits de dotación respetando turnos existentes, pausas y políticas operativas.
              </p>
            </div>
          </div>
          <button
            type="button"
            className="planning-modal-close-btn"
            onClick={onClose}
            aria-label="Cerrar modal"
            disabled={isApplying}
          >
            <IconClose size={20} />
          </button>
        </div>

        {/* Contenido con scroll */}
        <div
          className="planning-modal-body"
          style={{
            flex: 1,
            overflowY: 'auto',
            padding: '20px',
            display: 'flex',
            flexDirection: 'column',
            gap: '16px'
          }}
        >
          {/* Mensajes de Error y Conflicto */}
          {generalError && (
            <div
              className={`planning-alert planning-alert--${isConflict409 ? 'warning' : 'error'}`}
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
            <div style={{ padding: '48px 20px', textAlign: 'center', color: 'var(--muted)' }}>
              <div
                style={{
                  display: 'inline-block',
                  width: '32px',
                  height: '32px',
                  border: '3px solid #e2e8f0',
                  borderTopColor: '#2563eb',
                  borderRadius: '50%',
                  animation: 'spin 0.8s linear infinite',
                  marginBottom: '12px'
                }}
              />
              <p style={{ margin: 0, fontSize: '14px', fontWeight: 500 }}>
                Analizando déficits reales de cobertura y evaluando colaboradores...
              </p>
              <p style={{ margin: '4px 0 0 0', fontSize: '12px' }}>
                Deduciendo pausas intrajornada, verificando descansos continuos y aplicando scoring determinista.
              </p>
            </div>
          ) : previewData && summary ? (
            <>
              {/* Tarjetas de Resumen Compacto de Cobertura */}
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
                  gap: '12px'
                }}
              >
                {/* 1. Cobertura Inicial */}
                <div
                  style={{
                    padding: '12px 14px',
                    borderRadius: '8px',
                    backgroundColor: '#f8fafc',
                    border: '1px solid #e2e8f0',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <span style={{ fontSize: '11px', textTransform: 'uppercase', color: 'var(--muted)', fontWeight: 600 }}>
                    Cobertura Inicial
                  </span>
                  <div style={{ display: 'flex', alignItems: 'baseline', gap: '6px' }}>
                    <span style={{ fontSize: '20px', fontWeight: 700, color: 'var(--ink)' }}>
                      {initialCoveragePct.toFixed(1)}%
                    </span>
                    <span style={{ fontSize: '12px', color: 'var(--muted)' }}>
                      ({summary.initiallyCoveredSlots} de {summary.totalRequiredSlots} plazas)
                    </span>
                  </div>
                  <span style={{ fontSize: '11px', color: 'var(--muted)' }}>Turnos previos en borrador</span>
                </div>

                {/* 2. Asignación Asistida */}
                <div
                  style={{
                    padding: '12px 14px',
                    borderRadius: '8px',
                    backgroundColor: '#eff6ff',
                    border: '1px solid #bfdbfe',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <span style={{ fontSize: '11px', textTransform: 'uppercase', color: '#1e40af', fontWeight: 600 }}>
                    Incremento de Cobertura
                  </span>
                  <div style={{ display: 'flex', alignItems: 'baseline', gap: '6px' }}>
                    <span style={{ fontSize: '20px', fontWeight: 700, color: '#2563eb' }}>
                      +{summary.assignedByEngineSlots}
                    </span>
                    <span style={{ fontSize: '12px', color: '#1e40af' }}>
                      {summary.assignedByEngineSlots === 1 ? 'plaza' : 'plazas'} ({previewData.newlyAssignedCount} {previewData.newlyAssignedCount === 1 ? 'turno propuesto' : 'turnos propuestos'})
                    </span>
                  </div>
                  <span style={{ fontSize: '11px', color: '#3b82f6' }}>Turnos sintetizados de cobertura</span>
                </div>

                {/* 3. Cobertura Proyectada */}
                <div
                  style={{
                    padding: '12px 14px',
                    borderRadius: '8px',
                    backgroundColor: summary.coveragePercentage >= 100 ? '#f0fdf4' : summary.coveragePercentage >= 80 ? '#fefce8' : '#fef2f2',
                    border: `1px solid ${summary.coveragePercentage >= 100 ? '#bbf7d0' : summary.coveragePercentage >= 80 ? '#fef08a' : '#fecaca'}`,
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <span
                    style={{
                      fontSize: '11px',
                      textTransform: 'uppercase',
                      color: summary.coveragePercentage >= 100 ? '#166534' : summary.coveragePercentage >= 80 ? '#854d0e' : '#991b1b',
                      fontWeight: 600
                    }}
                  >
                    Cobertura Proyectada
                  </span>
                  <div style={{ display: 'flex', alignItems: 'baseline', gap: '6px' }}>
                    <span
                      style={{
                        fontSize: '20px',
                        fontWeight: 700,
                        color: summary.coveragePercentage >= 100 ? '#15803d' : summary.coveragePercentage >= 80 ? '#a16207' : '#b91c1c'
                      }}
                    >
                      {summary.coveragePercentage.toFixed(1)}%
                    </span>
                    <span style={{ fontSize: '12px', color: 'var(--muted)' }}>
                      ({summary.finalCoveredSlots} de {summary.totalRequiredSlots})
                    </span>
                  </div>
                  <span style={{ fontSize: '11px', color: 'var(--muted)' }}>Conseguida con la propuesta</span>
                </div>

                {/* 4. Déficit Restante */}
                <div
                  style={{
                    padding: '12px 14px',
                    borderRadius: '8px',
                    backgroundColor: summary.remainingDeficitSlots === 0 ? '#f0fdf4' : '#fff1f2',
                    border: `1px solid ${summary.remainingDeficitSlots === 0 ? '#bbf7d0' : '#fecdd3'}`,
                    display: 'flex',
                    flexDirection: 'column',
                    gap: '4px'
                  }}
                >
                  <span
                    style={{
                      fontSize: '11px',
                      textTransform: 'uppercase',
                      color: summary.remainingDeficitSlots === 0 ? '#166534' : '#9f1239',
                      fontWeight: 600
                    }}
                  >
                    Déficit Restante
                  </span>
                  <div style={{ display: 'flex', alignItems: 'baseline', gap: '6px' }}>
                    <span
                      style={{
                        fontSize: '20px',
                        fontWeight: 700,
                        color: summary.remainingDeficitSlots === 0 ? '#15803d' : '#e11d48'
                      }}
                    >
                      {summary.remainingDeficitSlots}
                    </span>
                    <span style={{ fontSize: '12px', color: 'var(--muted)' }}>
                      plaza(s) pendiente(s)
                    </span>
                  </div>
                  <span style={{ fontSize: '11px', color: summary.remainingDeficitSlots === 0 ? '#16a34a' : '#e11d48' }}>
                    {summary.remainingDeficitSlots === 0 ? 'Sin déficits pendientes' : 'Vacantes sin colaborador apto'}
                  </span>
                </div>
              </div>

              {/* Barra de progreso de cobertura apilada */}
              <div style={{ display: 'flex', flexDirection: 'column', gap: '4px' }}>
                <div
                  style={{
                    height: '10px',
                    borderRadius: '5px',
                    backgroundColor: '#e2e8f0',
                    display: 'flex',
                    overflow: 'hidden',
                    width: '100%'
                  }}
                  title={`Inicial: ${initialCoveragePct.toFixed(1)}% | Incremento asistido: +${(
                    (summary.assignedByEngineSlots * 100) /
                    Math.max(1, totalSlots)
                  ).toFixed(1)}%`}
                >
                  {/* Cobertura inicial */}
                  <div
                    style={{
                      width: `${Math.min(100, (summary.initiallyCoveredSlots * 100) / Math.max(1, totalSlots))}%`,
                      backgroundColor: '#10b981'
                    }}
                  />
                  {/* Cobertura nueva asistida */}
                  <div
                    style={{
                      width: `${Math.min(
                        100,
                        (summary.assignedByEngineSlots * 100) / Math.max(1, totalSlots)
                      )}%`,
                      backgroundColor: '#2563eb'
                    }}
                  />
                </div>
                <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '11px', color: 'var(--muted)' }}>
                  <div style={{ display: 'flex', gap: '14px' }}>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: '5px' }}>
                      <span style={{ width: '8px', height: '8px', borderRadius: '50%', backgroundColor: '#10b981' }} />
                      Preexistente ({summary.initiallyCoveredSlots})
                    </span>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: '5px' }}>
                      <span style={{ width: '8px', height: '8px', borderRadius: '50%', backgroundColor: '#2563eb' }} />
                      Incremento asistido (+{summary.assignedByEngineSlots} {summary.assignedByEngineSlots === 1 ? 'plaza' : 'plazas'})
                    </span>
                    {summary.remainingDeficitSlots > 0 && (
                      <span style={{ display: 'inline-flex', alignItems: 'center', gap: '5px' }}>
                        <span style={{ width: '8px', height: '8px', borderRadius: '50%', backgroundColor: '#e2e8f0' }} />
                        Déficit remanente ({summary.remainingDeficitSlots})
                      </span>
                    )}
                  </div>
                  <span>{summary.totalRequirements} requisitos analizados</span>
                </div>
              </div>

              {/* Banner explicativo si NO hay propuestas generadas */}
              {previewData.newlyAssignedCount === 0 && (
                <div
                  style={{
                    padding: '14px 16px',
                    borderRadius: '8px',
                    backgroundColor: summary.remainingDeficitSlots === 0 ? '#f0fdf4' : '#fefce8',
                    border: `1px solid ${summary.remainingDeficitSlots === 0 ? '#bbf7d0' : '#fef08a'}`,
                    display: 'flex',
                    alignItems: 'flex-start',
                    gap: '12px'
                  }}
                >
                  <div style={{ color: summary.remainingDeficitSlots === 0 ? '#16a34a' : '#ca8a04', marginTop: '2px' }}>
                    {summary.remainingDeficitSlots === 0 ? <IconCheck size={20} /> : <IconAlertTriangle size={20} />}
                  </div>
                  <div style={{ fontSize: '13px', color: 'var(--ink)' }}>
                    <strong>
                      {summary.remainingDeficitSlots === 0
                        ? 'Dotación 100% cubierta con turnos existentes'
                        : 'No se generaron propuestas para el déficit remanente'}
                    </strong>
                    <p style={{ margin: '4px 0 0 0', color: 'var(--text-secondary, #4b5563)', lineHeight: 1.4 }}>
                      {summary.remainingDeficitSlots === 0
                        ? 'Todos los requisitos de dotación para la semana y sede están totalmente cubiertos por los turnos preexistentes en el borrador. No se requieren turnos adicionales.'
                        : `El motor identificó ${summary.remainingDeficitSlots} plaza(s) con déficit, pero ningún colaborador disponible cumple simultáneamente con los requisitos normativos (puesto principal, descansos de 11 horas, ausencias, certificaciones vigentes o compromisos cross-site). Puedes consultar los motivos de descarte detallados en el desglose inferior.`}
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
              <div style={{ display: 'flex', gap: '8px', borderBottom: '1px solid var(--border)' }}>
                <button
                  type="button"
                  style={{
                    padding: '8px 16px',
                    fontSize: '13px',
                    fontWeight: 600,
                    border: 'none',
                    background: 'none',
                    cursor: 'pointer',
                    borderBottom: activeTab === 'segments' ? '2px solid #2563eb' : '2px solid transparent',
                    color: activeTab === 'segments' ? '#2563eb' : 'var(--muted)'
                  }}
                  onClick={() => setActiveTab('segments')}
                >
                  Desglose por tramos ({previewData.report.segments.length})
                </button>
                <button
                  type="button"
                  style={{
                    padding: '8px 16px',
                    fontSize: '13px',
                    fontWeight: 600,
                    border: 'none',
                    background: 'none',
                    cursor: 'pointer',
                    borderBottom: activeTab === 'proposed' ? '2px solid #2563eb' : '2px solid transparent',
                    color: activeTab === 'proposed' ? '#2563eb' : 'var(--muted)'
                  }}
                  onClick={() => setActiveTab('proposed')}
                >
                  Turnos propuestos ({previewData.proposedAssignments.length})
                </button>
              </div>

              {/* Pestaña 1: Desglose por tramo */}
              {activeTab === 'segments' && (
                <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
                  {previewData.report.segments.map((seg) => {
                    const st = formatSegmentStatus(seg.status);
                    const isDiscardsExpanded = expandedDiscards.has(seg.requirementId);

                    return (
                      <div
                        key={seg.requirementId}
                        style={{
                          borderRadius: '8px',
                          border: '1px solid #e2e8f0',
                          backgroundColor: '#fff',
                          padding: '14px',
                          display: 'flex',
                          flexDirection: 'column',
                          gap: '10px'
                        }}
                      >
                        {/* Cabecera del tramo */}
                        <div
                          style={{
                            display: 'flex',
                            justifyContent: 'space-between',
                            alignItems: 'flex-start',
                            flexWrap: 'wrap',
                            gap: '8px'
                          }}
                        >
                          <div>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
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
                              📅 {formatDateReadable(seg.date, timeZone)} · ⏰ {seg.startTime.slice(0, 5)} - {seg.endTime.slice(0, 5)}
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
                                  <div
                                    key={c.employeeId}
                                    style={{
                                      fontSize: '11px',
                                      display: 'grid',
                                      gridTemplateColumns: '160px 180px 1fr',
                                      gap: '8px',
                                      alignItems: 'baseline',
                                      padding: '4px 0',
                                      borderBottom: '1px solid #f1f5f9'
                                    }}
                                  >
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
                <div>
                  {previewData.proposedAssignments.length === 0 ? (
                    <div style={{ textAlign: 'center', padding: '32px 16px', color: 'var(--muted)', fontSize: '13px' }}>
                      No hay turnos propuestos en esta ejecución.
                    </div>
                  ) : (
                    <div style={{ border: '1px solid #e2e8f0', borderRadius: '8px', overflow: 'hidden' }}>
                      <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '12px' }}>
                        <thead style={{ backgroundColor: '#f8fafc', borderBottom: '1px solid #e2e8f0', textAlign: 'left' }}>
                          <tr>
                            <th style={{ padding: '8px 12px' }}>Colaborador</th>
                            <th style={{ padding: '8px 12px' }}>Puesto</th>
                            <th style={{ padding: '8px 12px' }}>Horario</th>
                            <th style={{ padding: '8px 12px' }}>Duración</th>
                            <th style={{ padding: '8px 12px' }}>Pausas</th>
                            <th style={{ padding: '8px 12px' }}>Origen</th>
                          </tr>
                        </thead>
                        <tbody>
                          {previewData.proposedAssignments.map((a) => {
                            const durationMinutes = Math.round(
                              (new Date(a.endsAt).getTime() - new Date(a.startsAt).getTime()) / 60000
                            );

                            return (
                              <tr key={a.id || a.assignmentId} style={{ borderBottom: '1px solid #f1f5f9' }}>
                                <td style={{ padding: '8px 12px', fontWeight: 500 }}>
                                  {getEmployeeName(a.employeeId)}
                                </td>
                                <td style={{ padding: '8px 12px', color: 'var(--muted)' }}>
                                  {getPositionName(a.positionId)}
                                </td>
                                <td style={{ padding: '8px 12px' }}>
                                  {formatTimeRange(a.startsAt, a.endsAt, timeZone)}
                                </td>
                                <td style={{ padding: '8px 12px' }}>
                                  {formatDurationMinutes(durationMinutes)}
                                </td>
                                <td style={{ padding: '8px 12px' }}>
                                  {a.plannedBreaks && a.plannedBreaks.length > 0 ? (
                                    <span style={{ color: 'var(--muted)' }}>
                                      ☕ {a.plannedBreaks.length} {a.plannedBreaks.length === 1 ? 'pausa' : 'pausas'}
                                    </span>
                                  ) : (
                                    <span style={{ color: 'var(--muted)' }}>Sin pausas</span>
                                  )}
                                </td>
                                <td style={{ padding: '8px 12px' }}>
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
        <div
          className="planning-modal-footer"
          style={{
            padding: '14px 20px',
            borderTop: '1px solid var(--border)',
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            backgroundColor: '#f8fafc'
          }}
        >
          <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
            {previewData && (
              <span>
                Versión borrador: <strong>v{previewData.draftLockVersion}</strong> · Huella: <code>{previewData.previewFingerprintHex.slice(0, 10)}...</code>
              </span>
            )}
          </div>

          <div style={{ display: 'flex', gap: '8px' }}>
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isApplying}
            >
              Cancelar
            </button>

            {isConflict409 && (
              <button
                type="button"
                className="planning-btn planning-btn--secondary"
                onClick={handleReloadAndPreview}
                disabled={isLoading || isApplying}
              >
                <IconRefresh size={14} /> Recargar y volver a previsualizar
              </button>
            )}

            <button
              type="button"
              className="planning-btn planning-btn--primary"
              onClick={handleApply}
              disabled={
                !previewData ||
                !previewData.canApply ||
                previewData.newlyAssignedCount === 0 ||
                isApplying ||
                isLoading
              }
              title={
                previewData && previewData.newlyAssignedCount === 0
                  ? 'No hay nuevos turnos propuestos para aplicar'
                  : 'Aplicar turnos asistidos e insertarlos en el borrador editable'
              }
            >
              {isApplying ? (
                <>
                  <IconRefresh size={14} className="spinning" />
                  Aplicando...
                </>
              ) : (
                <>
                  <IconCheck size={14} />
                  Aplicar Asignación Asistida ({previewData?.newlyAssignedCount ?? 0})
                </>
              )}
            </button>
          </div>
        </div>
      </div>
    </ModalBackdrop>
  );
}
