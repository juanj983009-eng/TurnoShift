/**
 * TurnoShift — Compliance Impact Modal
 * Muestra el informe estructurado de turnos publicados comprometidos
 * tras una mutación administrativa (revocación, cambio de requisitos, etc.).
 * Bloque 2 (Documento 38 - Entregas 2.4 y 2.5).
 */

import { useEffect } from 'react';
import { createPortal } from 'react-dom';
import type { ComplianceImpact } from '../../types/certification';
import { IconClose, IconAlertTriangle } from './Icons';
import planningArt from '../../assets/illustrations/headers-3d/planning.png';
import { ModalBackdrop } from './ModalBackdrop';

interface ComplianceImpactModalProps {
  readonly isOpen: boolean;
  readonly impact: ComplianceImpact | null;
  readonly onClose: () => void;
  readonly title?: string;
}

export function ComplianceImpactModal({
  isOpen,
  impact,
  onClose,
  title = 'Aviso de Impacto en Compromisos Publicados'
}: ComplianceImpactModalProps) {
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

  if (!isOpen || !impact || !impact.hasAffectedPublishedShifts) return null;

  const shifts = impact.affectedSchedules || [];
  const futureCount = shifts.filter((s) => s.requiresRegularization).length;
  const startedCount = shifts.filter((s) => s.isStarted).length;

  return createPortal(
    <ModalBackdrop tone="amber"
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
        style={{ maxWidth: '840px', width: '95%' }}
        role="dialog"
        aria-modal="true"
        aria-labelledby="compliance-impact-title"
      >
        <div className="modal-header">
          <img className="catalog-dialog__art" src={planningArt} alt="" />
          <div>
            <h2 id="compliance-impact-title" className="modal-title" style={{ color: 'var(--brand-navy, #1e293b)' }}>
              {title}
            </h2>
            <p className="catalog-dialog__lead" style={{ margin: 0, fontSize: '0.875rem', color: 'var(--neutral-600, #64748b)' }}>
              La mutación administrativa se registró exitosamente en base de datos.
            </p>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            aria-label="Cerrar aviso de impacto"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="modal-body">
          <div
            className="config-banner config-banner--conflict"
            style={{ marginBottom: '1.25rem', backgroundColor: '#fffbeb', borderColor: '#fef3c7', color: '#92400e' }}
            role="alert"
          >
            <div style={{ display: 'flex', alignItems: 'flex-start', gap: '0.75rem' }}>
              <IconAlertTriangle size={20} />
              <div>
                <strong>
                  Se detectaron {impact.affectedPublishedShiftsCount} turno(s) en semanas publicadas oficiales que presentan déficit de certificación:
                </strong>
                <ul style={{ margin: '0.5rem 0 0 1.25rem', padding: 0 }}>
                  {futureCount > 0 && (
                    <li>
                      <strong>{futureCount} turno(s) futuro(s)</strong>: Requieren sustitución del colaborador o renovación de acreditación antes de que el supervisor pueda publicar nuevas revisiones.
                    </li>
                  )}
                  {startedCount > 0 && (
                    <li>
                      <strong>{startedCount} turno(s) ya iniciado(s)</strong>: Inmutables conforme a RN-031. Se conservan como incidencia informativa para auditoría sin bloquear revisiones que los mantengan intactos.
                    </li>
                  )}
                </ul>
              </div>
            </div>
          </div>

          <div style={{ maxHeight: '360px', overflowY: 'auto', border: '1px solid var(--neutral-200, #e2e8f0)', borderRadius: '8px' }}>
            <table className="config-table" style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.875rem' }}>
              <thead>
                <tr style={{ backgroundColor: 'var(--neutral-50, #f8fafc)', borderBottom: '1px solid var(--neutral-200, #e2e8f0)' }}>
                  <th style={{ padding: '0.75rem', textAlign: 'left' }}>Sede / Semana</th>
                  <th style={{ padding: '0.75rem', textAlign: 'left' }}>Colaborador</th>
                  <th style={{ padding: '0.75rem', textAlign: 'left' }}>Puesto</th>
                  <th style={{ padding: '0.75rem', textAlign: 'left' }}>Horario del Turno</th>
                  <th style={{ padding: '0.75rem', textAlign: 'left' }}>Certificación / Estado</th>
                </tr>
              </thead>
              <tbody>
                {shifts.map((shift, idx) => (
                  <tr
                    key={`${shift.assignmentId}-${shift.certificationId}-${idx}`}
                    style={{ borderBottom: '1px solid var(--neutral-100, #f1f5f9)' }}
                  >
                    <td style={{ padding: '0.75rem' }}>
                      <div style={{ fontWeight: 600 }}>{shift.siteName}</div>
                      <div style={{ fontSize: '0.75rem', color: 'var(--neutral-500, #64748b)' }}>Semana {shift.weekStart}</div>
                    </td>
                    <td style={{ padding: '0.75rem' }}>
                      <div style={{ fontWeight: 500 }}>{shift.employeeName}</div>
                    </td>
                    <td style={{ padding: '0.75rem' }}>
                      <span>{shift.positionName}</span>
                    </td>
                    <td style={{ padding: '0.75rem' }}>
                      <div>{formatDateRange(shift.shiftStartsAt, shift.shiftEndsAt)}</div>
                    </td>
                    <td style={{ padding: '0.75rem' }}>
                      <div style={{ display: 'flex', flexDirection: 'column', gap: '0.25rem', alignItems: 'flex-start' }}>
                        <span className="config-badge" style={{ backgroundColor: '#f1f5f9', color: '#334155', fontWeight: 600 }}>
                          {shift.certificationCode}
                        </span>
                        {shift.isStarted ? (
                          <span
                            className="config-badge"
                            style={{ backgroundColor: '#e2e8f0', color: '#475569', fontSize: '0.7rem' }}
                            title="Turno en curso: incidencia informativa para auditoría (RN-031)"
                          >
                            Iniciado (Auditoría)
                          </span>
                        ) : (
                          <span
                            className="config-badge"
                            style={{ backgroundColor: '#fee2e2', color: '#991b1b', fontSize: '0.7rem' }}
                            title="Turno futuro: requiere regularización antes de publicar"
                          >
                            Requiere Regularización
                          </span>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        <div className="modal-footer" style={{ justifyContent: 'flex-end', marginTop: '1.5rem' }}>
          <button
            type="button"
            className="config-btn config-btn--primary"
            onClick={onClose}
            autoFocus
          >
            Entendido
          </button>
        </div>
      </div>
    </ModalBackdrop>,
    document.body
  );
}

function formatDateRange(startsAt: string, endsAt: string): string {
  try {
    const s = new Date(startsAt);
    const e = new Date(endsAt);
    const dateStr = s.toLocaleDateString('es-ES', { day: '2-digit', month: '2-digit', year: 'numeric' });
    const startTime = s.toLocaleTimeString('es-ES', { hour: '2-digit', minute: '2-digit', hour12: false });
    const endTime = e.toLocaleTimeString('es-ES', { hour: '2-digit', minute: '2-digit', hour12: false });
    return `${dateStr} ${startTime} - ${endTime}`;
  } catch {
    return `${startsAt} - ${endsAt}`;
  }
}
