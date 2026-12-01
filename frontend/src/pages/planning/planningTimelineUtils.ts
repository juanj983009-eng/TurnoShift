import type { DraftAssignmentItemResponse, PublishedShiftItemResponse } from '../../types/schedule';
import { formatTimeRange, isoToLocalDateTimeParts } from '../../utils/dateUtils';

export type TimelineShift = DraftAssignmentItemResponse | PublishedShiftItemResponse;

export const TIMELINE_HOUR_HEIGHT = 28;
export const TIMELINE_GRID_START_HOUR = 0;
export const TIMELINE_GRID_END_HOUR = 24;

export interface TimelineEmployee {
  id: string;
  displayName: string;
  avatarUrl?: string | null;
  photoUrl?: string | null;
}

export interface CurrentTimeIndicator {
  date: string;
  topPx: number;
  label: string;
}

export interface TimelineBlock {
  key: string;
  from: number;
  to: number;
  lane: number;
  lanes: number;
  shifts: TimelineShift[];
  isClusterGroup: boolean;
  hasMultipleSchedules: boolean;
}

export function getMaxVisibleAvatars(columnWidth: number): number {
  return columnWidth < 126 ? 2 : 3;
}

export function formatMinutesRange(fromMinutes: number, toMinutes: number): string {
  const fmt = (total: number) => {
    const clamped = Math.max(0, Math.min(1440, total));
    const h = Math.floor(clamped / 60);
    const m = clamped % 60;
    return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
  };
  return `${fmt(fromMinutes)} – ${fmt(toMinutes)}`;
}

function formatCompactMinutes(total: number): string {
  const clamped = Math.max(0, Math.min(1440, total));
  const h = Math.floor(clamped / 60);
  const m = clamped % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
}

/**
 * Formatea la etiqueta horaria de un tramo en la cuadrícula.
 * Para tramos que continúan desde el día anterior, muestra p. ej. «00:00–06:00 · Continúa del sábado».
 */
export function formatTimelineShiftLabel(
  shift: Pick<TimelineShift, 'startsAt' | 'endsAt'>,
  dayDate: string,
  blockFrom: number,
  blockTo: number,
  timeZone: string
): string {
  const start = isoToLocalDateTimeParts(shift.startsAt, timeZone);
  if (start.date < dayDate) {
    const weekday = new Date(`${start.date}T12:00:00Z`).toLocaleDateString('es-ES', {
      weekday: 'long',
      timeZone: 'UTC',
    });
    return `${formatCompactMinutes(blockFrom)}–${formatCompactMinutes(blockTo)} · Continúa del ${weekday}`;
  }
  return formatTimeRange(shift.startsAt, shift.endsAt, timeZone);
}

/**
 * Calcula los intervalos relativos (%) con actividad real dentro de un bloque agrupado.
 */
export function computeGroupActivitySpans(
  groupShifts: readonly Pick<TimelineShift, 'startsAt' | 'endsAt'>[],
  dayDate: string,
  blockFrom: number,
  blockTo: number,
  timeZone: string
): Array<{ key: string; topPct: number; heightPct: number }> {
  const totalSpan = Math.max(1, blockTo - blockFrom);
  const minute = (time: string) => (Number(time.slice(0, 2)) % 24) * 60 + Number(time.slice(3, 5));
  const rawIntervals: Array<{ from: number; to: number }> = [];

  for (const shift of groupShifts) {
    const start = isoToLocalDateTimeParts(shift.startsAt, timeZone);
    const end = isoToLocalDateTimeParts(shift.endsAt, timeZone);
    if (start.date > dayDate || end.date < dayDate || (end.date === dayDate && end.time === '00:00')) {
      continue;
    }
    const from = Math.max(blockFrom, start.date < dayDate ? 0 : minute(start.time));
    const to = Math.min(blockTo, end.date > dayDate ? 1440 : minute(end.time));
    if (to > from) {
      rawIntervals.push({ from, to });
    }
  }

  rawIntervals.sort((a, b) => a.from - b.from || a.to - b.to);
  const merged: Array<{ from: number; to: number }> = [];
  for (const item of rawIntervals) {
    const last = merged[merged.length - 1];
    if (!last || item.from > last.to) {
      merged.push({ ...item });
    } else {
      last.to = Math.max(last.to, item.to);
    }
  }

  return merged.map((item) => ({
    key: `${item.from}-${item.to}`,
    topPct: ((item.from - blockFrom) / totalSpan) * 100,
    heightPct: ((item.to - item.from) / totalSpan) * 100,
  }));
}

export function getCollaboratorInitials(displayName: string): string {
  const parts = displayName.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

export function summarizeGroupCollaborators(
  groupShifts: readonly TimelineShift[],
  employeesById: ReadonlyMap<string, TimelineEmployee>,
  maxAvatars = 3
): {
  totalShifts: number;
  avatars: Array<{ id: string; displayName: string; initials: string; photoUrl: string | null }>;
  extraCount: number;
} {
  const uniqueIds: string[] = [];
  const seen = new Set<string>();
  for (const shift of groupShifts) {
    if (!seen.has(shift.employeeId)) {
      seen.add(shift.employeeId);
      uniqueIds.push(shift.employeeId);
    }
  }

  const avatars = uniqueIds.slice(0, maxAvatars).map((id) => {
    const emp = employeesById.get(id);
    const displayName = emp?.displayName ?? 'Colaborador';
    return {
      id,
      displayName,
      initials: getCollaboratorInitials(displayName),
      photoUrl: emp?.avatarUrl || emp?.photoUrl || null,
    };
  });

  return {
    totalShifts: groupShifts.length,
    avatars,
    extraCount: Math.max(0, uniqueIds.length - avatars.length),
  };
}

/**
 * Calcula la posición y etiqueta del indicador «Ahora · HH:mm» en la zona horaria de la sede.
 * Devuelve null si la fecha actual no pertenece a la semana consultada o queda fuera del rango.
 */
export function getCurrentTimeIndicator(
  days: readonly { date: string }[],
  nowMs: number,
  timeZone: string,
  hourHeight = TIMELINE_HOUR_HEIGHT,
  startHour = TIMELINE_GRID_START_HOUR,
  endHour = TIMELINE_GRID_END_HOUR
): CurrentTimeIndicator | null {
  const nowParts = isoToLocalDateTimeParts(new Date(nowMs).toISOString(), timeZone);
  if (!days.some((day) => day.date === nowParts.date)) {
    return null;
  }

  const rawHour = Number(nowParts.time.slice(0, 2));
  const rawMinute = Number(nowParts.time.slice(3, 5));
  if (!Number.isFinite(rawHour) || !Number.isFinite(rawMinute)) {
    return null;
  }

  const hour = rawHour === 24 ? 0 : rawHour;
  const totalMinutes = hour * 60 + rawMinute;
  const minMinutes = startHour * 60;
  const maxMinutes = endHour * 60;
  if (totalMinutes < minMinutes || totalMinutes > maxMinutes) {
    return null;
  }

  const hh = String(hour).padStart(2, '0');
  const mm = String(rawMinute).padStart(2, '0');
  return {
    date: nowParts.date,
    topPx: ((totalMinutes - minMinutes) / 60) * hourHeight,
    label: `Ahora · ${hh}:${mm}`,
  };
}

/**
 * Construye los bloques visuales de un día, agrupando clústeres simultáneos cuando
 * superan el máximo de carriles legibles para el ancho disponible de columna.
 */
export function buildDayTimelineBlocks(
  shifts: readonly TimelineShift[],
  dayDate: string,
  timeZone: string,
  maxParallelLanes: number
): TimelineBlock[] {
  const grouped = new Map<string, { shift: TimelineShift; shifts: TimelineShift[] }>();
  for (const shift of shifts) {
    const key = `${Date.parse(shift.startsAt)}-${Date.parse(shift.endsAt)}-${shift.positionId}`;
    const group = grouped.get(key);
    if (group) group.shifts.push(shift);
    else grouped.set(key, { shift, shifts: [shift] });
  }

  const entries = [...grouped.values()]
    .flatMap(({ shift, shifts: groupShifts }) => {
      const start = isoToLocalDateTimeParts(shift.startsAt, timeZone);
      const end = isoToLocalDateTimeParts(shift.endsAt, timeZone);
      if (start.date > dayDate || end.date < dayDate || (end.date === dayDate && end.time === '00:00')) {
        return [];
      }
      const minute = (time: string) => (Number(time.slice(0, 2)) % 24) * 60 + Number(time.slice(3, 5));
      const from = start.date < dayDate ? 0 : minute(start.time);
      const to = end.date > dayDate ? 1440 : minute(end.time);
      return to > from ? [{ shift, shifts: groupShifts, from, to }] : [];
    })
    .sort((a, b) => a.from - b.from || a.to - b.to);

  if (entries.length === 0) return [];

  const clusters: (typeof entries)[] = [];
  let currentCluster: typeof entries = [];
  let clusterEnd = -1;

  for (const entry of entries) {
    if (currentCluster.length === 0 || entry.from < clusterEnd) {
      currentCluster.push(entry);
      clusterEnd = Math.max(clusterEnd, entry.to);
    } else {
      clusters.push(currentCluster);
      currentCluster = [entry];
      clusterEnd = entry.to;
    }
  }
  if (currentCluster.length > 0) {
    clusters.push(currentCluster);
  }

  const blocks: TimelineBlock[] = [];
  for (const cluster of clusters) {
    const laneEnds: number[] = [];
    const positioned = cluster.map((entry) => {
      let lane = laneEnds.findIndex((end) => end <= entry.from);
      if (lane < 0) lane = laneEnds.length;
      laneEnds[lane] = entry.to;
      return { ...entry, lane };
    });
    const lanes = Math.max(1, laneEnds.length);

    if (lanes > maxParallelLanes) {
      const allShifts = cluster.flatMap((e) => e.shifts);
      const from = Math.min(...cluster.map((e) => e.from));
      const to = Math.max(...cluster.map((e) => e.to));
      const scheduleKeys = new Set(allShifts.map((s) => `${Date.parse(s.startsAt)}-${Date.parse(s.endsAt)}`));
      blocks.push({
        key: `cluster-${dayDate}-${from}-${to}`,
        from,
        to,
        lane: 0,
        lanes: 1,
        shifts: allShifts,
        isClusterGroup: true,
        hasMultipleSchedules: scheduleKeys.size > 1,
      });
    } else {
      for (const item of positioned) {
        blocks.push({
          key: `${'id' in item.shift ? item.shift.id : item.shift.assignmentId}-${dayDate}`,
          from: item.from,
          to: item.to,
          lane: item.lane,
          lanes,
          shifts: item.shifts,
          isClusterGroup: false,
          hasMultipleSchedules: false,
        });
      }
    }
  }

  return blocks;
}
