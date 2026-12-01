import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import { shiftDropApi } from '../../api/shiftDropApi';
import { ApiProblemError } from '../../types/api';
import type { MyPublishedShiftItemResponse } from '../../types/schedule';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange, formatDurationMinutes } from '../../utils/dateUtils';
import {
  IconClose,
  IconAlertTriangle,
  IconClock,
  IconBriefcase,
  IconShieldAlert, IconCalendar } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';

interface RequestShiftDropModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly shift: MyPublishedShiftItemResponse | null;
  readonly timeZone: string;
  readonly onDropCreated: () => void;
}

export function RequestShiftDropModal({
  isOpen,
  onClose,
  shift,
  timeZone,
  onDropCreated
}: RequestShiftDropModalProps) {
  const [reasonNote, setReasonNote] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);

  // Conserva la clave de idempotencia al reintentar la misma mutación
  const pendingRef = useRef<{ signature: string; key: string } | null>(null);

  useEffect(() => {
    if (isOpen) {
      setReasonNote('');
      setIsSubmitting(false);
      setErrorProblem(null);
      pendingRef.current = null;
    }
  }, [isOpen]);

  // Manejo de tecla Escape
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

  if (!isOpen || !shift) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    const trimmedReason = reasonNote.trim() || undefined;
    const signature = JSON.stringify({ assignmentId: shift.assignmentId, reasonNote: trimmedReason });
    const pending = pendingRef.current;
    const key =
      pending && pending.signature === signature
        ? pending.key
        : generateIdempotencyKey();
    pendingRef.current = { signature, key };

    setIsSubmitting(true);
    setErrorProblem(null);

    try {
      await shiftDropApi.createShiftDrop(
        {
          assignmentId: shift.assignmentId,
          reasonNote: trimmedReason
        },
        key
      );
      pendingRef.current = null;
      onDropCreated();
      onClose();
    } catch (err) {
      if (err instanceof ApiProblemError) {
        setErrorProblem(err);
      } else {
        setErrorProblem(ApiProblemError.createNetworkError());
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <ModalBackdrop
      className="catalog-dialog-overlay"
      onClick={() => {
        if (!isSubmitting) onClose();
      }}
      role="presentation"
    >
      <div
        className="catalog-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="shift-drop-modal-title"
        onClick={(e) => e.stopPropagation()}
        style={{ maxWidth: '520px' }}
      >
        <div className="catalog-dialog__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCalendar size={18} />
          </ModalHeaderIcon>
          <div>
            <span
              style={{
                fontSize: '11px',
                fontWeight: 700,
                color: 'var(--color-primary, #0284c7)',
                textTransform: 'uppercase',
                letterSpacing: '0.05em'
              }}
            >
              Bolsa de Cobertura • Cesión de Turno
            </span>
            <h2 id="shift-drop-modal-title" className="catalog-dialog__title" style={{ margin: '4px 0 0 0' }}>
              Solicitar Cesión de Turno
            </h2>
          </div>
        </div>
          <button
            type="button"
            className="catalog-dialog__close"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="catalog-dialog__body" style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
            {/* Resumen del turno */}
            <div
              style={{
                background: 'var(--surface-sunken, #f8fafc)',
                padding: 'var(--space-3)',
                borderRadius: 'var(--radius-md)',
                border: '1px solid var(--border)'
              }}
            >
              <div style={{ fontWeight: 600, color: 'var(--text-main)', marginBottom: '4px' }}>
                {formatDateReadable(shift.startsAt, timeZone)}
              </div>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 'var(--space-3)',
                  fontSize: 'var(--text-sm)',
                  color: 'var(--text-muted)'
                }}
              >
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                  <IconClock size={15} />
                  {formatTimeRange(shift.startsAt, shift.endsAt, timeZone)} ({formatDurationMinutes(shift.durationMinutes)})
                </span>
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                  <IconBriefcase size={15} />
                  {shift.positionName}
                </span>
              </div>
              {shift.siteName && (
                <div style={{ fontSize: 'var(--text-xs)', color: 'var(--text-muted)', marginTop: '4px' }}>
                  📍 Sede: {shift.siteName}
                </div>
              )}
            </div>

            {/* Aviso de Responsabilidad Activa */}
            <div
              style={{
                display: 'flex',
                gap: 'var(--space-3)',
                padding: 'var(--space-3)',
                background: '#fffbeb',
                border: '1px solid #fef3c7',
                borderRadius: 'var(--radius-md)',
                color: '#92400e',
                fontSize: 'var(--text-xs)',
                lineHeight: 1.5
              }}
              role="note"
            >
              <span style={{ flexShrink: 0, marginTop: '2px', color: '#d97706', display: 'inline-flex' }}>
                <IconAlertTriangle size={20} />
              </span>
              <div>
                <strong style={{ display: 'block', marginBottom: '2px', color: '#78350f' }}>
                  Aviso de Responsabilidad Activa
                </strong>
                El turno seguirá asignado bajo tu responsabilidad física hasta que un compañero se postule y la supervisión
                apruebe formalmente la cobertura. Si nadie toma el turno o la solicitud no es aprobada, deberás asistir con normalidad.
              </div>
            </div>

            {/* Motivo de la cesión */}
            <div>
              <label
                htmlFor="shift-drop-reason"
                style={{
                  display: 'block',
                  fontSize: 'var(--text-xs)',
                  fontWeight: 600,
                  color: 'var(--text-main)',
                  marginBottom: 'var(--space-1)'
                }}
              >
                Motivo de la cesión (opcional):
              </label>
              <textarea
                id="shift-drop-reason"
                className="catalog-input"
                rows={3}
                placeholder="Indica el motivo por el cual pones a disposición este turno..."
                value={reasonNote}
                onChange={(e) => setReasonNote(e.target.value)}
                disabled={isSubmitting}
                maxLength={500}
                style={{ width: '100%', resize: 'vertical' }}
              />
              <span style={{ fontSize: '11px', color: 'var(--text-muted)', display: 'block', marginTop: '2px' }}>
                Máximo 500 caracteres. Visible para supervisión.
              </span>
            </div>

            {/* Error banner */}
            {errorProblem && (
              <div
                style={{
                  display: 'flex',
                  gap: 'var(--space-2)',
                  alignItems: 'center',
                  padding: 'var(--space-3)',
                  background: '#fef2f2',
                  border: '1px solid #fecaca',
                  borderRadius: 'var(--radius-md)',
                  color: '#991b1b',
                  fontSize: 'var(--text-xs)'
                }}
                role="alert"
              >
                <span style={{ flexShrink: 0, display: 'inline-flex' }}>
                  <IconShieldAlert size={18} />
                </span>
                <div>
                  <strong>{errorProblem.title || 'Error al solicitar cesión'}</strong>
                  {errorProblem.detail && <div>{errorProblem.detail}</div>}
                </div>
              </div>
            )}
          </div>

          <div
            className="catalog-dialog__footer"
            style={{
              display: 'flex',
              justifyContent: 'flex-end',
              gap: 'var(--space-2)',
              padding: 'var(--space-4)',
              borderTop: '1px solid var(--border)'
            }}
          >
            <button
              type="button"
              className="swap-btn swap-btn--outline"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="swap-btn swap-btn--primary"
              disabled={isSubmitting}
              style={{
                background: 'var(--color-primary, #0284c7)',
                color: '#fff',
                borderColor: 'var(--color-primary, #0284c7)'
              }}
            >
              {isSubmitting ? 'Solicitando...' : 'Publicar en Bolsa de Cobertura'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
