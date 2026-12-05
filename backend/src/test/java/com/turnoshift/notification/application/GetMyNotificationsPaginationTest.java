package com.turnoshift.notification.application;

import com.turnoshift.notification.domain.InternalNotification;
import com.turnoshift.notification.domain.ports.InternalNotificationRepository;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GetMyNotificationsPaginationTest {
    @Test void limitsItemsAndPreservesGlobalUnreadCount() {
        var repo = mock(InternalNotificationRepository.class);
        var org = UUID.randomUUID();
        var user = UUID.randomUUID();
        var first = mock(InternalNotification.class);
        var second = mock(InternalNotification.class);
        var extra = mock(InternalNotification.class);
        when(repo.findPageByRecipient(org, user, null, true, 2, 3)).thenReturn(List.of(first, second, extra));
        when(repo.countUnread(org, user, null)).thenReturn(7);
        var result = new GetMyNotificationsUseCase(repo).executePage(org, user, null, true, 1, 2);
        assertEquals(List.of(first, second), result.items());
        assertEquals(7, result.unreadCount());
        assertTrue(result.hasMore());
        verify(repo).findPageByRecipient(org, user, null, true, 2, 3);
    }
    @Test void rejectsInvalidPagingBeforeQuerying() {
        var repo = mock(InternalNotificationRepository.class);
        var service = new GetMyNotificationsUseCase(repo);
        var org = UUID.randomUUID();
        var user = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> service.executePage(org, user, null, false, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.executePage(org, user, null, false, 0, 101));
        verifyNoInteractions(repo);
    }
}
