import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState } from 'react';
import type { DraftAssignmentItemResponse, PublicationPreviewResponse } from '../../types/schedule';
import type { EmployeeResponse } from '../../types/employee';
import type { PositionResponse } from '../../types/position';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconClose,
  IconAlertTriangle,
  IconCheck,
  IconShieldAlert,
  IconRefresh, IconCalendar } from '../../components/common/Icons';

interface PublicationPreviewModalProps {
  readonly isOpen: boolean;
  readonly isLoading: boolean;
  readonly isPublishing: boolean;
  readonly previewData: PublicationPreviewResponse | null;
  readonly errorMessage: string | null;
  readonly employees: readonly EmployeeResponse[];
  readonly positions?: readonly PositionResponse[];
  readonly assignments: readonly DraftAssignmentItemResponse[];
  readonly timeZone: string;
  readonly onClose: () => void;
  readonly onRefreshPreview: () => Promise<void>;
  readonly onPublish: (payload: {
    validationFingerprint: string;
    confirmEmptySchedule: boolean;
    acknowledgedWarningFingerprints: string[];
    changeReason: string | null;
  }) => Promise<void>;
}

export function PublicationPreviewModal({
  isOpen,
  isLoading,
  isPublishing,
  previewData,
  errorMessage,
  employees,
  positions = [],
  assignments,
  timeZone,
  onClose,
  onRefreshPreview,
  onPublish
}: PublicationPreviewModalProps) {
  const [acknowledgedFPs, setAcknowledgedFPs] = useState<Set<string>>(new Set());
  const [confirmEmpty, setConfirmEmpty] = useState<boolean>(false);
  const [changeReason, setChangeReason] = useState<string>('');

  if (!isOpen) return null;

  const toggleWarning = (fp: string) => {
    setAcknowledgedFPs((prev) => {
      const next = new Set(prev);
      if (next.has(fp)) {
        next.delete(fp);
      } else {
        next.add(fp);
      }
      return next;
    });
  };

  const handleAcknowledgeAll = () => {
    if (!previewData) return;
    const all = new Set(previewData.warnings.map((w) => w.warningFingerprint));
    setAcknowledgedFPs(all);
  };

  const hasBlockingErrors = (previewData?.blockingErrors.length ?? 0) > 0;
  const hasWarnings = (previewData?.warnings.length ?? 0) > 0;
  const allWarningsAcknowledged =
    !hasWarnings ||
    (previewData?.warnings.every((w) => acknowledgedFPs.has(w.warningFingerprint)) ?? false);
  const emptyScheduleConfirmed = !previewData?.emptySchedule || confirmEmpty;

  const canSubmit =
    !isLoading &&
    !isPublishing &&
    previewData !== null &&
    !hasBlockingErrors &&
    allWarningsAcknowledged &&
    emptyScheduleConfirmed;

  const handlePublishSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSubmit || !previewData) return;

    await onPublish({
      validationFingerprint: previewData.validationFingerprint,
      confirmEmptySchedule: previewData.emptySchedule ? confirmEmpty : false,
      acknowledgedWarningFingerprints: Array.from(acknowledgedFPs),
      changeReason: changeReason.trim().length > 0 ? changeReason.trim() : null
    });
  };

  return (
    <ModalBackdrop tone="blue" className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="preview-modal-title">
      <div className="planning-modal planning-modal--wide">
        <div className="planning-modal__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCalendar size={18} />
          </ModalHeaderIcon>
          <h2 id="preview-modal-title" className="planning-modal__title">
            Revisión y Publicación de Horario
          </h2>
        </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isPublishing}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handlePublishSubmit}>
          <div className="planning-modal__body">
            {isLoading && (
              <div className="my-schedule__state-card" aria-busy="true">
                <span className="app-loading-spinner" aria-hidden="true" />
                <h3 className="my-schedule__state-title">Validando reglas del horario...</h3>
                <p className="my-schedule__state-desc">
                  Comprobando solapamientos, descanso mínimo obligatorio y umbrales semanales.
                </p>
              </div>
            )}

            {errorMessage && (
              <div className="planning-alert planning-alert--error" role="alert">
                <div className="planning-alert__icon">
                  <IconAlertTriangle size={18} />
                </div>
                <div className="planning-alert__content">
                  <div className="planning-alert__title">Error en la publicación</div>
                  {errorMessage}
                </div>
              </div>
            )}

            {!isLoading && previewData && (
              <>
                {/* 1. Errores bloqueantes */}
                {hasBlockingErrors && (
                  <div className="planning-alert planning-alert--error">
                    <div className="planning-alert__icon">
                      <IconShieldAlert size={20} />
                    </div>
                    <div className="planning-alert__content">
                      <div className="planning-alert__title">
                        Se encontraron {previewData.blockingErrors.length} conflictos que impiden la publicación
                      </div>
                      <div>
                        Resuelve los siguientes conflictos antes de publicar el horario:
                      </div>
                      <ul style={{ margin: '8px 0 0 16px', padding: 0 }}>
                        {previewData.blockingErrors.map((err, idx) => {
                          const employee = employees.find((item) => item.id === err.employeeId);
                          const mismatched = err.code === 'POSITION_MISMATCH' && employee
                            ? assignments.filter((item) => item.employeeId === employee.id && item.positionId !== employee.positionId)
                            : [];

                          const isCertError =
                            err.code === 'CERTIFICATION_MISSING' ||
                            err.code === 'CERTIFICATION_NOT_YET_VALID' ||
                            err.code === 'CERTIFICATION_EXPIRED';

                          let certDetailText = '';
                          if (isCertError && err.details) {
                            const certCode = (err.details.certificationCode as string) || '';
                            const posId = (err.details.positionId as string) || '';
                            const pos = positions.find((p) => p.id === posId);
                            const posName = pos ? pos.name : '';

                            if (err.code === 'CERTIFICATION_MISSING') {
                              certDetailText = `Falta certificación obligatoria [${certCode || 'Requerida'}]${posName ? ` para el puesto ${posName}` : ''}`;
                            } else if (err.code === 'CERTIFICATION_NOT_YET_VALID') {
                              certDetailText = `La certificación [${certCode || 'Requerida'}] entra en vigencia después del inicio del turno programado`;
                            } else if (err.code === 'CERTIFICATION_EXPIRED') {
                              certDetailText = `La certificación [${certCode || 'Requerida'}] vence antes de que finalice el turno programado`;
                            }
                          }

                          return (
                            <li key={idx} style={{ marginTop: '4px' }}>
                              {employee && <strong>{employee.displayName}: </strong>}
                              {certDetailText ? <span>{certDetailText}. </span> : <span>{err.message}. </span>}
                              {mismatched.length > 0 && (
                                <span> Revisa: {mismatched.map((item) => `${formatDateReadable(item.startsAt, timeZone)}, ${formatTimeRange(item.startsAt, item.endsAt, timeZone)}`).join('; ')}.</span>
                              )}
                            </li>
                          );
                        })}
                      </ul>
                    </div>
                  </div>
                )}

                {/* 2. Horario Vacío */}
                {previewData.emptySchedule && (
                  <div className="planning-alert planning-alert--warning">
                    <div className="planning-alert__icon">
                      <IconAlertTriangle size={20} />
                    </div>
                    <div className="planning-alert__content">
                      <div className="planning-alert__title">Publicación de horario vacío</div>
                      El borrador no contiene turnos asignados. Para publicar esta semana sin turnos,
                      debes confirmar la acción explícitamente:
                      <div style={{ marginTop: '8px' }}>
                        <label className="planning-checkbox-row">
                          <input
                            type="checkbox"
                            checked={confirmEmpty}
                            onChange={(e) => setConfirmEmpty(e.target.checked)}
                            disabled={isPublishing}
                          />
                          <span>Confirmo la publicación de un horario semanal vacío.</span>
                        </label>
                      </div>
                    </div>
                  </div>
                )}

                {/* 3. Advertencias de umbral semanal */}
                {hasWarnings && (
                  <div className="planning-preview-section">
                    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
                      <span className="planning-preview-section__title">
                        Avisos de límite de horas semanales ({previewData.warnings.length})
                      </span>
                      <button
                        type="button"
                        className="planning-btn planning-btn--secondary"
                        style={{ padding: '2px 8px', fontSize: '11px' }}
                        onClick={handleAcknowledgeAll}
                      >
                        Reconocer todas
                      </button>
                    </div>

                    <div style={{ display: 'flex', flexDirection: 'column', gap: '6px' }}>
                      {previewData.warnings.map((w) => {
                        const isChecked = acknowledgedFPs.has(w.warningFingerprint);
                        return (
                          <label key={w.warningFingerprint} className="planning-checkbox-row">
                            <input
                              type="checkbox"
                              checked={isChecked}
                              onChange={() => toggleWarning(w.warningFingerprint)}
                              disabled={isPublishing}
                            />
                            <div>
                              <strong>{w.employeeName}</strong>: {w.plannedMinutes} min planificados
                              (supera el umbral de {w.thresholdMinutes} min en {w.excessMinutes} min).
                            </div>
                          </label>
                        );
                      })}
                    </div>
                  </div>
                )}

                {/* 4. Resumen sin errores ni advertencias */}
                {!hasBlockingErrors && !hasWarnings && !previewData.emptySchedule && (
                  <div className="planning-alert planning-alert--info">
                    <div className="planning-alert__icon">
                      <IconCheck size={20} />
                    </div>
                    <div className="planning-alert__content">
                      <div className="planning-alert__title">Horario validado correctamente</div>
                      No se detectaron solapamientos ni faltas al descanso mínimo obligatorio.
                      El horario está listo para publicarse.
                    </div>
                  </div>
                )}

                {/* 5. Huella y Motivo */}
                <div className="planning-preview-section">
                  <div className="planning-preview-stat-card">
                    <div>
                      <div style={{ fontSize: '11px', color: 'var(--muted)', fontWeight: 600 }}>
                        CÓDIGO DE VERIFICACIÓN
                      </div>
                      <code style={{ fontSize: '12px', color: 'var(--ink)' }}>
                        {previewData.validationFingerprint.slice(0, 16)}...
                      </code>
                    </div>
                    <button
                      type="button"
                      className="planning-btn planning-btn--secondary"
                      style={{ padding: '4px 8px', fontSize: '12px' }}
                      onClick={onRefreshPreview}
                      disabled={isLoading || isPublishing}
                      title="Volver a validar"
                    >
                      <IconRefresh size={14} />
                      Revalidar
                    </button>
                  </div>

                  <div className="planning-form-group">
                    <label htmlFor="publish-reason" className="planning-form-label">
                      Motivo del cambio (opcional)
                    </label>
                    <input
                      id="publish-reason"
                      type="text"
                      className="planning-form-input"
                      placeholder="Ej: Programación semanal regular aprobada"
                      value={changeReason}
                      onChange={(e) => setChangeReason(e.target.value)}
                      disabled={isPublishing}
                      maxLength={500}
                    />
                  </div>
                </div>
              </>
            )}
          </div>

          <div className="planning-modal__footer">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isPublishing}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="planning-btn planning-btn--primary"
              disabled={!canSubmit}
            >
              {isPublishing ? 'Publicando horario...' : 'Publicar horario semanal'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
