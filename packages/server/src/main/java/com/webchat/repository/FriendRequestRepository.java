package com.webchat.repository;

import com.webchat.model.FriendRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FriendRequestRepository extends JpaRepository<FriendRequest, Long> {
    List<FriendRequest> findByToUserIdAndStatus(Long toUserId, FriendRequest.Status status);

    List<FriendRequest> findByFromUserId(Long fromUserId);

    List<FriendRequest> findByFromUserIdAndStatus(Long fromUserId, FriendRequest.Status status);

    Optional<FriendRequest> findByFromUserIdAndToUserId(Long fromUserId, Long toUserId);
}
