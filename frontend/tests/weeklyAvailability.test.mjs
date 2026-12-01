import { test, describe } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));

// Importar la lógica real directamente de la aplicación sin duplicarla
import {
  evaluateAvailabilityNotice,
  validateDaySlots,
  getIsoDayOfWeek
} from '../src/utils/availabilityUtils.ts';

describe('Disponibilidad Habitual Semanal — Pruebas Focalizadas', () => {

  test('Presentación en UI: se usa "Sin franjas registradas" y la ausencia de datos no es restricción', () => {
    const modalSource = readFileSync(resolve(__dirname, '../src/pages/mySchedule/WeeklyAvailabilityModal.tsx'), 'utf-8');
    const myScheduleSource = readFileSync(resolve(__dirname, '../src/pages/mySchedule/MySchedulePage.tsx'), 'utf-8');

    // Comprobar que ya no aparece "No disponible / Día no laborable"
    assert.doesNotMatch(modalSource, /No disponible \/ Día no laborable/);
    assert.match(modalSource, /Sin franjas registradas/);

    // Comprobar que en la cuadrícula de Mi Horario se usa "Sin franjas registradas"
    assert.match(myScheduleSource, /Sin franjas registradas/);
  });

  test('Validación real de franjas por día: valida formato y detecta solapamientos sin duplicar lógica', () => {
    // Franjas válidas independientes (jornada partida)
    const valid = validateDaySlots('Lunes', [
      { startTime: '08:00', endTime: '12:00' },
      { startTime: '14:00', endTime: '18:00' }
    ]);
    assert.equal(valid, null);

    // Franjas solapadas en el mismo día
    const overlap = validateDaySlots('Lunes', [
      { startTime: '08:00', endTime: '14:00' },
      { startTime: '12:00', endTime: '17:00' }
    ]);
    assert.ok(overlap);
    assert.match(overlap, /se solapan/);
    assert.match(overlap, /08:00-14:00 y 12:00-17:00/);

    // Franja con horas invertidas
    const inverted = validateDaySlots('Martes', [
      { startTime: '18:00', endTime: '09:00' }
    ]);
    assert.ok(inverted);
    assert.match(inverted, /debe ser anterior a la hora de fin/);
  });

  test('Comparación de múltiples franjas (MATCH): turno completamente contenido en una franja', () => {
    const splitSlots = [
      { dayOfWeek: 1, startTime: '08:00', endTime: '12:00' },
      { dayOfWeek: 1, startTime: '14:00', endTime: '18:00' }
    ];

    // Turno mañana 09:00-11:30 en Lunes (2026-12-21)
    const noticeMorning = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21',
      startTime: '09:00',
      endTime: '11:30',
      employeeSlots: splitSlots
    });
    assert.ok(noticeMorning);
    assert.equal(noticeMorning.status, 'MATCH');
    assert.match(noticeMorning.message, /08:00 a 12:00/);

    // Turno tarde 14:00-17:00 en Lunes
    const noticeAfternoon = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21',
      startTime: '14:00',
      endTime: '17:00',
      employeeSlots: splitSlots
    });
    assert.ok(noticeAfternoon);
    assert.equal(noticeAfternoon.status, 'MATCH');
    assert.match(noticeAfternoon.message, /14:00 a 18:00/);
  });

  test('Comparación de múltiples franjas (OUTSIDE): turno que abarca descanso intermedio orienta sin bloquear', () => {
    const splitSlots = [
      { dayOfWeek: 1, startTime: '08:00', endTime: '12:00' },
      { dayOfWeek: 1, startTime: '14:00', endTime: '18:00' }
    ];

    // Turno continuo de 09:00 a 16:00 que cruza la pausa intermedia no cubierta
    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21',
      startTime: '09:00',
      endTime: '16:00',
      employeeSlots: splitSlots
    });
    assert.ok(notice);
    assert.equal(notice.status, 'OUTSIDE');
    assert.match(notice.message, /Fuera de las franjas habituales declaradas/);
    assert.match(notice.message, /08:00 a 12:00, 14:00 a 18:00/);
    assert.match(notice.message, /criterio operativo/);
  });

  test('Día sin franjas (UNREGISTERED): no se trata la ausencia de datos como restricción', () => {
    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-27', // Domingo
      startTime: '08:00',
      endTime: '16:00',
      employeeSlots: [{ dayOfWeek: 1, startTime: '08:00', endTime: '16:00' }]
    });
    assert.ok(notice);
    assert.equal(notice.status, 'UNREGISTERED');
    assert.match(notice.message, /no tiene disponibilidad habitual registrada/);
    assert.match(notice.message, /Se permite asignar bajo criterio operativo/);
  });

  test('Turno nocturno — Cobertura completa: franjas de ambos días cubren el intervalo', () => {
    const slots = [
      { dayOfWeek: 1, startTime: '20:00', endTime: '24:00' },
      { dayOfWeek: 2, startTime: '00:00', endTime: '08:00' }
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '22:00',
      endTime: '06:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    assert.equal(notice.status, 'MATCH');
    assert.match(notice.message, /Dentro de la disponibilidad habitual/);
    assert.match(notice.message, /Lunes/);
    assert.match(notice.message, /Martes/);
  });

  test('Turno nocturno — Hueco entre franjas / Fuera de franja: orienta sin bloquear', () => {
    // Lunes solo cubre hasta 23:00 (hueco de 23:00 a 24:00)
    const slots = [
      { dayOfWeek: 1, startTime: '20:00', endTime: '23:00' },
      { dayOfWeek: 2, startTime: '00:00', endTime: '08:00' }
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '22:00',
      endTime: '06:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    assert.equal(notice.status, 'OUTSIDE');
    assert.match(notice.message, /Fuera de la disponibilidad habitual/);
    assert.match(notice.message, /Lunes/);
    assert.match(notice.message, /criterio operativo/);
  });

  test('Turno nocturno — Datos ausentes: informa falta de franjas registradas sin tratarlo como restricción', () => {
    // Lunes sin franjas registradas, Martes con franjas
    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '22:00',
      endTime: '06:00',
      employeeSlots: [{ dayOfWeek: 2, startTime: '00:00', endTime: '08:00' }]
    });

    assert.ok(notice);
    assert.equal(notice.status, 'UNREGISTERED');
    assert.match(notice.message, /no tiene disponibilidad habitual registrada/);
    assert.match(notice.message, /Lunes/);
    assert.match(notice.message, /criterio operativo/);
  });

  test('Turno nocturno — Domingo a Lunes: evalúa correctamente el cambio de semana ISO', () => {
    // Domingo (dayOfWeek 7) y Lunes (dayOfWeek 1)
    const slots = [
      { dayOfWeek: 7, startTime: '21:00', endTime: '24:00' },
      { dayOfWeek: 1, startTime: '00:00', endTime: '07:00' }
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-27', // Domingo
      startTime: '22:00',
      endTime: '06:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    assert.equal(notice.status, 'MATCH');
    assert.match(notice.message, /Dentro de la disponibilidad habitual/);
    assert.match(notice.message, /Domingo/);
    assert.match(notice.message, /Lunes/);
  });

  test('Exactitud de intervalos (23:59): no redondea a 24:00 y evita indicar MATCH si falta un minuto', () => {
    // Franja de Lunes termina a las 23:59 (deja 1 min sin cubrir hasta medianoche)
    const slots = [
      { dayOfWeek: 1, startTime: '20:00', endTime: '23:59' },
      { dayOfWeek: 2, startTime: '00:00', endTime: '08:00' }
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '22:00',
      endTime: '06:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    // No debe ser MATCH porque 23:59 a 24:00 queda sin cubrir
    assert.equal(notice.status, 'OUTSIDE');
    assert.match(notice.message, /Fuera de la disponibilidad habitual/);
    assert.match(notice.message, /Lunes/);
  });

  test('Medianoche exacta (00:00): no exige franja del día siguiente si el turno termina a las 00:00', () => {
    // Lunes cubre 16:00 a 24:00. Martes (día 2) no tiene ninguna franja registrada.
    const slots = [
      { dayOfWeek: 1, startTime: '16:00', endTime: '24:00' }
      // Martes vacío intencionalmente
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '16:00',
      endTime: '00:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    // Debe ser MATCH porque el turno termina a medianoche del Lunes y no requiere Martes
    assert.equal(notice.status, 'MATCH');
    assert.match(notice.message, /Dentro de la disponibilidad habitual de Lunes/);
    assert.doesNotMatch(notice.message, /Martes/);
  });

  test('Medianoche exacta (00:00) con franja que termina a las 23:59: indica OUTSIDE por el minuto pendiente', () => {
    // Lunes cubre 16:00 a 23:59
    const slots = [
      { dayOfWeek: 1, startTime: '16:00', endTime: '23:59' }
    ];

    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21', // Lunes
      startTime: '16:00',
      endTime: '00:00',
      employeeSlots: slots
    });

    assert.ok(notice);
    assert.equal(notice.status, 'OUTSIDE');
    assert.match(notice.message, /Fuera de la disponibilidad habitual/);
    assert.match(notice.message, /16:00 a 23:59/);
  });

  test('Fallo de consulta (ERROR): no afirma que el colaborador no registró franjas', () => {
    const notice = evaluateAvailabilityNotice({
      employeeId: 'emp-1',
      date: '2026-12-21',
      startTime: '08:00',
      endTime: '16:00',
      employeeSlots: [],
      hasError: true
    });
    assert.ok(notice);
    assert.equal(notice.status, 'ERROR');
    assert.match(notice.message, /No se pudo consultar la disponibilidad habitual/);
    assert.doesNotMatch(notice.message, /no tiene disponibilidad habitual registrada/);
  });
});
