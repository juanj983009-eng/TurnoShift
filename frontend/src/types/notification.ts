/**
 * TurnoShift — Tipos de dominio para Notificaciones Internas
 */

export type NotificationType =
  | 'HORARIO_PUBLICADO'
  | 'HORARIO_MODIFICADO'
  | 'TURNO_ABIERTO_ADJUDICADO'
  | 'INTERCAMBIO_APROBADO'
  | 'INTERCAMBIO_SOLICITADO'
  | 'INTERCAMBIO_ACEPTADO_COMPANERO'
  | 'SOLICITUD_AUSENCIA_CREADA'
  | 'POSTULACION_TURNO_ABIERTO_CREADA'
  | 'SOLICITUD_CORRECCION_ASISTENCIA_CREADA'
  | 'SOLICITUD_CORRECCION_ASISTENCIA_REVISADA'
  | 'SOLICITUD_CORRECCION_ASISTENCIA_RECHAZADA'
  | 'SOLICITUD_CORRECCION_ASISTENCIA_APLICADA';

export interface NotificationItem {
  id: string;
  recipientEmployeeId?: string | null;
  recipientUserId?: string | null;
  title: string;
  message: string;
  type: NotificationType;
  scheduleId?: string | null;
  weekStart?: string | null;
  publicationId?: string | null;
  publicationNumber?: number | null;
  referenceId?: string | null;
  offerId?: string | null;
  openShiftId?: string | null;
  employeeName?: string | null;
  absenceSummary?: string | null;
  positionName?: string | null;
  shiftDate?: string | null;
  shiftStartsAt?: string | null;
  isRead: boolean;
  readAt: string | null;
  createdAt: string;
}

export interface NotificationListResponse {
  items: NotificationItem[];
  unreadCount: number;
  hasMore: boolean;
}

export interface MarkAllNotificationsResponse {
  markedCount: number;
}
