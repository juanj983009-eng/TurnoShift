import { useEffect, useRef, useState, type CSSProperties } from 'react';
import { IconArrowRight, IconBriefcase, IconClock, IconClose, IconEdit } from '../../components/common/Icons';
import type { PositionResponse } from '../../types/position';
import type { DraftAssignmentItemResponse } from '../../types/schedule';
import { addDays, formatTimeRange, isoToLocalDateTimeParts } from '../../utils/dateUtils';
import { buildPositionToneMap, getPositionTone, NEUTRAL_GROUP_TONE } from './positionColors';
import {
  buildDayTimelineBlocks,
  computeGroupActivitySpans,
  formatMinutesRange,
  formatTimelineShiftLabel,
  getCollaboratorInitials,
  getCurrentTimeIndicator,
  getMaxVisibleAvatars,
  summarizeGroupCollaborators,
  TIMELINE_GRID_END_HOUR,
  TIMELINE_GRID_START_HOUR,
  TIMELINE_HOUR_HEIGHT,
  type CurrentTimeIndicator,
  type TimelineBlock,
  type TimelineEmployee,
  type TimelineShift,
} from './planningTimelineUtils';

export {
  buildDayTimelineBlocks,
  computeGroupActivitySpans,
  formatMinutesRange,
  formatTimelineShiftLabel,
  getCollaboratorInitials,
  getCurrentTimeIndicator,
  getMaxVisibleAvatars,
  summarizeGroupCollaborators,
  type CurrentTimeIndicator,
  type TimelineBlock,
};

type Shift = TimelineShift;
type Employee = TimelineEmployee;
const HOUR_HEIGHT = TIMELINE_HOUR_HEIGHT;
const GRID_START_HOUR = TIMELINE_GRID_START_HOUR;
const GRID_END_HOUR = TIMELINE_GRID_END_HOUR;
const MIN_READABLE_LANE_WIDTH = 80;

interface Day {
  date: string;
  dayName?: string;
  dayShort: string;
  dayNumber: string;
}

function TimelineAvatar({
  displayName,
  initials,
  photoUrl
}: {
  displayName: string;
  initials: string;
  photoUrl: string | null;
}) {
  const [failed, setFailed] = useState(false);

  return (
    <span className="planning-timeline__avatar" title={displayName}>
      {photoUrl && !failed ? (
        <img src={photoUrl} alt="" onError={() => setFailed(true)} />
      ) : (
        <span aria-hidden="true">{initials}</span>
      )}
    </span>
  );
}

interface Props {
  days: Day[];
  shifts: readonly Shift[];
  employees: readonly Employee[];
  positionsMap: ReadonlyMap<string, PositionResponse>;
  timeZone: string;
  todayDate?: string;
  canEdit?: boolean;
  onEditShift?: (shift: DraftAssignmentItemResponse) => void;
  onDeleteShift?: (assignmentId: string) => void;
}

function isDraftAssignment(shift: Shift): shift is DraftAssignmentItemResponse {
  return 'assignmentId' in shift && 'baseRevisionId' in shift;
}

/** Visualización horaria de los turnos de la semana, incluidos los nocturnos. */
export function PlanningTimeline({
  days,
  shifts,
  employees,
  positionsMap,
  timeZone,
  todayDate,
  canEdit = false,
  onEditShift,
  onDeleteShift
}: Props) {
  const [expandedGroup, setExpandedGroup] = useState<{
    shifts: Shift[];
    dayLabel: string;
  } | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [dayColumnWidth, setDayColumnWidth] = useState(150);
  const firstDayRef = useRef<HTMLDivElement | null>(null);
  const detailRef = useRef<HTMLElement | null>(null);
  const groupTriggerRef = useRef<HTMLButtonElement | null>(null);

  const employeesById = new Map(employees.map((employee) => [employee.id, employee]));
  const names = new Map(employees.map((employee) => [employee.id, employee.displayName]));
  const positionTonesMap = buildPositionToneMap(positionsMap.values());
  const visible = shifts.filter((shift) => names.has(shift.employeeId));

  useEffect(() => {
    setNowMs(Date.now());
    let intervalId: number | null = null;
    const msUntilNextMinute = 60_000 - (Date.now() % 60_000);
    const timeoutId = window.setTimeout(() => {
      setNowMs(Date.now());
      intervalId = window.setInterval(() => setNowMs(Date.now()), 60_000);
    }, msUntilNextMinute);

    return () => {
      window.clearTimeout(timeoutId);
      if (intervalId !== null) window.clearInterval(intervalId);
    };
  }, [timeZone]);

  useEffect(() => {
    const dayEl = firstDayRef.current;
    if (!dayEl) return;

    const updateWidth = () => {
      const width = dayEl.getBoundingClientRect().width;
      if (width > 0) {
        setDayColumnWidth((prev) => (Math.abs(prev - width) < 2 ? prev : width));
      }
    };

    updateWidth();
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', updateWidth);
      return () => window.removeEventListener('resize', updateWidth);
    }
    const observer = new ResizeObserver(updateWidth);
    observer.observe(dayEl);
    return () => observer.disconnect();
  }, [days.length]);

  useEffect(() => {
    if (expandedGroup) {
      detailRef.current?.focus();
    }
  }, [expandedGroup]);

  const maxParallelLanes = Math.max(1, Math.floor(dayColumnWidth / MIN_READABLE_LANE_WIDTH));
  const maxVisibleAvatars = getMaxVisibleAvatars(dayColumnWidth);
  const nowIndicator = getCurrentTimeIndicator(days, nowMs, timeZone, HOUR_HEIGHT, GRID_START_HOUR, GRID_END_HOUR);
  const activeTodayDate = nowIndicator?.date ?? todayDate;

  const getPositionName = (shift: Shift) =>
    positionsMap.get(shift.positionId)?.name ||
    ('positionNameSnapshot' in shift ? shift.positionNameSnapshot : undefined) ||
    'Turno';

  const openGroupDetail = (groupShifts: Shift[], dayLabel: string, triggerEl: HTMLButtonElement) => {
    groupTriggerRef.current = triggerEl;
    const sorted = [...groupShifts].sort(
      (a, b) =>
        Date.parse(a.startsAt) - Date.parse(b.startsAt) ||
        Date.parse(a.endsAt) - Date.parse(b.endsAt) ||
        (names.get(a.employeeId) ?? '').localeCompare(names.get(b.employeeId) ?? '', 'es')
    );
    setExpandedGroup({ shifts: sorted, dayLabel });
  };

  const closeGroupDetail = () => {
    setExpandedGroup(null);
    requestAnimationFrame(() => {
      groupTriggerRef.current?.focus();
    });
  };

  return (
    <>
      {expandedGroup && (
        <section
          ref={detailRef}
          className="planning-timeline__detail"
          aria-labelledby="timeline-detail-title"
          tabIndex={-1}
          onKeyDown={(event) => {
            if (event.key === 'Escape') {
              event.stopPropagation();
              closeGroupDetail();
            }
          }}
        >
          <div className="planning-timeline__detail-header">
            <div>
              <h3 id="timeline-detail-title" className="planning-timeline__detail-title">
                Turnos simultáneos
              </h3>
              <p className="planning-timeline__detail-sub">
                {expandedGroup.dayLabel} · {expandedGroup.shifts.length}{' '}
                {expandedGroup.shifts.length === 1 ? 'turno' : 'turnos'}
              </p>
            </div>
            <button
              type="button"
              className="planning-timeline__detail-close"
              onClick={closeGroupDetail}
              aria-label="Cerrar detalle"
              title="Cerrar detalle"
            >
              <IconClose size={14} aria-hidden="true" />
            </button>
          </div>
          <ul className="planning-timeline__detail-list">
            {expandedGroup.shifts.map((item, index) => {
              const editable = canEdit && isDraftAssignment(item);
              const empName = names.get(item.employeeId) ?? 'Colaborador no disponible';
              const posName = getPositionName(item);
              const posTone = getPositionTone(item.positionId, posName, positionTonesMap);
              const itemTime = formatTimeRange(item.startsAt, item.endsAt, timeZone);
              return (
                <li
                  key={`${'id' in item ? item.id : item.assignmentId}-${index}`}
                  className="planning-timeline__detail-row"
                >
                  <span className="planning-timeline__detail-time">{itemTime}</span>
                  <div className="planning-timeline__detail-main">
                    <strong className="planning-timeline__detail-person">{empName}</strong>
                    <span
                      className="planning-timeline__detail-pos"
                      style={{
                        backgroundColor: posTone.stripBackground,
                        borderColor: posTone.stripBorder,
                        color: posTone.dotColor
                      }}
                    >
                      <span
                        className="planning-timeline__detail-dot"
                        style={{ backgroundColor: posTone.dotColor }}
                        aria-hidden="true"
                      />
                      <span>{posName}</span>
                    </span>
                  </div>
                  {editable && (onEditShift || onDeleteShift) && (
                    <span className="planning-timeline__detail-actions">
                      {onEditShift && (
                        <button
                          type="button"
                          className="planning-timeline__detail-icon-btn"
                          onClick={() => onEditShift(item)}
                          title={`Editar turno de ${empName} (${itemTime})`}
                          aria-label={`Editar turno de ${empName} (${itemTime})`}
                        >
                          <IconEdit size={12} />
                        </button>
                      )}
                      {onDeleteShift && (
                        <button
                          type="button"
                          className="planning-timeline__detail-icon-btn"
                          onClick={() => {
                            onDeleteShift(item.id);
                            closeGroupDetail();
                          }}
                          title={`Eliminar turno de ${empName} (${itemTime})`}
                          aria-label={`Eliminar turno de ${empName} (${itemTime})`}
                        >
                          <IconClose size={12} />
                        </button>
                      )}
                    </span>
                  )}
                </li>
              );
            })}
          </ul>
        </section>
      )}

      <div className="planning-timeline-scroll" role="region" aria-label="Horario semanal por horas" tabIndex={0}>
        <div className="planning-timeline">
          <div className="planning-timeline__heading planning-timeline__heading--time">Hora</div>
          {days.map((day) => {
            const isToday = day.date === activeTodayDate;
            return (
              <div
                className={`planning-timeline__heading ${isToday ? 'planning-timeline__heading--today' : ''}`}
                key={day.date}
              >
                <span className="planning-timeline__day-name">{day.dayShort}</span>
                <span className="planning-timeline__day-number">{day.dayNumber}</span>
              </div>
            );
          })}

          <div className="planning-timeline__hours" aria-hidden="true">
            {Array.from({ length: 24 }, (_, hour) => (
              <div key={hour}>{String(hour).padStart(2, '0')}:00</div>
            ))}
          </div>

          {days.map((day, dayIndex) => {
            const isToday = day.date === activeTodayDate;
            const blocks = buildDayTimelineBlocks(visible, day.date, timeZone, maxParallelLanes);
            const isNowOnThisDay = nowIndicator && nowIndicator.date === day.date;
            const nowNearTop = isNowOnThisDay && nowIndicator.topPx < 18;
            const nowCollidesWithBlock =
              isNowOnThisDay &&
              blocks.some((b) => {
                const blockTop = (b.from / 60) * HOUR_HEIGHT;
                return (
                  nowIndicator.topPx >= blockTop - 16 &&
                  nowIndicator.topPx <= blockTop + 42
                );
              });

            return (
              <div
                ref={dayIndex === 0 ? firstDayRef : undefined}
                className={`planning-timeline__day ${isToday ? 'planning-timeline__day--today' : ''}`}
                key={day.date}
              >
                {isNowOnThisDay && (
                  <div
                    className="planning-timeline__now-indicator"
                    style={{ top: `${nowIndicator.topPx}px` }}
                    aria-hidden="true"
                  >
                    <span className="planning-timeline__now-dot" />
                    <span
                      className={`planning-timeline__now-label ${
                        nowNearTop ? 'planning-timeline__now-label--below' : ''
                      } ${nowCollidesWithBlock ? 'planning-timeline__now-label--end' : ''}`}
                    >
                      {nowIndicator.label}
                    </span>
                  </div>
                )}

                {blocks.map((block) => {
                  const leadShift = block.shifts[0];
                  const posName = getPositionName(leadShift);
                  const uniquePositions = new Set(block.shifts.map((s) => s.positionId));
                  const tone =
                    uniquePositions.size === 1
                      ? getPositionTone(leadShift.positionId, posName, positionTonesMap)
                      : NEUTRAL_GROUP_TONE;

                  const stripHeight = Math.max(14, ((block.to - block.from) / 60) * HOUR_HEIGHT);
                  const blockStyle = {
                    top: `${(block.from / 60) * HOUR_HEIGHT}px`,
                    height: `${stripHeight}px`,
                    left: `calc(${(block.lane / block.lanes) * 100}% + 1px)`,
                    width: `calc(${100 / block.lanes}% - 2px)`,
                    '--timeline-shift-bg': tone.background,
                    '--timeline-shift-bg-hover': tone.backgroundHover,
                    '--timeline-strip-bg': tone.stripBackground,
                    '--timeline-strip-border': tone.stripBorder
                  } as CSSProperties;

                  if (block.isClusterGroup || block.shifts.length > 1) {
                    const firstTimeLabel = formatTimeRange(leadShift.startsAt, leadShift.endsAt, timeZone);
                    const groupRangeLabel = formatMinutesRange(block.from, block.to);
                    const dayLabel = `${day.dayName ?? day.dayShort} ${Number(day.dayNumber)}`;
                    const activitySpans = computeGroupActivitySpans(
                      block.shifts,
                      day.date,
                      block.from,
                      block.to,
                      timeZone
                    );
                    const { totalShifts, avatars, extraCount } = summarizeGroupCollaborators(
                      block.shifts,
                      employeesById,
                      maxVisibleAvatars
                    );

                    return (
                      <div
                        className="planning-timeline__shift planning-timeline__shift--group"
                        key={block.key}
                        style={blockStyle}
                      >
                        <div className="planning-timeline__group-tracks" aria-hidden="true">
                          {activitySpans.map((span) => (
                            <span
                              key={span.key}
                              className="planning-timeline__group-activity"
                              style={{
                                top: `${span.topPct}%`,
                                height: `${span.heightPct}%`,
                              }}
                            />
                          ))}
                        </div>
                        <button
                          type="button"
                          className="planning-timeline__group-card"
                          style={{ background: tone.background }}
                          onClick={(event) => openGroupDetail(block.shifts, dayLabel, event.currentTarget)}
                          aria-label="Ver turnos"
                          title={`Ver ${totalShifts} ${totalShifts === 1 ? 'turno' : 'turnos'} (${block.hasMultipleSchedules ? `rango del grupo ${groupRangeLabel}` : firstTimeLabel})`}
                        >
                          <div className="planning-timeline__group-top">
                            <span className="planning-timeline__group-count">
                              {totalShifts} {totalShifts === 1 ? 'turno' : 'turnos'}
                            </span>
                            <IconArrowRight size={13} className="planning-timeline__group-arrow" aria-hidden="true" />
                          </div>
                          <span className="planning-timeline__group-range">
                            <IconClock size={10} aria-hidden="true" />
                            <span>{block.hasMultipleSchedules ? `Grupo · ${groupRangeLabel}` : firstTimeLabel}</span>
                          </span>
                          <div className="planning-timeline__avatars" aria-hidden="true">
                            {avatars.map((avatar) => (
                              <TimelineAvatar
                                key={avatar.id}
                                displayName={avatar.displayName}
                                initials={avatar.initials}
                                photoUrl={avatar.photoUrl}
                              />
                            ))}
                            {extraCount > 0 && (
                              <span className="planning-timeline__avatar-more">+{extraCount}</span>
                            )}
                          </div>
                        </button>
                      </div>
                    );
                  }

                  const editable = canEdit && isDraftAssignment(leadShift);
                  const fullTimeLabel = formatTimeRange(leadShift.startsAt, leadShift.endsAt, timeZone);
                  const timeLabel = formatTimelineShiftLabel(
                    leadShift,
                    day.date,
                    block.from,
                    block.to,
                    timeZone
                  );
                  const isOvernight = isoToLocalDateTimeParts(leadShift.endsAt, timeZone).date >= addDays(day.date, 1);
                  const empName = names.get(leadShift.employeeId) ?? 'Colaborador';

                  return (
                    <div
                      className="planning-timeline__shift planning-timeline__shift--single"
                      key={block.key}
                      style={blockStyle}
                      title={`${empName} · ${posName} · ${fullTimeLabel}${isOvernight ? ' · continúa al día siguiente' : ''}`}
                    >
                      <div className="planning-timeline__shift-card">
                        <div className="planning-timeline__shift-top">
                          <span className="planning-timeline__shift-time">
                            <IconClock size={10} aria-hidden="true" />
                            <span>{timeLabel}</span>
                          </span>
                          {editable && (onEditShift || onDeleteShift) && (
                            <div className="planning-timeline__shift-actions">
                              {onEditShift && (
                                <button
                                  type="button"
                                  className="planning-timeline__shift-action-btn"
                                  onClick={() => onEditShift(leadShift)}
                                  title="Editar asignación"
                                  aria-label={`Editar asignación de ${empName}`}
                                >
                                  <IconEdit size={11} />
                                </button>
                              )}
                              {onDeleteShift && (
                                <button
                                  type="button"
                                  className="planning-timeline__shift-action-btn"
                                  onClick={() => onDeleteShift(leadShift.id)}
                                  title="Eliminar asignación"
                                  aria-label={`Eliminar asignación de ${empName}`}
                                >
                                  <IconClose size={11} />
                                </button>
                              )}
                            </div>
                          )}
                        </div>
                        <strong className="planning-timeline__shift-person">{empName}</strong>
                        <span className="planning-timeline__shift-pos">
                          <IconBriefcase size={10} aria-hidden="true" />
                          <span>{posName}</span>
                        </span>
                      </div>
                    </div>
                  );
                })}
              </div>
            );
          })}
        </div>
      </div>
    </>
  );
}
