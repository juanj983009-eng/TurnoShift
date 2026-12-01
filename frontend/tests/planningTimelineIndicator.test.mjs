import assert from 'node:assert/strict';
import test from 'node:test';

// Replicamos la lógica pura de getCurrentTimeIndicator para validarla en Node sin bundler TS
function isoToLocalDateTimeParts(isoUtc, timeZone) {
  const formatter = new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  });
  const parts = formatter.formatToParts(new Date(isoUtc));
  const year = parts.find((p) => p.type === 'year')?.value ?? '2026';
  const month = parts.find((p) => p.type === 'month')?.value ?? '01';
  const day = parts.find((p) => p.type === 'day')?.value ?? '01';
  const hour = parts.find((p) => p.type === 'hour')?.value ?? '00';
  const minute = parts.find((p) => p.type === 'minute')?.value ?? '00';
  return { date: `${year}-${month}-${day}`, time: `${hour}:${minute}` };
}

function getCurrentTimeIndicator(days, nowMs, timeZone, hourHeight = 28, startHour = 0, endHour = 24) {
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
    label: `Ahora · ${hh}:${mm}`
  };
}

const weekNov23 = [
  { date: '2026-11-23' },
  { date: '2026-11-24' },
  { date: '2026-11-25' },
  { date: '2026-11-26' },
  { date: '2026-11-27' },
  { date: '2026-11-28' },
  { date: '2026-11-29' }
];

const weekNov30 = [
  { date: '2026-11-30' },
  { date: '2026-12-01' },
  { date: '2026-12-02' },
  { date: '2026-12-03' },
  { date: '2026-12-04' },
  { date: '2026-12-05' },
  { date: '2026-12-06' }
];

test('Indicador Ahora: calcula posición y etiqueta exactas en America/Lima para 09:45', () => {
  const nowMs = Date.parse('2026-11-28T14:45:00Z'); // 09:45 en America/Lima (UTC-5)
  const result = getCurrentTimeIndicator(weekNov23, nowMs, 'America/Lima', 28);
  assert.deepEqual(result, {
    date: '2026-11-28',
    topPx: 273, // (9 * 60 + 45) / 60 * 28
    label: 'Ahora · 09:45'
  });
});

test('Indicador Ahora: no se muestra si la fecha actual no pertenece a la semana consultada', () => {
  const nowMs = Date.parse('2026-11-28T14:45:00Z');
  const result = getCurrentTimeIndicator(weekNov30, nowMs, 'America/Lima', 28);
  assert.equal(result, null);
});

test('Indicador Ahora: no se muestra si la hora queda fuera del rango de la cuadrícula', () => {
  const nowMs = Date.parse('2026-11-28T12:30:00Z'); // 07:30 en America/Lima
  const result = getCurrentTimeIndicator(weekNov23, nowMs, 'America/Lima', 28, 8, 22);
  assert.equal(result, null);
});

test('Indicador Ahora: maneja medianoche 00:05 correctamente sin desbordar a 24:05', () => {
  const nowMs = Date.parse('2026-11-28T05:05:00Z'); // 00:05 en America/Lima
  const result = getCurrentTimeIndicator(weekNov23, nowMs, 'America/Lima', 28);
  assert.deepEqual(result, {
    date: '2026-11-28',
    topPx: (5 / 60) * 28,
    label: 'Ahora · 00:05'
  });
});

function buildDayTimelineBlocks(shifts, dayDate, timeZone, maxParallelLanes) {
  const grouped = new Map();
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
      if (start.date > dayDate || end.date < dayDate || (end.date === dayDate && end.time === '00:00')) return [];
      const minute = (time) => (Number(time.slice(0, 2)) % 24) * 60 + Number(time.slice(3, 5));
      const from = start.date < dayDate ? 0 : minute(start.time);
      const to = end.date > dayDate ? 1440 : minute(end.time);
      return to > from ? [{ shift, shifts: groupShifts, from, to }] : [];
    })
    .sort((a, b) => a.from - b.from || a.to - b.to);

  const clusters = [];
  let currentCluster = [];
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
  if (currentCluster.length > 0) clusters.push(currentCluster);

  const blocks = [];
  for (const cluster of clusters) {
    const laneEnds = [];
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
      blocks.push({ from, to, lane: 0, lanes: 1, shifts: allShifts, isClusterGroup: true, hasMultipleSchedules: scheduleKeys.size > 1 });
    } else {
      for (const item of positioned) {
        blocks.push({ from: item.from, to: item.to, lane: item.lane, lanes, shifts: item.shifts, isClusterGroup: false, hasMultipleSchedules: false });
      }
    }
  }
  return blocks;
}

test('Bloques simultáneos en domingo: 07:00-15:00 y 08:00-16:00 se muestran en paralelo con 2 carriles y se agrupan con 1 carril o 3+ puestos', () => {
  const sundayShifts = [
    { id: 's1', employeeId: 'e1', positionId: 'pos-caf', startsAt: '2026-11-29T12:00:00Z', endsAt: '2026-11-29T20:00:00Z' }, // 07:00-15:00
    { id: 's2', employeeId: 'e2', positionId: 'pos-mant', startsAt: '2026-11-29T13:00:00Z', endsAt: '2026-11-29T21:00:00Z' }, // 08:00-16:00
    { id: 's3', employeeId: 'e3', positionId: 'pos-sup', startsAt: '2026-11-29T13:00:00Z', endsAt: '2026-11-29T21:00:00Z' }  // 08:00-16:00
  ];

  // Con 3 puestos simultáneos y límite de 2 carriles legibles en escritorio, agrupa el clúster indicando varios horarios
  const desktopBlocks = buildDayTimelineBlocks(sundayShifts, '2026-11-29', 'America/Lima', 2);
  assert.equal(desktopBlocks.length, 1);
  assert.equal(desktopBlocks[0].isClusterGroup, true);
  assert.equal(desktopBlocks[0].hasMultipleSchedules, true);
  assert.equal(desktopBlocks[0].shifts.length, 3);
  assert.equal(desktopBlocks[0].from, 420); // 07:00
  assert.equal(desktopBlocks[0].to, 960);  // 16:00

  // Con 2 puestos simultáneos (07:00-15:00 y 08:00-16:00) y límite de 2 carriles, se muestran en paralelo
  const twoLaneBlocks = buildDayTimelineBlocks(sundayShifts.slice(0, 2), '2026-11-29', 'America/Lima', 2);
  assert.equal(twoLaneBlocks.length, 2);
  assert.equal(twoLaneBlocks[0].isClusterGroup, false);
  assert.equal(twoLaneBlocks[0].lanes, 2);
  assert.equal(twoLaneBlocks[1].lane, 1);

  // En móvil (límite de 1 carril legible), esos 2 turnos simultáneos también se agrupan
  const mobileBlocks = buildDayTimelineBlocks(sundayShifts.slice(0, 2), '2026-11-29', 'America/Lima', 1);
  assert.equal(mobileBlocks.length, 1);
  assert.equal(mobileBlocks[0].isClusterGroup, true);
  assert.equal(mobileBlocks[0].hasMultipleSchedules, true);
});

function getCollaboratorInitials(displayName) {
  const parts = displayName.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function summarizeGroupCollaborators(groupShifts, employeesById, maxAvatars = 3) {
  const uniqueIds = [];
  const seen = new Set();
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
      photoUrl: emp?.avatarUrl || emp?.photoUrl || null
    };
  });
  return {
    totalShifts: groupShifts.length,
    avatars,
    extraCount: Math.max(0, uniqueIds.length - avatars.length)
  };
}

test('Avatares del bloque agrupado: calcula por separado personas únicas y total de turnos con iniciales sin foto', () => {
  const employeesById = new Map([
    ['e1', { id: 'e1', displayName: 'Ana Torres' }],
    ['e2', { id: 'e2', displayName: 'Bruno Díaz' }],
    ['e3', { id: 'e3', displayName: 'Carla Gómez' }],
    ['e4', { id: 'e4', displayName: 'Diego Rojas' }],
    ['e5', { id: 'e5', displayName: 'Elena Vega' }]
  ]);

  // 5 turnos de 5 personas distintas -> 3 avatares con iniciales, +2, y 5 turnos
  const fiveDistinct = [
    { employeeId: 'e1' }, { employeeId: 'e2' }, { employeeId: 'e3' }, { employeeId: 'e4' }, { employeeId: 'e5' }
  ];
  const res5 = summarizeGroupCollaborators(fiveDistinct, employeesById, 3);
  assert.equal(res5.totalShifts, 5);
  assert.equal(res5.avatars.length, 3);
  assert.deepEqual(res5.avatars.map((a) => a.initials), ['AT', 'BD', 'CG']);
  assert.equal(res5.avatars.every((a) => a.photoUrl === null), true);
  assert.equal(res5.extraCount, 2);

  // 5 turnos de 3 personas distintas -> 3 avatares, +0, y 5 turnos
  const fiveFromThree = [
    { employeeId: 'e1' }, { employeeId: 'e2' }, { employeeId: 'e3' }, { employeeId: 'e1' }, { employeeId: 'e2' }
  ];
  const res3 = summarizeGroupCollaborators(fiveFromThree, employeesById, 3);
  assert.equal(res3.totalShifts, 5);
  assert.equal(res3.avatars.length, 3);
  assert.equal(res3.extraCount, 0);

  // Columna estrecha (< 126px -> máximo 2 avatares): 5 personas distintas muestran 2 avatares y +3
  const narrowLimit = 104 < 126 ? 2 : 3;
  const resNarrow = summarizeGroupCollaborators(fiveDistinct, employeesById, narrowLimit);
  assert.equal(resNarrow.totalShifts, 5);
  assert.equal(resNarrow.avatars.length, 2);
  assert.deepEqual(resNarrow.avatars.map((a) => a.initials), ['AT', 'BD']);
  assert.equal(resNarrow.extraCount, 3);
});
