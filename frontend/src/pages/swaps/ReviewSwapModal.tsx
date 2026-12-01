import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import { swapApi } from '../../api/swapApi';
import { ApiProblemError } from '../../types/api';
import type { SwapDetailResponse, SwapApprovalPreviewResponse, SwapStatus } from '../../types/swap';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import { IconClose, IconAlertTriangle, IconCheck, IconRefresh } from '../../components/common/Icons';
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
  SWAP_EXPIRED: 'La solicitud superó su fecha límite de vigencia.',
  SWAP_NOT_PENDING: 'La solicitud ya fue resuelta o dejó de estar pendiente.',
  MIN_REST_VIOLATION: 'El intercambio incumpliría el descanso mínimo obligatorio entre turnos.',
  SHIFT_OVERLAP: 'El intercambio generaría un solapamiento con otro turno programado.',
  CERTIFICATION_MISSING: 'Una de las personas no cuenta con la certificación vigente requerida para el puesto.',
  SITE_AUTHORIZATION_MISSING: 'Una de las personas no está autorizada para cubrir turnos en esa sede.'
};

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

export function getSwapReviewState(
  swap: Pick<SwapDetailResponse, 'status' | 'resolutionCode' | 'resolutionNote' | 'availableActions'>,
  preview: SwapApprovalPreviewResponse | null,
  previewError: ApiProblemError | null
) {
  const isInvalidated =
    swap.status === 'INVALIDADA' ||
    swap.status === 'VENCIDA' ||
    swap.status === 'CANCELADA' ||
    swap.status === 'RECHAZADA' ||
    swap.status === 'APROBADA' ||
    previewError !== null ||
    (preview !== null && !preview.canProceed);

  const canReject = swap.availableActions.includes('REJECT');
  const canApproveFlag = swap.availableActions.includes('APPROVE');

  let invalidationDetail: string | null = null;
  if (isInvalidated) {
    if (preview && preview.blockers.length > 0) {
      invalidationDetail = explainSwapInvalidation(preview.blockers[0].code, preview.blockers[0].message);
    } else if (previewError) {
      invalidationDetail = explainSwapInvalidation(previewError.code, previewError.detail);
    } else {
      invalidationDetail = explainSwapInvalidation(swap.resolutionCode, swap.resolutionNote);
    }
  }

  return {
    isInvalidated,
    canReject,
    canApproveFlag,
    invalidationDetail
  };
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

  useEffect(() => {
    if (isOpen && swap) {
      setIsLoadingPreview(true);
      setPreviewError(null);
      setActionError(null);
      setPreview(null);
      setAcknowledgedFingerprints(new Set());
      setReason('');
      setRejectingMode(false);
      pendingRef.current = null;

      swapApi.previewSwapApproval(swap.id, { expectedVersion: swap.version })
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
  }, [isOpen, swap]);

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

  const { isInvalidated, canReject, canApproveFlag, invalidationDetail } = getSwapReviewState(
    swap,
    preview,
    previewError
  );

  const allWarningsAcknowledged = preview
    ? preview.warnings.every((w) => acknowledgedFingerprints.has(w.warningFingerprint))
    : false;

  const canApprove =
    !isInvalidated &&
    canApproveFlag &&
    preview !== null &&
    preview.canProceed &&
    allWarningsAcknowledged &&
    (!preview.requirements.reasonRequired || reason.trim().length > 0);

  const statusLabel = SWAP_STATUS_LABELS[swap.status] ?? swap.status;

  return (
    <ModalBackdrop
      tone="blue"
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
            <div className="review-swap-modal__title-row">
              <h2 id="review-swap-title" className="planning-modal__title">
                Revisar solicitud de intercambio
              </h2>
              <span className={`review-swap-status-badge review-swap-status-badge--${swap.status.toLowerCase()}`}>
                {statusLabel}
              </span>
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
          {/* Aviso de solicitud invalidada antes de la comparación */}
          {isInvalidated && (
            <div className="review-swap-invalidated" role="alert">
              <IconAlertTriangle size={18} className="review-swap-invalidated__icon" />
              <div className="review-swap-invalidated__content">
                <strong className="review-swap-invalidated__title">
                  Este intercambio ya no se puede aprobar
                </strong>
                {invalidationDetail && (
                  <p className="review-swap-invalidated__detail">{invalidationDetail}</p>
                )}
              </div>
            </div>
          )}

          {/* Comparación de turnos */}
          <div className="review-swap-comparison">
            <div className="review-swap-card">
              <span className="review-swap-card__role">Solicitante</span>
              <strong className="review-swap-card__person">{swap.requesterName}</strong>
              {swap.sourceShift && (
                <div className="review-swap-card__shift">
                  <span className="review-swap-card__date">
                    {formatDateReadable(swap.sourceShift.startsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__time">
                    {formatTimeRange(swap.sourceShift.startsAt, swap.sourceShift.endsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__position">{swap.sourceShift.positionName}</span>
                </div>
              )}
            </div>

            <div className="review-swap-comparison__arrow" aria-hidden="true">
              <IconRefresh size={16} />
            </div>

            <div className="review-swap-card">
              <span className="review-swap-card__role">Destinatario</span>
              <strong className="review-swap-card__person">{swap.recipientName}</strong>
              {swap.targetShift && (
                <div className="review-swap-card__shift">
                  <span className="review-swap-card__date">
                    {formatDateReadable(swap.targetShift.startsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__time">
                    {formatTimeRange(swap.targetShift.startsAt, swap.targetShift.endsAt, timeZone)}
                  </span>
                  <span className="review-swap-card__position">{swap.targetShift.positionName}</span>
                </div>
              )}
            </div>
          </div>

          {/* Errores de acción */}
          {actionError && (
            <div className="planning-conflict-alert" role="alert">
              <IconAlertTriangle size={18} />
              <div>
                <strong>{actionError.title}:</strong> {actionError.detail}
              </div>
            </div>
          )}

          {/* Carga de simulación */}
          {isLoadingPreview && (
            <div className="review-swap-loading">
              <span className="app-loading-spinner" aria-hidden="true" />
              <span>Validando reglas de descanso, cobertura y solapamiento...</span>
            </div>
          )}

          {/* Modo rechazo con motivo obligatorio (RN-039) */}
          {rejectingMode ? (
            <div className="planning-form-group">
              <label htmlFor="swap-reject-reason" className="planning-form-label">
                Motivo obligatorio de rechazo por el supervisor (RN-039):
              </label>
              <textarea
                id="swap-reject-reason"
                className="planning-form-input"
                style={{ minHeight: 80 }}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Explica la causa organizativa o de servicio para denegar el intercambio..."
                required
                autoFocus
              />
            </div>
          ) : (
            !isInvalidated && preview && (
              <>
                {preview.warnings.length > 0 && (
                  <div className="review-swap-warnings">
                    <span className="planning-form-label">
                      Advertencias operativas (requieren reconocimiento explícito):
                    </span>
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
                )}

                {preview.requirements.reasonRequired && (
                  <div className="planning-form-group">
                    <label htmlFor="swap-approve-reason" className="planning-form-label">
                      Justificación de la aprobación con advertencias (obligatoria):
                    </label>
                    <textarea
                      id="swap-approve-reason"
                      className="planning-form-input"
                      style={{ minHeight: 64 }}
                      value={reason}
                      onChange={(e) => setReason(e.target.value)}
                      placeholder="Indica la justificación operativa para permitir el exceso..."
                    />
                  </div>
                )}

                {preview.canProceed && preview.warnings.length === 0 && (
                  <div className="planning-success-banner">
                    <IconCheck size={18} />
                    <span>Validación sin conflictos. El intercambio cumple con todas las reglas de descanso y solapamiento.</span>
                  </div>
                )}
              </>
            )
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
          ) : isInvalidated ? (
            <>
              <button
                type="button"
                className="modal-btn-cancel review-swap-modal__btn"
                onClick={onClose}
                disabled={isSubmitting}
              >
                Cerrar
              </button>
              {canReject && (
                <button
                  type="button"
                  className="review-swap-btn-reject-secondary review-swap-modal__btn"
                  onClick={() => setRejectingMode(true)}
                  disabled={isSubmitting}
                >
                  Rechazar solicitud
                </button>
              )}
            </>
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
            </>
          )}
        </div>
      </div>
    </ModalBackdrop>
  );
}
