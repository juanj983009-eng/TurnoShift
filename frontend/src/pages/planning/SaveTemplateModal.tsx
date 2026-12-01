import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import { useState, useRef, useEffect } from 'react';
import { scheduleApi } from '../../api/scheduleApi';
import { formatDateReadable } from '../../utils/dateUtils';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { IconClose, IconBookmark, IconAlertTriangle } from '../../components/common/Icons';
import { ApiProblemError } from '../../types/api';

interface SaveTemplateModalProps {
  readonly isOpen: boolean;
  readonly siteId: string;
  readonly weekStart: string;
  readonly publicationNumber: number;
  readonly assignmentCount: number;
  readonly plannedBreaksCount?: number | null;
  readonly isLoadingBreaks?: boolean;
  readonly breaksError?: boolean;
  readonly timeZone?: string;
  readonly onClose: () => void;
  readonly onSuccess: (templateName: string) => void;
}

interface PendingSaveTemplateIntent {
  readonly name: string;
  readonly description: string;
  readonly weekStart: string;
  readonly key: string;
}

export function SaveTemplateModal({
  isOpen,
  siteId,
  weekStart,
  publicationNumber,
  assignmentCount,
  plannedBreaksCount,
  isLoadingBreaks = false,
  breaksError = false,
  timeZone = 'UTC',
  onClose,
  onSuccess
}: SaveTemplateModalProps) {
  const [name, setName] = useState<string>('');
  const [description, setDescription] = useState<string>('');
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  // Consulta interna si plannedBreaksCount no fue provisto por el contenedor
  const [internalBreaksCount, setInternalBreaksCount] = useState<number | null>(null);
  const [isInternalLoading, setIsInternalLoading] = useState<boolean>(false);
  const [internalError, setInternalError] = useState<boolean>(false);

  // Registro de intención idempotente para reintentos transparentes ante fallos de red
  const pendingIntentRef = useRef<PendingSaveTemplateIntent | null>(null);

  useEffect(() => {
    if (!isOpen || plannedBreaksCount !== undefined) {
      setInternalBreaksCount(null);
      setIsInternalLoading(false);
      setInternalError(false);
      return;
    }

    let isCancelled = false;
    setIsInternalLoading(true);
    setInternalError(false);

    scheduleApi.getWeeklySchedule(weekStart, siteId)
      .then((data) => {
        if (!isCancelled) {
          const total = data.publishedShifts
            ? data.publishedShifts.reduce((acc, s) => acc + (s.plannedBreaks?.length ?? 0), 0)
            : 0;
          setInternalBreaksCount(total);
        }
      })
      .catch(() => {
        if (!isCancelled) {
          setInternalBreaksCount(null);
          setInternalError(true);
        }
      })
      .finally(() => {
        if (!isCancelled) {
          setIsInternalLoading(false);
        }
      });

    return () => {
      isCancelled = true;
    };
  }, [isOpen, plannedBreaksCount, weekStart, siteId]);

  if (!isOpen) return null;

  const breaksLoading = isLoadingBreaks || (plannedBreaksCount === undefined && isInternalLoading);
  const breaksHasError = breaksError || (plannedBreaksCount === undefined && internalError);
  const resolvedBreaksCount = plannedBreaksCount !== undefined ? plannedBreaksCount : internalBreaksCount;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    const trimmedName = name.trim();
    const trimmedDesc = description.trim();
    if (!trimmedName || isSubmitting) return;

    setIsSubmitting(true);
    setErrorMessage(null);

    const pending = pendingIntentRef.current;
    let idempotencyKey: string;
    if (
      pending &&
      pending.name === trimmedName &&
      pending.description === trimmedDesc &&
      pending.weekStart === weekStart
    ) {
      idempotencyKey = pending.key;
    } else {
      idempotencyKey = generateIdempotencyKey();
      pendingIntentRef.current = {
        name: trimmedName,
        description: trimmedDesc,
        weekStart,
        key: idempotencyKey
      };
    }

    try {
      if (!siteId) {
        setErrorMessage('Se requiere una sede seleccionada para guardar la plantilla.');
        setIsSubmitting(false);
        return;
      }
      await scheduleApi.createPlanningTemplate(
        {
          siteId,
          name: trimmedName,
          description: trimmedDesc || null,
          sourceWeekStart: weekStart
        },
        idempotencyKey
      );

      pendingIntentRef.current = null;
      setName('');
      setDescription('');
      onSuccess(trimmedName);
      onClose();
    } catch (err: unknown) {
      if (err instanceof ApiProblemError && err.isNetworkError) {
        // En caso de fallo de red, se preserva pendingIntentRef para que el reintento reuse la misma clave
        setErrorMessage(
          'Fallo de conexión con el servidor. Al reintentar la operación se reutilizará la misma clave de idempotencia para evitar crear duplicados.'
        );
      } else {
        pendingIntentRef.current = null;
        if (err instanceof ApiProblemError) {
          if (err.code === 'TEMPLATE_NAME_ALREADY_EXISTS') {
            setErrorMessage('Ya existe una plantilla con este nombre en la sede. Por favor elige un nombre diferente.');
          } else if (err.code === 'SOURCE_WEEK_NOT_PUBLISHED') {
            setErrorMessage('La semana actual no cuenta con una publicación oficial vigente para guardar.');
          } else if (err.code === 'IDEMPOTENCY_KEY_REUSED') {
            setErrorMessage('La solicitud ha cambiado. Por favor intenta guardar nuevamente.');
          } else {
            setErrorMessage(err.detail || err.title || 'Error al guardar la plantilla.');
          }
        } else {
          setErrorMessage('Error de conexión al guardar la plantilla.');
        }
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleClose = () => {
    if (!isSubmitting) {
      pendingIntentRef.current = null;
      setErrorMessage(null);
      onClose();
    }
  };

  const isSaveDisabled = isSubmitting || !name.trim();

  return (
    <ModalBackdrop className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="save-template-title">
      <div className="planning-modal">
        <div className="planning-modal__header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <IconBookmark size={20} className="planning-modal__icon" />
            <h2 id="save-template-title" className="planning-modal__title">Guardar como plantilla</h2>
          </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={handleClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="planning-modal__body">
            <p className="my-schedule__state-desc" style={{ maxWidth: '100%' }}>
              Guarda la distribución de turnos de la semana del <strong>{formatDateReadable(weekStart, timeZone)}</strong>{' '}
              (versión <strong>v{publicationNumber}</strong>, con <strong>{assignmentCount}</strong> {assignmentCount === 1 ? 'turno' : 'turnos'}
              {breaksLoading ? (
                <span> y consultando pausas...</span>
              ) : breaksHasError ? (
                <span style={{ color: 'var(--color-danger, #dc2626)' }}> y error al consultar pausas</span>
              ) : resolvedBreaksCount !== null ? (
                <span> y <strong>{resolvedBreaksCount}</strong> {resolvedBreaksCount === 1 ? 'pausa planificada' : 'pausas planificadas'}</span>
              ) : null}
              ) como una plantilla reutilizable para semanas futuras.
            </p>

            {errorMessage && (
              <div className="planning-alert planning-alert--error" style={{ marginBottom: '16px' }} role="alert">
                <div className="planning-alert__icon">
                  <IconAlertTriangle size={18} />
                </div>
                <div className="planning-alert__content">
                  <div>{errorMessage}</div>
                </div>
              </div>
            )}

            <div className="planning-form-group">
              <label htmlFor="template-name" className="planning-form-label">
                Nombre de la plantilla <span style={{ color: 'var(--color-danger, #dc2626)' }}>*</span>
              </label>
              <input
                id="template-name"
                type="text"
                className="planning-form-input"
                placeholder="Ej. Semana Estándar, Rotación Tipo A"
                value={name}
                onChange={(e) => setName(e.target.value)}
                maxLength={100}
                required
                disabled={isSubmitting}
                autoFocus
              />
            </div>

            <div className="planning-form-group" style={{ marginTop: '12px' }}>
              <label htmlFor="template-description" className="planning-form-label">
                Descripción (opcional)
              </label>
              <textarea
                id="template-description"
                className="planning-form-input"
                style={{ resize: 'vertical', minHeight: '64px' }}
                placeholder="Indica notas o características de esta distribución..."
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                maxLength={500}
                disabled={isSubmitting}
              />
            </div>
          </div>

          <div className="planning-modal__footer">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={handleClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="planning-btn planning-btn--primary"
              disabled={isSaveDisabled}
            >
              {isSubmitting ? 'Guardando plantilla...' : 'Guardar plantilla'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
