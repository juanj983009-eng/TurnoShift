import { DatePicker } from '../../components/common/DatePicker';
import { useState, useEffect, useCallback } from 'react';
import { createPortal } from 'react-dom';
import { attendanceApi } from '../../api/attendanceApi';
import { ApiProblemError } from '../../types/api';
import type {
  AttendanceCorrectionRequest,
  AttendanceCorrectionApplicationResponse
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
import { IconClose, IconAlertTriangle, IconCheck } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface ApplyCorrectionModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly request: AttendanceCorrectionRequest | null;
  readonly recordLockVersion?: number;
  readonly breakLockVersion?: number | null;
  readonly timeZone: string;
  readonly onCompleted: (res: AttendanceCorrectionApplicationResponse) => void;
}

export function ApplyCorrectionModal({
  isOpen,
  onClose,
  request,
  recordLockVersion,
  breakLockVersion,
  timeZone,
  onCompleted
}: ApplyCorrectionModalProps) {
  const [effectiveDate, setEffectiveDate] = useState<string>('');
  const [effectiveTime, setEffectiveTime] = useState<string>('');
  const [effectiveEndDate, setEffectiveEndDate] = useState<string>('');
  const [effectiveEndTime, setEffectiveEndTime] = useState<string>('');
  const [breakType, setBreakType] = useState<string>('DESCANSO');
  const [reason, setReason] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const [loadedRecordLockVersion, setLoadedRecordLockVersion] = useState<number | null>(null);
  const [loadedBreakLockVersion, setLoadedBreakLockVersion] = useState<number | null>(null);
  const [isLoadingVersions, setIsLoadingVersions] = useState<boolean>(false);
  const [versionError, setVersionError] = useState<string | null>(null);

  const loadVersions = useCallback(async () => {
    if (!request) return;
    setIsLoadingVersions(true);
    setVersionError(null);
    try {
      const rec = await attendanceApi.getAttendanceRecordById(request.attendanceRecordId);
      setLoadedRecordLockVersion(rec.lockVersion ?? 0);
      if (request.attendanceBreakId) {
        const brk = rec.breaks?.find((b) => b.id === request.attendanceBreakId);
        if (brk) {
          setLoadedBreakLockVersion(brk.lockVersion ?? 0);
        } else {
          setVersionError(`La pausa asociada (${request.attendanceBreakId}) no fue encontrada en la jornada.`);
          setLoadedBreakLockVersion(null);
        }
      } else {
        setLoadedBreakLockVersion(null);
      }
    } catch (err: unknown) {
      if (err instanceof ApiProblemError) {
        setVersionError(err.detail || 'No se pudieron obtener las versiones actualizadas de la jornada o pausa.');
      } else {
        setVersionError('No se pudieron obtener las versiones actualizadas de la jornada o pausa.');
      }
      setLoadedRecordLockVersion(null);
      setLoadedBreakLockVersion(null);
    } finally {
      setIsLoadingVersions(false);
    }
  }, [request]);

  useEffect(() => {
    if (isOpen && request) {
      loadVersions();
      if (request.targetField === 'PAUSA_AGREGAR') {
        const sourceIso = request.proposedDateTime || request.recordClockInAt;
        if (sourceIso) {
          const parts = isoToLocalDateTimeParts(sourceIso, timeZone);
          setEffectiveDate(parts.date);
          setEffectiveTime(parts.time.slice(0, 5));
        }
        if (request.proposedBreakEnd) {
          const parts = isoToLocalDateTimeParts(request.proposedBreakEnd, timeZone);
          setEffectiveEndDate(parts.date);
          setEffectiveEndTime(parts.time.slice(0, 5));
        } else if (sourceIso) {
          const parts = isoToLocalDateTimeParts(sourceIso, timeZone);
          setEffectiveEndDate(parts.date);
          setEffectiveEndTime(parts.time.slice(0, 5));
        }
        setBreakType(request.breakType || 'DESCANSO');
      } else if (request.targetField !== 'PAUSA_ANULAR') {
        const sourceIso = request.proposedDateTime ||
          (request.targetField === 'ENTRADA' ? request.recordClockInAt : request.recordClockOutAt);

        if (sourceIso) {
          const parts = isoToLocalDateTimeParts(sourceIso, timeZone);
          setEffectiveDate(parts.date);
          setEffectiveTime(parts.time.slice(0, 5));
        } else {
          const nowParts = isoToLocalDateTimeParts(new Date().toISOString(), timeZone);
          setEffectiveDate(nowParts.date);
          setEffectiveTime(nowParts.time.slice(0, 5));
        }
      }
      setReason('');
      setErrorMsg(null);
    }
  }, [isOpen, request, timeZone, loadVersions]);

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

  if (!isOpen || !request) return null;

  const isAnular = request.targetField === 'PAUSA_ANULAR';
  const isAgregar = request.targetField === 'PAUSA_AGREGAR';
  const originalPunch = request.targetField === 'ENTRADA' ? request.recordClockInAt : request.recordClockOutAt;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    if (!isAnular && (!effectiveDate || !effectiveTime)) {
      setErrorMsg('Debe especificar la fecha y hora efectivas.');
      return;
    }

    if (isAgregar && (!effectiveEndDate || !effectiveEndTime)) {
      setErrorMsg('Debe especificar la fecha y hora de fin de la pausa.');
      return;
    }

    const trimmedReason = reason.trim();
    if (trimmedReason.length < 3) {
      setErrorMsg('El motivo de la aplicación debe contener al menos 3 caracteres.');
      return;
    }
    if (trimmedReason.length > 500) {
      setErrorMsg('El motivo no puede exceder los 500 caracteres.');
      return;
    }

    let utcIso: string | null = null;
    if (!isAnular) {
      try {
        utcIso = localDateTimeToUtcIso(effectiveDate, effectiveTime, timeZone);
      } catch (err: unknown) {
        setErrorMsg(err instanceof Error ? err.message : 'Fecha u hora no válida.');
        return;
      }
    }

    let utcEndIso: string | null = null;
    if (isAgregar) {
      try {
        utcEndIso = localDateTimeToUtcIso(effectiveEndDate, effectiveEndTime, timeZone);
      } catch (err: unknown) {
        setErrorMsg(err instanceof Error ? err.message : 'Fecha u hora de fin no válida.');
        return;
      }
    }

    const finalRecordLockVersion = loadedRecordLockVersion ?? recordLockVersion;
    if (finalRecordLockVersion == null) {
      setErrorMsg('No se dispone de la versión oficial de la jornada. Reintente cargarla.');
      return;
    }

    const isBreakTarget = request.targetField === 'PAUSA_INICIO' || request.targetField === 'PAUSA_FIN' || request.targetField === 'PAUSA_ANULAR';
    const finalBreakLockVersion = loadedBreakLockVersion !== null ? loadedBreakLockVersion : breakLockVersion;
    if (isBreakTarget && finalBreakLockVersion == null) {
      setErrorMsg('No se dispone de la versión oficial de la pausa. Reintente cargarla.');
      return;
    }

    setIsSubmitting(true);
    setErrorMsg(null);

    try {
      const idempotencyKey = generateIdempotencyKey();
      const response = await attendanceApi.applyCorrectionRequest(
        request.id,
        {
          targetField: request.targetField,
          newInstant: utcIso,
          reason: trimmedReason,
          expectedRecordLockVersion: finalRecordLockVersion,
          expectedRequestLockVersion: request.lockVersion,
          attendanceBreakId: request.attendanceBreakId || null,
          expectedBreakLockVersion: isBreakTarget ? finalBreakLockVersion : (finalBreakLockVersion != null ? finalBreakLockVersion : null),
          newBreakEnd: utcEndIso,
          breakType: isAgregar ? breakType.trim() : (request.breakType || null)
        },
        idempotencyKey
      );

      onCompleted(response);
      onClose();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409 || err.code === 'RECORD_LOCK_CONFLICT' || err.code === 'CORRECTION_REQUEST_CONFLICT' || err.code === 'BREAK_LOCK_CONFLICT') {
          setErrorMsg(err.detail || 'Conflicto de concurrencia: el registro o pausa fue modificado por otro usuario. Por favor recarga los datos.');
        } else if (err.status === 403 || err.code === 'FORBIDDEN_SELF_APPLICATION') {
          setErrorMsg(err.detail || 'No puedes aplicar una corrección sobre tu propia solicitud de asistencia.');
        } else if (err.status === 422 || err.code === 'BREAK_OUTSIDE_ATTENDANCE_BOUNDS') {
          setErrorMsg(err.detail || 'La pausa queda fuera de los límites de la jornada o se solapa con otra pausa.');
        } else if (err.status === 400 || err.code === 'ATTENDANCE_CHRONOLOGY_VIOLATION') {
          setErrorMsg(err.detail || 'Violación cronológica: la salida no puede ser anterior a la entrada ni en el futuro.');
        } else {
          setErrorMsg(err.detail || `Error (${err.code}): No se pudo aplicar la corrección.`);
        }
      } else {
        setErrorMsg('Error de conexión al procesar la corrección.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const modalContent = (
    <ModalBackdrop tone="violet" className="catalog-dialog-overlay" onClick={onClose} role="dialog" aria-modal="true" aria-labelledby="apply-corr-title">
      <div className="catalog-dialog" style={{ maxWidth: '620px' }} onClick={(e) => e.stopPropagation()}>
        <header className="catalog-dialog-header">
          <h2 id="apply-corr-title" className="catalog-dialog-title" style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconCheck size={20} className="text-primary" />
            Aplicar corrección de asistencia
          </h2>
          <button
            type="button"
            className="catalog-dialog-close"
            onClick={onClose}
            aria-label="Cerrar modal"
            disabled={isSubmitting}
          >
            <IconClose size={20} />
          </button>
        </header>

        <form onSubmit={handleSubmit}>
          <div className="catalog-dialog-body" style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
            {/* Control de Versiones Oficiales Cargadas por ID */}
            {isLoadingVersions && (
              <div style={{ background: '#f1f5f9', padding: '10px 14px', borderRadius: '6px', fontSize: '13px', color: '#475569', display: 'flex', alignItems: 'center', gap: '8px' }}>
                <span>Obteniendo versiones oficiales autorizadas de la jornada{request.attendanceBreakId ? ' y de la pausa' : ''}...</span>
              </div>
            )}

            {versionError && (
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', color: '#b91c1c', background: '#fef2f2', border: '1px solid #fecaca', padding: '10px 14px', borderRadius: '6px', fontSize: '13px' }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
                  <IconAlertTriangle size={18} />
                  <span>{versionError}</span>
                </div>
                <button
                  type="button"
                  className="btn btn-secondary"
                  style={{ padding: '4px 10px', fontSize: '12px', whiteSpace: 'nowrap' }}
                  onClick={loadVersions}
                  disabled={isLoadingVersions}
                >
                  {isLoadingVersions ? 'Reintentando...' : 'Reintentar'}
                </button>
              </div>
            )}

            {!isLoadingVersions && !versionError && (loadedRecordLockVersion !== null || recordLockVersion !== undefined) && (
              <div style={{ display: 'flex', gap: '16px', fontSize: '12px', color: '#475569', background: '#f8fafc', padding: '8px 12px', borderRadius: '6px', border: '1px solid #e2e8f0' }}>
                <span>Versión de jornada: <strong>v{loadedRecordLockVersion ?? recordLockVersion}</strong></span>
                {request.attendanceBreakId && (
                  <span>Versión de pausa: <strong>v{loadedBreakLockVersion ?? breakLockVersion ?? 'N/A'}</strong></span>
                )}
              </div>
            )}

            {/* Resumen del colaborador y solicitud */}
            <div style={{ background: 'var(--color-bg-secondary, #f8fafc)', padding: '12px 16px', borderRadius: '8px', border: '1px solid var(--color-border, #e2e8f0)' }}>
              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '8px', fontSize: '13px' }}>
                <div>
                  <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Colaborador:</span>{' '}
                  <strong>{request.employeeDisplayName || '—'}</strong> {request.employeeCode ? `(${request.employeeCode})` : ''}
                </div>
                <div>
                  <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Campo a corregir:</span>{' '}
                  <span className="attendance-badge badge-in" style={{ fontWeight: 600 }}>
                    {request.targetField}
                  </span>
                </div>
                {request.breakType && (
                  <div>
                    <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Categoría:</span>{' '}
                    <strong>{request.breakType}</strong>
                  </div>
                )}
                <div>
                  <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Marcación original:</span>{' '}
                  {isAgregar
                    ? 'Sin registro previo'
                    : request.targetField.startsWith('PAUSA_')
                    ? `${request.recordClockInAt ? formatAttendanceDate(request.recordClockInAt, timeZone) + ' ' + formatAttendanceTime(request.recordClockInAt, timeZone) : '—'}${
                        request.originalBreakEnd ? ' a ' + formatAttendanceTime(request.originalBreakEnd, timeZone) : ''
                      }`
                    : originalPunch
                    ? `${formatAttendanceDate(originalPunch, timeZone)} ${formatAttendanceTime(originalPunch, timeZone)}`
                    : 'Sin registro (Jornada abierta)'}
                </div>
                <div>
                  <span style={{ color: 'var(--color-text-secondary, #64748b)', fontWeight: 500 }}>Propuesta colaborador:</span>{' '}
                  {isAnular
                    ? 'Anular pausa'
                    : isAgregar
                    ? `${request.proposedDateTime ? formatAttendanceTime(request.proposedDateTime, timeZone) : '—'} a ${request.proposedBreakEnd ? formatAttendanceTime(request.proposedBreakEnd, timeZone) : '—'}`
                    : request.proposedDateTime
                    ? `${formatAttendanceDate(request.proposedDateTime, timeZone)} ${formatAttendanceTime(request.proposedDateTime, timeZone)}`
                    : 'Sin propuesta de hora'}
                </div>
              </div>
              <div style={{ marginTop: '8px', fontSize: '12px', color: 'var(--color-text-secondary, #475569)', fontStyle: 'italic' }}>
                <strong>Motivo del colaborador:</strong> "{request.reason}"
              </div>
            </div>

            {/* Formulario de confirmación expresa de nuevos valores */}
            {!isAnular && (
              <div>
                <label style={{ display: 'block', fontSize: '13px', fontWeight: 600, marginBottom: '6px' }}>
                  {isAgregar ? 'Inicio de la pausa efectiva (' + timeZone + ') *' : 'Nuevo instante efectivo (' + timeZone + ') *'}
                </label>
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label htmlFor="eff-date" style={{ display: 'block', fontSize: '12px', color: 'var(--color-text-secondary, #64748b)', marginBottom: '4px' }}>
                      Fecha
                    </label>
                    <DatePicker timeZone={timeZone}
                      id="eff-date"
                      className="form-control"
                      value={effectiveDate}
                      onSelectDate={(value) => setEffectiveDate(value)}
                      required
                      disabled={isSubmitting}
                      style={{ width: '100%', padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--color-border, #cbd5e1)' }}
                    />
                  </div>
                  <div>
                    <label htmlFor="eff-time" style={{ display: 'block', fontSize: '12px', color: 'var(--color-text-secondary, #64748b)', marginBottom: '4px' }}>
                      Hora (HH:mm)
                    </label>
                    <input
                      id="eff-time"
                      type="time"
                      className="form-control"
                      value={effectiveTime}
                      onChange={(e) => setEffectiveTime(e.target.value)}
                      required
                      disabled={isSubmitting}
                      style={{ width: '100%', padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--color-border, #cbd5e1)' }}
                    />
                  </div>
                </div>
              </div>
            )}

            {isAgregar && (
              <div>
                <label style={{ display: 'block', fontSize: '13px', fontWeight: 600, marginBottom: '6px' }}>
                  Fin de la pausa efectiva ({timeZone}) *
                </label>
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
                  <div>
                    <label htmlFor="eff-end-date" style={{ display: 'block', fontSize: '12px', color: 'var(--color-text-secondary, #64748b)', marginBottom: '4px' }}>
                      Fecha fin
                    </label>
                    <DatePicker timeZone={timeZone}
                      id="eff-end-date"
                      className="form-control"
                      value={effectiveEndDate}
                      onSelectDate={(value) => setEffectiveEndDate(value)}
                      required
                      disabled={isSubmitting}
                      style={{ width: '100%', padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--color-border, #cbd5e1)' }}
                    />
                  </div>
                  <div>
                    <label htmlFor="eff-end-time" style={{ display: 'block', fontSize: '12px', color: 'var(--color-text-secondary, #64748b)', marginBottom: '4px' }}>
                      Hora fin (HH:mm)
                    </label>
                    <input
                      id="eff-end-time"
                      type="time"
                      className="form-control"
                      value={effectiveEndTime}
                      onChange={(e) => setEffectiveEndTime(e.target.value)}
                      required
                      disabled={isSubmitting}
                      style={{ width: '100%', padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--color-border, #cbd5e1)' }}
                    />
                  </div>
                </div>
              </div>
            )}

            {isAnular && (
              <div style={{ background: '#fef2f2', border: '1px solid #fecaca', borderRadius: '6px', padding: '12px 14px', fontSize: '13px', color: '#991b1b' }}>
                <strong>Confirmación de anulación:</strong> Se anulará formalmente la pausa registrada por error. El registro permanecerá en la base de datos como evidencia inmutable para fines de auditoría legal y laboral, pero dejará de computarse en reportes de asistencia.
              </div>
            )}

            {/* Motivo de la aplicación obligatoria */}
            <div>
              <label htmlFor="app-reason" style={{ display: 'block', fontSize: '13px', fontWeight: 600, marginBottom: '6px' }}>
                Motivo de la corrección aplicada *
              </label>
              <textarea
                id="app-reason"
                className="form-control"
                rows={3}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Indica la justificación de la corrección (mínimo 3 caracteres, ej: Verificado con bitácora o cámaras)..."
                required
                disabled={isSubmitting}
                maxLength={500}
                style={{ width: '100%', padding: '8px 10px', borderRadius: '6px', border: '1px solid var(--color-border, #cbd5e1)', resize: 'vertical' }}
              />
              <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '11px', color: 'var(--color-text-secondary, #64748b)', marginTop: '2px' }}>
                <span>Obligatorio para auditoría. Quedará registrado de forma inmutable.</span>
                <span>{reason.trim().length} / 500</span>
              </div>
            </div>

            {/* Advertencia / Invariante */}
            <div style={{ background: '#fef3c7', borderLeft: '4px solid #f59e0b', padding: '10px 14px', borderRadius: '4px', fontSize: '12px', color: '#92400e' }}>
              <strong>Advertencia de auditoría:</strong> Al aplicar esta corrección, se actualizará el registro oficial de jornada, la solicitud pasará a estado <strong>APLICADA</strong> y el cambio se conservará permanentemente en el historial inmutable de correcciones.
            </div>

            {errorMsg && (
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px', color: 'var(--color-danger, #b91c1c)', background: '#fef2f2', border: '1px solid #fecaca', padding: '10px 14px', borderRadius: '6px', fontSize: '13px' }}>
                <IconAlertTriangle size={18} />
                <span>{errorMsg}</span>
              </div>
            )}
          </div>

          <footer className="catalog-dialog-footer" style={{ marginTop: '16px', display: 'flex', justifyContent: 'flex-end', gap: '8px' }}>
            <button
              type="button"
              className="btn btn-secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="btn btn-primary"
              disabled={
                isSubmitting ||
                isLoadingVersions ||
                Boolean(versionError) ||
                (loadedRecordLockVersion === null && recordLockVersion === undefined) ||
                ((request.targetField === 'PAUSA_INICIO' || request.targetField === 'PAUSA_FIN' || request.targetField === 'PAUSA_ANULAR') &&
                  loadedBreakLockVersion === null && breakLockVersion === undefined) ||
                reason.trim().length < 3
              }
              style={{ display: 'flex', alignItems: 'center', gap: '6px' }}
            >
              {isSubmitting ? 'Aplicando...' : 'Aplicar corrección'}
            </button>
          </footer>
        </form>
      </div>
    </ModalBackdrop>
  );

  return createPortal(modalContent, document.body);
}
