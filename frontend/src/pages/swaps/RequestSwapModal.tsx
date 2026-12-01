import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect, useRef } from 'react';
import { swapApi } from '../../api/swapApi';
import { ApiProblemError } from '../../types/api';
import type { SwapCandidateResponse } from '../../types/swap';
import type { MyPublishedShiftItemResponse } from '../../types/schedule';
import { generateIdempotencyKey } from '../../utils/idempotency';
import { formatDateReadable, formatTimeRange, formatDurationMinutes } from '../../utils/dateUtils';
import { IconClose, IconAlertTriangle, IconCheck, IconRefresh } from '../../components/common/Icons';
import './Swaps.css';

interface RequestSwapModalProps {
  readonly isOpen: boolean;
  readonly onClose: () => void;
  readonly sourceShift: MyPublishedShiftItemResponse | null;
  readonly timeZone: string;
  readonly onSwapCreated: () => void;
}

export function RequestSwapModal({
  isOpen,
  onClose,
  sourceShift,
  timeZone,
  onSwapCreated
}: RequestSwapModalProps) {
  const [candidates, setCandidates] = useState<SwapCandidateResponse[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(false);
  const [selectedCandidate, setSelectedCandidate] = useState<SwapCandidateResponse | null>(null);
  const [errorProblem, setErrorProblem] = useState<ApiProblemError | null>(null);
  const [isSubmitting, setIsSubmitting] = useState<boolean>(false);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  // Conservar la clave de idempotencia durante reintentos de la misma operación
  const idempotencyKeyRef = useRef<string>(generateIdempotencyKey());

  useEffect(() => {
    if (isOpen && sourceShift) {
      setIsLoading(true);
      setErrorProblem(null);
      setSelectedCandidate(null);
      setSuccessMessage(null);
      idempotencyKeyRef.current = generateIdempotencyKey();

      swapApi.getSwapCandidates(sourceShift.assignmentId)
        .then((data) => {
          setCandidates(data);
        })
        .catch((err) => {
          if (err instanceof ApiProblemError) {
            setErrorProblem(err);
          } else {
            setErrorProblem(ApiProblemError.createNetworkError());
          }
        })
        .finally(() => {
          setIsLoading(false);
        });
    }
  }, [isOpen, sourceShift]);

  if (!isOpen || !sourceShift) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCandidate) return;

    setIsSubmitting(true);
    setErrorProblem(null);

    try {
      await swapApi.createSwap(
        {
          sourceAssignmentId: sourceShift.assignmentId,
          targetAssignmentId: selectedCandidate.assignmentId,
          targetRevisionId: selectedCandidate.revisionId
        },
        idempotencyKeyRef.current
      );

      setSuccessMessage('Solicitud de intercambio enviada exitosamente al compañero.');
      setTimeout(() => {
        onSwapCreated();
        onClose();
      }, 1200);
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
    <ModalBackdrop className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="swap-request-title">
      <div className="planning-modal" style={{ maxWidth: 600 }}>
        <div className="planning-modal__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconRefresh size={18} />
          </ModalHeaderIcon>
          <h2 id="swap-request-title" className="planning-modal__title">Solicitar Intercambio de Turno</h2>
        </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="planning-modal__body">
            {/* Turno propio de origen */}
            <div className="swap-comparison">
              <span className="swap-comparison__label">Tu Turno a Ceder</span>
              <div className="swap-comparison__person">Puesto: {sourceShift.positionName}</div>
              <div className="swap-comparison__shift">
                📅 {formatDateReadable(sourceShift.startsAt, timeZone)} ({formatTimeRange(sourceShift.startsAt, sourceShift.endsAt, timeZone)})
                — {formatDurationMinutes(sourceShift.durationMinutes)}
              </div>
            </div>

            {errorProblem && (
              <div className="planning-conflict-alert" role="alert" style={{ marginTop: 'var(--space-3)' }}>
                <IconAlertTriangle size={18} />
                <div style={{ flex: 1 }}>
                  <strong>{errorProblem.title}:</strong> {errorProblem.detail}
                </div>
              </div>
            )}

            {successMessage && (
              <div className="planning-success-banner" role="status" style={{ marginTop: 'var(--space-3)' }}>
                <IconCheck size={18} />
                <span>{successMessage}</span>
              </div>
            )}

            {/* Listado de compañeros candidatos */}
            <div style={{ marginTop: 'var(--space-4)' }}>
              <span className="planning-form-label">Selecciona el turno que deseas recibir a cambio:</span>

              {isLoading ? (
                <div style={{ padding: 'var(--space-6)', textAlign: 'center' }}>
                  <span className="app-loading-spinner" aria-hidden="true" />
                  <p className="my-schedule__state-desc">Buscando compañeros con el mismo puesto...</p>
                </div>
              ) : candidates.length === 0 ? (
                <div className="my-schedule__state-card" style={{ padding: 'var(--space-4)', margin: 0 }}>
                  <p className="my-schedule__state-desc">
                    No se encontraron turnos futuros de otros colaboradores para el puesto <strong>{sourceShift.positionName}</strong> disponibles para intercambio.
                  </p>
                </div>
              ) : (
                <div className="swap-candidate-list" role="radiogroup" aria-label="Turnos elegibles de compañeros">
                  {candidates.map((cand) => {
                    const isSelected = selectedCandidate?.assignmentId === cand.assignmentId;
                    return (
                      <div
                        key={cand.assignmentId}
                        role="radio"
                        aria-checked={isSelected}
                        tabIndex={0}
                        className={`swap-candidate-item ${isSelected ? 'swap-candidate-item--selected' : ''}`}
                        onClick={() => setSelectedCandidate(cand)}
                        onKeyDown={(e) => {
                          if (e.key === ' ' || e.key === 'Enter') {
                            e.preventDefault();
                            setSelectedCandidate(cand);
                          }
                        }}
                      >
                        <div className="swap-candidate-item__info">
                          <span className="swap-candidate-item__name">👤 {cand.employeeName}</span>
                          <span className="swap-candidate-item__meta">
                            📅 {formatDateReadable(cand.startsAt, timeZone)} ({formatTimeRange(cand.startsAt, cand.endsAt, timeZone)})
                          </span>
                        </div>
                        <input
                          type="radio"
                          name="selectedSwapCandidate"
                          checked={isSelected}
                          onChange={() => setSelectedCandidate(cand)}
                          aria-label={`Seleccionar turno de ${cand.employeeName}`}
                        />
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </div>

          <div className="planning-modal__footer">
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="planning-btn planning-btn--primary"
              disabled={isSubmitting || !selectedCandidate || isLoading}
            >
              {isSubmitting ? 'Enviando propuesta...' : 'Proponer Intercambio'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
