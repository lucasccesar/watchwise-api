package com.watchwise.watchwise_api.userlist.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.content.service.impl.ContentCardAssembler;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderMoveDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListOrderSide;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.repository.UserListItemRepository;
import com.watchwise.watchwise_api.userlist.repository.UserListOrderQueryRepository;
import com.watchwise.watchwise_api.userlist.repository.UserListOrderQueryRepository.ItemOrderState;
import com.watchwise.watchwise_api.userlist.repository.UserListRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserListOrderServiceImplTest {
    private final UUID ownerId = UUID.randomUUID();
    private final UUID listId = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID third = UUID.randomUUID();
    private final UUID fourth = UUID.randomUUID();
    private final UUID child = UUID.randomUUID();
    private final UserListOrderQueryRepository queries = mock(UserListOrderQueryRepository.class);
    private final UserListRepository lists = mock(UserListRepository.class);
    private final UserListItemRepository items = mock(UserListItemRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-22T12:00:30Z"), ZoneOffset.UTC);
    private final UserListOrderServiceImpl service = new UserListOrderServiceImpl(queries, lists, items,
            mock(UserRepository.class), mock(AdvisoryLock.class), mock(ContentCardAssembler.class),
            mock(UserListOrderSnapshotReader.class), clock);

    @BeforeEach
    void setUp() {
        when(lists.findByIdForUpdate(listId)).thenReturn(Optional.of(UserList.builder().id(listId)
                .user(User.builder().id(ownerId).build()).build()));
        when(queries.findListItemsRevision(ownerId, listId)).thenReturn(5L, 7L);
    }

    @Test
    @DisplayName("[reorderListItems] Should Write One Batch With The Request Time - When Nested Lists Are Visible")
    void shouldWriteOneBatchWithTheRequestTimeWhenNestedListsAreVisible() {
        when(queries.findListItemOrderStates(listId)).thenReturn(List.of(
                new ItemOrderState(first, 1, child), new ItemOrderState(second, 2, null),
                new ItemOrderState(third, 3, null)));
        when(items.findVisibleChildListIdsByIdIn(Set.of(child), ownerId)).thenReturn(List.of(child));
        var patch = new UserListOrderPatchDTO("5", List.of(
                new UserListOrderMoveDTO(third, first, UserListOrderSide.BEFORE),
                new UserListOrderMoveDTO(first, second, UserListOrderSide.AFTER)));

        assertThat(service.reorderListItems(ownerId, listId, patch).revision()).isEqualTo("7");

        LocalDateTime moveTime = LocalDateTime.of(2026, 12, 22, 12, 0, 30);
        verify(items).findVisibleChildListIdsByIdIn(Set.of(child), ownerId);
        verify(queries).applyItemPositions(listId, 3, Map.of(third, 1, first, 3), Map.of(third, moveTime, first, moveTime));
        verify(queries, never()).parkItem(any(), any(), anyInt());
        verify(queries, never()).settleItemRange(any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("[reorderListItems] Should Leave Every Position Intact - When A Later Move Crosses A Hidden Nested List")
    void shouldLeaveEveryPositionIntactWhenALaterMoveCrossesAHiddenNestedList() {
        when(queries.findListItemOrderStates(listId)).thenReturn(List.of(
                new ItemOrderState(first, 1, null), new ItemOrderState(second, 2, null),
                new ItemOrderState(third, 3, child), new ItemOrderState(fourth, 4, null)));
        when(items.findVisibleChildListIdsByIdIn(Set.of(child), ownerId)).thenReturn(List.of());
        var patch = new UserListOrderPatchDTO("5", List.of(
                new UserListOrderMoveDTO(second, first, UserListOrderSide.BEFORE),
                new UserListOrderMoveDTO(fourth, first, UserListOrderSide.BEFORE)));

        assertThatThrownBy(() -> service.reorderListItems(ownerId, listId, patch))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("List items cannot be moved across an inaccessible nested list");
        verify(queries, never()).applyItemPositions(any(), anyInt(), any(), any());
        verify(queries, never()).parkItem(any(), any(), anyInt());
    }
}
