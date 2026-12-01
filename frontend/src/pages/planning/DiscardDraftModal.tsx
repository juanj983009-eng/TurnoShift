import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { IconClose, IconAlertTriangle } from '../../components/common/Icons';

interface DiscardDraftModalProps {
  readonly isOpen: boolean;
  readonly isSubmitting: boolean;
  readonly onClose: () => void;
  readonly onConfirm: () => Promise<void>;
}

export function DiscardDraftModal({
  isOpen,
  isSubmitting,
  onClose,
  onConfirm
}: DiscardDraftModalProps) {
  if (!isOpen) return null;

  return (
    <ModalBackdrop tone="coral" className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="discard-draft-title">
      <div className="planning-modal">
        <div className="planning-modal__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconAlertTriangle size={18} />
          </ModalHeaderIcon>
          <h2 id="discard-draft-title" className="planning-modal__title">Descartar Borrador</h2>
        </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="planning-modal__body">
          <div className="planning-alert planning-alert--error">
            <div className="planning-alert__icon">
              <IconAlertTriangle size={20} />
            </div>
            <div className="planning-alert__content">
              <div className="planning-alert__title">Acción irreversible</div>
              Esta acción descartará el borrador actual. Los turnos asignados que no hayan sido publicados
              se perderán y la semana volverá a su estado anterior.
            </div>
          </div>
          <p className="my-schedule__state-desc" style={{ maxWidth: '100%' }}>
            ¿Estás seguro de que deseas descartar este borrador de planificación?
          </p>
        </div>

        <div className="planning-modal__footer">
          <button
            type="button"
            className="planning-btn planning-btn--secondary"
            onClick={onClose}
            disabled={isSubmitting}
          >
            Cancelar
          </button>
          <button
            type="button"
            className="planning-btn planning-btn--danger"
            onClick={onConfirm}
            disabled={isSubmitting}
          >
            {isSubmitting ? 'Descartando...' : 'Sí, descartar borrador'}
          </button>
        </div>
      </div>
    </ModalBackdrop>
  );
}
