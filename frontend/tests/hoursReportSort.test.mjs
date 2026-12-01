import assert from 'node:assert/strict';
import test from 'node:test';

const searchKey = (value) => value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();

function filterAndSortHoursRows(items, { query = '', onlyOpen = false, sortKey = 'name', sortDir = 'asc' }) {
  const term = searchKey(query.trim());
  return items
    .filter(
      (item) =>
        (!onlyOpen || item.openRecordsCount > 0) &&
        searchKey(`${item.employeeDisplayName} ${item.employeeCode ?? ''}`).includes(term)
    )
    .sort((a, b) => {
      const direction = sortDir === 'asc' ? 1 : -1;
      if (sortKey === 'net') {
        const diff = a.totalDurationSeconds - b.totalDurationSeconds;
        if (diff !== 0) return diff * direction;
      }
      return a.employeeDisplayName.localeCompare(b.employeeDisplayName, 'es') * (sortKey === 'name' ? direction : 1);
    });
}

const sample = [
  { employeeId: '1', employeeDisplayName: 'Carlos Mendoza', employeeCode: 'EMP-01', totalDurationSeconds: 7200, totalDurationFormatted: '2 h', openRecordsCount: 0 },
  { employeeId: '2', employeeDisplayName: 'Ana Torres', employeeCode: 'EMP-02', totalDurationSeconds: 36000, totalDurationFormatted: '10 h', openRecordsCount: 1 },
  { employeeId: '3', employeeDisplayName: 'Bruno Díaz', employeeCode: 'EMP-03', totalDurationSeconds: 28800, totalDurationFormatted: '8 h', openRecordsCount: 1 }
];

test('Ordena tiempo neto por duración numérica (10 h > 8 h > 2 h) en ascendente y descendente', () => {
  // Alfabéticamente por texto sería "8 h" > "2 h" > "10 h"; numéricamente es 36000 > 28800 > 7200
  const desc = filterAndSortHoursRows(sample, { sortKey: 'net', sortDir: 'desc' });
  assert.deepEqual(desc.map((r) => r.employeeDisplayName), ['Ana Torres', 'Bruno Díaz', 'Carlos Mendoza']);

  const asc = filterAndSortHoursRows(sample, { sortKey: 'net', sortDir: 'asc' });
  assert.deepEqual(asc.map((r) => r.employeeDisplayName), ['Carlos Mendoza', 'Bruno Díaz', 'Ana Torres']);
});

test('Ordena por nombre ascendente y descendente respetando filtros activos', () => {
  const openAsc = filterAndSortHoursRows(sample, { onlyOpen: true, sortKey: 'name', sortDir: 'asc' });
  assert.deepEqual(openAsc.map((r) => r.employeeDisplayName), ['Ana Torres', 'Bruno Díaz']);

  const openDesc = filterAndSortHoursRows(sample, { onlyOpen: true, sortKey: 'name', sortDir: 'desc' });
  assert.deepEqual(openDesc.map((r) => r.employeeDisplayName), ['Bruno Díaz', 'Ana Torres']);

  const combined = filterAndSortHoursRows(sample, { onlyOpen: true, query: 'diaz', sortKey: 'net', sortDir: 'desc' });
  assert.deepEqual(combined.map((r) => r.employeeDisplayName), ['Bruno Díaz']);
});
