import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import {
  calculateShiftBreakSummary,
  calculateWeeklyHoursSummary,
  resolveShiftPositionDisplay,
  capitalizeFirst
} from '../src/utils/myScheduleUtils.ts';

describe('myScheduleUtils — cálculos reales de pausas, horas y trazabilidad de puestos', () => {
  test('calculateShiftBreakSummary descuenta únicamente pausas no computables', () => {
    const shift = {
      assignmentId: 'a1',
      startsAt: '2026-11-30T09:00:00Z',
      endsAt: '2026-11-30T17:00:00Z',
      durationMinutes: 480,
      positionName: 'Cocina',
      plannedBreaks: [
        {
          id: 'b1',
          breakType: 'ALMUERZO',
          breakStart: '2026-11-30T13:00:00Z',
          breakEnd: '2026-11-30T13:45:00Z',
          isComputable: false
        },
        {
          id: 'b2',
          breakType: 'PAUSA_ACTIVA',
          breakStart: '2026-11-30T15:00:00Z',
          breakEnd: '2026-11-30T15:15:00Z',
          isComputable: true
        }
      ]
    };

    const summary = calculateShiftBreakSummary(shift);
    assert.equal(summary.grossMinutes, 480);
    assert.equal(summary.nonComputableBreakMinutes, 45);
    assert.equal(summary.computableBreakMinutes, 15);
    assert.equal(summary.netMinutes, 435);
  });

  test('calculateWeeklyHoursSummary consolida horas brutas, netas y detección de puestos renombrados', () => {
    const shifts = [
      {
        assignmentId: 'a1',
        startsAt: '2026-11-30T09:00:00Z',
        endsAt: '2026-11-30T17:00:00Z',
        durationMinutes: 480,
        positionName: 'Mantenimiento',
        currentPositionName: 'Cocina',
        plannedBreaks: [
          {
            breakType: 'REFRIGERIO',
            breakStart: '2026-11-30T13:00:00Z',
            breakEnd: '2026-11-30T13:30:00Z',
            isComputable: false
          }
        ]
      },
      {
        assignmentId: 'a2',
        startsAt: '2026-12-01T09:00:00Z',
        endsAt: '2026-12-01T13:00:00Z',
        durationMinutes: 240,
        positionName: 'Barista',
        currentPositionName: 'Barista',
        plannedBreaks: []
      }
    ];

    const weekly = calculateWeeklyHoursSummary(shifts, 720);
    assert.equal(weekly.grossMinutes, 720);
    assert.equal(weekly.nonComputableBreakMinutes, 30);
    assert.equal(weekly.computableBreakMinutes, 0);
    assert.equal(weekly.netMinutes, 690);
    assert.equal(weekly.hasPositionRenames, true);
  });

  test('resolveShiftPositionDisplay preserva trazabilidad histórica cuando el catálogo renombró el puesto', () => {
    const renamed = resolveShiftPositionDisplay({
      assignmentId: 'a1',
      startsAt: '2026-11-30T09:00:00Z',
      endsAt: '2026-11-30T17:00:00Z',
      durationMinutes: 480,
      positionName: 'Mantenimiento',
      currentPositionName: 'Cocina'
    });
    assert.equal(renamed.displayName, 'Cocina');
    assert.equal(renamed.historicalSnapshotName, 'Mantenimiento');
    assert.equal(renamed.isRenamed, true);

    const same = resolveShiftPositionDisplay({
      assignmentId: 'a2',
      startsAt: '2026-12-01T09:00:00Z',
      endsAt: '2026-12-01T17:00:00Z',
      durationMinutes: 480,
      positionName: 'Barista'
    });
    assert.equal(same.displayName, 'Barista');
    assert.equal(same.historicalSnapshotName, null);
    assert.equal(same.isRenamed, false);
  });

  test('capitalizeFirst capitaliza solo la primera letra', () => {
    assert.equal(capitalizeFirst('lunes, 30 de noviembre'), 'Lunes, 30 de noviembre');
    assert.equal(capitalizeFirst(''), '');
  });
});
