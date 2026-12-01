import assert from 'node:assert/strict';
import test from 'node:test';

// Replicamos la lógica pura de agrupación/ordenamiento de ShiftsByPositionChart para validarla sin bundler TS
const POSITION_DONUT_PALETTE = [
  '#5d5fef',
  '#38a39d',
  '#f46b94',
  '#7c8cf8',
  '#a78bfa',
  '#6094e8'
];

function buildShiftsByPositionData(shifts) {
  const counts = new Map();
  for (const shift of shifts) {
    const rawName = shift.positionNameSnapshot?.trim();
    const name = rawName && rawName.length > 0 ? rawName : 'Sin puesto';
    const key = (shift.positionId?.trim() || name).toLowerCase();
    const existing = counts.get(key);
    if (existing) {
      existing.count += 1;
    } else {
      counts.set(key, { name, count: 1 });
    }
  }

  const total = shifts.length;
  const sorted = Array.from(counts.entries()).sort(
    (a, b) => b[1].count - a[1].count || a[1].name.localeCompare(b[1].name, 'es')
  );

  const slices = sorted.map(([key, item], index) => ({
    key,
    name: item.name,
    count: item.count,
    percentage: total > 0 ? (item.count / total) * 100 : 0,
    color: POSITION_DONUT_PALETTE[index % POSITION_DONUT_PALETTE.length]
  }));

  return { total, slices };
}

test('Turnos por puesto: agrupa correctamente múltiples puestos y ordena descendente', () => {
  const shifts = [
    { positionId: 'p1', positionNameSnapshot: 'Cafetero' },
    { positionId: 'p2', positionNameSnapshot: 'Mantenimiento' },
    { positionId: 'p1', positionNameSnapshot: 'Cafetero' },
    { positionId: 'p1', positionNameSnapshot: 'Cafetero' },
    { positionId: 'p3', positionNameSnapshot: 'Asistente Cafetero' }
  ];

  const { total, slices } = buildShiftsByPositionData(shifts);
  assert.equal(total, 5);
  assert.equal(slices.length, 3);
  assert.equal(slices[0].name, 'Cafetero');
  assert.equal(slices[0].count, 3);
  assert.equal(slices[0].percentage, 60);
  assert.equal(slices[1].name, 'Asistente Cafetero');
  assert.equal(slices[1].count, 1);
  assert.equal(slices[2].name, 'Mantenimiento');
  assert.equal(slices[2].count, 1);
  assert.notEqual(slices[0].color, slices[1].color);
  assert.notEqual(slices[1].color, slices[2].color);
});

test('Turnos por puesto: representa fielmente un solo puesto al 100 %', () => {
  const shifts = [
    { positionId: 'p2', positionNameSnapshot: 'Mantenimiento' },
    { positionId: 'p2', positionNameSnapshot: 'Mantenimiento' }
  ];

  const { total, slices } = buildShiftsByPositionData(shifts);
  assert.equal(total, 2);
  assert.equal(slices.length, 1);
  assert.equal(slices[0].name, 'Mantenimiento');
  assert.equal(slices[0].count, 2);
  assert.equal(slices[0].percentage, 100);
});

test('Turnos por puesto: devuelve total 0 y sin porciones cuando no hay turnos', () => {
  const { total, slices } = buildShiftsByPositionData([]);
  assert.equal(total, 0);
  assert.equal(slices.length, 0);
});

test('Turnos por puesto: usa "Sin puesto" si falta el nombre del snapshot', () => {
  const { total, slices } = buildShiftsByPositionData([{ positionId: 'p-x', positionNameSnapshot: '  ' }]);
  assert.equal(total, 1);
  assert.equal(slices[0].name, 'Sin puesto');
});
