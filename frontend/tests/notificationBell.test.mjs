import test from 'node:test';
import assert from 'node:assert/strict';
import {
  filterNotifications,
  getNotificationRoute,
  getNotificationShortTitle,
  getNotificationSummary,
  markAllNotificationsReadState,
  markOneNotificationReadState,
} from '../src/components/notifications/notificationUtils.ts';

const baseNotif = {
  id: 'n-1',
  title: 'Nueva postulación a turno abierto',
  message: 'Un colaborador se ha postulado a una oferta de turno abierto disponible para revisión.',
  type: 'POSTULACION_TURNO_ABIERTO_CREADA',
  isRead: false,
  readAt: null,
  createdAt: '2026-11-28T20:00:00Z',
};

test('getNotificationRoute abre la oferta concreta cuando incluye identificador', () => {
  assert.equal(
    getNotificationRoute({ ...baseNotif, referenceId: 'offer-123' }),
    '/app/turnos-abiertos?offerId=offer-123'
  );
  assert.equal(
    getNotificationRoute({ ...baseNotif, referenceId: null, offerId: null }),
    '/app/turnos-abiertos'
  );
  assert.equal(
    getNotificationRoute({ ...baseNotif, type: 'HORARIO_PUBLICADO', weekStart: '2026-11-30' }),
    '/app/mi-horario?weekStart=2026-11-30'
  );
});

test('getNotificationSummary muestra colaborador, puesto y fecha cuando están disponibles y omite texto repetitivo', () => {
  assert.equal(getNotificationShortTitle(baseNotif), 'Nueva postulación');
  assert.equal(
    getNotificationSummary({
      ...baseNotif,
      employeeName: 'Carlos Mendoza',
      positionName: 'Cajero principal',
      shiftDate: '2026-11-30T14:00:00Z',
    }),
    'Carlos Mendoza · Cajero principal · 30 nov'
  );
  assert.equal(getNotificationSummary(baseNotif), null);
  assert.equal(
    getNotificationSummary({
      ...baseNotif,
      type: 'HORARIO_PUBLICADO',
      title: 'Horario publicado',
      message: 'Horario publicado',
    }),
    null
  );
  assert.equal(
    getNotificationSummary({
      ...baseNotif,
      type: 'HORARIO_PUBLICADO',
      title: 'Horario publicado',
      message: 'Semana del 30 nov al 6 dic en Sede Principal.',
    }),
    'Semana del 30 nov al 6 dic en Sede Principal.'
  );
});

test('sincroniza contadores al marcar una o todas como leídas y filtra sin leer', () => {
  const items = [
    baseNotif,
    { ...baseNotif, id: 'n-2', type: 'HORARIO_PUBLICADO', isRead: false },
    { ...baseNotif, id: 'n-3', type: 'INTERCAMBIO_APROBADO', isRead: true },
  ];

  assert.equal(filterNotifications(items, 'all').length, 3);
  assert.equal(filterNotifications(items, 'unread').length, 2);

  const afterOne = markOneNotificationReadState(items, 2, 'n-1');
  assert.equal(afterOne.unreadCount, 1);
  assert.equal(filterNotifications(afterOne.items, 'unread').length, 1);

  const afterAll = markAllNotificationsReadState(afterOne.items);
  assert.equal(afterAll.unreadCount, 0);
  assert.equal(filterNotifications(afterAll.items, 'unread').length, 0);
});

test('las ausencias abren la solicitud concreta y muestran un resumen distinguible', () => {
  const item = { ...baseNotif, type: 'SOLICITUD_AUSENCIA_CREADA', referenceId: 'req 123', absenceSummary: 'Carlos Mendoza · 4 dic 2026' };
  assert.equal(getNotificationRoute(item), '/app/ausencias?requestId=req%20123');
  assert.equal(getNotificationRoute({ ...item, referenceId: null }), '/app/ausencias');
  assert.equal(getNotificationSummary(item), 'Carlos Mendoza · 4 dic 2026');
});
