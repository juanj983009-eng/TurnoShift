import { ModalBackdrop } from '../../components/common/ModalBackdrop';
import React, { useState, useEffect } from 'react';
import { organizationApi } from '../../api/organizationApi';
import type { OrganizationBreakTypeResponse } from '../../types/schedule';
import { IconCoffee, IconClose, IconAlertTriangle } from '../../components/common/Icons';

interface StartBreakModalProps {
  isOpen: boolean;
  onClose: () => void;
  onConfirm: (breakTypeCode: string) => Promise<void>;
  isSubmitting: boolean;
}

export function StartBreakModal({
  isOpen,
  onClose,
  onConfirm,
  isSubmitting
}: StartBreakModalProps) {
  const [breakTypes, setBreakTypes] = useState<OrganizationBreakTypeResponse[]>([]);
  const [selectedCode, setSelectedCode] = useState<string>('');
  const [isLoading, setIsLoading] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) {
      setSelectedCode('');
      setError(null);
      return;
    }

    setIsLoading(true);
    setError(null);
    organizationApi.listBreakTypes(true)
      .then((types) => {
        const activeTypes = types.filter((t) => t.isActive);
        setBreakTypes(activeTypes);
        if (activeTypes.length > 0) {
          setSelectedCode(activeTypes[0].code);
        }
      })
      .catch((err) => {
        setError(err?.detail || 'No se pudo cargar el catálogo de tipos de pausa autorizados.');
      })
      .finally(() => {
        setIsLoading(false);
      });
  }, [isOpen]);

  if (!isOpen) return null;

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedCode) return;
    onConfirm(selectedCode);
  };

  const selectedType = breakTypes.find((t) => t.code === selectedCode);

  return (
    <ModalBackdrop className="attendance-modal-overlay" role="dialog" aria-modal="true" aria-labelledby="start-break-title">
      <div className="start-break-modal">
        <header className="start-break-modal__header">
          <div className="start-break-modal__heading">
            <span className="start-break-modal__icon" aria-hidden="true">
              <IconCoffee size={20} />
            </span>
            <h2 id="start-break-title">
              Iniciar pausa
            </h2>
          </div>
          <button
            type="button"
            className="start-break-modal__close"
            onClick={onClose}
            disabled={isSubmitting}
            aria-label="Cerrar modal"
          >
            <IconClose size={18} />
          </button>
        </header>

        <form onSubmit={handleSubmit} className="start-break-modal__form">
          <div className="start-break-modal__body">
          <p className="start-break-modal__desc">Selecciona el tipo de pausa que vas a tomar.</p>

          {isLoading ? (
            <div style={{ padding: '24px 0', textAlign: 'center', color: 'var(--color-text-muted, #64748b)' }}>
              Cargando catálogo oficial de tipos de pausa...
            </div>
          ) : error ? (
            <div className="attendance-alert attendance-alert--error" style={{ marginBottom: 16 }}>
              <IconAlertTriangle size={18} />
              <span>{error}</span>
            </div>
          ) : breakTypes.length === 0 ? (
            <div className="attendance-alert attendance-alert--warning" style={{ marginBottom: 16 }}>
              <IconAlertTriangle size={18} />
              <span>No hay tipos de pausa activos configurados en la organización. Contacte al administrador.</span>
            </div>
          ) : (
            <div className="start-break-modal__field">
              <label htmlFor="break-type-select">
                Tipo de pausa <span aria-hidden="true">*</span>
              </label>
              <select
                id="break-type-select"
                className="start-break-modal__select"
                value={selectedCode}
                onChange={(e) => setSelectedCode(e.target.value)}
                disabled={isSubmitting}
                required
              >
                {breakTypes.map((bt) => (
                  <option key={bt.id} value={bt.code}>
                    {bt.name}
                  </option>
                ))}
              </select>

              {selectedType && (
                <div className="start-break-modal__notice">
                  <strong>{selectedType.isComputable ? 'Computable' : 'No computable'}</strong>
                  <span>{selectedType.isComputable ? 'Esta pausa cuenta como tiempo de trabajo.' : 'Esta pausa no cuenta como tiempo de trabajo.'}</span>
                </div>
              )}
            </div>
          )}

          </div>
          <footer className="start-break-modal__footer">
            <button
              type="button"
              className="start-break-modal__button start-break-modal__button--secondary"
              onClick={onClose}
              disabled={isSubmitting}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="start-break-modal__button start-break-modal__button--primary"
              disabled={isSubmitting || isLoading || breakTypes.length === 0 || !selectedCode}
            >
              {isSubmitting ? 'Iniciando pausa...' : 'Comenzar pausa'}
            </button>
          </footer>
        </form>
      </div>
    </ModalBackdrop>
  );
}
