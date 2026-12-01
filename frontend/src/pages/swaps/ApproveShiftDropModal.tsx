import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import { shiftDropApi } from '../../api/shiftDropApi';
import { ApiProblemError } from '../../types/api';
import type {
  ShiftDropResponse,
  ShiftDropClaimResponse,
  ShiftDropApprovalPreviewResponse
} from '../../types/shiftDrop';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconClose,
  IconAlertTriangle,
  IconCheck,
  IconShieldAlert,
  IconClock,
  IconBriefcase
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';

interface ApproveShiftDropModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly drop: ShiftDropResponse;
  readonly claim: ShiftDropClaimResponse;
  readonly timeZone: string;
  readonly onApproved: () => void;
}

export function ApproveShiftDropModal({
  isOpen,
  onClose,
  drop,
  claim,
  timeZone,
  onApproved
}: ApproveShiftDropModalProps) {
  const [preview, setPreview] = useState<ShiftDropApprovalPreviewResponse | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState<boolean>(true);
  const [previewError, setPreviewError] = useState<ApiProblemError | null>(null);

  // Rastreo de versiones con las que se calculó la previsualización
  const [previewedDropVersion, setPreviewedDropVersion] = useState<number | null>(null);
  const [previewedClaimVersion, setPreviewedClaimVersion] = useState<number | null>(null);

  const [acknowledgedWarningFingerprints, setAcknowledgedWarningFingerprints] = useState<Set<string>>(new Set());
  const [reason, setReason] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [submitError, setSubmitError] = useState<ApiProblemError | null>(null);

  // Conserva la clave de idempotencia al reintentar la misma mutación
  const pendingRef = useRef<{ signature: string; key: string } | null>(null);

  const runPreview = async () => {
    setIsLoadingPreview(true);
    setPreviewError(null);
    setSubmitError(null);
    try {
      const data = await shiftDropApi.previewApproval(drop.id, {
        claimId: claim.id
      });
      setPreview(data);
      setPreviewedDropVersion(drop.lockVersion);
      setPreviewedClaimVersion(claim.lockVersion);
      setAcknowledgedWarningFingerprints(new Set());
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setPreviewError(err);
      } else {
        setPreviewError(ApiProblemError.createNetworkError());
      }
      setPreview(null);
    } finally {
      setIsLoadingPreview(false);
    }
  };

  useEffect(() => {
    if (isOpen && drop && claim) {
      setReason('');
      pendingRef.current = null;
      runPreview();
    }
  }, [isOpen, drop.id, claim.id]);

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

  if (!isOpen) return null;

  // Comprobar si los datos han cambiado desde la previsualización
  const hasVersionChanged =
    previewedDropVersion !== null &&
    previewedClaimVersion !== null &&
    (drop.lockVersion !== previewedDropVersion || claim.lockVersion !== previewedClaimVersion);

  const handleToggleWarningAck = (fp: string) => {
    setAcknowledgedWarningFingerprints((prev) => {
      const next = new Set(prev);
      if (next.has(fp)) {
        next.delete(fp);
      } else {
        next.add(fp);
      }
      return next;
    });
  };

  const hasBlockingErrors = (preview?.blockingErrors?.length ?? 0) > 0;
  const hasWarnings = (preview?.warnings?.length ?? 0) > 0;
  const allWarningsAcknowledged =
    !hasWarnings ||
    preview!.warnings.every((w) => acknowledgedWarningFingerprints.has(w.warningFingerprint));

  const canApprove =
    preview !== null &&
    !hasBlockingErrors &&
    !hasVersionChanged &&
    allWarningsAcknowledged &&
    !isSubmitting &&
    !isLoadingPreview;

  const handleApprove = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canApprove || !preview) return;

    const trimmedReason = reason.trim() || undefined;
    const acks = Array.from(acknowledgedWarningFingerprints).sort();

    const signature = JSON.stringify({
      dropId: drop.id,
      claimId: claim.id,
      expectedDropVersion: drop.lockVersion,
      expectedClaimVersion: claim.lockVersion,
      validationFingerprint: preview.validationFingerprint,
      acks,
      reason: trimmedReason
    });

    const pending = pendingRef.current;
    const key =
      pending && pending.signature === signature
        ? pending.key
        : generateIdempotencyKey();
    pendingRef.current = { signature, key };

    setIsSubmitting(true);
    setSubmitError(null);

    try {
      await shiftDropApi.approveClaim(
        drop.id,
        {
          claimId: claim.id,
          expectedDropVersion: drop.lockVersion,
          expectedClaimVersion: claim.lockVersion,
          validationFingerprint: preview.validationFingerprint,
          acknowledgedWarningFingerprints: acks,
          reason: trimmedReason
        },
        key
      );
      pendingRef.current = null;
      onApproved();
      onClose();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setSubmitError(err);
      } else {
        setSubmitError(ApiProblemError.createNetworkError());
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <ModalBackdrop
      tone="teal"
      className="catalog-dialog-overlay"
      onClick={() => {
        if (!isSubmitting) onClose();
      }}
      role="presentation"
    >
      <div
        className="catalog-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="approve-shift-drop-modal-title"
        onClick={(e) => e.stopPropagation()}
        style={{ maxWidth: '640px' }}
      >
        <div className="catalog-dialog__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCheck size={18} />
          </ModalHeaderIcon>
          <div>
            <span
              style={{
                fontSize: '11px',
                fontWeight: 700,
                color: 'var(--color-primary, #0284c7)',
                textTransform: 'uppercase',
                letterSpacing: '0.05em'
              }}
            >
              Supervisión • Aprobación Determinista de Cobertura
            </span>
            <h2 id="approve-shift-drop-modal-title" className="catalog-dialog__title" style={{ margin: '4px 0 0 0' }}>
              Aprobar y Reasignar Turno
            </h2>
          </div>
        </div>
          <button
            type="button"
            className="catalog-dialog__close"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleApprove}>
          <div className="catalog-dialog__body" style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
            {/* Resumen de la reasignación */}
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: '1fr 1fr',
                gap: 'var(--space-3)',
                background: 'var(--surface-sunken, #f8fafc)',
                padding: 'var(--space-3)',
                borderRadius: 'var(--radius-md)',
                border: '1px solid var(--border)'
              }}
            >
              <div>
                <span style={{ fontSize: '11px', color: 'var(--text-muted)', display: 'block' }}>Titular Original (Cede)</span>
                <strong style={{ fontSize: 'var(--text-sm)' }}>{drop.titularEmployeeName || 'Titular'}</strong>
              </div>
              <div>
                <span style={{ fontSize: '11px', color: 'var(--text-muted)', display: 'block' }}>Candidato Ganador (Cubre)</span>
                <strong style={{ fontSize: 'var(--text-sm)', color: 'var(--color-primary, #0284c7)' }}>
                  {claim.candidateEmployeeName || preview?.candidateName || 'Candidato'}
                </strong>
              </div>
              <div style={{ gridColumn: 'span 2', borderTop: '1px solid var(--border)', paddingTop: 'var(--space-2)' }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 'var(--space-2)', fontSize: 'var(--text-xs)', color: 'var(--text-main)' }}>
                  <IconClock size={14} />
                  <span>
                    {formatDateReadable(drop.startsAt, timeZone)} · {formatTimeRange(drop.startsAt, drop.endsAt, timeZone)}
                  </span>
                  <span>·</span>
                  <IconBriefcase size={14} />
                  <span>{drop.positionName || 'Puesto'}</span>
                  {drop.plannedBreaksCount > 0 && (
                    <span>(☕ {drop.plannedBreaksCount} pausas conservadas)</span>
                  )}
                </div>
              </div>
            </div>

            {/* Aviso si los datos han cambiado tras la previsualización */}
            {hasVersionChanged && (
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  padding: 'var(--space-3)',
                  background: '#fffbeb',
                  border: '1px solid #fde68a',
                  borderRadius: 'var(--radius-md)',
                  color: '#92400e',
                  fontSize: 'var(--text-xs)'
                }}
              >
                <div>
                  <strong>Datos actualizados concurrentemente.</strong>
                  <div>La versión de la cesión o la postulación ha cambiado. Debes volver a previsualizar.</div>
                </div>
                <button
                  type="button"
                  className="swap-btn swap-btn--outline"
                  onClick={runPreview}
                  disabled={isLoadingPreview}
                >
                  Volver a Previsualizar
                </button>
              </div>
            )}

            {/* Estado de carga de previsualización */}
            {isLoadingPreview && (
              <div style={{ padding: 'var(--space-4)', textAlign: 'center', color: 'var(--text-muted)', fontSize: 'var(--text-sm)' }}>
                Simulando cuadrante determinista con el motor de planificación...
              </div>
            )}

            {/* Error de previsualización */}
            {previewError && (
              <div
                style={{
                  display: 'flex',
                  gap: 'var(--space-2)',
                  padding: 'var(--space-3)',
                  background: '#fef2f2',
                  border: '1px solid #fecaca',
                  borderRadius: 'var(--radius-md)',
                  color: '#991b1b',
                  fontSize: 'var(--text-xs)'
                }}
                role="alert"
              >
                <span style={{ flexShrink: 0, marginTop: '2px', display: 'inline-flex' }}>
                  <IconShieldAlert size={18} />
                </span>
                <div>
                  <strong>{previewError.title || 'Error en previsualización'}</strong>
                  <div>{previewError.detail || 'No se pudo realizar la simulación del cuadrante.'}</div>
                </div>
              </div>
            )}

            {/* Resultados de la Previsualización */}
            {preview && !isLoadingPreview && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-3)' }}>
                {/* Huella de Validación SHA-256 */}
                <div style={{ fontSize: '11px', color: 'var(--text-muted)', display: 'flex', alignItems: 'center', gap: '6px' }}>
                  <span>Huella SHA-256:</span>
                  <code style={{ fontSize: '10px', background: '#f1f5f9', padding: '2px 4px', borderRadius: '4px' }}>
                    {preview.validationFingerprint}
                  </code>
                </div>

                {/* Bloqueantes (Incompatibilidades estrictas) */}
                {hasBlockingErrors && (
                  <div
                    style={{
                      padding: 'var(--space-3)',
                      background: '#fef2f2',
                      border: '1px solid #fecaca',
                      borderRadius: 'var(--radius-md)',
                      color: '#991b1b',
                      fontSize: 'var(--text-xs)'
                    }}
                    role="alert"
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: '6px', fontWeight: 700, marginBottom: '4px' }}>
                      <span style={{ display: 'inline-flex' }}><IconShieldAlert size={16} /></span>
                      <span>No es posible aprobar esta postulación (Incompatibilidad Estricta)</span>
                    </div>
                    <ul style={{ margin: '4px 0 0 16px', padding: 0 }}>
                      {preview.blockingErrors.map((err, idx) => (
                        <li key={idx}>
                          <strong>[{err.code}]</strong> {err.message}
                        </li>
                      ))}
                    </ul>
                  </div>
                )}

                {/* Advertencias confirmables (ej. Horas extras semanales) */}
                {hasWarnings && (
                  <div
                    style={{
                      padding: 'var(--space-3)',
                      background: '#fffbeb',
                      border: '1px solid #fef3c7',
                      borderRadius: 'var(--radius-md)',
                      color: '#92400e',
                      fontSize: 'var(--text-xs)'
                    }}
                  >
                    <div style={{ display: 'flex', alignItems: 'center', gap: '6px', fontWeight: 700, marginBottom: '6px' }}>
                      <span style={{ color: '#d97706', display: 'inline-flex' }}><IconAlertTriangle size={16} /></span>
                      <span>Advertencias operativas detectadas (Requieren confirmación explícita):</span>
                    </div>
                    <div style={{ display: 'flex', flexDirection: 'column', gap: '6px' }}>
                      {preview.warnings.map((w) => {
                        const isChecked = acknowledgedWarningFingerprints.has(w.warningFingerprint);
                        return (
                          <label
                            key={w.warningFingerprint}
                            style={{
                              display: 'flex',
                              alignItems: 'flex-start',
                              gap: 'var(--space-2)',
                              cursor: 'pointer',
                              background: '#fff',
                              padding: '6px 8px',
                              borderRadius: '4px',
                              border: '1px solid #fde68a'
                            }}
                          >
                            <input
                              type="checkbox"
                              checked={isChecked}
                              onChange={() => handleToggleWarningAck(w.warningFingerprint)}
                              style={{ marginTop: '2px' }}
                            />
                            <div>
                              <strong>Exceso de jornada ({w.excessMinutes} min):</strong> Planificado {w.plannedMinutes} min vs umbral de {w.thresholdMinutes} min para {w.employeeName}.
                              <span style={{ display: 'block', fontSize: '10px', color: '#78350f', marginTop: '2px' }}>
                                Reconozco y autorizo expresamente esta advertencia para proceder.
                              </span>
                            </div>
                          </label>
                        );
                      })}
                    </div>
                  </div>
                )}

                {!hasBlockingErrors && !hasWarnings && (
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 'var(--space-2)',
                      padding: 'var(--space-3)',
                      background: '#f0fdf4',
                      border: '1px solid #bbf7d0',
                      borderRadius: 'var(--radius-md)',
                      color: '#166534',
                      fontSize: 'var(--text-xs)'
                    }}
                  >
                    <span style={{ color: '#16a34a', display: 'inline-flex' }}><IconCheck size={16} /></span>
                    <span>Validación sin conflictos: el candidato cumple todas las certificaciones, descansos y no presenta solapamientos.</span>
                  </div>
                )}
              </div>
            )}

            {/* Motivo de resolución */}
            <div>
              <label
                htmlFor="approval-reason"
                style={{
                  display: 'block',
                  fontSize: 'var(--text-xs)',
                  fontWeight: 600,
                  color: 'var(--text-main)',
                  marginBottom: 'var(--space-1)'
                }}
              >
                Observaciones / Justificación de la supervisión:
              </label>
              <textarea
                id="approval-reason"
                className="catalog-input"
                rows={2}
                placeholder="Indica el motivo de la aprobación o notas de cobertura..."
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                disabled={isSubmitting}
                maxLength={500}
                style={{ width: '100%', resize: 'vertical' }}
              />
            </div>

            {/* Error al someter la aprobación */}
            {submitError && (
              <div
                style={{
                  display: 'flex',
                  gap: 'var(--space-2)',
                  padding: 'var(--space-3)',
                  background: '#fef2f2',
                  border: '1px solid #fecaca',
                  borderRadius: 'var(--radius-md)',
                  color: '#991b1b',
                  fontSize: 'var(--text-xs)'
                }}
                role="alert"
              >
                <span style={{ flexShrink: 0, marginTop: '2px', display: 'inline-flex' }}>
                  <IconShieldAlert size={18} />
                </span>
                <div>
                  <strong>{submitError.title || 'Error al aprobar cobertura'}</strong>
                  <div>{submitError.detail || 'Ocurrió un conflicto al aprobar la cesión.'}</div>
                </div>
              </div>
            )}
          </div>

          <div
            className="catalog-dialog__footer"
            style={{
              display: 'flex',
              justifyContent: 'flex-end',
              gap: 'var(--space-2)',
              padding: 'var(--space-4)',
              borderTop: '1px solid var(--border)'
            }}
          >
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="swap-btn swap-btn--primary"
              disabled={!canApprove}
              style={{
                background: canApprove ? '#059669' : '#9ca3af',
                color: '#fff',
                borderColor: canApprove ? '#059669' : '#9ca3af',
                cursor: canApprove ? 'pointer' : 'not-allowed'
              }}
            >
              {isSubmitting ? 'Aprobando y publicando...' : 'Confirmar Reasignación Oficial'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
