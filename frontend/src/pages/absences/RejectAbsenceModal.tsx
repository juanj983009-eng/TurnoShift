import { useState, useRef, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { absenceApi } from '../../api/absenceApi';
import { ApiProblemError } from '../../types/api';
import type { AbsenceRequestResponse } from '../../types/absence';
import { ABSENCE_REASON_LABELS } from '../../types/absence';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/absenceUtils';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import { IconClose, IconAlertTriangle } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './Absences.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface RejectAbsenceModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly request: AbsenceRequestResponse;
  readonly timeZone: string;
  readonly onRejected: (rejected: AbsenceRequestResponse) => void;
}

export function RejectAbsenceModal({
  isOpen,
  onClose,
  request,
  timeZone,
  onRejected
}: RejectAbsenceModalProps) {
  const [comment, setComment] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const pendingRef = useRef<IdempotentRequestState | null>(null);

  // Resetear formulario al abrir el modal
  useEffect(() => {
    if (isOpen) {
      setComment('');
      setErrorMsg(null);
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

  if (!isOpen) return null;

  const handleReject = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    setErrorMsg(null);

    const payload = {
      comment: comment.trim() || undefined
    };

    const signature = JSON.stringify({ requestId: request.id, payload, action: 'REJECT' });
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const rejected = await absenceApi.rejectAbsenceRequest(request.id, payload, key);
      pendingRef.current = null;
      onRejected(rejected);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setErrorMsg(err.detail || `Error (${err.code}): No se pudo rechazar la solicitud.`);
      } else {
        setErrorMsg('Error de conexión al rechazar la solicitud.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const reasonLabel = ABSENCE_REASON_LABELS[request.reasonCode] || request.reasonCode;
  const startFormatted = `${formatDateReadable(request.startsAt, timeZone)} ${formatTimeRange(request.startsAt, request.endsAt, timeZone)}`;

  return createPortal(
    <ModalBackdrop tone="coral"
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
        aria-labelledby="reject-absence-title"
      >
        <div className="catalog-dialog__header">
          <div className="catalog-dialog__header-title">
            <span className="catalog-dialog__icon" style={{ background: '#ffe4e6', color: '#9f1239' }} aria-hidden="true">
              <IconAlertTriangle size={20} />
            </span>
            <div style={{ flex: 1, minWidth: 0 }}>
              <h2 id="reject-absence-title">Rechazar solicitud de ausencia</h2>
              <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
                Deniega la solicitud indicando el motivo o justificación para el colaborador.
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

        <form onSubmit={handleReject} className="catalog-dialog__form">
          {errorMsg && (
            <div className="alert-banner alert-banner--error" role="alert">
              <IconAlertTriangle size={16} />
              <span>{errorMsg}</span>
            </div>
          )}

          <div className="absence-card__dates">
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Colaborador:</span>
              <span><strong>{request.employeeDisplayName || 'Colaborador'}</strong> {request.employeeCode && `(${request.employeeCode})`}</span>
            </div>
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Motivo:</span>
              <span><strong>{reasonLabel}</strong></span>
            </div>
            <div className="absence-card__date-row">
              <span className="absence-card__date-label">Periodo:</span>
              <span>{startFormatted}</span>
            </div>
            {request.vacationBreakdown && request.vacationBreakdown.length > 0 && (
              <div className="absence-card__date-row" style={{ alignItems: 'flex-start' }}>
                <span className="absence-card__date-label">Desglose anual:</span>
                <div style={{ display: 'inline-flex', gap: '6px', flexWrap: 'wrap' }}>
                  {request.vacationBreakdown.map((b) => (
                    <span key={b.periodYear} className="badge-neutral" style={{ padding: '2px 8px', borderRadius: '4px', fontSize: '11px' }}>
                      {b.periodYear}: <strong>{b.daysRequested} {b.daysRequested === 1 ? 'día' : 'días'}</strong>
                    </span>
                  ))}
                </div>
              </div>
            )}
            {request.explanation && (
              <div className="absence-card__date-row">
                <span className="absence-card__date-label">Explicación:</span>
                <span style={{ fontStyle: 'italic' }}>{request.explanation}</span>
              </div>
            )}
          </div>

          <div className="form-group" style={{ marginTop: 'var(--space-3)' }}>
            <label htmlFor="reject-comment" className="form-label">
              Motivo del rechazo (opcional)
            </label>
            <textarea
              id="reject-comment"
              className="form-textarea"
              rows={3}
              maxLength={500}
              placeholder="Indica al colaborador la razón del rechazo..."
              value={comment}
              onChange={(e) => setComment(e.target.value)}
              disabled={isSubmitting}
            />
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
              className="btn btn--danger"
              disabled={isSubmitting}
            >
              {isSubmitting ? 'Rechazando...' : 'Confirmar rechazo'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
