import { useId, useRef, useState, type CSSProperties, type KeyboardEvent } from 'react';
import { IconCalendar } from './Icons';
import { addDays, addMonths, formatMonthReadable, getLocalDateString, getMonthWeeks, getWeekDays } from '../../utils/dateUtils';
import './DatePicker.css';

interface Props {
  readonly value: string;
  readonly timeZone?: string;
  readonly disabled?: boolean;
  readonly required?: boolean;
  readonly min?: string;
  readonly max?: string;
  readonly mode?: 'date' | 'week' | 'month';
  readonly id?: string;
  readonly className?: string;
  readonly style?: CSSProperties;
  readonly placeholder?: string;
  readonly title?: string;
  readonly 'aria-label'?: string;
  readonly onSelectDate: (date: string) => void;
}

const weekdays = ['Lun', 'Mar', 'Mié', 'Jue', 'Vie', 'Sáb', 'Dom'];
const fullDate = new Intl.DateTimeFormat('es-PE', {
  weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC'
});
const shortMonth = new Intl.DateTimeFormat('es-PE', { month: 'short', timeZone: 'UTC' });
const displayDate = (date: string) => date.split('-').reverse().join('/');

export function DatePicker({
  value, timeZone, disabled, required, min, max, mode = 'date',
  id: fieldId, className = '', style, placeholder, title, 'aria-label': label, onSelectDate
}: Props) {
  const today = getLocalDateString(new Date(), timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone);
  const preferredDate = value || today;
  const defaultDate = min && preferredDate < min ? min : max && preferredDate > max ? max : preferredDate;
  const canSelect = (date: string) => (!min || date >= min) && (!max || date <= max);
  const isMonth = mode === 'month';
  const id = useId();
  const triggerRef = useRef<HTMLButtonElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);
  const pendingFocus = useRef<string | null>(null);
  const [month, setMonth] = useState(defaultDate.slice(0, 7));
  const [focusDate, setFocusDate] = useState(defaultDate);

  const positionPanel = () => {
    const trigger = triggerRef.current?.getBoundingClientRect();
    const panel = panelRef.current;
    if (!trigger || !panel) return;
    const left = Math.max(8, Math.min(trigger.left, window.innerWidth - panel.offsetWidth - 8));
    const below = trigger.bottom + 6;
    const top = below + panel.offsetHeight <= window.innerHeight - 8
      ? below
      : Math.max(8, trigger.top - panel.offsetHeight - 6);
    panel.style.left = `${left}px`;
    panel.style.top = `${top}px`;
  };

  const selectDate = (date: string) => {
    panelRef.current?.hidePopover();
    triggerRef.current?.focus();
    onSelectDate(date);
  };

  const moveMonth = (offset: number) => {
    const next = addMonths(month, isMonth ? offset * 12 : offset);
    setMonth(next);
    setFocusDate(next + '-01');
  };

  const moveFocus = (event: KeyboardEvent<HTMLButtonElement>, date: string) => {
    const offsets: Record<string, number> = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 };
    const offset = offsets[event.key];
    if (offset === undefined) return;
    event.preventDefault();
    const next = addDays(date, offset);
    if (!canSelect(next)) return;
    const nextMonth = next.slice(0, 7);
    if (nextMonth === month) {
      panelRef.current?.querySelector<HTMLButtonElement>(`[data-date="${next}"]`)?.focus();
    } else {
      pendingFocus.current = next;
      setMonth(nextMonth);
    }
    setFocusDate(next);
  };

  return (
    <div className="themed-date-picker">
      <button
        id={fieldId}
        ref={triggerRef}
        type="button"
        className={`themed-date-picker__trigger ${className}`}
        style={style}
        title={title}
        popoverTarget={id}
        aria-label={label}
        disabled={disabled}
        onClick={() => {
          if (!panelRef.current?.matches(':popover-open')) {
            setMonth(defaultDate.slice(0, 7));
            setFocusDate(defaultDate);
          }
        }}
      >
        <IconCalendar size={15} />
        <span>{value ? (isMonth ? formatMonthReadable(value) : displayDate(value)) : placeholder ?? 'dd/mm/aaaa'}</span>
      </button>
      {required && (
        <input type="text" className="sr-only" tabIndex={-1}
          value={value} onChange={() => {}} required disabled={disabled}
          aria-hidden="true" onInvalid={(event) => {
            event.preventDefault();
            triggerRef.current?.focus();
            panelRef.current?.showPopover();
          }} />
      )}

      <div
        id={id}
        ref={panelRef}
        popover="auto"
        role="group"
        aria-label={isMonth ? 'Elegir mes' : 'Calendario'}
        className="themed-date-picker__panel"
        onKeyDown={(event) => {
          if (event.key !== 'Escape') return;
          event.preventDefault();
          event.stopPropagation();
          panelRef.current?.hidePopover();
          triggerRef.current?.focus();
        }}
        onToggle={(event) => {
          if (event.newState !== 'open') return;
          positionPanel();
          panelRef.current?.querySelector<HTMLButtonElement>(`[data-date="${defaultDate}"]`)?.focus();
        }}
      >
        <div className="themed-date-picker__header">
          <button type="button" aria-label={isMonth ? 'Año anterior' : 'Mes anterior'} onClick={() => moveMonth(-1)}>‹</button>
          <strong aria-live="polite">{isMonth ? month.slice(0, 4) : formatMonthReadable(month)}</strong>
          <button type="button" aria-label={isMonth ? 'Año siguiente' : 'Mes siguiente'} onClick={() => moveMonth(1)}>›</button>
        </div>
        {isMonth ? (
          <div className="themed-date-picker__months">
            {Array.from({ length: 12 }, (_, index) => month.slice(0, 4) + '-' + String(index + 1).padStart(2, '0')).map((item) => (
              <button type="button" key={item} aria-pressed={item === value} onClick={() => selectDate(item)}>
                {shortMonth.format(new Date(item + '-01'))}
              </button>
            ))}
          </div>
        ) : (
          <>
            <div className="themed-date-picker__grid themed-date-picker__weekdays" aria-hidden="true">
              {weekdays.map((day) => <span key={day}>{day}</span>)}
            </div>
            {getMonthWeeks(month).map((monday) => (
              <div key={monday} className="themed-date-picker__grid" data-selected={mode === 'week' && monday === value}>
                {getWeekDays(monday).map(({ date }) => (
                  <button
                    key={date}
                    ref={(button) => {
                      if (button && pendingFocus.current === date) {
                        pendingFocus.current = null;
                        button.focus();
                      }
                    }}
                    data-date={date}
                    data-outside={!date.startsWith(month)}
                    type="button"
                    tabIndex={focusDate === date ? 0 : -1}
                    aria-label={fullDate.format(new Date(date))}
                    aria-current={date === today ? 'date' : undefined}
                    aria-pressed={mode === 'week' ? monday === value : date === value}
                    disabled={!canSelect(date)}
                    onFocus={() => setFocusDate(date)}
                    onKeyDown={(event) => moveFocus(event, date)}
                    onClick={() => selectDate(date)}
                  >
                    {Number(date.slice(-2))}
                  </button>
                ))}
              </div>
            ))}
          </>
        )}
        <div className="themed-date-picker__footer">
          {mode === 'week' ? <span>Elige un día para ver su semana</span>
            : !required && <button type="button" onClick={() => selectDate('')}>Borrar</button>}
          <button type="button" disabled={!isMonth && !canSelect(today)} onClick={() => selectDate(isMonth ? today.slice(0, 7) : today)}>
            {isMonth ? 'Mes actual' : 'Hoy'}
          </button>
        </div>
      </div>
    </div>
  );
}
