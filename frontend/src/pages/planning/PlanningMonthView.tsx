import { useEffect, useMemo, useRef, useState } from 'react';
import type { PlanningMonthDataResult, ScheduleWorkflowState } from '../../utils/monthDataLoader';
import {
  formatDateReadable,
  formatTimeRange,
  getLocalDateString,
  getWeekDays,
  isDateInMonth,
  isNightShift
} from '../../utils/dateUtils';
import { IconArrowRight, IconCalendar } from '../../components/common/Icons';
import { buildPositionToneMap, getPositionTone } from './positionColors';

interface Props {
  monthData: PlanningMonthDataResult;
  selectedMonth: string;
  timeZone: string;
  searchQuery: string;
  selectedPositionFilter: string;
  onSelectWeek: (weekStart: string) => void;
}

const weekStates: Record<ScheduleWorkflowState, string> = {
  PUBLISHED: 'Publicada',
  INITIAL_DRAFT: 'Borrador',
  REVISION_DRAFT: 'En revisión',
  EMPTY: 'Sin publicar'
};

export function PlanningMonthView({
  monthData,
  selectedMonth,
  timeZone,
  searchQuery,
  selectedPositionFilter,
  onSelectWeek
}: Props) {
  const [selectedDate, setSelectedDate] = useState<string | null>(null);
  const detailHeadingRef = useRef<HTMLHeadingElement>(null);
  const selectedButtonRef = useRef<HTMLButtonElement>(null);
  const today = getLocalDateString(new Date(), timeZone);
  const query = searchQuery.trim().toLowerCase();
  const positions = useMemo(
    () => new Map(monthData.positions.map((position) => [position.id, position.name])),
    [monthData.positions]
  );
  const positionTonesMap = useMemo(() => buildPositionToneMap(monthData.positions), [monthData.positions]);
  const employees = useMemo(
    () => new Map(monthData.employees.map((employee) => [employee.id, employee])),
    [monthData.employees]
  );

  const weeks = monthData.weeks.map((week) => {
    const draft = week.draftDetail?.status === 'BORRADOR' ? week.draftDetail : null;
    const shifts = (draft?.assignments ?? week.scheduleState.publishedShifts).flatMap((shift) => {
      const employee = employees.get(shift.employeeId);
      const name = ('employeeNameSnapshot' in shift ? shift.employeeNameSnapshot : employee?.displayName) || 'Colaborador';
      if (selectedPositionFilter !== 'ALL' && shift.positionId !== selectedPositionFilter) return [];
      if (query && !name.toLowerCase().includes(query) && !employee?.code.toLowerCase().includes(query)) return [];
      const positionName =
        ('positionNameSnapshot' in shift ? shift.positionNameSnapshot : positions.get(shift.positionId)) || 'Turno';
      return [
        {
          id: 'id' in shift ? shift.id : shift.assignmentId,
          date: getLocalDateString(new Date(shift.startsAt), timeZone),
          startsAt: shift.startsAt,
          endsAt: shift.endsAt,
          employeeId: shift.employeeId,
          positionId: shift.positionId,
          name,
          position: positionName
        }
      ];
    });
    return {
      ...week,
      days: getWeekDays(week.weekStart).map((day) => ({
        ...day,
        shifts: shifts
          .filter((shift) => shift.date === day.date)
          .sort((first, second) => Date.parse(first.startsAt) - Date.parse(second.startsAt))
      }))
    };
  });

  const monthDays = weeks.flatMap((week) => week.days).filter((day) => isDateInMonth(day.date, selectedMonth));
  const monthShifts = monthDays.flatMap((day) => day.shifts);
  const activeDate = monthDays.find((day) => day.date === selectedDate)?.date;
  const scheduledDays = monthDays.filter((day) => day.shifts.length > 0);
  const previousDay = scheduledDays.filter((day) => activeDate && day.date < activeDate).at(-1);
  const nextDay = scheduledDays.find((day) => activeDate && day.date > activeDate);
  const activeWeek = weeks.find((week) => week.days.some((day) => day.date === activeDate));
  const activeDay = activeWeek?.days.find((day) => day.date === activeDate);
  const publishedWeeks = weeks.filter(
    (week) => week.workflowState === 'PUBLISHED' || week.workflowState === 'REVISION_DRAFT'
  ).length;
  const filtered = Boolean(query || selectedPositionFilter !== 'ALL');

  useEffect(() => {
    if (activeDate) detailHeadingRef.current?.focus();
  }, [activeDate]);

  return (
    <div className="planning-month-view">
      <dl className="planning-month-summary" aria-label="Resumen del mes">
        <div>
          <dt>Turnos {filtered ? 'filtrados' : 'del mes'}</dt>
          <dd>{monthShifts.length}</dd>
        </div>
        <div>
          <dt>Personas con turnos</dt>
          <dd>{new Set(monthShifts.map((shift) => shift.employeeId)).size}</dd>
        </div>
        <div>
          <dt>Semanas con publicación</dt>
          <dd>
            {publishedWeeks}
            <span> / {weeks.length}</span>
          </dd>
        </div>
      </dl>

      <div className="planning-month-workspace">
        <div className="planning-month-grid-scroll">
          <table className="planning-month-grid">
            <caption className="sr-only">Calendario mensual de turnos. Selecciona un día para consultar sus turnos.</caption>
            <thead>
              <tr>
                <th scope="col">Semana</th>
                {getWeekDays(weeks[0]?.weekStart ?? selectedMonth + '-01').map((day) => (
                  <th key={day.dayIndex} scope="col">
                    <abbr title={day.dayName}>{day.dayShort}</abbr>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {weeks.map((week) => (
                <tr key={week.weekStart} data-state={week.workflowState}>
                  <th scope="row">
                    <button
                      type="button"
                      className="planning-month-week"
                      aria-label={`Abrir semana ${week.weekNumber}. ${weekStates[week.workflowState]}`}
                      onClick={() => onSelectWeek(week.weekStart)}
                    >
                      <strong>
                        Sem. {week.weekNumber} <IconArrowRight size={12} aria-hidden="true" />
                      </strong>
                      <span className="planning-month-week__badge">{weekStates[week.workflowState]}</span>
                    </button>
                  </th>
                  {week.days.map((day) => {
                    const inMonth = isDateInMonth(day.date, selectedMonth);
                    const isToday = day.date === today;
                    const isSelected = day.date === activeDate;
                    const leadShift = day.shifts[0];
                    const leadTone = leadShift
                      ? getPositionTone(leadShift.positionId, leadShift.position, positionTonesMap)
                      : null;
                    const extraShifts = Math.max(0, day.shifts.length - 1);

                    return (
                      <td key={day.date} data-today={inMonth && isToday ? 'true' : undefined}>
                        {inMonth ? (
                          <div
                            className="planning-month-day"
                            data-selected={isSelected ? 'true' : undefined}
                            data-today={isToday ? 'true' : undefined}
                          >
                            <button
                              type="button"
                              className="planning-month-day__trigger"
                              aria-pressed={isSelected}
                              aria-current={isToday ? 'date' : undefined}
                              aria-label={`${day.dayName} ${day.dayNumber}, ${day.shifts.length} ${
                                day.shifts.length === 1 ? 'turno' : 'turnos'
                              }`}
                              ref={isSelected ? selectedButtonRef : undefined}
                              onClick={() => setSelectedDate(day.date)}
                            >
                              <span className="planning-month-day__top">
                                <span className="planning-month-day__num">{Number(day.dayNumber)}</span>
                                {day.shifts.length > 0 && (
                                  <span className="planning-month-day__total">{day.shifts.length}</span>
                                )}
                              </span>
                              {leadShift && leadTone && (
                                <span
                                  className="planning-month-day__preview"
                                  style={{ background: leadTone.background }}
                                  aria-hidden="true"
                                >
                                  <span className="planning-month-day__preview-name">{leadShift.name}</span>
                                  <span className="planning-month-day__preview-time">
                                    {formatTimeRange(leadShift.startsAt, leadShift.endsAt, timeZone)}
                                  </span>
                                </span>
                              )}
                            </button>
                            {extraShifts > 0 && (
                              <button
                                type="button"
                                className="planning-month-day__more-btn"
                                aria-label={`Ver los ${day.shifts.length} turnos del ${day.dayName} ${day.dayNumber}`}
                                onClick={() => setSelectedDate(day.date)}
                              >
                                +{extraShifts} {extraShifts === 1 ? 'turno' : 'turnos'}
                              </button>
                            )}
                          </div>
                        ) : (
                          <span className="planning-month-outside">{Number(day.dayNumber)}</span>
                        )}
                      </td>
                    );
                  })}
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        {activeDay && activeWeek && (
          <div className="planning-month-side">
            <section
              className="planning-month-detail"
              aria-label="Turnos del día seleccionado"
              data-state={activeWeek.workflowState}
            >
              <div className="planning-month-detail__heading" aria-live="polite">
                <span>
                  <IconCalendar size={15} />
                  {weekStates[activeWeek.workflowState]}
                </span>
                <h3 ref={detailHeadingRef} tabIndex={-1}>
                  {formatDateReadable(activeDay.date, timeZone)}
                </h3>
                <button
                  type="button"
                  className="planning-month-detail__close"
                  onClick={() => {
                    selectedButtonRef.current?.focus();
                    setSelectedDate(null);
                  }}
                >
                  Cerrar detalle
                </button>
              </div>
              {activeDay.shifts.length ? (
                <ul className="planning-month-detail__shifts">
                  {activeDay.shifts.map((shift) => {
                    const posTone = getPositionTone(shift.positionId, shift.position, positionTonesMap);
                    return (
                      <li key={shift.id}>
                        <span className="planning-month-detail__shift-time">
                          {formatTimeRange(shift.startsAt, shift.endsAt, timeZone)}
                          {isNightShift(shift.startsAt, shift.endsAt, timeZone) && ' (+1 día)'}
                        </span>
                        <strong>{shift.name}</strong>
                        <small
                          className="planning-month-detail__shift-pos"
                          style={{
                            backgroundColor: posTone.stripBackground,
                            borderColor: posTone.stripBorder,
                            color: posTone.dotColor
                          }}
                        >
                          <span
                            className="planning-month-detail__shift-dot"
                            style={{ backgroundColor: posTone.dotColor }}
                            aria-hidden="true"
                          />
                          <span>{shift.position}</span>
                        </small>
                      </li>
                    );
                  })}
                </ul>
              ) : (
                <p className="planning-month-detail__empty">
                  {activeWeek.workflowState === 'EMPTY'
                    ? 'Esta semana aún no tiene horario.'
                    : filtered
                      ? 'Ningún turno coincide con los filtros.'
                      : 'Sin turnos para este día.'}
                </p>
              )}
              <button
                type="button"
                className="planning-month-detail__link"
                onClick={() => onSelectWeek(activeWeek.weekStart)}
              >
                Abrir semana <IconArrowRight size={15} />
              </button>
            </section>
            {scheduledDays.length > 0 && (
              <section className="planning-month-jump" aria-label="Navegación por días con turnos">
                <p>
                  <strong>{scheduledDays.length}</strong>{' '}
                  {scheduledDays.length === 1 ? 'día con turnos' : 'días con turnos'}{' '}
                  {filtered ? 'según los filtros' : 'este mes'}
                </p>
                <div>
                  <button
                    type="button"
                    disabled={!previousDay}
                    onClick={() => previousDay && setSelectedDate(previousDay.date)}
                  >
                    <span aria-hidden="true">←</span> Anterior con turnos
                  </button>
                  <button
                    type="button"
                    disabled={!nextDay}
                    onClick={() => nextDay && setSelectedDate(nextDay.date)}
                  >
                    Siguiente con turnos <span aria-hidden="true">→</span>
                  </button>
                </div>
              </section>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
