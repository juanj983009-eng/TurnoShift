/**
 * TurnoShift — Rotation Projection Preview & Apply Modal (Bloque 6 - Entrega 6.4)
 * Previsualización determinista con PRESERVE_EXISTING y aplicación bajo candado e idempotencia.
 */

import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import { useState, useEffect } from 'react';
import { rotationApi } from '../../api/rotationApi';
import type { PreviewRotationProjectionResponse } from '../../types/rotation';
import type { ScheduleDraftDetailResponse } from '../../types/schedule';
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

  // Aplicar Proyección
  const handleApply = async () => {
    if (!previewData || !previewData.canApply || isApplying) return;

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

  return (
    <ModalBackdrop tone="blue" className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="rot-proj-title">
      <div className="planning-modal-card" style={{ maxWidth: '840px', maxHeight: '90vh', display: 'flex', flexDirection: 'column' }}>
        {/* Cabecera */}
        <div className="planning-modal-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
            <div
              style={{
                width: '36px',
                height: '36px',
                borderRadius: '8px',
                backgroundColor: '#e0e7ff',
                color: '#3730a3',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center'
              }}
            >
              <IconRefresh size={20} />
            </div>
            <div>
              <h2 id="rot-proj-title" className="planning-modal-title" style={{ margin: 0 }}>
                Proyección de Ciclos Rotativos
              </h2>
              <p style={{ margin: '2px 0 0 0', fontSize: '13px', color: 'var(--muted)' }}>
                Modo: <strong>PRESERVE_EXISTING</strong> (se conservan todos los turnos manuales y preexistentes).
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

        {/* Cuerpo */}
        <div className="planning-modal-body" style={{ overflowY: 'auto', padding: '20px', flex: 1 }}>
          {/* Mensaje de conflicto 409 o Error */}
          {generalError && (
            <div
              className={`planning-alert planning-alert--${isConflict409 ? 'warning' : 'error'}`}
              style={{ marginBottom: '16px' }}
              role="alert"
            >
              <div className="planning-alert__icon">
                <IconAlertTriangle size={20} />
              </div>
              <div className="planning-alert__content">
                <div className="planning-alert__title">
                  {isConflict409 ? 'Condiciones modificadas (409 Conflict)' : 'Error de validación'}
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
            <div style={{ textAlign: 'center', padding: '36px', color: 'var(--muted)' }}>
              <span className="app-loading-spinner" aria-hidden="true" style={{ marginBottom: '12px' }} />
              <div>Calculando proyección determinista de ciclos rotativos...</div>
            </div>
          ) : previewData ? (
            <>
              {/* Tarjeta de métricas y huella */}
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))',
                  gap: '12px',
                  backgroundColor: 'var(--bg-subtle, #f9fafb)',
                  border: '1px solid var(--border-subtle)',
                  borderRadius: '8px',
                  padding: '14px',
                  marginBottom: '16px'
                }}
              >
                <div>
                  <div style={{ fontSize: '11px', color: 'var(--muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Nuevos Proyectados
                  </div>
                  <div style={{ fontSize: '20px', fontWeight: 700, color: '#4f46e5' }}>
                    {previewData.projectedCount} turnos
                  </div>
                </div>

                <div>
                  <div style={{ fontSize: '11px', color: 'var(--muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Turnos Preservados
                  </div>
                  <div style={{ fontSize: '20px', fontWeight: 700, color: '#166534' }}>
                    {previewData.preservedCount} turnos
                  </div>
                </div>

                <div>
                  <div style={{ fontSize: '11px', color: 'var(--muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Versión del Borrador
                  </div>
                  <div style={{ fontSize: '16px', fontWeight: 600, color: 'var(--ink)' }}>
                    v{previewData.draftLockVersion}
                  </div>
                </div>

                <div>
                  <div style={{ fontSize: '11px', color: 'var(--muted)', textTransform: 'uppercase', fontWeight: 600 }}>
                    Huella SHA-256
                  </div>
                  <div
                    style={{
                      fontSize: '12px',
                      fontFamily: 'monospace',
                      color: 'var(--muted)',
                      overflow: 'hidden',
                      textOverflow: 'ellipsis',
                      whiteSpace: 'nowrap'
                    }}
                    title={previewData.previewFingerprintHex}
                  >
                    {previewData.previewFingerprintHex.slice(0, 16)}...
                  </div>
                </div>
              </div>

              {/* Alertas Bloqueantes de la API */}
              {previewData.blockingErrors.length > 0 && (
                <div
                  style={{
                    backgroundColor: '#fee2e2',
                    border: '1px solid #fca5a5',
                    borderRadius: '8px',
                    padding: '12px 16px',
                    marginBottom: '16px',
                    color: '#991b1b'
                  }}
                  role="alert"
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 700, marginBottom: '6px' }}>
                    <IconShieldAlert size={18} />
                    <span>Errores bloqueantes de validación ({previewData.blockingErrors.length})</span>
                  </div>
                  <p style={{ fontSize: '13px', margin: '0 0 8px 0' }}>
                    La proyección no se puede aplicar al borrador debido a los siguientes impedimentos operativos:
                  </p>
                  <ul style={{ margin: 0, paddingLeft: '20px', fontSize: '13px' }}>
                    {previewData.blockingErrors.map((err, idx) => (
                      <li key={idx} style={{ marginBottom: '4px' }}>
                        <strong>{err.code}</strong>: {err.message}
                        {err.employeeId && ` (${getEmployeeName(err.employeeId)})`}
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Advertencias de la API */}
              {previewData.warnings.length > 0 && (
                <div
                  style={{
                    backgroundColor: '#fffbeb',
                    border: '1px solid #fde68a',
                    borderRadius: '8px',
                    padding: '12px 16px',
                    marginBottom: '16px',
                    color: '#92400e'
                  }}
                  role="status"
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: '8px', fontWeight: 700, marginBottom: '6px' }}>
                    <IconAlertTriangle size={18} />
                    <span>Advertencias de planificación ({previewData.warnings.length})</span>
                  </div>
                  <ul style={{ margin: 0, paddingLeft: '20px', fontSize: '13px' }}>
                    {previewData.warnings.map((warn, idx) => (
                      <li key={idx} style={{ marginBottom: '4px' }}>
                        {warn.employeeName}: {warn.code} ({warn.plannedMinutes} min planificados de {warn.thresholdMinutes} min).
                      </li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Pestañas de Turnos */}
              <div style={{ display: 'flex', gap: '8px', borderBottom: '1px solid var(--border-subtle)', marginBottom: '16px' }}>
                <button
                  type="button"
                  style={{
                    padding: '8px 16px',
                    background: 'none',
                    border: 'none',
                    borderBottom: activeTab === 'proposed' ? '2px solid var(--brand, #4f46e5)' : 'none',
                    color: activeTab === 'proposed' ? 'var(--brand, #4f46e5)' : 'var(--muted)',
                    fontWeight: activeTab === 'proposed' ? 700 : 500,
                    cursor: 'pointer'
                  }}
                  onClick={() => setActiveTab('proposed')}
                >
                  Turnos Proyectados ({previewData.proposedShifts.length})
                </button>
                <button
                  type="button"
                  style={{
                    padding: '8px 16px',
                    background: 'none',
                    border: 'none',
                    borderBottom: activeTab === 'preserved' ? '2px solid var(--brand, #4f46e5)' : 'none',
                    color: activeTab === 'preserved' ? 'var(--brand, #4f46e5)' : 'var(--muted)',
                    fontWeight: activeTab === 'preserved' ? 700 : 500,
                    cursor: 'pointer'
                  }}
                  onClick={() => setActiveTab('preserved')}
                >
                  Turnos Preservados ({previewData.preservedShifts.length})
                </button>
              </div>

              {/* Lista según pestaña */}
              {activeTab === 'proposed' ? (
                previewData.proposedShifts.length === 0 ? (
                  <div style={{ textAlign: 'center', padding: '24px', color: 'var(--muted)' }}>
                    No hay nuevos turnos proyectados para esta semana (todos los días del ciclo están cubiertos o en descanso).
                  </div>
                ) : (
                  <div className="rotation-patterns-table-wrapper">
                    <table className="rotation-patterns-table">
                      <thead>
                        <tr>
                          <th>Colaborador</th>
                          <th>Puesto</th>
                          <th>Fecha y Horario</th>
                          <th>Duración</th>
                          <th>Pausas Planificadas</th>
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
                              <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                                {formatTimeRange(s.startsAt, s.endsAt, timeZone)}
                              </div>
                            </td>
                            <td>{formatDurationMinutes(s.durationMinutes)}</td>
                            <td>
                              {s.plannedBreaks.length === 0 ? (
                                <span style={{ color: 'var(--muted)', fontSize: '12px' }}>Sin pausas</span>
                              ) : (
                                <div style={{ display: 'flex', flexDirection: 'column', gap: '2px', fontSize: '11px' }}>
                                  {s.plannedBreaks.map((b, bIdx) => (
                                    <span key={bIdx} style={{ color: '#92400e' }}>
                                      • {b.breakType}: {formatTimeRange(b.breakStart, b.breakEnd, timeZone)}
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
                )
              ) : (
                previewData.preservedShifts.length === 0 ? (
                  <div style={{ textAlign: 'center', padding: '24px', color: 'var(--muted)' }}>
                    No hay turnos preexistentes en este borrador.
                  </div>
                ) : (
                  <div className="rotation-patterns-table-wrapper">
                    <table className="rotation-patterns-table">
                      <thead>
                        <tr>
                          <th>Colaborador</th>
                          <th>Puesto</th>
                          <th>Fecha y Horario</th>
                          <th>Origen</th>
                          <th>Pausas</th>
                        </tr>
                      </thead>
                      <tbody>
                        {previewData.preservedShifts.map((s, idx) => (
                          <tr key={idx}>
                            <td>
                              <strong>{getEmployeeName(s.employeeId)}</strong>
                            </td>
                            <td>{getPositionName(s.positionId)}</td>
                            <td>
                              <div>{formatDateReadable(s.startsAt, timeZone)}</div>
                              <div style={{ fontSize: '11px', color: 'var(--muted)' }}>
                                {formatTimeRange(s.startsAt, s.endsAt, timeZone)}
                              </div>
                            </td>
                            <td>
                              <span
                                className={`rotation-badge ${s.origin === 'MANUAL' ? 'rotation-badge--scope-site' : 'rotation-badge--scope-org'}`}
                              >
                                {s.origin}
                              </span>
                            </td>
                            <td>
                              {s.plannedBreaks.length === 0 ? (
                                <span style={{ color: 'var(--muted)', fontSize: '12px' }}>Sin pausas</span>
                              ) : (
                                <span style={{ fontSize: '12px' }}>{s.plannedBreaks.length} pausa(s)</span>
                              )}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )
              )}
            </>
          ) : null}
        </div>

        {/* Pie */}
        <div className="planning-modal-footer" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
          <div>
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
            <button
              type="button"
              className="planning-btn planning-btn--primary"
              onClick={handleApply}
              disabled={isLoading || isApplying || !previewData || !previewData.canApply}
              title={
                !previewData?.canApply
                  ? 'No se puede aplicar debido a errores bloqueantes de validación'
                  : 'Aplicar la proyección sobre el borrador actual'
              }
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
