import { useEffect } from 'react';
import { createPortal } from 'react-dom';
import type { AffectedPublishedShiftDetail } from '../../types/certification';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconAward,
  IconBuilding,
  IconCalendar,
  IconClock,
  IconClose,
  IconUsers
} from '../../components/common/Icons';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

export interface PublishedShiftDetailView {
  readonly assignmentId: string;
  readonly employeeName: string;
  readonly positionName: string;
  readonly siteName: string;
  readonly startsAt: string;
  readonly endsAt: string;
  readonly incident?: AffectedPublishedShiftDetail | null;
}

interface PublishedShiftDetailModalProps {
  readonly isOpen: boolean;
  readonly shift: PublishedShiftDetailView | null;
  readonly timeZone: string;
  readonly onClose: () => void;
}

function formatViolationReason(violationCode: string): string {
  switch (violationCode) {
    case 'CERTIFICATION_EXPIRED':
      return 'Acreditación vencida antes de finalizar el turno';
    case 'CERTIFICATION_NOT_YET_VALID':
      return 'Acreditación aún no vigente durante el turno';
    case 'CERTIFICATION_MISSING':
      return 'Sin acreditación activa registrada';
    default:
      return 'Incidencia de acreditación detectada';
  }
}

export function PublishedShiftDetailModal({
  isOpen,
  shift,
  timeZone,
  onClose
}: PublishedShiftDetailModalProps) {
  useEffect(() => {
    if (!isOpen) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, onClose]);

  if (!isOpen || !shift) return null;

  const incident =
    shift.incident && shift.incident.assignmentId === shift.assignmentId
      ? shift.incident
      : null;

  return createPortal(
    <ModalBackdrop
      tone={incident ? 'amber' : undefined}
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog"
        style={{ maxWidth: '500px', width: '94%' }}
        role="dialog"
        aria-modal="true"
        aria-labelledby="published-shift-detail-title"
      >
        <div className="modal-header">
          <div>
            <h2
              id="published-shift-detail-title"
              className="modal-title"
              style={{ display: 'flex', alignItems: 'center', gap: '8px' }}
            >
              <IconCalendar size={20} />
              <span>Detalle del turno publicado</span>
            </h2>
            <p
              className="catalog-dialog__lead"
              style={{ margin: '2px 0 0', fontSize: '0.8125rem', color: 'var(--muted)' }}
            >
              Solo lectura • La edición se realiza mediante borradores semanales
            </p>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            aria-label="Cerrar detalle del turno"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="modal-body" style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
          {/* Ficha compacta del turno */}
          <div
            style={{
              padding: '14px 16px',
              background: '#f8fafc',
              border: '1px solid var(--border-subtle)',
              borderRadius: 'var(--radius-md)',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px'
            }}
          >
            {/* Horario con mayor peso visual y cifras tabulares; fecha debajo */}
            <div style={{ paddingBottom: '10px', borderBottom: '1px solid var(--border-subtle)' }}>
              <div
                style={{
                  display: 'inline-flex',
                  alignItems: 'center',
                  gap: '7px',
                  fontSize: '1.375rem',
                  fontWeight: 700,
                  letterSpacing: '-0.02em',
                  lineHeight: 1.2,
                  color: 'var(--ink)',
                  fontVariantNumeric: 'tabular-nums'
                }}
              >
                <span style={{ color: 'var(--accent)', display: 'inline-flex', flexShrink: 0 }}>
                  <IconClock size={18} />
                </span>
                <span>{formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}</span>
              </div>
              <div
                style={{
                  fontSize: '0.875rem',
                  fontWeight: 500,
                  color: 'var(--muted)',
                  marginTop: '3px'
                }}
              >
                {formatDateReadable(shift.startsAt, timeZone)}
              </div>
            </div>

            {/* Colaborador, puesto y sede en ficha compacta */}
            <div
              style={{
                display: 'grid',
                gridTemplateColumns: 'repeat(auto-fit, minmax(135px, 1fr))',
                gap: '10px 14px'
              }}
            >
              <div>
                <div style={{ fontSize: '0.72rem', color: 'var(--muted)', display: 'flex', alignItems: 'center', gap: '4px' }}>
                  <IconUsers size={12} />
                  <span>Colaborador</span>
                </div>
                <div style={{ fontSize: '0.875rem', fontWeight: 600, color: 'var(--ink)', marginTop: '2px' }}>
                  {shift.employeeName}
                </div>
              </div>

              <div>
                <div style={{ fontSize: '0.72rem', color: 'var(--muted)' }}>Puesto</div>
                <div style={{ fontSize: '0.875rem', fontWeight: 600, color: 'var(--ink)', marginTop: '2px' }}>
                  {shift.positionName}
                </div>
              </div>

              <div>
                <div style={{ fontSize: '0.72rem', color: 'var(--muted)', display: 'flex', alignItems: 'center', gap: '4px' }}>
                  <IconBuilding size={12} />
                  <span>Sede</span>
                </div>
                <div style={{ fontSize: '0.875rem', fontWeight: 600, color: 'var(--ink)', marginTop: '2px' }}>
                  {shift.siteName}
                </div>
              </div>
            </div>
          </div>

          {/* Bloque de incidencia solo cuando se abre desde «Ver cuadrante» para este turno exacto */}
          {incident && (
            <div
              style={{
                padding: '12px 14px',
                borderRadius: 'var(--radius-md)',
                backgroundColor: incident.requiresRegularization ? '#fffbeb' : '#f1f5f9',
                border: `1px solid ${incident.requiresRegularization ? '#fde68a' : '#cbd5e1'}`,
                display: 'flex',
                flexDirection: 'column',
                gap: '5px'
              }}
            >
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: '6px',
                  fontSize: '0.75rem',
                  fontWeight: 700,
                  textTransform: 'uppercase',
                  letterSpacing: '0.03em',
                  color: incident.requiresRegularization ? '#92400e' : '#475569'
                }}
              >
                <IconAward size={14} />
                <span>Incidencia de acreditación</span>
              </div>
              <div
                style={{
                  fontSize: '0.9rem',
                  fontWeight: 700,
                  color: incident.requiresRegularization ? '#92400e' : '#334155'
                }}
              >
                {incident.certificationCode} ·{' '}
                {incident.requiresRegularization ? 'Requiere regularización' : 'Auditoría informativa'}
              </div>
              <div style={{ fontSize: '0.8125rem', color: incident.requiresRegularization ? '#78350f' : '#475569' }}>
                {formatViolationReason(incident.violationCode)}
              </div>
            </div>
          )}
        </div>

        <div className="modal-footer">
          <button
            type="button"
            className="modal-btn-cancel"
            onClick={onClose}
          >
            Cerrar
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
