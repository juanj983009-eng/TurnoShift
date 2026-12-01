import { ModalBackdrop, ModalHeaderIcon } from '../../components/common/ModalBackdrop';
import { useState, useEffect } from 'react';
import type { WeeklyAvailabilitySlot } from '../../types/availability';
import { validateDaySlots } from '../../utils/availabilityUtils';
import { IconClose, IconAlertTriangle, IconCalendar } from '../../components/common/Icons';

const DAYS = [
  { day: 1, name: 'Lunes' },
  { day: 2, name: 'Martes' },
  { day: 3, name: 'Miércoles' },
  { day: 4, name: 'Jueves' },
  { day: 5, name: 'Viernes' },
  { day: 6, name: 'Sábado' },
  { day: 7, name: 'Domingo' }
];

interface SlotItem {
  id: string; // identificador local para keys de React
  startTime: string;
  endTime: string;
}

interface DayConfig {
  dayOfWeek: number;
  name: string;
  slots: SlotItem[];
}

interface WeeklyAvailabilityModalProps {
  readonly isOpen: boolean;
  readonly initialSlots: WeeklyAvailabilitySlot[];
  readonly onClose: () => void;
  readonly onSave: (slots: WeeklyAvailabilitySlot[]) => Promise<void>;
  readonly isSaving: boolean;
}

export function WeeklyAvailabilityModal({
  isOpen,
  initialSlots,
  onClose,
  onSave,
  isSaving
}: WeeklyAvailabilityModalProps) {
  const [daysState, setDaysState] = useState<DayConfig[]>([]);
  const [validationError, setValidationError] = useState<string | null>(null);

  useEffect(() => {
    if (!isOpen) return;

    const initial: DayConfig[] = DAYS.map(({ day, name }) => {
      const daySlots = initialSlots
        .filter((s) => s.dayOfWeek === day)
        .sort((a, b) => a.startTime.localeCompare(b.startTime))
        .map((s, idx) => ({
          id: `${day}-${idx}-${Date.now()}-${Math.random()}`,
          startTime: s.startTime,
          endTime: s.endTime
        }));

      return {
        dayOfWeek: day,
        name,
        slots: daySlots
      };
    });

    setDaysState(initial);
    setValidationError(null);
  }, [isOpen, initialSlots]);

  if (!isOpen) return null;

  const handleAddSlot = (dayOfWeek: number) => {
    setDaysState((prev) =>
      prev.map((d) => {
        if (d.dayOfWeek !== dayOfWeek) return d;
        // Sugerir horario por defecto: si ya tiene franja, empezar después de la última
        let defaultStart = '08:00';
        let defaultEnd = '12:00';
        if (d.slots.length > 0) {
          const lastSlot = d.slots[d.slots.length - 1];
          if (lastSlot.endTime < '20:00') {
            defaultStart = lastSlot.endTime;
            const [h, m] = defaultStart.split(':').map(Number);
            const endH = Math.min(23, h + 4);
            defaultEnd = `${String(endH).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
          }
        }
        return {
          ...d,
          slots: [
            ...d.slots,
            {
              id: `${dayOfWeek}-${Date.now()}-${Math.random()}`,
              startTime: defaultStart,
              endTime: defaultEnd
            }
          ]
        };
      })
    );
    setValidationError(null);
  };

  const handleRemoveSlot = (dayOfWeek: number, slotIndex: number) => {
    setDaysState((prev) =>
      prev.map((d) => {
        if (d.dayOfWeek !== dayOfWeek) return d;
        const nextSlots = [...d.slots];
        nextSlots.splice(slotIndex, 1);
        return { ...d, slots: nextSlots };
      })
    );
    setValidationError(null);
  };

  const handleSlotTimeChange = (
    dayOfWeek: number,
    slotIndex: number,
    field: 'startTime' | 'endTime',
    value: string
  ) => {
    setDaysState((prev) =>
      prev.map((d) => {
        if (d.dayOfWeek !== dayOfWeek) return d;
        const nextSlots = d.slots.map((s, idx) => (idx === slotIndex ? { ...s, [field]: value } : s));
        return { ...d, slots: nextSlots };
      })
    );
    setValidationError(null);
  };

  const handleApplyPresetMonFri = () => {
    setDaysState((prev) =>
      prev.map((d) => {
        if (d.dayOfWeek <= 5) {
          return {
            ...d,
            slots: [
              {
                id: `${d.dayOfWeek}-preset-${Date.now()}`,
                startTime: '08:00',
                endTime: '17:00'
              }
            ]
          };
        }
        return { ...d, slots: [] };
      })
    );
    setValidationError(null);
  };

  const handleClearAll = () => {
    setDaysState((prev) => prev.map((d) => ({ ...d, slots: [] })));
    setValidationError(null);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setValidationError(null);

    const activeSlots: WeeklyAvailabilitySlot[] = [];

    for (const d of daysState) {
      if (d.slots.length === 0) continue;

      const dayError = validateDaySlots(d.name, d.slots);
      if (dayError) {
        setValidationError(dayError);
        return;
      }

      const sortedSlots = [...d.slots].sort((a, b) => a.startTime.localeCompare(b.startTime));
      for (const s of sortedSlots) {
        activeSlots.push({
          dayOfWeek: d.dayOfWeek,
          startTime: s.startTime,
          endTime: s.endTime
        });
      }
    }

    try {
      await onSave(activeSlots);
    } catch (err: unknown) {
      if (err instanceof Error && !('status' in err)) {
        setValidationError(err.message);
      } else if (err && typeof err === 'object' && 'detail' in err) {
        setValidationError(String((err as { detail?: string }).detail));
      } else {
        setValidationError('Ocurrió un error al guardar la disponibilidad.');
      }
    }
  };

  return (
    <ModalBackdrop className="planning-modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="availability-modal-title">
      <div className="planning-modal" style={{ maxWidth: '680px' }}>
        <div className="planning-modal__header">
        <div className="modal-header__heading">
          <ModalHeaderIcon>
            <IconCalendar size={18} />
          </ModalHeaderIcon>
          <div>
            <h2 id="availability-modal-title" className="planning-modal__title">
              Configurar Disponibilidad Habitual Semanal
            </h2>
            <p style={{ margin: '4px 0 0 0', fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
              Puedes declarar una o varias franjas habituales por día (p. ej. jornada partida).
            </p>
          </div>
        </div>
          <button
            type="button"
            className="planning-shift-pill__action-btn"
            onClick={onClose}
            disabled={isSaving}
            aria-label="Cerrar modal"
          >
            <IconClose size={20} />
          </button>
        </div>

        <form onSubmit={handleSubmit}>
          <div className="planning-modal__body" style={{ maxHeight: '65vh', overflowY: 'auto' }}>
            {validationError && (
              <div className="planning-alert planning-alert--error" role="alert" style={{ marginBottom: 'var(--space-4)' }}>
                <IconAlertTriangle size={18} />
                <div className="planning-alert__content">{validationError}</div>
              </div>
            )}

            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 'var(--space-4)', flexWrap: 'wrap', gap: 'var(--space-2)' }}>
              <span style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
                Atajos rápidos:
              </span>
              <div style={{ display: 'flex', gap: 'var(--space-2)' }}>
                <button
                  type="button"
                  className="swap-btn swap-btn--outline"
                  style={{ fontSize: 'var(--text-xs)', padding: '4px 10px' }}
                  onClick={handleApplyPresetMonFri}
                  disabled={isSaving}
                >
                  Lunes a Viernes (08:00 - 17:00)
                </button>
                <button
                  type="button"
                  className="swap-btn swap-btn--outline"
                  style={{ fontSize: 'var(--text-xs)', padding: '4px 10px' }}
                  onClick={handleClearAll}
                  disabled={isSaving}
                >
                  Limpiar todo
                </button>
              </div>
            </div>

            <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-3)' }}>
              {daysState.map((d) => (
                <div
                  key={d.dayOfWeek}
                  style={{
                    padding: 'var(--space-3) var(--space-4)',
                    background: d.slots.length > 0 ? 'var(--surface-raised, #f9fafb)' : 'transparent',
                    border: '1px solid var(--border)',
                    borderRadius: 'var(--radius-md)',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 'var(--space-2)'
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 'var(--space-2)' }}>
                      <span style={{ fontWeight: 600, fontSize: 'var(--text-sm)', color: 'var(--ink)' }}>
                        {d.name}
                      </span>
                      <span style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)' }}>
                        {d.slots.length === 0 ? '(Sin franjas)' : `(${d.slots.length} ${d.slots.length === 1 ? 'franja' : 'franjas'})`}
                      </span>
                    </div>

                    <button
                      type="button"
                      className="swap-btn swap-btn--outline"
                      style={{ fontSize: 'var(--text-xs)', padding: '2px 8px' }}
                      onClick={() => handleAddSlot(d.dayOfWeek)}
                      disabled={isSaving}
                    >
                      + Añadir franja
                    </button>
                  </div>

                  {d.slots.length === 0 ? (
                    <span style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-tertiary, #9ca3af)', fontStyle: 'italic', paddingLeft: '4px' }}>
                      Sin franjas registradas
                    </span>
                  ) : (
                    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-2)' }}>
                      {d.slots.map((slot, sIdx) => (
                        <div
                          key={slot.id}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            gap: 'var(--space-2)',
                            background: 'var(--surface, #fff)',
                            padding: '6px 10px',
                            borderRadius: 'var(--radius-sm)',
                            border: '1px solid var(--border)'
                          }}
                        >
                          <span style={{ fontSize: 'var(--text-xs)', color: 'var(--ink-secondary)', minWidth: '60px' }}>
                            Franja {sIdx + 1}:
                          </span>

                          <input
                            type="time"
                            value={slot.startTime}
                            onChange={(e) => handleSlotTimeChange(d.dayOfWeek, sIdx, 'startTime', e.target.value)}
                            disabled={isSaving}
                            className="planning-form-input"
                            style={{ width: '110px', padding: '4px 8px' }}
                            aria-label={`Hora inicio ${d.name} franja ${sIdx + 1}`}
                            required
                          />

                          <span style={{ color: 'var(--ink-secondary)', fontSize: 'var(--text-xs)' }}>a</span>

                          <input
                            type="time"
                            value={slot.endTime}
                            onChange={(e) => handleSlotTimeChange(d.dayOfWeek, sIdx, 'endTime', e.target.value)}
                            disabled={isSaving}
                            className="planning-form-input"
                            style={{ width: '110px', padding: '4px 8px' }}
                            aria-label={`Hora fin ${d.name} franja ${sIdx + 1}`}
                            required
                          />

                          <button
                            type="button"
                            onClick={() => handleRemoveSlot(d.dayOfWeek, sIdx)}
                            disabled={isSaving}
                            style={{
                              marginLeft: 'auto',
                              background: 'transparent',
                              border: 'none',
                              color: 'var(--danger, #dc2626)',
                              cursor: 'pointer',
                              padding: '4px 8px',
                              fontSize: 'var(--text-sm)',
                              borderRadius: 'var(--radius-sm)'
                            }}
                            title="Quitar esta franja"
                            aria-label={`Quitar franja ${sIdx + 1} de ${d.name}`}
                          >
                            ✕
                          </button>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              ))}
            </div>
          </div>

          <div className="planning-modal__footer" style={{ display: 'flex', justifyContent: 'flex-end', gap: 'var(--space-3)', padding: 'var(--space-4)' }}>
            <button
              type="button"
              className="planning-btn planning-btn--secondary"
              onClick={onClose}
              disabled={isSaving}
            >
              Cancelar
            </button>
            <button
              type="submit"
              className="planning-btn planning-btn--primary"
              disabled={isSaving}
            >
              {isSaving ? 'Guardando...' : 'Guardar Disponibilidad'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
