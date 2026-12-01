import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import { formatAttendanceTime } from '../../utils/attendanceUtils';
import { IconAlertTriangle, IconClose, IconClock, IconCoffee } from '../../components/common/Icons';

interface OpenBreakExitModalProps {
  isOpen: boolean;
  onClose: () => void;
  breakInfo: {
    breakId: string;
    breakType: string;
    breakInAt: string;
    lockVersion?: number;
  } | null;
  onEndBreakOnly: () => Promise<void>;
  onEndBreakAndClockOut: () => Promise<void>;
  isSubmitting: boolean;
  timeZone: string;
}

export function OpenBreakExitModal({
  isOpen,
  onClose,
  breakInfo,
  onEndBreakOnly,
  onEndBreakAndClockOut,
  isSubmitting,
  timeZone
}: OpenBreakExitModalProps) {
  if (!isOpen || !breakInfo) return null;

  return (
    <ModalBackdrop tone="amber" className="attendance-modal-overlay" role="dialog" aria-modal="true" aria-labelledby="open-break-exit-title">
      <div className="attendance-modal attendance-modal--compact">
        <header className="attendance-modal__header">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <span className="attendance-modal__icon attendance-modal__icon--amber">
              <IconAlertTriangle size={20} />
            </span>
            <h2 id="open-break-exit-title" className="attendance-modal__title">
              Pausa activa en curso
            </h2>
          </div>
          <button
            type="button"
            className="attendance-modal__close"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </header>

        <div className="attendance-modal__body">
          <div className="attendance-alert attendance-alert--warning" style={{ marginBottom: 16 }}>
            <IconCoffee size={18} />
            <span>
              Tienes una pausa de tipo <strong>{breakInfo.breakType}</strong> iniciada a las{' '}
              <strong>{formatAttendanceTime(breakInfo.breakInAt, timeZone)}</strong>.
            </span>
          </div>

          <p className="attendance-modal__desc">
            No es posible cerrar la jornada manteniendo una pausa abierta. Elige cómo deseas proceder:
          </p>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 12, marginTop: 16 }}>
            <button
              type="button"
              className="attendance-btn attendance-btn--outline"
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                gap: 8,
                padding: '12px 16px',
                textAlign: 'left',
                border: '1px solid var(--color-border, #cbd5e1)',
                background: '#fff'
              }}
              onClick={onEndBreakOnly}
              disabled={isSubmitting}
            >
              <IconCoffee size={18} />
              <div>
                <div style={{ fontWeight: 600, color: 'var(--color-text, #0f172a)' }}>
                  Finalizar pausa primero
                </div>
                <div style={{ fontSize: 12, color: 'var(--color-text-muted, #64748b)' }}>
                  Cierra la pausa ahora y mantiene la jornada de trabajo abierta.
                </div>
              </div>
            </button>

            <button
              type="button"
              className="attendance-btn attendance-btn--danger"
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
                gap: 8,
                padding: '12px 16px',
                textAlign: 'left',
                background: 'var(--color-danger, #ef4444)',
                color: '#fff'
              }}
              onClick={onEndBreakAndClockOut}
              disabled={isSubmitting}
            >
              <IconClock size={18} />
              <div>
                <div style={{ fontWeight: 600 }}>
                  Finalizar pausa y marcar salida ahora
                </div>
                <div style={{ fontSize: 12, opacity: 0.9 }}>
                  Cierra la pausa y la jornada con el mismo instante oficial del servidor en una transacción conjunta.
                </div>
              </div>
            </button>
          </div>

          <footer className="attendance-modal__footer" style={{ marginTop: 20 }}>
            <button
              type="button"
              className="attendance-btn attendance-btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
          </footer>
        </div>
      </div>
    </ModalBackdrop>
  );
}
