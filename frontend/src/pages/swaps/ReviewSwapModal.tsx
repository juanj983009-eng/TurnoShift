import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef, useCallback } from 'react';
import { swapApi } from '../../api/swapApi';
import { ApiProblemError } from '../../types/api';
import type { SwapDetailResponse, SwapApprovalPreviewResponse, SwapStatus, SwapShiftItem } from '../../types/swap';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatTimeRange } from '../../utils/dateUtils';
import { IconClose, IconAlertTriangle, IconCheck, IconRefresh, IconClock } from '../../components/common/Icons';
import './Swaps.css';

interface ReviewSwapModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly swap: SwapDetailResponse | null;
  readonly timeZone: string;
  readonly onSwapResolved: () => void;
}

const SWAP_STATUS_LABELS: Record<SwapStatus, string> = {
  PENDIENTE_COMPANERO: 'Pendiente del compañero',
  PENDIENTE_SUPERVISOR: 'Pendiente de revisión',
  APROBADA: 'Aprobada',
  RECHAZADA: 'Rechazada',
  CANCELADA: 'Cancelada',
  VENCIDA: 'Vencida',
  INVALIDADA: 'Invalidada'
};

const KNOWN_INVALIDATION_REASONS: Record<string, string> = {
  SWAP_INVALIDATED: 'Uno de los turnos involucrados fue modificado o reasignado después de crear la solicitud.',
  ASSIGNMENT_MODIFIED: 'Uno de los turnos del intercambio cambió respecto a la versión original.',
  SHIFT_MODIFIED: 'Uno de los turnos del intercambio cambió respecto a la versión original.',
  SCHEDULE_REPUBLISHED: 'El horario fue republicado y la solicitud quedó desactualizada.',
  SWAP_EXPIRED: 'La solicitud superó su fecha límite de vigencia o uno de los turnos ya comenzó.',
  SWAP_NOT_PENDING: 'La solicitud ya fue resuelta o dejó de estar pendiente.',
  MIN_REST_VIOLATION: 'El intercambio incumpliría el descanso mínimo obligatorio entre turnos.',
  MINIMUM_REST_VIOLATION: 'El intercambio incumpliría el descanso mínimo obligatorio entre turnos.',
  SHIFT_OVERLAP: 'El intercambio generaría un solapamiento con otro turno programado.',
  CERTIFICATION_MISSING: 'Una de las personas no cuenta con la certificación vigente requerida para el puesto.',
  SITE_AUTHORIZATION_MISSING: 'Una de las personas no está autorizada para cubrir turnos en esa sede.'
};

export function formatFullDateWithYear(isoUtcOrDate: string, timeZone: string): string {
  try {
    const d = isoUtcOrDate.includes('T')
      ? new Date(isoUtcOrDate)
      : new Date(`${isoUtcOrDate}T12:00:00Z`);
    const formatted = new Intl.DateTimeFormat('es-ES', {
      timeZone,
      weekday: 'long',
      day: 'numeric',
      month: 'long',
      year: 'numeric'
    }).format(d);
    return formatted.charAt(0).toUpperCase() + formatted.slice(1);
  } catch {
    return isoUtcOrDate.slice(0, 10);
  }
}

export function formatExpirationDateTime(isoUtc: string, timeZone: string): string {
  try {
    return new Intl.DateTimeFormat('es-ES', {
      timeZone,
      day: '2-digit',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false
    }).format(new Date(isoUtc));
  } catch {
    return isoUtc.slice(0, 16).replace('T', ' ');
  }
}

export function explainSwapInvalidation(code: string | null | undefined, fallbackDetail: string | null | undefined): string {
  const normalized = code?.trim().toUpperCase();
  if (normalized && KNOWN_INVALIDATION_REASONS[normalized]) {
    return KNOWN_INVALIDATION_REASONS[normalized];
  }
  if (fallbackDetail && fallbackDetail.trim().length > 0) {
    return fallbackDetail.trim();
  }
  return 'La solicitud ya no cumple las condiciones actuales del cuadrante.';
}

export function checkSwapTemporalValidity(
  swap: Pick<SwapDetailResponse, 'status' | 'expiresAt' | 'sourceShift' | 'targetShift'>,
  timeZone: string,
  nowMs: number = Date.now()
) {
  const expiresMs = swap.expiresAt ? Date.parse(swap.expiresAt) : Number.NaN;
  const sourceStartMs = swap.sourceShift?.startsAt ? Date.parse(swap.sourceShift.startsAt) : Number.NaN;
  const targetStartMs = swap.targetShift?.startsAt ? Date.parse(swap.targetShift.startsAt) : Number.NaN;

  const isExpiredByTime = Number.isFinite(expiresMs) && expiresMs <= nowMs;
  const isShiftStarted =
    (Number.isFinite(sourceStartMs) && sourceStartMs <= nowMs) ||
    (Number.isFinite(targetStartMs) && targetStartMs <= nowMs);

  let temporalReason: string | null = null;
  if (isShiftStarted) {
    temporalReason = `Uno de los turnos involucrados ya comenzó (${timeZone}), por lo que la solicitud venció y no puede aprobarse.`;
  } else if (isExpiredByTime) {
    temporalReason = `La solicitud venció el ${formatExpirationDateTime(swap.expiresAt, timeZone)} (${timeZone}) y ya no puede procesarse.`;
  }

  return {
    isExpiredByTime,
    isShiftStarted,
    isTemporallyClosed: isExpiredByTime || isShiftStarted,
    temporalReason
  };
}

export function getSwapReviewState(
  swap: Pick<SwapDetailResponse, 'status' | 'expiresAt' | 'sourceShift' | 'targetShift' | 'resolutionCode' | 'resolutionNote' | 'availableActions'>,
  preview: SwapApprovalPreviewResponse | null,
  _previewError: ApiProblemError | null = null,
  timeZone: string = 'UTC',
  nowMs: number = Date.now()
) {
  const temporal = checkSwapTemporalValidity(swap, timeZone, nowMs);
  const isTerminalStatus = swap.status !== 'PENDIENTE_SUPERVISOR';
  const isTemporallyBlocked = swap.status === 'PENDIENTE_SUPERVISOR' && temporal.isTemporallyClosed;
  const hasBlockingConflicts = preview !== null && !preview.canProceed;

  const isClosedOrInvalidated = isTerminalStatus || isTemporallyBlocked;
  const canReject = !isClosedOrInvalidated && swap.availableActions.includes('REJECT');
  const canApproveFlag = !isClosedOrInvalidated && swap.availableActions.includes('APPROVE');

  let invalidationDetail: string | null = null;
  if (isTemporallyBlocked) {
    invalidationDetail = temporal.temporalReason;
  } else if (isTerminalStatus) {
    invalidationDetail = explainSwapInvalidation(swap.resolutionCode, swap.resolutionNote);
  } else if (hasBlockingConflicts && preview.blockers.length > 0) {
    invalidationDetail = explainSwapInvalidation(preview.blockers[0].code, preview.blockers[0].message);
  }

  const effectiveStatus: SwapStatus = isTemporallyBlocked ? 'VENCIDA' : swap.status;

  return {
    isClosedOrInvalidated,
    isTemporallyBlocked,
    hasBlockingConflicts,
    isInvalidated: isClosedOrInvalidated || hasBlockingConflicts,
    canReject,
    canApproveFlag,
    invalidationDetail,
    effectiveStatus,
    temporal
  };
}

function renderIncomingShiftSummary(shift: SwapShiftItem | null, timeZone: string) {
  if (!shift) {
    return <span className="review-swap-card__receives-empty">Sin detalle de turno</span>;
  }
  return (
    <span className="review-swap-card__receives-detail">
      {formatFullDateWithYear(shift.startsAt, timeZone)} · {formatTimeRange(shift.startsAt, shift.endsAt, timeZone)} ·{' '}
      <strong>{shift.positionName}</strong>
      {shift.siteName ? ` · ${shift.siteName}` : ''}
    </span>
  );
}

export function ReviewSwapModal({
  isOpen,
  onClose,
  swap,
  timeZone,
  onSwapResolved
}: ReviewSwapModalProps) {
  const [preview, setPreview] = useState<SwapApprovalPreviewResponse | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState<boolean>(false);
  const [previewError, setPreviewError] = useState<ApiProblemError | null>(null);

  const [acknowledgedFingerprints, setAcknowledgedFingerprints] = useState<Set<string>>(new Set());
  const [reason, setReason] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [actionError, setActionError] = useState<ApiProblemError | null>(null);
  const [rejectingMode, setRejectingMode] = useState<boolean>(false);

  const pendingRef = useRef<{ operation: 'approve' | 'reject'; signature: string; key: string } | null>(null);

  const loadPreview = useCallback((targetSwap: SwapDetailResponse) => {
    const temporal = checkSwapTemporalValidity(targetSwap, timeZone);
    if (targetSwap.status !== 'PENDIENTE_SUPERVISOR' || temporal.isTemporallyClosed) {
      setIsLoadingPreview(false);
      setPreview(null);
      setPreviewError(null);
      return;
    }

    setIsLoadingPreview(true);
    setPreviewError(null);
    setPreview(null);

    swapApi.previewSwapApproval(targetSwap.id, { expectedVersion: targetSwap.version })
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
  }, [timeZone]);

  useEffect(() => {
    if (isOpen && swap) {
      setActionError(null);
      setAcknowledgedFingerprints(new Set());
      setReason('');
      setRejectingMode(false);
      pendingRef.current = null;
      loadPreview(swap);
    }
  }, [isOpen, swap, loadPreview]);

  if (!isOpen || !swap) return null;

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

  const handleApprove = async () => {
    if (!preview || isSubmitting) return;
    const payload = {
      expectedVersion: swap.version,
      validationFingerprint: preview.validationFingerprint,
      reason: reason.trim() || undefined,
      acknowledgedWarningFingerprints: Array.from(acknowledgedFingerprints).sort()
    };
    const signature = JSON.stringify({ id: swap.id, payload });
    const pending = pendingRef.current;
    const key = pending?.operation === 'approve' && pending.signature === signature ? pending.key : generateIdempotencyKey();
    pendingRef.current = { operation: 'approve', signature, key };
    setIsSubmitting(true);
    setActionError(null);

    try {
      await swapApi.approveSwap(swap.id, payload, key);
      pendingRef.current = null;
      onSwapResolved();
      onClose();
    } catch (err) {
      if (!(err instanceof ApiProblemError) || !err.isNetworkError) pendingRef.current = null;
      if (err instanceof ApiProblemError) {
        setActionError(err);
      } else {
        setActionError(ApiProblemError.createNetworkError());
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleReject = async () => {
    if (!reason.trim() || isSubmitting) {
      return;
    }
    const payload = { expectedVersion: swap.version, reason: reason.trim() };
    const signature = JSON.stringify({ id: swap.id, payload });
    const pending = pendingRef.current;
    const key = pending?.operation === 'reject' && pending.signature === signature ? pending.key : generateIdempotencyKey();
    pendingRef.current = { operation: 'reject', signature, key };
    setIsSubmitting(true);
    setActionError(null);

    try {
      await swapApi.rejectSwap(swap.id, payload, key);
      pendingRef.current = null;
      onSwapResolved();
      onClose();
    } catch (err) {
      if (!(err instanceof ApiProblemError) || !err.isNetworkError) pendingRef.current = null;
      if (err instanceof ApiProblemError) {
        setActionError(err);
      } else {
        setActionError(ApiProblemError.createNetworkError());
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const {
    isClosedOrInvalidated,
    hasBlockingConflicts,
    canReject,
    canApproveFlag,
    invalidationDetail,
    effectiveStatus,
    temporal
  } = getSwapReviewState(swap, preview, previewError, timeZone);

  const allWarningsAcknowledged = preview
    ? preview.warnings.every((w) => acknowledgedFingerprints.has(w.warningFingerprint))
    : false;

  const isPreviewFresh =
    preview !== null &&
    preview.swapId === swap.id &&
    preview.version === swap.version;

  const canApprove =
    !isClosedOrInvalidated &&
    !isLoadingPreview &&
    previewError === null &&
    canApproveFlag &&
    isPreviewFresh &&
    preview.canProceed &&
    allWarningsAcknowledged &&
    (!preview.requirements.reasonRequired || reason.trim().length > 0);

  const statusLabel = SWAP_STATUS_LABELS[effectiveStatus] ?? effectiveStatus;
  const expirationLabel = swap.expiresAt
    ? `${temporal.isTemporallyClosed || effectiveStatus === 'VENCIDA' ? 'Venció' : 'Vence'} el ${formatExpirationDateTime(swap.expiresAt, timeZone)}`
    : null;

  return (
    <ModalBackdrop
      tone="violet"
      className="planning-modal-backdrop"
      onClose={() => {
        if (!isSubmitting) onClose();
      }}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isSubmitting) onClose();
      }}
      role="presentation"
    >
      <div
        className="planning-modal review-swap-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="review-swap-title"
      >
        <div className="planning-modal__header review-swap-modal__header">
          <div className="modal-header__heading">
            <ModalHeaderIcon>
              <IconRefresh size={18} />
            </ModalHeaderIcon>
            <div className="review-swap-modal__title-wrap">
              <div className="review-swap-modal__title-row">
                <h2 id="review-swap-title" className="planning-modal__title">
                  Revisar solicitud de intercambio
                </h2>
                <span className={`review-swap-status-badge review-swap-status-badge--${effectiveStatus.toLowerCase()}`}>
                  {statusLabel}
                </span>
              </div>
              {expirationLabel && (
                <div className="review-swap-modal__subtitle">
                  <IconClock size={13} aria-hidden="true" />
                  <span>{expirationLabel} ({timeZone})</span>
                </div>
              )}
            </div>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <div className="planning-modal__body review-swap-modal__body">
          {/* Comparación equilibrada de turnos */}
          <section className="review-swap-comparison" aria-label="Comparación de turnos del intercambio">
            <article className="review-swap-card">
              <div className="review-swap-card__header">
                <span className="review-swap-card__role">Solicitante</span>
                <strong className="review-swap-card__person">{swap.requesterName}</strong>
              </div>

              {swap.sourceShift && (
                <div className="review-swap-card__shift">
                  <span className="review-swap-card__section-label">Turno actual (cede)</span>
                  <span className="review-swap-card__date">
                    {formatFullDateWithYear(swap.sourceShift.startsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__time">
                    {formatTimeRange(swap.sourceShift.startsAt, swap.sourceShift.endsAt, timeZone)}
                  </span>
                  <div className="review-swap-card__meta">
                    <span className="review-swap-card__position">{swap.sourceShift.positionName}</span>
                    {swap.sourceShift.siteName && (
                      <span className="review-swap-card__site">{swap.sourceShift.siteName}</span>
                    )}
                  </div>
                </div>
              )}

              <div className="review-swap-card__receives">
                <span className="review-swap-card__receives-label">Recibirá tras aprobar</span>
                {renderIncomingShiftSummary(swap.targetShift, timeZone)}
              </div>
            </article>

            <div className="review-swap-comparison__arrow" aria-hidden="true" title="Intercambio mutuo">
              <IconRefresh size={16} />
            </div>

            <article className="review-swap-card">
              <div className="review-swap-card__header">
                <span className="review-swap-card__role">Destinatario</span>
                <strong className="review-swap-card__person">{swap.recipientName}</strong>
              </div>

              {swap.targetShift && (
                <div className="review-swap-card__shift">
                  <span className="review-swap-card__section-label">Turno actual (cede)</span>
                  <span className="review-swap-card__date">
                    {formatFullDateWithYear(swap.targetShift.startsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__time">
                    {formatTimeRange(swap.targetShift.startsAt, swap.targetShift.endsAt, timeZone)}
                  </span>
                  <div className="review-swap-card__meta">
                    <span className="review-swap-card__position">{swap.targetShift.positionName}</span>
                    {swap.targetShift.siteName && (
                      <span className="review-swap-card__site">{swap.targetShift.siteName}</span>
                    )}
                  </div>
                </div>
              )}

              <div className="review-swap-card__receives">
                <span className="review-swap-card__receives-label">Recibirá tras aprobar</span>
                {renderIncomingShiftSummary(swap.sourceShift, timeZone)}
              </div>
            </article>
          </section>

          {/* Errores al ejecutar acción (aprobar/rechazar) */}
          {actionError && (
            <div className="review-swap-validation review-swap-validation--error" role="alert">
              <IconAlertTriangle size={18} className="review-swap-validation__icon" />
              <div className="review-swap-validation__content">
                <strong className="review-swap-validation__title">{actionError.title}</strong>
                <p className="review-swap-validation__detail">{actionError.detail}</p>
              </div>
            </div>
          )}

          {/* Bloque integrado de estado y validación */}
          {!rejectingMode && (
            <section className="review-swap-validation-panel" aria-label="Resultado de validación">
              {isClosedOrInvalidated ? (
                <div className="review-swap-validation review-swap-validation--danger" role="alert">
                  <IconAlertTriangle size={18} className="review-swap-validation__icon" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">
                      {effectiveStatus === 'VENCIDA'
                        ? 'Esta solicitud venció y no puede aprobarse'
                        : 'Este intercambio ya no puede procesarse'}
                    </strong>
                    {invalidationDetail && (
                      <p className="review-swap-validation__detail">{invalidationDetail}</p>
                    )}
                  </div>
                </div>
              ) : isLoadingPreview ? (
                <div className="review-swap-validation review-swap-validation--loading" role="status" aria-live="polite">
                  <span className="app-loading-spinner" aria-hidden="true" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">Validando compatibilidad del intercambio…</strong>
                    <p className="review-swap-validation__detail">
                      Comprobando el cuadrante publicado vigente, descansos, solapamientos, sede y certificaciones.
                    </p>
                  </div>
                </div>
              ) : previewError ? (
                <div className="review-swap-validation review-swap-validation--error" role="alert">
                  <IconAlertTriangle size={18} className="review-swap-validation__icon" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">
                      No se pudo completar la validación ({previewError.title})
                    </strong>
                    <p className="review-swap-validation__detail">
                      {previewError.detail || 'Ocurrió un error al consultar la simulación previa en el servidor.'}
                    </p>
                    <div className="review-swap-validation__retry">
                      <button
                        type="button"
                        className="modal-btn-cancel review-swap-modal__btn"
                        onClick={() => loadPreview(swap)}
                        disabled={isSubmitting}
                      >
                        Reintentar validación
                      </button>
                    </div>
                  </div>
                </div>
              ) : hasBlockingConflicts && preview ? (
                <div className="review-swap-validation review-swap-validation--danger" role="alert">
                  <IconAlertTriangle size={18} className="review-swap-validation__icon" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">
                      Conflictos detectados que impiden aprobar
                    </strong>
                    <ul className="review-swap-validation__list">
                      {preview.blockers.map((blocker, idx) => (
                        <li key={`${blocker.code}-${idx}`}>
                          {explainSwapInvalidation(blocker.code, blocker.message)}
                        </li>
                      ))}
                    </ul>
                  </div>
                </div>
              ) : isPreviewFresh && preview.canProceed && preview.warnings.length > 0 ? (
                <div className="review-swap-validation review-swap-validation--warning" role="status">
                  <IconAlertTriangle size={18} className="review-swap-validation__icon" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">
                      Advertencias operativas (requieren confirmación explícita)
                    </strong>
                    <p className="review-swap-validation__detail">
                      No hay bloqueos duros en los turnos publicados evaluados, pero debes reconocer cada advertencia e indicar una justificación para aprobar.
                    </p>
                    <div className="review-swap-warnings">
                      {preview.warnings.map((w) => (
                        <label key={w.warningFingerprint} className="planning-checkbox-row">
                          <input
                            type="checkbox"
                            checked={acknowledgedFingerprints.has(w.warningFingerprint)}
                            onChange={() => handleToggleWarningAck(w.warningFingerprint)}
                          />
                          <span>
                            [{w.code}] {w.employeeName}: {w.excessMinutes} min en exceso sobre el umbral de {w.thresholdMinutes} min semanales.
                          </span>
                        </label>
                      ))}
                    </div>
                    {preview.requirements.reasonRequired && (
                      <div className="planning-form-group" style={{ marginTop: 8 }}>
                        <label htmlFor="swap-approve-reason" className="planning-form-label">
                          Justificación de la aprobación con advertencias (obligatoria):
                        </label>
                        <textarea
                          id="swap-approve-reason"
                          className="planning-form-input"
                          style={{ minHeight: 68 }}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                          placeholder="Indica la justificación operativa para permitir el exceso..."
                        />
                      </div>
                    )}
                  </div>
                </div>
              ) : isPreviewFresh && preview.canProceed && preview.warnings.length === 0 ? (
                <div className="review-swap-validation review-swap-validation--success" role="status">
                  <IconCheck size={18} className="review-swap-validation__icon" />
                  <div className="review-swap-validation__content">
                    <strong className="review-swap-validation__title">
                      Sin conflictos en el cuadrante publicado actual
                    </strong>
                    <p className="review-swap-validation__detail">
                      Simulación completada sobre las semanas publicadas afectadas: cumple con las reglas vigentes de descanso, solapamiento, sede y certificaciones.
                    </p>
                  </div>
                </div>
              ) : null}
            </section>
          )}

          {/* Modo rechazo con motivo obligatorio (RN-039) */}
          {rejectingMode && (
            <div className="planning-form-group">
              <label htmlFor="swap-reject-reason" className="planning-form-label">
                Motivo obligatorio de rechazo por el supervisor (RN-039):
              </label>
              <textarea
                id="swap-reject-reason"
                className="planning-form-input"
                style={{ minHeight: 88 }}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Explica la causa organizativa o de servicio para denegar el intercambio..."
                required
                autoFocus
              />
            </div>
          )}
        </div>

        <div className="planning-modal__footer review-swap-modal__footer">
          {rejectingMode ? (
            <>
              <button
                type="button"
                className="modal-btn-cancel review-swap-modal__btn"
                onClick={() => setRejectingMode(false)}
                disabled={isSubmitting}
              >
                Volver
              </button>
              <button
                type="button"
                className="swap-btn swap-btn--danger review-swap-modal__btn"
                onClick={handleReject}
                disabled={isSubmitting || !reason.trim()}
              >
                {isSubmitting ? 'Procesando rechazo…' : 'Confirmar rechazo'}
              </button>
            </>
          ) : isClosedOrInvalidated ? (
            <button
              type="button"
              className="modal-btn-cancel review-swap-modal__btn"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cerrar
            </button>
          ) : (
            <>
              <button
                type="button"
                className="modal-btn-cancel review-swap-modal__btn"
                onClick={onClose}
                disabled={isSubmitting}
              >
                Cancelar
              </button>
              <div className="review-swap-modal__actions">
                {canReject && (
                  <button
                    type="button"
                    className="review-swap-btn-reject-secondary review-swap-modal__btn"
                    onClick={() => setRejectingMode(true)}
                    disabled={isSubmitting}
                  >
                    Rechazar
                  </button>
                )}
                {canApproveFlag && (
                  <button
                    type="button"
                    className="config-btn-save review-swap-modal__btn"
                    onClick={handleApprove}
                    disabled={isSubmitting || !canApprove}
                  >
                    {isSubmitting ? 'Aprobando…' : 'Aprobar intercambio'}
                  </button>
                )}
              </div>
            </>
          )}
        </div>
      </div>
    </ModalBackdrop>
  );
}
