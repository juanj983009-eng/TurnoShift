/**
 * TurnoShift — Pending Regularizations Modal
 * Panel para la consulta de turnos publicados oficiales afectados por déficit de acreditaciones.
 * Permite a Supervisores y Administradores navegar directamente a la semana y sede del conflicto.
 * Bloque 2 (Documento 38 - Entregas 2.4 y 2.5).
 */

import { useEffect } from 'react';
import { createPortal } from 'react-dom';
import type {
  PendingRegularizationsResponse,
  AffectedPublishedShiftDetail
} from '../../types/certification';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconClose,
  IconArrowRight,
  IconBuilding,
  IconAward
} from '../../components/common/Icons';
import planningArt from '../../assets/illustrations/headers-3d/planning.png';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface PendingRegularizationsModalProps {
  readonly isOpen: boolean;
  readonly pendingData: PendingRegularizationsResponse | null;
  readonly timeZone: string;
  readonly onClose: () => void;
  readonly onNavigateToShift: (shift: AffectedPublishedShiftDetail) => void;
}

export function PendingRegularizationsModal({
  isOpen,
  pendingData,
  timeZone,
  onClose,
  onNavigateToShift
}: PendingRegularizationsModalProps) {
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

  if (!isOpen || !pendingData) return null;

  const items = pendingData.items || [];
  const futureCount = items.filter((s) => s.requiresRegularization).length;
  const startedCount = items.filter((s) => s.isStarted).length;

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
        style={{ maxWidth: '920px', width: '95%' }}
        role="dialog"
        aria-modal="true"
        aria-labelledby="pending-regs-modal-title"
      >
        <div className="modal-header">
          <img className="catalog-dialog__art" src={planningArt} alt="" />
          <div>
            <h2 id="pending-regs-modal-title" className="modal-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              <IconAward size={22} />
              <span>Compromisos Publicados con Incidencias de Acreditación</span>
            </h2>
            <p className="catalog-dialog__lead" style={{ margin: 0, fontSize: '0.8125rem', color: 'var(--muted)' }}>
              Sedes autorizadas • Seguimiento de compromisos oficiales según RN-031
            </p>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            aria-label="Cerrar ventana de compromisos"
          >
            <IconClose size={20} />
          </button>
        </div>

        <div className="modal-body" style={{ maxHeight: 'calc(80vh - 120px)', overflowY: 'auto' }}>
          {/* Resumen de estados */}
          <div style={{ display: 'flex', gap: '1rem', marginBottom: '1.25rem', flexWrap: 'wrap' }}>
            <div
              style={{
                flex: 1,
                minWidth: '220px',
                padding: '0.875rem 1rem',
                backgroundColor: futureCount > 0 ? '#fffbeb' : '#f8fafc',
                border: `1px solid ${futureCount > 0 ? '#fde68a' : '#e2e8f0'}`,
                borderRadius: 'var(--radius-md)'
              }}
            >
              <div style={{ fontSize: '0.75rem', fontWeight: 600, color: futureCount > 0 ? '#92400e' : 'var(--muted)', textTransform: 'uppercase' }}>
                Turnos Futuros que Requieren Regularización
              </div>
              <div style={{ fontSize: '1.5rem', fontWeight: 700, color: futureCount > 0 ? '#b45309' : 'var(--ink)', margin: '4px 0' }}>
                {futureCount}
              </div>
              <div style={{ fontSize: '0.75rem', color: 'var(--muted)' }}>
                Exigen sustitución del personal o renovación de acreditación antes de publicar nuevas revisiones.
              </div>
            </div>

            <div
              style={{
                flex: 1,
                minWidth: '220px',
                padding: '0.875rem 1rem',
                backgroundColor: '#f1f5f9',
                border: '1px solid #cbd5e1',
                borderRadius: 'var(--radius-md)'
              }}
            >
              <div style={{ fontSize: '0.75rem', fontWeight: 600, color: '#475569', textTransform: 'uppercase' }}>
                Turnos Iniciados / Históricos (Auditoría Informativa)
              </div>
              <div style={{ fontSize: '1.5rem', fontWeight: 700, color: '#334155', margin: '4px 0' }}>
                {startedCount}
              </div>
              <div style={{ fontSize: '0.75rem', color: '#64748b' }}>
                Conservan trazabilidad según RN-031 sin bloquear revisiones que conserven el turno inmutable.
              </div>
            </div>
          </div>

          {items.length === 0 ? (
            <div style={{ padding: '2rem', textAlign: 'center', background: '#f8fafc', borderRadius: 'var(--radius-md)', color: 'var(--muted)' }}>
              No hay compromisos publicados pendientes de regularización en tus sedes autorizadas.
            </div>
          ) : (
            <div className="positions-table-card" style={{ boxShadow: 'none', border: '1px solid var(--border-subtle)' }}>
              <table className="positions-table" aria-label="Listado de compromisos pendientes de regularización">
                <thead>
                  <tr>
                    <th scope="col" style={{ width: '130px' }}>Sede</th>
                    <th scope="col" style={{ width: '180px' }}>Fecha y Turno</th>
                    <th scope="col">Colaborador y Puesto</th>
                    <th scope="col" style={{ width: '160px' }}>Certificación / Incidencia</th>
                    <th scope="col" style={{ width: '130px', textAlign: 'right' }}>Acción</th>
                  </tr>
                </thead>
                <tbody>
                  {items.map((shift) => (
                    <tr key={shift.assignmentId}>
                      <td>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '4px', fontSize: '0.8125rem', fontWeight: 600, color: 'var(--ink)' }}>
                          <IconBuilding size={14} className="employees-site-icon" />
                          <span>{shift.siteName}</span>
                        </div>
                      </td>
                      <td>
                        <div style={{ fontSize: '0.8125rem', color: 'var(--ink)', fontWeight: 500 }}>
                          {formatDateReadable(shift.shiftStartsAt, timeZone)}
                        </div>
                        <div style={{ fontSize: '0.75rem', color: 'var(--muted)', marginTop: '2px' }}>
                          {formatTimeRange(shift.shiftStartsAt, shift.shiftEndsAt, timeZone)}
                        </div>
                      </td>
                      <td>
                        <div style={{ fontSize: '0.8125rem', fontWeight: 600, color: 'var(--ink)' }}>
                          {shift.employeeName}
                        </div>
                        <div style={{ fontSize: '0.75rem', color: 'var(--muted)' }}>
                          {shift.positionName}
                        </div>
                      </td>
                      <td>
                        <span
                          className="positions-code-badge"
                          style={{
                            fontSize: '11px',
                            backgroundColor: shift.requiresRegularization ? '#fef3c7' : '#f1f5f9',
                            color: shift.requiresRegularization ? '#92400e' : '#475569',
                            borderColor: shift.requiresRegularization ? '#fde68a' : '#cbd5e1'
                          }}
                        >
                          {shift.certificationCode}
                        </span>
                        <div style={{ fontSize: '0.6875rem', marginTop: '3px', fontWeight: 600, color: shift.requiresRegularization ? '#b45309' : '#64748b' }}>
                          {shift.requiresRegularization ? 'Requiere regularización' : 'Auditoría informativa'}
                        </div>
                      </td>
                      <td style={{ textAlign: 'right' }}>
                        <button
                          type="button"
                          className="positions-btn-secondary"
                          onClick={() => onNavigateToShift(shift)}
                          style={{ fontSize: '0.75rem', padding: '4px 8px', display: 'inline-flex', alignItems: 'center', gap: '4px' }}
                          title={`Ir a semana ${shift.weekStart} en sede ${shift.siteName}`}
                        >
                          <span>Ver cuadrante</span>
                          <IconArrowRight size={12} />
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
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
