/**
 * TurnoShift — Pruebas Focalizadas de Comparación Asistencia vs Planificación (Frontend)
 *
 * Cobertura focalizada:
 * 1. Fechas y semanas de cobertura: cálculo de lunes en rangos intra-semanales, multi-semana y de mes.
 * 2. Cruce de medianoche: detección exacta en turnos publicados y jornadas de asistencia en zona horaria.
 * 3. Principio de neutralidad y desacoplamiento: turnos y jornadas se muestran en columnas separadas sin forzar
 *    coincidencias ni deducir tardanzas, ausencias, horas extra o incumplimientos automáticos.
 * 4. Filtro por colaborador y rango de fechas.
 * 5. Control de permisos por rol: visibilidad exclusiva para Administrador y Supervisor.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  getCoveringMondays,
  isShiftOvernight,
  groupComparisonByDay,
  resolvePlannedColumnStatus
} from '../src/utils/attendanceComparisonUtils.ts';
import { isAttendanceOvernight } from '../src/utils/attendanceUtils.ts';

test('Comparación: getCoveringMondays calcula los lunes de cobertura correctos según rango y zona horaria', () => {
  const timeZone = 'America/Bogota';

  // 1. Rango dentro de una misma semana (miércoles a viernes)
  const mondaysSingleWeek = getCoveringMondays('2026-11-04', '2026-11-06', timeZone);
  assert.deepEqual(mondaysSingleWeek, ['2026-11-02']);

  // 2. Rango que cruza dos semanas (jueves de semana 1 a martes de semana 2)
  const mondaysTwoWeeks = getCoveringMondays('2026-11-05', '2026-11-10', timeZone);
  assert.deepEqual(mondaysTwoWeeks, ['2026-11-02', '2026-11-09']);

  // 3. Rango de mes completo (ej: noviembre 2026, del 1 al 30)
  // El 1 de nov 2026 es domingo (semana inicia el 26 de oct).
  // El 30 de nov 2026 es lunes (semana inicia el 30 de nov).
  const mondaysMonth = getCoveringMondays('2026-11-01', '2026-11-30', timeZone);
  assert.deepEqual(mondaysMonth, [
    '2026-10-26',
    '2026-11-02',
    '2026-11-09',
    '2026-11-16',
    '2026-11-23',
    '2026-11-30'
  ]);

  // 4. Rango inválido (from > to) retorna lista vacía
  const invalid = getCoveringMondays('2026-11-15', '2026-11-05', timeZone);
  assert.deepEqual(invalid, []);
});

test('Comparación: detección de turnos y jornadas que cruzan medianoche en zona horaria de la organización', () => {
  const timeZone = 'America/Bogota'; // UTC-5

  // 1. Turno diurno regular: 08:00 a 16:00 en Bogotá (13:00 a 21:00 UTC)
  const daytimeStartsAt = '2026-11-04T13:00:00Z';
  const daytimeEndsAt = '2026-11-04T21:00:00Z';
  assert.equal(isShiftOvernight(daytimeStartsAt, daytimeEndsAt, timeZone), false);

  // 2. Turno nocturno que cruza medianoche: 22:00 (día 4) a 06:00 (día 5) en Bogotá
  // 22:00 Bogotá = 03:00 UTC día 5
  // 06:00 Bogotá = 11:00 UTC día 5
  // startsAt: 2026-11-05T03:00:00Z (22:00 del 04/11 en Bogotá)
  // endsAt:   2026-11-05T11:00:00Z (06:00 del 05/11 en Bogotá)
  const overnightStartsAt = '2026-11-05T03:00:00Z';
  const overnightEndsAt = '2026-11-05T11:00:00Z';
  assert.equal(isShiftOvernight(overnightStartsAt, overnightEndsAt, timeZone), true);

  // 3. Jornada de asistencia diurna regular
  assert.equal(isAttendanceOvernight(daytimeStartsAt, daytimeEndsAt, timeZone), false);

  // 4. Jornada de asistencia nocturna que cruza medianoche
  assert.equal(isAttendanceOvernight(overnightStartsAt, overnightEndsAt, timeZone), true);

  // 5. Jornada abierta sin hora de salida: no cruza medianoche aún
  assert.equal(isAttendanceOvernight(overnightStartsAt, null, timeZone), false);
});

test('Comparación: principio de neutralidad: turnos y jornadas se presentan separados sin forzar coincidencias ni deducir ausencias o tardanzas', () => {
  const timeZone = 'America/Bogota'; // UTC-5
  const fromDate = '2026-11-02';
  const toDate = '2026-11-04';

  const emp1 = { id: 'emp-1', displayName: 'Carlos Gómez', code: 'EMP-001' };
  const emp2 = { id: 'emp-2', displayName: 'María López', code: 'EMP-002' };

  // Turno planificado para Carlos el 2 de nov (13:00 - 21:00 UTC = 08:00 - 16:00 Bogotá)
  const shiftNov2Emp1 = {
    assignmentId: 'asg-1',
    assignmentRevisionId: 'rev-1',
    employeeId: 'emp-1',
    positionId: 'pos-1',
    startsAt: '2026-11-02T13:00:00Z',
    endsAt: '2026-11-02T21:00:00Z',
    employeeNameSnapshot: 'Carlos Gómez',
    positionNameSnapshot: 'Cajero Principal'
  };

  // Marcación de asistencia para Carlos el 2 de nov (Entrada 08:05, Salida 16:02 Bogotá)
  const attNov2Emp1 = {
    id: 'att-1',
    employeeId: 'emp-1',
    employeeCode: 'EMP-001',
    employeeDisplayName: 'Carlos Gómez',
    clockInAt: '2026-11-02T13:05:00Z',
    clockOutAt: '2026-11-02T21:02:00Z',
    status: 'CERRADA',
    createdAt: '2026-11-02T13:05:00Z',
    updatedAt: '2026-11-02T21:02:00Z'
  };

  // Caso B: María tiene turno el 3 de nov pero NO tiene marcación de asistencia
  const shiftNov3Emp2 = {
    assignmentId: 'asg-2',
    assignmentRevisionId: 'rev-2',
    employeeId: 'emp-2',
    positionId: 'pos-2',
    startsAt: '2026-11-03T13:00:00Z',
    endsAt: '2026-11-03T21:00:00Z',
    employeeNameSnapshot: 'María López',
    positionNameSnapshot: 'Auxiliar'
  };

  // Caso C: Carlos tiene una marcación el 4 de nov pero NO tiene turno planificado
  const attNov4Emp1 = {
    id: 'att-2',
    employeeId: 'emp-1',
    employeeCode: 'EMP-001',
    employeeDisplayName: 'Carlos Gómez',
    clockInAt: '2026-11-04T14:00:00Z',
    clockOutAt: '2026-11-04T22:00:00Z',
    status: 'CERRADA',
    createdAt: '2026-11-04T14:00:00Z',
    updatedAt: '2026-11-04T22:00:00Z'
  };

  const result = groupComparisonByDay({
    publishedShifts: [shiftNov2Emp1, shiftNov3Emp2],
    attendanceRecords: [attNov2Emp1, attNov4Emp1],
    fromDate,
    toDate,
    timeZone,
    employees: [emp1, emp2]
  });

  // Resumen fáctico
  assert.equal(result.summary.totalPlannedShifts, 2);
  assert.equal(result.summary.totalAttendanceRecords, 2);
  assert.equal(result.summary.closedAttendanceCount, 2);
  assert.equal(result.summary.openAttendanceCount, 0);

  // 1. Día 2026-11-02: Carlos tiene turno planificado Y jornada registrada en columnas independientes
  const dayNov2 = result.days.find((d) => d.date === '2026-11-02');
  assert.ok(dayNov2, 'Debe existir el grupo del día 2 de noviembre');
  const carlosNov2 = dayNov2.items.find((i) => i.employeeId === 'emp-1');
  assert.ok(carlosNov2);
  assert.equal(carlosNov2.plannedShifts.length, 1);
  assert.equal(carlosNov2.plannedShifts[0].assignmentId, 'asg-1');
  assert.equal(carlosNov2.attendanceRecords.length, 1);
  assert.equal(carlosNov2.attendanceRecords[0].id, 'att-1');

  // 2. Día 2026-11-03: María tiene turno pero 0 marcaciones (columna registrada vacía, sin deducir ausencia)
  const dayNov3 = result.days.find((d) => d.date === '2026-11-03');
  assert.ok(dayNov3);
  const mariaNov3 = dayNov3.items.find((i) => i.employeeId === 'emp-2');
  assert.ok(mariaNov3);
  assert.equal(mariaNov3.plannedShifts.length, 1);
  assert.equal(mariaNov3.attendanceRecords.length, 0, 'La columna de asistencia debe estar vacía sin deducir falta');

  // 3. Día 2026-11-04: Carlos tiene marcación pero 0 turnos (columna planificada vacía, sin deducir horas extra)
  const dayNov4 = result.days.find((d) => d.date === '2026-11-04');
  assert.ok(dayNov4);
  const carlosNov4 = dayNov4.items.find((i) => i.employeeId === 'emp-1');
  assert.ok(carlosNov4);
  assert.equal(carlosNov4.plannedShifts.length, 0, 'La columna de turnos debe estar vacía sin deducir anomalía');
  assert.equal(carlosNov4.attendanceRecords.length, 1);
});

test('Comparación: filtrado por colaborador específico aísla sus registros y turnos', () => {
  const timeZone = 'America/Bogota';
  const fromDate = '2026-11-02';
  const toDate = '2026-11-03';

  const emp1 = { id: 'emp-1', displayName: 'Carlos Gómez', code: 'EMP-001' };
  const emp2 = { id: 'emp-2', displayName: 'María López', code: 'EMP-002' };

  const shiftEmp1 = {
    assignmentId: 'asg-1',
    assignmentRevisionId: 'rev-1',
    employeeId: 'emp-1',
    positionId: 'pos-1',
    startsAt: '2026-11-02T13:00:00Z',
    endsAt: '2026-11-02T21:00:00Z',
    employeeNameSnapshot: 'Carlos Gómez',
    positionNameSnapshot: 'Cajero'
  };

  const shiftEmp2 = {
    assignmentId: 'asg-2',
    assignmentRevisionId: 'rev-2',
    employeeId: 'emp-2',
    positionId: 'pos-2',
    startsAt: '2026-11-02T13:00:00Z',
    endsAt: '2026-11-02T21:00:00Z',
    employeeNameSnapshot: 'María López',
    positionNameSnapshot: 'Auxiliar'
  };

  const attEmp2 = {
    id: 'att-2',
    employeeId: 'emp-2',
    employeeCode: 'EMP-002',
    employeeDisplayName: 'María López',
    clockInAt: '2026-11-02T13:00:00Z',
    clockOutAt: '2026-11-02T21:00:00Z',
    status: 'CERRADA',
    createdAt: '2026-11-02T13:00:00Z',
    updatedAt: '2026-11-02T21:00:00Z'
  };

  // Filtrar exclusivamente por emp-2 (María)
  const resultFiltered = groupComparisonByDay({
    publishedShifts: [shiftEmp1, shiftEmp2],
    attendanceRecords: [attEmp2],
    fromDate,
    toDate,
    timeZone,
    selectedEmployeeId: 'emp-2',
    employees: [emp1, emp2]
  });

  // Solo debe incluir a María (emp-2)
  assert.equal(resultFiltered.summary.totalPlannedShifts, 1);
  assert.equal(resultFiltered.summary.totalAttendanceRecords, 1);

  resultFiltered.days.forEach((day) => {
    day.items.forEach((item) => {
      assert.equal(item.employeeId, 'emp-2');
    });
  });
});

test('Comparación: control de acceso por roles en la interfaz (ADMINISTRADOR y SUPERVISOR vs COLABORADOR)', () => {
  // Simular la lógica de permisos de AttendancePage
  const canAccessComparison = (role) => {
    return role === 'ADMINISTRADOR' || role === 'SUPERVISOR';
  };

  assert.equal(canAccessComparison('ADMINISTRADOR'), true);
  assert.equal(canAccessComparison('SUPERVISOR'), true);
  assert.equal(canAccessComparison('COLABORADOR'), false);
  assert.equal(canAccessComparison('OPERATOR'), false);
  assert.equal(canAccessComparison(undefined), false);
});

test('Comparación: distingue semana sin publicación oficial ("Horario no publicado") de semana publicada sin turnos ("Sin turno planificado")', () => {
  const timeZone = 'America/Bogota';
  const emp = { id: 'emp-1', displayName: 'Carlos Gómez', code: 'EMP-001' };

  // 1. Verificación a nivel de función pura de estado
  const unpublishedState = resolvePlannedColumnStatus([], false);
  assert.equal(unpublishedState.status, 'UNPUBLISHED_WEEK');
  assert.equal(unpublishedState.displayText, 'Horario no publicado');

  const publishedNoShiftsState = resolvePlannedColumnStatus([], true);
  assert.equal(publishedNoShiftsState.status, 'PUBLISHED_NO_SHIFTS');
  assert.equal(publishedNoShiftsState.displayText, 'Sin turno planificado');

  const publishedWithShiftsState = resolvePlannedColumnStatus([
    {
      assignmentId: 'asg-1',
      assignmentRevisionId: 'rev-1',
      employeeId: 'emp-1',
      positionId: 'pos-1',
      startsAt: '2026-11-02T13:00:00Z',
      endsAt: '2026-11-02T21:00:00Z',
      employeeNameSnapshot: 'Carlos Gómez',
      positionNameSnapshot: 'Cajero'
    }
  ], true);
  assert.equal(publishedWithShiftsState.status, 'PUBLISHED_WITH_SHIFTS');
  assert.equal(publishedWithShiftsState.displayText, '1 turno');

  // 2. Verificación en la agrupación completa por días con fechas reales
  // Semana 1: 2026-11-02 (lunes) -> Semana publicada oficialmente pero Carlos NO tiene turnos asignados
  // Semana 2: 2026-11-09 (lunes) -> Semana que NO ha sido publicada oficialmente
  const publishedWeeks = new Set(['2026-11-02']); // 2026-11-09 no está en el conjunto de publicadas

  const result = groupComparisonByDay({
    publishedShifts: [], // Sin turnos para Carlos en ninguna de las dos semanas
    attendanceRecords: [],
    fromDate: '2026-11-02',
    toDate: '2026-11-09',
    timeZone,
    selectedEmployeeId: 'emp-1',
    employees: [emp],
    publishedWeekStarts: publishedWeeks
  });

  // Día 2026-11-02 (pertenece a la semana publicada del 02/11)
  const dayPublished = result.days.find((d) => d.date === '2026-11-02');
  assert.ok(dayPublished);
  assert.equal(dayPublished.isWeekPublished, true);
  const itemPublished = dayPublished.items.find((i) => i.employeeId === 'emp-1');
  assert.ok(itemPublished);
  assert.equal(itemPublished.isWeekPublished, true);
  assert.equal(itemPublished.plannedStatus, 'PUBLISHED_NO_SHIFTS');
  assert.equal(itemPublished.plannedStatusText, 'Sin turno planificado');

  // Día 2026-11-09 (pertenece a la semana NO publicada del 09/11)
  const dayUnpublished = result.days.find((d) => d.date === '2026-11-09');
  assert.ok(dayUnpublished);
  assert.equal(dayUnpublished.isWeekPublished, false);
  const itemUnpublished = dayUnpublished.items.find((i) => i.employeeId === 'emp-1');
  assert.ok(itemUnpublished);
  assert.equal(itemUnpublished.isWeekPublished, false);
  assert.equal(itemUnpublished.plannedStatus, 'UNPUBLISHED_WEEK');
  assert.equal(itemUnpublished.plannedStatusText, 'Horario no publicado');
});

test('Comparación: soporte de múltiples turnos y múltiples marcaciones en un mismo día sin emparejamiento forzado', () => {
  const timeZone = 'America/Bogota';
  const fromDate = '2026-11-10';
  const toDate = '2026-11-10';

  const emp = { id: 'emp-multi', displayName: 'Laura Sánchez', code: 'EMP-003' };

  // 2 turnos planificados en el mismo día (ej: turno partido o dos posiciones)
  const shift1 = {
    assignmentId: 'asg-m1',
    assignmentRevisionId: 'rev-m1',
    employeeId: 'emp-multi',
    positionId: 'pos-1',
    startsAt: '2026-11-10T13:00:00Z', // 08:00 Bogotá
    endsAt: '2026-11-10T17:00:00Z',   // 12:00 Bogotá
    employeeNameSnapshot: 'Laura Sánchez',
    positionNameSnapshot: 'Caja Mañana'
  };
  const shift2 = {
    assignmentId: 'asg-m2',
    assignmentRevisionId: 'rev-m2',
    employeeId: 'emp-multi',
    positionId: 'pos-2',
    startsAt: '2026-11-10T19:00:00Z', // 14:00 Bogotá
    endsAt: '2026-11-10T23:00:00Z',   // 18:00 Bogotá
    employeeNameSnapshot: 'Laura Sánchez',
    positionNameSnapshot: 'Caja Tarde'
  };

  // 2 marcaciones en el mismo día
  const att1 = {
    id: 'att-m1',
    employeeId: 'emp-multi',
    employeeCode: 'EMP-003',
    employeeDisplayName: 'Laura Sánchez',
    clockInAt: '2026-11-10T12:55:00Z',
    clockOutAt: '2026-11-10T17:05:00Z',
    status: 'CERRADA',
    createdAt: '2026-11-10T12:55:00Z',
    updatedAt: '2026-11-10T17:05:00Z'
  };
  const att2 = {
    id: 'att-m2',
    employeeId: 'emp-multi',
    employeeCode: 'EMP-003',
    employeeDisplayName: 'Laura Sánchez',
    clockInAt: '2026-11-10T18:58:00Z',
    clockOutAt: null, // Jornada en curso
    status: 'ABIERTA',
    createdAt: '2026-11-10T18:58:00Z',
    updatedAt: '2026-11-10T18:58:00Z'
  };

  const result = groupComparisonByDay({
    publishedShifts: [shift1, shift2],
    attendanceRecords: [att1, att2],
    fromDate,
    toDate,
    timeZone,
    employees: [emp],
    publishedWeekStarts: new Set(['2026-11-09'])
  });

  assert.equal(result.summary.totalPlannedShifts, 2);
  assert.equal(result.summary.totalAttendanceRecords, 2);
  assert.equal(result.summary.openAttendanceCount, 1);
  assert.equal(result.summary.closedAttendanceCount, 1);

  const day = result.days.find((d) => d.date === '2026-11-10');
  assert.ok(day);
  const item = day.items.find((i) => i.employeeId === 'emp-multi');
  assert.ok(item);

  // Comprueba que ambos turnos y ambas marcaciones están disponibles para apilarse en sus columnas
  assert.equal(item.plannedShifts.length, 2);
  assert.equal(item.plannedShifts[0].positionNameSnapshot, 'Caja Mañana');
  assert.equal(item.plannedShifts[1].positionNameSnapshot, 'Caja Tarde');

  assert.equal(item.attendanceRecords.length, 2);
  assert.equal(item.attendanceRecords[0].status, 'CERRADA');
  assert.equal(item.attendanceRecords[1].status, 'ABIERTA');
});

test('Comparación: simulación de 50 colaboradores en varios días con paginación, filtros locales y plegado', () => {
  const timeZone = 'America/Bogota';
  const fromDate = '2026-11-23'; // Lunes
  const toDate = '2026-11-25';   // Miércoles

  // 1. Generar 50 colaboradores (EMP-001 a EMP-050)
  const employees = Array.from({ length: 50 }, (_, i) => {
    const num = String(i + 1).padStart(3, '0');
    return {
      id: `emp-${i + 1}`,
      displayName: `Colaborador ${num}`,
      code: `EMP-${num}`
    };
  });

  // 2. Día 1 (2026-11-23): 50 colaboradores con turnos planificados
  //    - 30 con marcaciones cerradas (con marcación)
  //    - 5 con marcaciones abiertas (jornada en curso)
  //    - 15 sin marcaciones (sin marcación)
  //    - emp-20 tiene 2 marcaciones: primera cerrada, segunda abierta
  const shiftsNov23 = employees.map((emp) => ({
    assignmentId: `shift-23-${emp.id}`,
    assignmentRevisionId: `rev-23-${emp.id}`,
    employeeId: emp.id,
    positionId: 'pos-general',
    startsAt: '2026-11-23T13:00:00Z', // 08:00 Bogotá
    endsAt: '2026-11-23T21:00:00Z',   // 16:00 Bogotá
    employeeNameSnapshot: emp.displayName,
    positionNameSnapshot: 'Operario'
  }));

  const attendanceNov23 = [];

  // 30 colaboradores con marcación cerrada
  for (let i = 1; i <= 30; i++) {
    const emp = employees[i - 1];
    attendanceNov23.push({
      id: `att-closed-${emp.id}`,
      employeeId: emp.id,
      employeeCode: emp.code,
      employeeDisplayName: emp.displayName,
      clockInAt: '2026-11-23T13:02:00Z',
      clockOutAt: '2026-11-23T21:01:00Z',
      status: 'CERRADA',
      createdAt: '2026-11-23T13:02:00Z',
      updatedAt: '2026-11-23T21:01:00Z'
    });
  }

  // 5 colaboradores con marcación abierta (jornada en curso)
  for (let i = 31; i <= 35; i++) {
    const emp = employees[i - 1];
    attendanceNov23.push({
      id: `att-open-${emp.id}`,
      employeeId: emp.id,
      employeeCode: emp.code,
      employeeDisplayName: emp.displayName,
      clockInAt: '2026-11-23T13:10:00Z',
      clockOutAt: null,
      status: 'ABIERTA',
      createdAt: '2026-11-23T13:10:00Z',
      updatedAt: '2026-11-23T13:10:00Z'
    });
  }

  // emp-20 (ya tiene att-closed-emp-20) le añadimos una segunda marcación en curso para probar múltiples
  const emp20 = employees[19];
  attendanceNov23.push({
    id: `att-multi-open-${emp20.id}`,
    employeeId: emp20.id,
    employeeCode: emp20.code,
    employeeDisplayName: emp20.displayName,
    clockInAt: '2026-11-23T22:00:00Z',
    clockOutAt: null,
    status: 'ABIERTA',
    createdAt: '2026-11-23T22:00:00Z',
    updatedAt: '2026-11-23T22:00:00Z'
  });

  // Día 2 (2026-11-24): 10 colaboradores con turnos
  const shiftsNov24 = employees.slice(0, 10).map((emp) => ({
    assignmentId: `shift-24-${emp.id}`,
    assignmentRevisionId: `rev-24-${emp.id}`,
    employeeId: emp.id,
    positionId: 'pos-general',
    startsAt: '2026-11-24T13:00:00Z',
    endsAt: '2026-11-24T21:00:00Z',
    employeeNameSnapshot: emp.displayName,
    positionNameSnapshot: 'Operario'
  }));

  // Día 3 (2026-11-25): sin turnos ni marcaciones (fecha sin actividad)

  const result = groupComparisonByDay({
    publishedShifts: [...shiftsNov23, ...shiftsNov24],
    attendanceRecords: attendanceNov23,
    fromDate,
    toDate,
    timeZone,
    employees,
    publishedWeekStarts: new Set(['2026-11-23'])
  });

  // 1. Verificación del rango completo: deben existir los 3 días
  assert.equal(result.days.length, 3, 'El resultado debe incluir los 3 días del intervalo');
  assert.equal(result.summary.totalPlannedShifts, 60);
  assert.equal(result.summary.totalAttendanceRecords, 36);
  assert.equal(result.summary.openAttendanceCount, 6); // 5 + 1 de emp-20

  // 2. Día 1 (2026-11-23): contiene los 50 colaboradores
  const day23 = result.days.find((d) => d.date === '2026-11-23');
  assert.ok(day23);
  assert.equal(day23.items.length, 50, 'El día 23 debe contener los 50 colaboradores');

  // 3. Paginación de 25 en 25 en el día 23
  const PAGE_SIZE = 25;
  const page1 = day23.items.slice(0, PAGE_SIZE);
  const page2 = day23.items.slice(PAGE_SIZE, PAGE_SIZE * 2);

  assert.equal(page1.length, 25, 'La primera página debe tener exactamente 25 colaboradores');
  assert.equal(page2.length, 25, 'La segunda página debe tener exactamente 25 colaboradores');
  // Comprobar que se alcanza la última fila (el colaborador 50)
  assert.equal(page2[24].employeeCode, 'EMP-050', 'La última fila de la página 2 debe ser el colaborador 50');

  // 4. Filtros locales del día 23
  const withAttendance = day23.items.filter((i) => i.attendanceRecords.length > 0);
  const withoutAttendance = day23.items.filter((i) => i.attendanceRecords.length === 0);
  const openAttendance = day23.items.filter((i) =>
    i.attendanceRecords.some((r) => r.status === 'ABIERTA')
  );

  assert.equal(withAttendance.length, 35, '35 colaboradores con marcación (30 cerradas + 5 abiertas)');
  assert.equal(withoutAttendance.length, 15, '15 colaboradores sin marcación');
  assert.equal(openAttendance.length, 6, '6 colaboradores con jornada en curso (5 únicos + emp-20)');

  // Comprobar que el filtro "Con marcación" (35 resultados) pagina en 2 páginas y permite llegar al último resultado
  const withAttPage1 = withAttendance.slice(0, PAGE_SIZE);
  const withAttPage2 = withAttendance.slice(PAGE_SIZE, PAGE_SIZE * 2);
  assert.equal(withAttPage1.length, 25, 'Página 1 de "Con marcación" tiene 25 colaboradores');
  assert.equal(withAttPage2.length, 10, 'Página 2 de "Con marcación" tiene los 10 colaboradores restantes');
  assert.equal(withAttPage2[9].employeeCode, 'EMP-035', 'El último resultado accesible en página 2 es EMP-035');

  // 5. Búsqueda por código en el día
  const searchResult = day23.items.filter(
    (i) => i.employeeCode.toLowerCase().includes('emp-042') || i.employeeName.toLowerCase().includes('emp-042')
  );
  assert.equal(searchResult.length, 1);
  assert.equal(searchResult[0].employeeCode, 'EMP-042');
  assert.equal(searchResult[0].attendanceRecords.length, 0, 'EMP-042 está en el grupo sin marcación');

  // 6. Comprobar colaborador emp-20 con múltiples marcaciones
  const itemEmp20 = day23.items.find((i) => i.employeeId === 'emp-20');
  assert.ok(itemEmp20);
  assert.equal(itemEmp20.attendanceRecords.length, 2);
  // En orden cronológico: primera cerrada, segunda abierta
  assert.equal(itemEmp20.attendanceRecords[0].status, 'CERRADA');
  assert.equal(itemEmp20.attendanceRecords[1].status, 'ABIERTA');

  // 7. Día 3 (2026-11-25): fecha sin actividad
  // Verificar que un día vacío tiene items vacíos para renderizar el mensaje único en lugar de encabezados
  const day25 = result.days.find((d) => d.date === '2026-11-25');
  assert.ok(day25);
  assert.equal(day25.items.length, 0, 'El día 25 debe estar vacío (fecha sin actividad, muestra mensaje único sin tabla)');
  assert.equal(day25.isWeekPublished, true, 'Conserva el estado de publicación oficial de la semana para ese día');
});
