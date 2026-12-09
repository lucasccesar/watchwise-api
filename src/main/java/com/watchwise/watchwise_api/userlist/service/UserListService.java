package com.watchwise.watchwise_api.userlist.service;

import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.userlist.dto.UserListBulkCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListDetailedResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListProgressScreenDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListResponseDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPickerOptionDTO;
import org.springframework.data.domain.Page;

import java.util.UUID;

public interface UserListService {

    Page<UserListPickerOptionDTO> getOwnedListPicker(UUID ownerId, UUID contentId, Integer page, Integer size);

    Page<UserListResponseDTO> getUserLists(UUID viewerId, UUID userId, Integer pageNumber, Integer pageSize,
            String sortBy, String sortDirection, UUID contentId);

    Page<UserListResponseDTO> getDiscoverLists(UUID viewerId, Integer pageNumber, Integer pageSize);

    Page<UserListResponseDTO> getLikedLists(UUID userId, Integer pageNumber, Integer pageSize);

    UserListDetailedResponseDTO getUserListById(UUID viewerId, UUID listId, ContentType type, String genre,
            String sortBy, String sortDirection, Integer pageNumber, Integer pageSize);

    UserListProgressResponseDTO getUserListProgress(UUID viewerId, UUID listId);

    UserListProgressScreenDTO getUserListProgressScreen(UUID viewerId, UUID listId);

    UserListResponseDTO createUserList(UUID userId, UserListCreationDTO userListCreationDTO);

    UserListDetailedResponseDTO createUserListWithItems(UUID userId, UserListBulkCreationDTO userListBulkCreationDTO);

    UserListResponseDTO updateUserList(UUID userId, UUID listId, UserListPatchDTO userListPatchDTO);

    void updateUserListWithoutRepresentation(UUID userId, UUID listId, UserListPatchDTO userListPatchDTO);

    void deleteUserList(UUID userId, UUID listId);

}
