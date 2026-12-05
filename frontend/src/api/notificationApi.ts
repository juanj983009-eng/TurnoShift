/**
 * TurnoShift — API de Notificaciones Internas
 */

import { apiClient } from './client';
import type {
  NotificationItem,
  NotificationListResponse,
  MarkAllNotificationsResponse,
} from '../types/notification';

export async function getMyNotifications(unreadOnly = false, page = 0): Promise<NotificationListResponse> {
  const query = `?unreadOnly=${unreadOnly}&page=${page}`;
  return apiClient<NotificationListResponse>(`/my/notifications${query}`);
}

export async function markNotificationAsRead(notificationId: string): Promise<NotificationItem> {
  return apiClient<NotificationItem>(`/my/notifications/${notificationId}/read`, {
    method: 'POST',
  });
}

export async function markAllNotificationsAsRead(): Promise<MarkAllNotificationsResponse> {
  return apiClient<MarkAllNotificationsResponse>('/my/notifications/read-all', {
    method: 'POST',
  });
}
