import { useState, useEffect, useRef } from 'react';
import { createPortal } from 'react-dom';
import { openShiftApi } from '../../api/openShiftApi';
import { ApiProblemError } from '../../types/api';
import type {
  OpenShiftResponse,
  OpenShiftClaimResponse,
  AdjudicationPreviewResponse,
  AdjudicationResultResponse
} from '../../types/openShift';
import {
  evaluateAdjudicationCanApprove,
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/openShiftUtils';
import { formatDateReadable, formatTimeRange, formatDurationMinutes } from '../../utils/dateUtils';
import {
  IconClose,
  IconAlertTriangle,
  IconCheck,
  IconShieldAlert,
  IconClock,
  IconBriefcase
} from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './OpenShifts.css';
import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';

interface AdjudicateOpenShiftModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly openShift: OpenShiftResponse;
  readonly claim: OpenShiftClaimResponse;
  readonly candidateName: string;
  readonly timeZone: string;
  readonly onAdjudicated: (result: AdjudicationResultResponse) => void;
}

export function AdjudicateOpenShiftModal({
  isOpen,
  onClose,
  openShift,
  claim,
  candidateName,
  timeZone,
  onAdjudicated
}: AdjudicateOpenShiftModalProps) {
  const [preview, setPreview] = useState<AdjudicationPreviewResponse | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState<boolean>(true);
  const [previewError, setPreviewError] = useState<ApiProblemError | null>(null);

  const [acknowledgedFingerprints, setAcknowledgedFingerprints] = useState<Set<string>>(new Set());
  const [reason, setReason] = useState<string>('');

  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const pendingRef = useRef<IdempotentRequestState | null>(null);

  useEffect(() => {
    if (isOpen && claim) {
      setIsLoadingPreview(true);
      setPreviewError(null);
      setSubmitError(null);
      setPreview(null);
      setAcknowledgedFingerprints(new Set());
      setReason('');
      pendingRef.current = null;

      openShiftApi
        .previewAdjudication(claim.id, { expectedVersion: claim.lockVersion })
        .then((data) => {
          setPreview(data);
        })
        .catch((err) => {
          if (err instanceof ApiProblemError) {
            setPreviewError(err);
          } else {
            setPreviewError(ApiProblemError.createNetworkError());
          }
        })
        .finally(() => {
          setIsLoadingPreview(false);
        });
    }
  }, [isOpen, claim]);

  // Cerrar al pulsar Escape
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

  const handleToggleWarningAck = (fp: string) => {
    setAcknowledgedFingerprints((prev) => {
      const next = new Set(prev);
      if (next.has(fp)) {
        next.delete(fp);
      } else {
        next.add(fp);
      }
      return next;
    });
  };

  const {
    canApprove: evalCanApprove,
    hasBlockers,
    hasWarnings,
    isReasonRequired
  } = evaluateAdjudicationCanApprove({
    preview,
    acknowledgedWarningFingerprints: acknowledgedFingerprints,
    reason
  });

  const canApprove = evalCanApprove && !isSubmitting;

  const handleApprove = async () => {
    if (!preview || !canApprove || isSubmitting) return;

    setSubmitError(null);

    const payload = {
      expectedVersion: claim.lockVersion,
      validationFingerprint: preview.validationFingerprint,
      reason: reason.trim() || undefined,
      acknowledgedWarningFingerprints: Array.from(acknowledgedFingerprints).sort()
    };

    const signature = JSON.stringify({ claimId: claim.id, payload });
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const result = await openShiftApi.approveClaim(claim.id, payload, key);
      pendingRef.current = null;
      onAdjudicated(result);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setSubmitError(err.detail || `Error (${err.code}): No se pudo adjudicar el turno.`);
      } else {
        setSubmitError('Error de red al procesar la adjudicación.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return createPortal(
    <ModalBackdrop tone="teal"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog catalog-dialog--lg"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="adjudicate-shift-title"
      >
        <div className="modal-header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCheck size={18} />
          </ModalHeaderIcon>
          <div style={{ flex: 1, minWidth: 0 }}>
            <h2 id="adjudicate-shift-title" className="modal-title">
              Revisar y adjudicar turno abierto
            </h2>
            <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
              Previsualiza el impacto en descansos y reglas antes de adjudicar el turno a <strong>{candidateName}</strong>.
            </p>
          </div>
        </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="modal-body">
          {submitError && (
            <div className="open-shifts__banner open-shifts__banner--error" role="alert">
              <IconAlertTriangle size={18} />
              <span>{submitError}</span>
            </div>
          )}

          {/* Resumen del turno */}
          <div className="open-shift-card__body">
            <div className="open-shift-card__position">
              <IconBriefcase size={16} />
              <span>{openShift.positionName || 'Puesto'}</span>
              <span className="open-shift-card__site">({openShift.siteName || 'Sede'})</span>
            </div>
            <div className="open-shift-card__time">
              <IconClock size={16} />
              <span>
                {formatDateReadable(openShift.startsAt, timeZone)} ·{' '}
                {formatTimeRange(openShift.startsAt, openShift.endsAt, timeZone)}
              </span>
            </div>
            {openShift.durationMinutes && (
              <span className="open-shift-card__duration">
                Duración: {formatDurationMinutes(openShift.durationMinutes)}
              </span>
            )}
            {openShift.note && (
              <span className="open-shift-card__note">Nota de la oferta: "{openShift.note}"</span>
            )}
          </div>

          {/* Estado de Previsualización */}
          {isLoadingPreview ? (
            <div className="open-shifts__banner" style={{ background: 'var(--surface-subtle)' }}>
              <IconClock size={16} />
              <span>Evaluando solapamientos, descansos mínimos y políticas vigentes...</span>
            </div>
          ) : previewError ? (
            <div className="open-shifts__banner open-shifts__banner--error" role="alert">
              <IconAlertTriangle size={18} />
              <div>
                <strong>Error en previsualización:</strong> {previewError.detail}
              </div>
            </div>
          ) : preview ? (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-3)' }}>
              {/* Bloqueos fatales */}
              {hasBlockers && (
                <div className="validation-box validation-box--blockers" role="alert">
                  <span className="validation-box__title">
                    <IconShieldAlert size={16} /> Adjudicación bloqueada ({preview.blockers.length}{' '}
                    {preview.blockers.length === 1 ? 'conflicto' : 'conflictos'})
                  </span>
                  <ul style={{ margin: 0, paddingLeft: 'var(--space-4)', fontSize: 'var(--text-xs)', color: '#991b1b' }}>
                    {preview.blockers.map((b, idx) => (
                      <li key={idx} style={{ marginTop: '2px' }}>
                        <strong>[{b.code}]</strong>: {b.message}
                      </li>
                    ))}
                  </ul>
                  <p style={{ margin: 0, fontSize: '11px', color: '#7f1d1d' }}>
                    Esta postulación no puede adjudicarse porque viola reglas obligatorias de planificación.
                  </p>
                </div>
              )}

              {/* Advertencias operativas */}
              {hasWarnings && (
                <div className="validation-box validation-box--warnings">
                  <span className="validation-box__title">
                    <IconAlertTriangle size={16} /> Advertencias operativas ({preview.warnings.length})
                  </span>
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-2)' }}>
                    {preview.warnings.map((w) => {
                      const isAcked = acknowledgedFingerprints.has(w.warningFingerprint);
                      return (
                        <div key={w.warningFingerprint} className="validation-warning-item">
                          <span style={{ fontSize: 'var(--text-xs)', fontWeight: 600, color: '#744210' }}>
                            [{w.code}]: {w.employeeName}
                          </span>
                          <span style={{ fontSize: '11px', color: '#975a16' }}>
                            Minutos planificados: {w.plannedMinutes}m / Umbral: {w.thresholdMinutes}m (Exceso: +{w.excessMinutes}m)
                          </span>
                          <label className="validation-warning-ack">
                            <input
                              type="checkbox"
                              checked={isAcked}
                              onChange={() => handleToggleWarningAck(w.warningFingerprint)}
                              disabled={isSubmitting}
                            />
                            <span>Confirmo y asumo esta advertencia operativa</span>
                          </label>
                        </div>
                      );
                    })}
                  </div>
                </div>
              )}

              {/* Validación limpia */}
              {!hasBlockers && !hasWarnings && (
                <div className="validation-box validation-box--clean">
                  <span className="validation-box__title">
                    <IconCheck size={16} /> Validación Limpia
                  </span>
                  <span style={{ fontSize: 'var(--text-xs)', color: '#065f46' }}>
                    El colaborador cumple todas las reglas de descanso y horas semanales sin advertencias.
                  </span>
                </div>
              )}

              {/* Motivo de adjudicación */}
              <div className="config-field">
                <label htmlFor="adjudicate-reason" className="config-field__label">
                  Motivo de adjudicación {isReasonRequired ? '(Obligatorio por advertencias)' : '(Opcional)'}
                </label>
                <textarea
                  id="adjudicate-reason"
                  className="config-field__input config-field__textarea"
                  rows={2}
                  maxLength={500}
                  placeholder={
                    isReasonRequired
                      ? 'Explica la justificación operativa para autorizar la adjudicación con advertencias...'
                      : 'Observaciones de la adjudicación...'
                  }
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  disabled={isSubmitting || hasBlockers}
                  required={isReasonRequired}
                />
              </div>
            </div>
          ) : null}
        </div>

        <div className="modal-footer">
          <button
            type="button"
            className="modal-btn-cancel"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cerrar
          </button>
          <button
            type="button"
            className="open-shift-btn open-shift-btn--primary"
            onClick={handleApprove}
            disabled={!canApprove}
          >
            {isSubmitting ? 'Adjudicando...' : 'Aprobar y adjudicar turno'}
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
