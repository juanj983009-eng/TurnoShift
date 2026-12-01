import { useState, useEffect } from 'react';
import { createPortal } from 'react-dom';
import { attendanceApi } from '../../api/attendanceApi';
import { ApiProblemError } from '../../types/api';
import type { AttendanceCorrectionRequest } from '../../types/attendance';
import {
  formatAttendanceDateTime
} from '../../utils/attendanceUtils';
import { IconClose, IconAlertTriangle, IconCheck } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';
import { ModalBackdrop } from '../../components/common/ModalBackdrop';

interface ReviewCorrectionModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly request: AttendanceCorrectionRequest | null;
  readonly mode: 'REVIEW' | 'REJECT';
  readonly timeZone: string;
  readonly onCompleted: (updated: AttendanceCorrectionRequest) => void;
}

export function ReviewCorrectionModal({
  isOpen,
  onClose,
  request,
  mode,
  timeZone,
  onCompleted
}: ReviewCorrectionModalProps) {
  const [comment, setComment] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  useEffect(() => {
    if (isOpen) {
      setComment('');
      setErrorMsg(null);
    }
  }, [isOpen]);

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

  const isReview = mode === 'REVIEW';
  const originalPunch = request.targetField === 'ENTRADA' ? request.recordClockInAt : request.recordClockOutAt;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    const trimmedComment = comment.trim();
    if (trimmedComment.length > 500) {
      setErrorMsg('El comentario no puede superar 500 caracteres.');
      return;
    }

    setIsSubmitting(true);
    setErrorMsg(null);

    try {
      const payload = { comment: trimmedComment || null };
      const updated = isReview
        ? await attendanceApi.markCorrectionRequestReviewed(request.id, payload)
        : await attendanceApi.markCorrectionRequestRejected(request.id, payload);
      onCompleted(updated);
      onClose();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        if (err.status === 409 || err.code === 'ATTENDANCE_CORRECTION_CONFLICT') {
          setErrorMsg(err.detail || 'La solicitud ya fue revisada o rechazada previamente por otro usuario.');
        } else {
          setErrorMsg(err.detail || `Error (${err.code}): No se pudo procesar la solicitud.`);
        }
      } else {
        setErrorMsg('Error de conexión al procesar la solicitud.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return createPortal(
    <ModalBackdrop tone="blue"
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
        aria-labelledby="review-modal-title"
        aria-modal="true"
      >
        <div className="modal-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <span style={{ color: isReview ? '#059669' : '#e11d48', display: 'flex' }}>
              {isReview ? <IconCheck size={22} /> : <IconAlertTriangle size={22} />}
            </span>
            <h2 id="review-modal-title" className="modal-title" style={{ margin: 0, fontSize: 17, fontWeight: 700 }}>
              {isReview ? 'Marcar solicitud como revisada' : 'Rechazar solicitud de corrección'}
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

            {/* Aviso de no mutación automática */}
            <div
              style={{
                background: '#f8fafc',
                border: '1px solid #cbd5e1',
                borderRadius: 8,
                padding: '12px 14px',
                fontSize: 12,
                color: '#475569',
                lineHeight: 1.45
              }}
            >
              <strong>Nota importante:</strong> Esta acción registra formalmente la revisión administrativa de la solicitud para auditoría.
              <strong> No modifica automáticamente</strong> la jornada registrada en el sistema de asistencia.
            </div>

            {/* Datos de la solicitud */}
            <div
              style={{
                display: 'flex',
                flexDirection: 'column',
                gap: 8,
                fontSize: 13,
                background: '#fafafa',
                border: '1px solid #f1f5f9',
                borderRadius: 8,
                padding: '12px 14px'
              }}
            >
              <div>
                <span style={{ color: '#64748b' }}>Colaborador: </span>
                <strong>{request.employeeDisplayName || '—'}</strong>{' '}
                {request.employeeCode && <span style={{ color: '#64748b' }}>({request.employeeCode})</span>}
              </div>
              <div>
                <span style={{ color: '#64748b' }}>Objetivo de la corrección: </span>
                <strong>
                  {request.targetField === 'ENTRADA'
                    ? 'Hora de Entrada'
                    : request.targetField === 'SALIDA'
                    ? 'Hora de Salida'
                    : request.targetField === 'PAUSA_AGREGAR'
                    ? 'Registrar pausa omitida'
                    : request.targetField === 'PAUSA_INICIO'
                    ? 'Corregir inicio de pausa'
                    : request.targetField === 'PAUSA_FIN'
                    ? 'Corregir fin de pausa'
                    : 'Anular pausa registrada por error'}
                </strong>
              </div>
              {request.breakType && (
                <div>
                  <span style={{ color: '#64748b' }}>Categoría de pausa: </span>
                  <span style={{ background: '#e0e7ff', color: '#3730a3', padding: '1px 6px', borderRadius: 4, fontWeight: 600 }}>
                    {request.breakType}
                  </span>
                </div>
              )}
              <div>
                <span style={{ color: '#64748b' }}>Valor original registrado: </span>
                <span>
                  {request.targetField === 'PAUSA_AGREGAR'
                    ? 'Sin registro previo'
                    : request.targetField.startsWith('PAUSA_')
                    ? `${request.recordClockInAt ? formatAttendanceDateTime(request.recordClockInAt, timeZone) : '—'}${
                        request.originalBreakEnd ? ' a ' + formatAttendanceDateTime(request.originalBreakEnd, timeZone) : ''
                      }`
                    : originalPunch
                    ? formatAttendanceDateTime(originalPunch, timeZone)
                    : 'Sin marcación'}
                </span>
              </div>
              <div>
                <span style={{ color: '#64748b' }}>Propuesta presentada: </span>
                <span>
                  {request.targetField === 'PAUSA_ANULAR'
                    ? 'Anulación formal de la pausa'
                    : request.targetField === 'PAUSA_AGREGAR'
                    ? `${request.proposedDateTime ? formatAttendanceDateTime(request.proposedDateTime, timeZone) : '—'}${
                        request.proposedBreakEnd ? ' a ' + formatAttendanceDateTime(request.proposedBreakEnd, timeZone) : ''
                      }`
                    : request.proposedDateTime
                    ? formatAttendanceDateTime(request.proposedDateTime, timeZone)
                    : 'Ninguna'}
                </span>
              </div>
              <div>
                <span style={{ color: '#64748b' }}>Motivo presentado: </span>
                <span style={{ fontStyle: 'italic', color: '#1e293b' }}>"{request.reason}"</span>
              </div>
            </div>

            {/* Comentario de revisión o rechazo */}
            <div className="employee-field">
              <label htmlFor="review-comment" className="employee-field__label" style={{ fontWeight: 600 }}>
                Comentario de resolución (opcional)
              </label>
              <textarea
                id="review-comment"
                className="attendance-filters__input"
                style={{ minHeight: 70, resize: 'vertical', fontFamily: 'inherit' }}
                placeholder={isReview ? 'Observaciones o confirmación de la revisión...' : 'Indica el motivo del rechazo para conocimiento del colaborador...'}
                value={comment}
                onChange={(e) => setComment(e.target.value)}
                maxLength={500}
                disabled={isSubmitting}
              />
              <div style={{ display: 'flex', justifyContent: 'flex-end', fontSize: 11, color: '#64748b' }}>
                <span>{comment.length}/500</span>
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
              className={`attendance-filters__btn ${
                isReview ? 'attendance-filters__btn--primary' : 'attendance-btn-danger'
              }`}
              style={
                !isReview
                  ? { background: '#e11d48', borderColor: '#e11d48', color: '#ffffff' }
                  : undefined
              }
              disabled={isSubmitting}
            >
              {isSubmitting
                ? 'Procesando...'
                : isReview
                ? 'Confirmar como revisada'
                : 'Rechazar solicitud'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>,
    document.body
  );
}
