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

interface RejectOpenShiftClaimModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly claim: OpenShiftClaimResponse;
  readonly candidateName: string;
  readonly onClaimRejected: (updatedClaim: OpenShiftClaimResponse) => void;
}

export function RejectOpenShiftClaimModal({
  isOpen,
  onClose,
  claim,
  candidateName,
  onClaimRejected
}: RejectOpenShiftClaimModalProps) {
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
      const updated = await openShiftApi.rejectClaim(claim.id, payload, key);
      pendingRef.current = null;
      onClaimRejected(updated);
      onClose();
    } catch (err) {
      pendingRef.current = handleIdempotencyError(pendingRef.current, err);
      if (err instanceof ApiProblemError) {
        setErrorMsg(err.detail || `Error (${err.code}): No se pudo rechazar la postulación.`);
      } else {
        setErrorMsg('Error de red al rechazar la postulación.');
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
        aria-labelledby="reject-claim-title"
      >
        <div className="modal-header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconClose size={18} />
          </ModalHeaderIcon>
          <div style={{ flex: 1, minWidth: 0 }}>
            <h2 id="reject-claim-title" className="modal-title">
              Rechazar postulación
            </h2>
            <p style={{ margin: 0, fontSize: 11, color: 'var(--muted)', lineHeight: 1.4 }}>
              Se denegará la postulación de <strong>{candidateName}</strong>. Esta acción es definitiva para este turno.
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
              <label htmlFor="reject-reason" className="config-field__label">
                Motivo del rechazo (opcional)
              </label>
              <textarea
                id="reject-reason"
                className="config-field__input config-field__textarea"
                rows={3}
                maxLength={500}
                placeholder="Indica el motivo por el cual no se aprueba la postulación..."
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                disabled={isSubmitting}
              />
              <p className="config-field__helper">Este motivo quedará visible en el historial del colaborador.</p>
            </div>
          </div>

          <div className="modal-footer">
            <button
              type="button"
              className="modal-btn-cancel"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="open-shift-btn open-shift-btn--danger"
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
