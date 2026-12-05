import { useState, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { attendanceApi } from '../../api/attendanceApi';
import type {
  AttendanceCorrectionTargetField,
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
import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import '../../styles/catalog-dialog.css';
import './AttendanceHistoryModal.css';

interface AttendanceHistoryModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly record: AttendanceRecord | AttendanceRecordWithEmployee | null;
  readonly timeZone: string;
}

const TARGET_FIELD_LABELS: Record<AttendanceCorrectionTargetField, string> = {
  ENTRADA: 'Entrada',
  SALIDA: 'Salida',
  PAUSA_AGREGAR: 'Agregar pausa',
  PAUSA_INICIO: 'Inicio de pausa',
  PAUSA_FIN: 'Fin de pausa',
  PAUSA_ANULAR: 'Anular pausa'
};

function formatDateTimeValue(value: string | null | undefined, timeZone: string, fallback: string): string {
  if (!value) return fallback;
  return `${formatAttendanceDate(value, timeZone)} ${formatAttendanceTime(value, timeZone)}`;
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
    <ModalBackdrop
      tone="violet"
      className="modal-backdrop"
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          onClose();
        }
      }}
      role="presentation"
    >
      <div
        className="modal-card catalog-dialog attendance-history-modal"
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="history-title"
      >
        <header className="modal-header">
          <div className="modal-header__heading">
            <span className="modal-header__icon" aria-hidden="true">
              <IconHistory size={18} />
            </span>
            <h2 id="history-title" className="modal-title">
              Historial de correcciones de jornada
            </h2>
          </div>
          <button
            type="button"
            className="modal-close"
            onClick={onClose}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </header>

        <div className="modal-body attendance-history-modal__body">
          {/* Resumen de la jornada */}
          <section className="attendance-history-summary" aria-label="Resumen de jornada">
            {empName && (
              <div className="attendance-history-summary__employee">
                <div>
                  <span className="attendance-history-summary__eyebrow">Colaborador</span>
                  <span className="attendance-history-summary__name">{empName}</span>
                </div>
                {empCode && (
                  <span className="attendance-history-summary__code">{empCode}</span>
                )}
              </div>
            )}

            <div className="attendance-history-summary__grid">
              <div className="attendance-history-summary__slot">
                <span className="attendance-history-summary__eyebrow">Entrada efectiva</span>
                <span className="attendance-history-summary__value">
                  {formatDateTimeValue(record.clockInAt, timeZone, '—')}
                </span>
                {record.originalClockInAt && (
                  <span className="attendance-history-summary__original">
                    <span className="attendance-history-summary__original-tag">Original:</span>
                    <span>{formatDateTimeValue(record.originalClockInAt, timeZone, '—')}</span>
                  </span>
                )}
              </div>

              <div className="attendance-history-summary__slot">
                <span className="attendance-history-summary__eyebrow">Salida efectiva</span>
                <span className="attendance-history-summary__value">
                  {record.clockOutAt
                    ? formatDateTimeValue(record.clockOutAt, timeZone, '—')
                    : 'En curso (Abierta)'}
                </span>
                {record.originalClockOutAt && (
                  <span className="attendance-history-summary__original">
                    <span className="attendance-history-summary__original-tag">Original:</span>
                    <span>{formatDateTimeValue(record.originalClockOutAt, timeZone, '—')}</span>
                  </span>
                )}
              </div>
            </div>
          </section>

          {/* Estado de carga o error */}
          {isLoading && (
            <div className="attendance-history-state">
              Cargando historial de auditoría...
            </div>
          )}

          {errorMsg && (
            <div className="attendance-alert attendance-alert--error" role="alert">
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <IconAlertTriangle size={18} />
                <span>{errorMsg}</span>
              </div>
            </div>
          )}

          {/* Historial vacío */}
          {!isLoading && !errorMsg && logs.length === 0 && (
            <div className="attendance-history-state">
              No se han aplicado correcciones a esta jornada.
            </div>
          )}

          {/* Lista de registros de auditoría */}
          {!isLoading && !errorMsg && logs.length > 0 && (
            <>
              <div className="attendance-history-section-header">
                <h3 className="attendance-history-section-title">Registro de auditoría</h3>
                <span className="attendance-history-section-count">
                  {logs.length} {logs.length === 1 ? 'corrección' : 'correcciones'}
                </span>
              </div>

              <div className="attendance-history-list">
                {logs.map((log) => {
                  const fieldLabel = TARGET_FIELD_LABELS[log.targetField] ?? log.targetField;
                  const oldVal = log.previousValue
                    ? formatDateTimeValue(log.previousValue, timeZone, '—')
                    : '— (Sin registro previo)';
                  const newVal = formatDateTimeValue(log.newValue, timeZone, '—');

                  return (
                    <article key={log.id} className="attendance-history-entry">
                      <div className="attendance-history-entry__meta">
                        <div className="attendance-history-entry__meta-left">
                          <span
                            className={`attendance-badge ${log.targetField === 'ENTRADA' ? 'badge-in' : 'badge-out'}`}
                            style={{ fontWeight: 600 }}
                          >
                            {fieldLabel}
                          </span>
                          <span className="attendance-history-entry__date">
                            {formatAttendanceDateTime(log.appliedAt, timeZone)}
                          </span>
                        </div>
                        <span className="attendance-history-entry__actor">
                          Aplicado por{' '}
                          <strong>{log.appliedByDisplayName || log.appliedByUserId.slice(0, 8)}</strong>
                        </span>
                      </div>

                      <div className="attendance-history-entry__diff">
                        <div className="attendance-history-entry__diff-col">
                          <span className="attendance-history-entry__diff-label">Valor anterior</span>
                          <span className="attendance-history-entry__diff-old">{oldVal}</span>
                        </div>
                        <span className="attendance-history-entry__diff-arrow" aria-hidden="true">→</span>
                        <div className="attendance-history-entry__diff-col">
                          <span className="attendance-history-entry__diff-label">Valor nuevo</span>
                          <span className="attendance-history-entry__diff-new">{newVal}</span>
                        </div>
                      </div>

                      <div className="attendance-history-entry__reason">
                        <span className="attendance-history-entry__reason-label">Motivo:</span>
                        <span>{log.reason}</span>
                      </div>
                    </article>
                  );
                })}
              </div>
            </>
          )}
        </div>

        <footer className="modal-footer attendance-history-modal__footer">
          <button
            type="button"
            className="attendance-filters__btn attendance-filters__btn--secondary"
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
