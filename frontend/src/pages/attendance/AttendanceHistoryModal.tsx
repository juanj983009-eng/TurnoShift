import { useState, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { attendanceApi } from '../../api/attendanceApi';
import type {
  AttendanceRecord,
  AttendanceRecordWithEmployee,
  AttendanceRecordCorrectionLog
} from '../../types/attendance';
import {
  formatAttendanceDate,
  formatAttendanceTime,
  formatAttendanceDateTime
} from '../../utils/attendanceUtils';
import { IconClose, IconHistory, IconAlertTriangle } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface AttendanceHistoryModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly record: AttendanceRecord | AttendanceRecordWithEmployee | null;
  readonly timeZone: string;
}

export function AttendanceHistoryModal({
  isOpen,
  onClose,
  record,
  timeZone
}: AttendanceHistoryModalProps) {
  const [logs, setLogs] = useState<AttendanceRecordCorrectionLog[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    if (isOpen && record) {
      setIsLoading(true);
      setErrorMsg(null);
      attendanceApi.getAttendanceRecordCorrections(record.id)
        .then((data) => {
          setLogs(data);
        })
        .catch((err) => {
          setErrorMsg(err instanceof Error ? err.message : 'Error al cargar el historial de correcciones.');
        })
        .finally(() => {
          setIsLoading(false);
        });
    }
  }, [isOpen, record]);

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

  if (!isOpen || !record) return null;

  const empName = 'employeeDisplayName' in record ? record.employeeDisplayName : null;
  const empCode = 'employeeCode' in record ? record.employeeCode : null;

  const modalContent = (
    <ModalBackdrop tone="blue" className="catalog-dialog-overlay" onClick={onClose} role="dialog" aria-modal="true" aria-labelledby="history-title">
      <div className="catalog-dialog" style={{ maxWidth: '720px' }} onClick={(e) => e.stopPropagation()}>
        <header className="catalog-dialog-header">
          <h2 id="history-title" className="catalog-dialog-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconHistory size={20} className="text-primary" />
            Historial de correcciones de jornada
          </h2>
          <button
            type="button"
            className="catalog-dialog-close"
            onClick={onClose}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </header>

        <div className="catalog-dialog-body" style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
          {/* Resumen de la jornada */}
          <div style={{ background: 'var(--color-bg-secondary, #f8fafc)', padding: '12px 16px', borderRadius: '8px', border: '1px solid var(--color-border, #e2e8f0)', fontSize: '13px' }}>
            {empName && (
              <div style={{ marginBottom: '6px' }}>
                <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Colaborador:</span>{' '}
                <strong>{empName}</strong> {empCode ? `(${empCode})` : ''}
              </div>
            )}
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '8px' }}>
              <div>
                <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Entrada efectiva:</span>{' '}
                <strong>{formatAttendanceDate(record.clockInAt, timeZone)} {formatAttendanceTime(record.clockInAt, timeZone)}</strong>
                {record.originalClockInAt && (
                  <div style={{ fontSize: '11px', color: '#64748b' }}>
                    Original: {formatAttendanceTime(record.originalClockInAt, timeZone)}
                  </div>
                )}
              </div>
              <div>
                <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Salida efectiva:</span>{' '}
                <strong>
                  {record.clockOutAt ? `${formatAttendanceDate(record.clockOutAt, timeZone)} ${formatAttendanceTime(record.clockOutAt, timeZone)}` : 'En curso (Abierta)'}
                </strong>
                {record.originalClockOutAt && (
                  <div style={{ fontSize: '11px', color: '#64748b' }}>
                    Original: {formatAttendanceTime(record.originalClockOutAt, timeZone)}
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* Estado de carga o error */}
          {isLoading && (
            <div style={{ textAlign: 'center', padding: '24px', color: 'var(--color-text-secondary, #64748b)' }}>
              Cargando historial de auditoría...
            </div>
          )}

          {errorMsg && (
            <div style={{ display: 'flex', alignItems: 'center', gap: '8px', color: 'var(--color-danger, #b91c1c)', background: '#fef2f2', border: '1px solid #fecaca', padding: '10px 14px', borderRadius: '6px', fontSize: '13px' }}>
              <IconAlertTriangle size={18} />
              <span>{errorMsg}</span>
            </div>
          )}

          {/* Tabla de registros de auditoría */}
          {!isLoading && !errorMsg && logs.length === 0 && (
            <div style={{ textAlign: 'center', padding: '24px', color: 'var(--color-text-secondary, #64748b)', fontStyle: 'italic' }}>
              No se han aplicado correcciones a esta jornada.
            </div>
          )}

          {!isLoading && !errorMsg && logs.length > 0 && (
            <div style={{ maxHeight: '340px', overflowY: 'auto' }}>
              <table className="table" style={{ width: '100%', fontSize: '12px', borderCollapse: 'collapse' }}>
                <thead>
                  <tr style={{ background: 'var(--color-bg-secondary, #f1f5f9)', textAlign: 'left', borderBottom: '2px solid var(--color-border, #cbd5e1)' }}>
                    <th style={{ padding: '8px 10px' }}>Fecha / Hora</th>
                    <th style={{ padding: '8px 10px' }}>Campo</th>
                    <th style={{ padding: '8px 10px' }}>Valor Anterior</th>
                    <th style={{ padding: '8px 10px' }}>Valor Nuevo</th>
                    <th style={{ padding: '8px 10px' }}>Aplicado Por</th>
                    <th style={{ padding: '8px 10px' }}>Motivo</th>
                  </tr>
                </thead>
                <tbody>
                  {logs.map((log) => (
                    <tr key={log.id} style={{ borderBottom: '1px solid var(--color-border, #e2e8f0)' }}>
                      <td style={{ padding: '8px 10px', whiteSpace: 'nowrap' }}>
                        {formatAttendanceDateTime(log.appliedAt, timeZone)}
                      </td>
                      <td style={{ padding: '8px 10px' }}>
                        <span className={`attendance-badge ${log.targetField === 'ENTRADA' ? 'badge-in' : 'badge-out'}`} style={{ fontWeight: 600 }}>
                          {log.targetField}
                        </span>
                      </td>
                      <td style={{ padding: '8px 10px', whiteSpace: 'nowrap', color: '#64748b' }}>
                        {log.previousValue
                          ? `${formatAttendanceDate(log.previousValue, timeZone)} ${formatAttendanceTime(log.previousValue, timeZone)}`
                          : '— (Abierta)'}
                      </td>
                      <td style={{ padding: '8px 10px', whiteSpace: 'nowrap', fontWeight: 600 }}>
                        {formatAttendanceDate(log.newValue, timeZone)} {formatAttendanceTime(log.newValue, timeZone)}
                      </td>
                      <td style={{ padding: '8px 10px', whiteSpace: 'nowrap' }}>
                        {log.appliedByDisplayName || log.appliedByUserId.slice(0, 8)}
                      </td>
                      <td style={{ padding: '8px 10px', maxWidth: '200px' }}>
                        <span title={log.reason}>{log.reason}</span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <footer className="catalog-dialog-footer" style={{ marginTop: '16px', display: 'flex', justifyContent: 'flex-end' }}>
          <button
            type="button"
            className="btn btn-secondary"
            onClick={onClose}
          >
            Cerrar
          </button>
        </footer>
      </div>
    </ModalBackdrop>
  );

  return createPortal(modalContent, document.body);
}
