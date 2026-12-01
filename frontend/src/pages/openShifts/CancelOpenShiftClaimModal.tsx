import { useState, useRef, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { openShiftApi } from '../../api/openShiftApi';
import { ApiProblemError } from '../../types/api';
import type { OpenShiftClaimResponse } from '../../types/openShift';
import {
  resolveIdempotencyKey,
  handleIdempotencyError,
  type IdempotentRequestState
} from '../../utils/openShiftUtils';
import { IconClose, IconAlertTriangle } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import './OpenShifts.css';
import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';

interface CancelOpenShiftClaimModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly claim: OpenShiftClaimResponse;
  readonly onClaimCancelled: (cancelledClaim: OpenShiftClaimResponse) => void;
}

export function CancelOpenShiftClaimModal({
  isOpen,
  onClose,
  claim,
  onClaimCancelled
}: CancelOpenShiftClaimModalProps) {
  const [reason, setReason] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const pendingRef = useRef<IdempotentRequestState | null>(null);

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

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    setErrorMsg(null);

    const payload = {
      expectedVersion: claim.lockVersion,
      reason: reason.trim() || undefined
    };

    const signature = JSON.stringify({ claimId: claim.id, payload });
    const { state, key } = resolveIdempotencyKey(pendingRef.current, signature);
    pendingRef.current = state;

    setIsSubmitting(true);

    try {
      const updated = await openShiftApi.cancelClaim(claim.id, payload, key);
      pendingRef.current = null;
      onClaimCancelled(updated);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setErrorMsg(err.detail || `Error (${err.code}): No se pudo retirar la postulación.`);
      } else {
        setErrorMsg('Error de conexión al retirar la postulación.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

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
        className="modal-card catalog-dialog catalog-dialog--sm"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="cancel-claim-title"
      >
        <div className="modal-header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconClose size={18} />
          </ModalHeaderIcon>
          <div style={{ flex: 1, minWidth: 0 }}>
            <h2 id="cancel-claim-title" className="modal-title">
              Retirar postulación
            </h2>
            <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
              ¿Deseas retirar tu postulación a este turno? Podrás volver a postularte mientras siga disponible.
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

        <form onSubmit={handleSubmit} className="modal-form" noValidate>
          <div className="modal-body">
            {errorMsg && (
              <div className="open-shifts__banner open-shifts__banner--error" role="alert">
                <IconAlertTriangle size={18} />
                <span>{errorMsg}</span>
              </div>
            )}

            <div className="config-field">
              <label htmlFor="cancel-reason" className="config-field__label">
                Motivo del retiro (opcional)
              </label>
              <textarea
                id="cancel-reason"
                className="config-field__input config-field__textarea"
                rows={2}
                maxLength={500}
                placeholder="Indica el motivo por el cual retiras la postulación..."
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                disabled={isSubmitting}
              />
              <p className="config-field__helper">Información orientativa para el supervisor.</p>
            </div>
          </div>

          <div className="modal-footer">
            <button
              type="button"
              className="modal-btn-cancel"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Conservar postulación
            </button>
            <button
              type="submit"
              className="open-shift-btn open-shift-btn--danger"
              disabled={isSubmitting}
            >
              {isSubmitting ? 'Retirando...' : 'Confirmar retiro'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
