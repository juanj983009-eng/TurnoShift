import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import { shiftDropApi } from '../../api/shiftDropApi';
import { ApiProblemError } from '../../types/api';
import type { ShiftDropResponse } from '../../types/shiftDrop';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange } from '../../utils/dateUtils';
import {
  IconClose,
  IconClock,
  IconBriefcase,
  IconShieldAlert,
  IconCheck, IconCalendar } from '../../components/common/Icons';
import '../../styles/catalog-dialog.css';

interface ApplyCoverageModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly drop: ShiftDropResponse | null;
  readonly timeZone: string;
  readonly onClaimApplied: () => void;
}

export function ApplyCoverageModal({
  isOpen,
  onClose,
  drop,
  timeZone,
  onClaimApplied
}: ApplyCoverageModalProps) {
  const [candidateNote, setCandidateNote] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);

  // Conserva la clave de idempotencia al reintentar la misma mutación
  const pendingRef = useRef<{ signature: string; key: string } | null>(null);

  useEffect(() => {
    if (isOpen) {
      setCandidateNote('');
      setIsSubmitting(false);
      setErrorProblem(null);
      pendingRef.current = null;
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

  if (!isOpen || !drop) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (isSubmitting) return;

    const trimmedNote = candidateNote.trim() || undefined;
    const signature = JSON.stringify({ dropId: drop.id, candidateNote: trimmedNote });
    const pending = pendingRef.current;
    const key =
      pending && pending.signature === signature
        ? pending.key
        : generateIdempotencyKey();
    pendingRef.current = { signature, key };

    setIsSubmitting(true);
    setErrorProblem(null);

    try {
      await shiftDropApi.applyToShiftDrop(
        drop.id,
        {
          candidateNote: trimmedNote
        },
        key
      );
      pendingRef.current = null;
      onClaimApplied();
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
        aria-labelledby="apply-coverage-modal-title"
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
              Bolsa de Cobertura • Postulación
            </span>
            <h2 id="apply-coverage-modal-title" className="catalog-dialog__title" style={{ margin: '4px 0 0 0' }}>
              Postularse para Cubrir Turno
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
            {/* Detalle del turno ofrecido */}
            <div
              style={{
                background: 'var(--surface-sunken, #f8fafc)',
                padding: 'var(--space-3)',
                borderRadius: 'var(--radius-md)',
                border: '1px solid var(--border)'
              }}
            >
              <div style={{ fontWeight: 600, color: 'var(--text-main)', marginBottom: '4px' }}>
                {formatDateReadable(drop.startsAt, timeZone)}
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
                  {formatTimeRange(drop.startsAt, drop.endsAt, timeZone)}
                </span>
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: '4px' }}>
                  <IconBriefcase size={15} />
                  {drop.positionName || 'Puesto'}
                </span>
              </div>
              {drop.titularEmployeeName && (
                <div style={{ fontSize: 'var(--text-xs)', color: 'var(--text-muted)', marginTop: '4px' }}>
                  👤 Cedido por: <strong>{drop.titularEmployeeName}</strong>
                </div>
              )}
              {drop.reasonNote && (
                <div style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', fontStyle: 'italic', marginTop: '4px' }}>
                  Motivo: «{drop.reasonNote}»
                </div>
              )}
            </div>

            {/* Aviso de requisitos y confirmación */}
            <div
              style={{
                display: 'flex',
                gap: 'var(--space-3)',
                padding: 'var(--space-3)',
                background: '#f0fdf4',
                border: '1px solid #bbf7d0',
                borderRadius: 'var(--radius-md)',
                color: '#166534',
                fontSize: 'var(--text-xs)',
                lineHeight: 1.5
              }}
              role="note"
            >
              <span style={{ flexShrink: 0, marginTop: '2px', color: '#16a34a', display: 'inline-flex' }}>
                <IconCheck size={18} />
              </span>
              <div>
                <strong style={{ display: 'block', marginBottom: '2px', color: '#14532d' }}>
                  Verificación de compatibilidad
                </strong>
                Al postularte, el sistema comprobará automáticamente que no tengas turnos solapados en esta u otra sede y que cumplas el descanso mínimo reglamentario (11 horas).
              </div>
            </div>

            {/* Comentario opcional */}
            <div>
              <label
                htmlFor="apply-coverage-note"
                style={{
                  display: 'block',
                  fontSize: 'var(--text-xs)',
                  fontWeight: 600,
                  color: 'var(--text-main)',
                  marginBottom: 'var(--space-1)'
                }}
              >
                Comentario de disponibilidad (opcional):
              </label>
              <textarea
                id="apply-coverage-note"
                className="catalog-input"
                rows={3}
                placeholder="Indica cualquier detalle relevante sobre tu disponibilidad..."
                value={candidateNote}
                onChange={(e) => setCandidateNote(e.target.value)}
                disabled={isSubmitting}
                maxLength={500}
                style={{ width: '100%', resize: 'vertical' }}
              />
            </div>

            {/* Banner de error o motivos de inelegibilidad devueltos por la API */}
            {errorProblem && (
              <div
                style={{
                  display: 'flex',
                  gap: 'var(--space-2)',
                  alignItems: 'flex-start',
                  padding: 'var(--space-3)',
                  background: '#fef2f2',
                  border: '1px solid #fecaca',
                  borderRadius: 'var(--radius-md)',
                  color: '#991b1b',
                  fontSize: 'var(--text-xs)'
                }}
                role="alert"
              >
                <span style={{ flexShrink: 0, marginTop: '2px', display: 'inline-flex' }}>
                  <IconShieldAlert size={18} />
                </span>
                <div>
                  <strong>{errorProblem.title || 'No elegible para esta cobertura'}</strong>
                  <div style={{ marginTop: '2px' }}>
                    {errorProblem.detail || 'No cumples los requisitos técnicos de elegibilidad para postularte a este turno.'}
                  </div>
                  {errorProblem.fieldErrors && errorProblem.fieldErrors.length > 0 && (
                    <ul style={{ margin: '4px 0 0 16px', padding: 0 }}>
                      {errorProblem.fieldErrors.map((fe, idx) => (
                        <li key={idx}>{fe.message}</li>
                      ))}
                    </ul>
                  )}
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
              className="open-shift-btn open-shift-btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="open-shift-btn open-shift-btn--primary"
              disabled={isSubmitting}
              style={{
                background: 'var(--color-primary, #0284c7)',
                color: '#fff',
                borderColor: 'var(--color-primary, #0284c7)'
              }}
            >
              {isSubmitting ? 'Enviando...' : 'Confirmar Postulación'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
