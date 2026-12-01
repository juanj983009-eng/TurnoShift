package com.turnoshift.notification.infrastructure.web.dto;

import java.util.List;

public record NotificationListResponse(
        List<NotificationItemResponse> items,
        int unreadCount
) {}
