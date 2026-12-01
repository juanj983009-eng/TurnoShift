import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { attendanceApi } from '../../api/attendanceApi';
import { ApiProblemError } from '../../types/api';
import type {
  AttendanceRecord,
  AttendanceCorrectionRequest,
  AttendanceCorrectionTargetField
} from '../../types/attendance';
import {
  formatAttendanceDate,
  formatAttendanceTime
} from '../../utils/attendanceUtils';
import {
  localDateTimeToUtcIso,
  isoToLocalDateTimeParts
} from '../../utils/dateUtils';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { IconClose, IconAlertTriangle, IconClock } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface RequestCorrectionModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly record: AttendanceRecord | null;
  readonly timeZone: string;
  readonly onCreated: (request: AttendanceCorrectionRequest) => void;
}

export function RequestCorrectionModal({
  isOpen,
  onClose,
  record,
  timeZone,
  onCreated
}: RequestCorrectionModalProps) {
  const [targetField, setTargetField] = useState<AttendanceCorrectionTargetField>('ENTRADA');
  const [proposedDate, setProposedDate] = useState<string>('');
  const [proposedTime, setProposedTime] = useState<string>('');
  const [proposedEndDate, setProposedEndDate] = useState<string>('');
  const [proposedEndTime, setProposedEndTime] = useState<string>('');
  const [selectedBreakId, setSelectedBreakId] = useState<string>('');
  const [breakType, setBreakType] = useState<string>('DESCANSO');
  const [reason, setReason] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const activeBreaks = (record?.breaks || []).filter((b) => !b.isCancelled);

  // Inicializar formulario al abrir con el registro seleccionado
  useEffect(() => {
    if (isOpen && record) {
      setTargetField('ENTRADA');
      const parts = isoToLocalDateTimeParts(record.clockInAt, timeZone);
      setProposedDate(parts.date);
      setProposedTime('');
      setProposedEndDate(parts.date);
      setProposedEndTime('');
      setSelectedBreakId(activeBreaks.length > 0 ? activeBreaks[0].id : '');
      setBreakType('DESCANSO');
      setReason('');
      setErrorMsg(null);
    }
  }, [isOpen, record, timeZone]);

  // Manejar cambio de tipo de objetivo
  const handleTargetFieldChange = (newField: AttendanceCorrectionTargetField) => {
    setTargetField(newField);
    setErrorMsg(null);
    if (!record) return;

    if (newField === 'PAUSA_INICIO' || newField === 'PAUSA_FIN' || newField === 'PAUSA_ANULAR') {
      const defaultBreak = activeBreaks[0];
      if (defaultBreak) {
        setSelectedBreakId(defaultBreak.id);
        if (newField === 'PAUSA_INICIO') {
          const parts = isoToLocalDateTimeParts(defaultBreak.breakInAt, timeZone);
          setProposedDate(parts.date);
          setProposedTime(parts.time.slice(0, 5));
        } else if (newField === 'PAUSA_FIN' && defaultBreak.breakOutAt) {
          const parts = isoToLocalDateTimeParts(defaultBreak.breakOutAt, timeZone);
          setProposedDate(parts.date);
          setProposedTime(parts.time.slice(0, 5));
        }
      } else {
        setSelectedBreakId('');
      }
    } else if (newField === 'PAUSA_AGREGAR') {
      const parts = isoToLocalDateTimeParts(record.clockInAt, timeZone);
      setProposedDate(parts.date);
      setProposedTime('');
      setProposedEndDate(parts.date);
      setProposedEndTime('');
      setBreakType('DESCANSO');
    } else if (newField === 'ENTRADA') {
      const parts = isoToLocalDateTimeParts(record.clockInAt, timeZone);
      setProposedDate(parts.date);
      setProposedTime('');
    } else if (newField === 'SALIDA') {
      const source = record.clockOutAt || record.clockInAt;
      const parts = isoToLocalDateTimeParts(source, timeZone);
      setProposedDate(parts.date);
      setProposedTime('');
    }
  };

  // Manejar Escape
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

  if (!isOpen || !record) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    const trimmedReason = reason.trim();
    if (trimmedReason.length < 3) {
      setErrorMsg('El motivo debe contener al menos 3 caracteres.');
      return;
    }
    if (trimmedReason.length > 500) {
      setErrorMsg('El motivo no puede exceder 500 caracteres.');
      return;
    }

    if ((targetField === 'PAUSA_INICIO' || targetField === 'PAUSA_FIN' || targetField === 'PAUSA_ANULAR') && !selectedBreakId) {
      setErrorMsg('Debes seleccionar la pausa que deseas corregir o anular.');
      return;
    }

    if (targetField === 'PAUSA_AGREGAR') {
      if (!breakType.trim()) {
        setErrorMsg('Debes indicar el tipo o categoría de la pausa.');
        return;
      }
      if (!proposedDate || !proposedTime || !proposedEndDate || !proposedEndTime) {
        setErrorMsg('Para registrar una pausa omitida debes indicar inicio y fin completos.');
        return;
      }
    }

    let proposedUtcIso: string | null = null;
    if (targetField !== 'PAUSA_ANULAR' && (proposedDate || proposedTime)) {
      if (!proposedDate || !proposedTime) {
        setErrorMsg('Si deseas proponer fecha y hora, debes ingresar ambos valores.');
        return;
      }
      try {
        proposedUtcIso = localDateTimeToUtcIso(proposedDate, proposedTime, timeZone);
      } catch (err: unknown) {
        setErrorMsg(err instanceof Error ? err.message : 'Fecha u hora propuesta no válida.');
        return;
      }
    }

    let proposedBreakEndUtcIso: string | null = null;
    if (targetField === 'PAUSA_AGREGAR' && proposedEndDate && proposedEndTime) {
      try {
        proposedBreakEndUtcIso = localDateTimeToUtcIso(proposedEndDate, proposedEndTime, timeZone);
      } catch (err: unknown) {
        setErrorMsg(err instanceof Error ? err.message : 'Fecha u hora de fin de pausa no válida.');
        return;
      }
    }

    setIsSubmitting(true);
    setErrorMsg(null);

    try {
      const idempotencyKey = generateIdempotencyKey();
      const created = await attendanceApi.createCorrectionRequest(
        {
          attendanceRecordId: record.id,
          targetField,
          proposedDateTime: proposedUtcIso,
          reason: trimmedReason,
          attendanceBreakId: selectedBreakId || null,
          breakType: targetField === 'PAUSA_AGREGAR' ? breakType.trim() : null,
          proposedBreakEnd: proposedBreakEndUtcIso
        },
        idempotencyKey
      );
      onCreated(created);
      onClose();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.code === 'ATTENDANCE_CORRECTION_ALREADY_PENDING' || err.status === 409) {
          setErrorMsg(err.detail || 'Ya existe una solicitud de corrección pendiente para este registro o pausa.');
        } else if (err.code === 'RECORD_NOT_OWNED' || err.status === 403) {
          setErrorMsg(err.detail || 'Solo puedes solicitar correcciones sobre tus propios registros de asistencia.');
        } else if (err.code === 'BREAK_OUTSIDE_ATTENDANCE_BOUNDS' || err.status === 422) {
          setErrorMsg(err.detail || 'La pausa propuesta queda fuera de los límites de la jornada o se solapa con otra pausa.');
        } else {
          setErrorMsg(err.detail || `Error (${err.code}): No se pudo enviar la solicitud.`);
        }
      } else {
        setErrorMsg('Error de red o conexión al enviar la solicitud de corrección.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const originalClockInStr = `${formatAttendanceDate(record.clockInAt, timeZone)} a las ${formatAttendanceTime(record.clockInAt, timeZone)}`;
  const originalClockOutStr = record.clockOutAt
    ? `${formatAttendanceDate(record.clockOutAt, timeZone)} a las ${formatAttendanceTime(record.clockOutAt, timeZone)}`
    : 'Jornada en curso (sin salida registrada)';

  return createPortal(
    <ModalBackdrop tone="violet"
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
        aria-labelledby="correction-modal-title"
        aria-modal="true"
      >
        <div className="modal-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <span style={{ color: '#4f46e5', display: 'flex' }}>
              <IconClock size={22} />
            </span>
            <h2 id="correction-modal-title" className="modal-title" style={{ margin: 0, fontSize: 17, fontWeight: 700 }}>
              Solicitar revisión de marcación o pausa
            </h2>
          </div>
          <button
            type="button"
            className="attendance-alert__close"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="modal-body" style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {errorMsg && (
              <div className="attendance-alert attendance-alert--error" role="alert">
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <IconAlertTriangle size={18} />
                  <span>{errorMsg}</span>
                </div>
              </div>
            )}

            {/* Contexto de la jornada */}
            <div
              style={{
                background: '#f8fafc',
                border: '1px solid #e2e8f0',
                borderRadius: 8,
                padding: '12px 14px',
                fontSize: 13,
                display: 'flex',
                flexDirection: 'column',
                gap: 6
              }}
            >
              <div style={{ fontWeight: 600, color: '#334155' }}>Registro original seleccionado:</div>
              <div style={{ color: '#475569' }}>
                <strong>Entrada:</strong> {originalClockInStr}
              </div>
              <div style={{ color: '#475569' }}>
                <strong>Salida:</strong> {originalClockOutStr}
              </div>
              {activeBreaks.length > 0 && (
                <div style={{ color: '#475569', marginTop: 4 }}>
                  <strong>Pausas registradas:</strong>{' '}
                  {activeBreaks.map((b) => (
                    <span
                      key={b.id}
                      style={{
                        display: 'inline-block',
                        background: '#e0e7ff',
                        color: '#3730a3',
                        padding: '1px 6px',
                        borderRadius: 4,
                        fontSize: 11,
                        marginRight: 6
                      }}
                    >
                      {b.breakType}: {formatAttendanceTime(b.breakInAt, timeZone)} - {b.breakOutAt ? formatAttendanceTime(b.breakOutAt, timeZone) : 'En curso'}
                    </span>
                  ))}
                </div>
              )}
            </div>

            {/* Marcación objetivo */}
            <div className="employee-field">
              <label htmlFor="correction-target-field" className="employee-field__label" style={{ fontWeight: 600 }}>
                Tipo de corrección solicitada <span style={{ color: '#e11d48' }}>*</span>
              </label>
              <select
                id="correction-target-field"
                className="employee-field__select"
                value={targetField}
                onChange={(e) => handleTargetFieldChange(e.target.value as AttendanceCorrectionTargetField)}
                disabled={isSubmitting}
              >
                <optgroup label="Jornada">
                  <option value="ENTRADA">Hora de Entrada</option>
                  <option value="SALIDA">Hora de Salida</option>
                </optgroup>
                <optgroup label="Pausas intrajornada">
                  <option value="PAUSA_AGREGAR">Registrar pausa omitida</option>
                  <option value="PAUSA_INICIO" disabled={activeBreaks.length === 0}>
                    Corregir inicio de pausa existente {activeBreaks.length === 0 ? '(sin pausas)' : ''}
                  </option>
                  <option value="PAUSA_FIN" disabled={activeBreaks.length === 0}>
                    Corregir fin de pausa existente {activeBreaks.length === 0 ? '(sin pausas)' : ''}
                  </option>
                  <option value="PAUSA_ANULAR" disabled={activeBreaks.length === 0}>
                    Anular pausa registrada por error {activeBreaks.length === 0 ? '(sin pausas)' : ''}
                  </option>
                </optgroup>
              </select>
            </div>

            {/* Selección de pausa para PAUSA_INICIO, PAUSA_FIN, PAUSA_ANULAR */}
            {(targetField === 'PAUSA_INICIO' || targetField === 'PAUSA_FIN' || targetField === 'PAUSA_ANULAR') && (
              <div className="employee-field">
                <label htmlFor="correction-break-select" className="employee-field__label" style={{ fontWeight: 600 }}>
                  Selecciona la pausa a revisar <span style={{ color: '#e11d48' }}>*</span>
                </label>
                {activeBreaks.length === 0 ? (
                  <div style={{ fontSize: 13, color: '#dc2626' }}>
                    Esta jornada no cuenta con pausas activas registradas.
                  </div>
                ) : (
                  <select
                    id="correction-break-select"
                    className="employee-field__select"
                    value={selectedBreakId}
                    onChange={(e) => {
                      const id = e.target.value;
                      setSelectedBreakId(id);
                      const b = activeBreaks.find((x) => x.id === id);
                      if (b) {
                        if (targetField === 'PAUSA_INICIO') {
                          const p = isoToLocalDateTimeParts(b.breakInAt, timeZone);
                          setProposedDate(p.date);
                          setProposedTime(p.time.slice(0, 5));
                        } else if (targetField === 'PAUSA_FIN' && b.breakOutAt) {
                          const p = isoToLocalDateTimeParts(b.breakOutAt, timeZone);
                          setProposedDate(p.date);
                          setProposedTime(p.time.slice(0, 5));
                        }
                      }
                    }}
                    disabled={isSubmitting}
                  >
                    {activeBreaks.map((b) => (
                      <option key={b.id} value={b.id}>
                        {b.breakType} ({formatAttendanceTime(b.breakInAt, timeZone)} - {b.breakOutAt ? formatAttendanceTime(b.breakOutAt, timeZone) : 'En curso'})
                      </option>
                    ))}
                  </select>
                )}
              </div>
            )}

            {/* Tipo de pausa para PAUSA_AGREGAR */}
            {targetField === 'PAUSA_AGREGAR' && (
              <div className="employee-field">
                <label htmlFor="correction-break-type" className="employee-field__label" style={{ fontWeight: 600 }}>
                  Tipo o categoría de la pausa <span style={{ color: '#e11d48' }}>*</span>
                </label>
                <input
                  id="correction-break-type"
                  type="text"
                  className="attendance-filters__input"
                  value={breakType}
                  onChange={(e) => setBreakType(e.target.value)}
                  placeholder="Ej: ALMUERZO, DESCANSO..."
                  disabled={isSubmitting}
                  required
                />
              </div>
            )}

            {/* Fecha y hora propuesta para inicio */}
            {targetField !== 'PAUSA_ANULAR' && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                <label style={{ fontSize: 13, fontWeight: 600, color: '#334155' }}>
                  {targetField === 'PAUSA_AGREGAR'
                    ? 'Inicio de la pausa propuesta *'
                    : targetField === 'PAUSA_FIN'
                    ? 'Nueva hora de fin propuesta'
                    : targetField === 'PAUSA_INICIO'
                    ? 'Nueva hora de inicio propuesta'
                    : 'Fecha y hora propuesta (opcional, carácter informativo)'}
                </label>
                <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                  <div style={{ flex: '1 1 140px' }}>
                    <DatePicker timeZone={timeZone}
                      className="attendance-filters__input"
                      value={proposedDate}
                      onSelectDate={(value) => setProposedDate(value)}
                      disabled={isSubmitting}
                      aria-label="Fecha propuesta"
                    />
                  </div>
                  <div style={{ flex: '1 1 110px' }}>
                    <input
                      type="time"
                      className="attendance-filters__input"
                      value={proposedTime}
                      onChange={(e) => setProposedTime(e.target.value)}
                      disabled={isSubmitting}
                      aria-label="Hora propuesta"
                    />
                  </div>
                </div>
              </div>
            )}

            {/* Fecha y hora de fin para PAUSA_AGREGAR */}
            {targetField === 'PAUSA_AGREGAR' && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                <label style={{ fontSize: 13, fontWeight: 600, color: '#334155' }}>
                  Fin de la pausa propuesta *
                </label>
                <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
                  <div style={{ flex: '1 1 140px' }}>
                    <DatePicker timeZone={timeZone}
                      className="attendance-filters__input"
                      value={proposedEndDate}
                      onSelectDate={(value) => setProposedEndDate(value)}
                      disabled={isSubmitting}
                      aria-label="Fecha fin propuesta"
                    />
                  </div>
                  <div style={{ flex: '1 1 110px' }}>
                    <input
                      type="time"
                      className="attendance-filters__input"
                      value={proposedEndTime}
                      onChange={(e) => setProposedEndTime(e.target.value)}
                      disabled={isSubmitting}
                      aria-label="Hora fin propuesta"
                    />
                  </div>
                </div>
              </div>
            )}

            {/* Motivo de la solicitud */}
            <div className="employee-field">
              <label htmlFor="correction-reason" className="employee-field__label" style={{ fontWeight: 600 }}>
                Motivo de la corrección <span style={{ color: '#e11d48' }}>*</span>
              </label>
              <textarea
                id="correction-reason"
                className="attendance-filters__input"
                style={{ minHeight: 80, resize: 'vertical', fontFamily: 'inherit' }}
                placeholder="Explica detalladamente por qué requieres la revisión de esta marcación o pausa..."
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                maxLength={500}
                required
                disabled={isSubmitting}
              />
              <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: 11, color: '#64748b' }}>
                <span>Mínimo 3 caracteres. No incluyas información médica reservada.</span>
                <span>{reason.length}/500</span>
              </div>
            </div>
          </div>

          <div className="modal-footer" style={{ display: 'flex', justifyContent: 'flex-end', gap: 10 }}>
            <button
              type="button"
              className="attendance-filters__btn attendance-filters__btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="attendance-filters__btn attendance-filters__btn--primary"
              disabled={isSubmitting || reason.trim().length < 3}
            >
              {isSubmitting ? 'Enviando...' : 'Enviar solicitud'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
