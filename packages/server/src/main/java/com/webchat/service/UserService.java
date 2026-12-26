package com.webchat.service;

import com.webchat.dto.UserDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.Friend;
import com.webchat.model.FriendRequest;
import com.webchat.model.User;
import com.webchat.repository.FriendRepository;
import com.webchat.repository.FriendRequestRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.ForbiddenException;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository userRepo;
    private final FriendRepository friendRepo;
    private final FriendRequestRepository requestRepo;
    private final RedisStateStore stateStore;

    public UserService(
            UserRepository userRepo,
            FriendRepository friendRepo,
            FriendRequestRepository requestRepo,
            RedisStateStore stateStore) {
        this.userRepo = userRepo;
        this.friendRepo = friendRepo;
        this.requestRepo = requestRepo;
        this.stateStore = stateStore;
    }

    /** 他人主页的公开资料：只暴露展示字段（账号名不外泄）。 */
    public com.webchat.dto.PublicProfileDTO getPublicProfile(Long userId) {
        User user =
                userRepo.findById(userId)
                        .orElseThrow(() -> new BusinessException("用户不存在"));
        return new com.webchat.dto.PublicProfileDTO(
                user.getId(),
                user.getNickname(),
                user.getAvatar(),
                user.getSignature(),
                stateStore.isOnline(userId));
    }

    /** 修改个性签名：仅本人（越权 403）；长度上限 60。 */
    public void updateSignature(Long userId, Long currentUserId, String signature) {
        if (!userId.equals(currentUserId)) {
            throw new ForbiddenException("只能修改自己的签名");
        }
        if (signature != null && signature.length() > 60) {
            throw new BusinessException("签名过长（上限 60 字符）");
        }
        User user = userRepo.findById(userId).orElseThrow(() -> new BusinessException("用户不存在"));
        user.setSignature(signature);
        userRepo.save(user);
    }

    public List<UserDTO> searchUsers(String keyword, Long excludeUserId) {
        return userRepo.searchByKeyword(keyword, excludeUserId).stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    public List<UserDTO> getFriends(Long userId) {
        return friendRepo.findByUserId(userId).stream()
                .map(f -> userRepo.findById(f.getFriendId()).orElse(null))
                .filter(Objects::nonNull)
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    @Transactional
    public void sendFriendRequest(Long fromUserId, Long toUserId) {
        if (toUserId == null) {
            throw new BusinessException("缺少目标用户");
        }
        if (fromUserId.equals(toUserId)) {
            throw new BusinessException("不能加自己为好友");
        }
        userRepo.findById(toUserId).orElseThrow(() -> new BusinessException("用户不存在"));
        if (friendRepo.existsByUserIdAndFriendId(fromUserId, toUserId)
                || friendRepo.existsByUserIdAndFriendId(toUserId, fromUserId)) {
            throw new BusinessException("已是好友");
        }
        Optional<FriendRequest> existing =
                requestRepo.findByFromUserIdAndToUserId(fromUserId, toUserId);
        if (existing.isPresent()) {
            switch (existing.get().getStatus()) {
                case PENDING -> throw new BusinessException("已发送过好友请求");
                // 被拒绝后允许重新发起：重置旧请求而不是新建行，历史保持一行一关系。
                case REJECTED -> existing.get().setStatus(FriendRequest.Status.PENDING);
                case ACCEPTED -> throw new BusinessException("已经是好友");
                default -> throw new BusinessException("好友请求状态异常");
            }
            requestRepo.save(existing.get());
            return;
        }
        Optional<FriendRequest> reversePending =
                requestRepo.findByFromUserIdAndToUserId(toUserId, fromUserId);
        if (reversePending.isPresent()
                && reversePending.get().getStatus() == FriendRequest.Status.PENDING) {
            throw new BusinessException("对方已向你发送好友请求，请直接处理");
        }
        requestRepo.save(new FriendRequest(fromUserId, toUserId));
    }

    public List<com.webchat.dto.FriendRequestDTO> getPendingRequests(Long userId) {
        return requestRepo.findByToUserIdAndStatus(userId, FriendRequest.Status.PENDING).stream()
                .map(req -> toRequestDTO(req))
                .toList();
    }

    /** 我发出的待处理申请（「新的朋友」页发出栏）：DTO 的 from 字段填接收方资料。 */
    public List<com.webchat.dto.FriendRequestDTO> getSentRequests(Long userId) {
        return requestRepo
                .findByFromUserIdAndStatus(userId, FriendRequest.Status.PENDING)
                .stream()
                .map(
                        req -> {
                            var to =
                                    userRepo.findById(req.getToUserId())
                                            .orElseGet(() -> new User("已注销", "", "已注销"));
                            return new com.webchat.dto.FriendRequestDTO(
                                    req.getId(),
                                    req.getToUserId(),
                                    to.getUsername(),
                                    to.getNickname(),
                                    req.getCreatedAt());
                        })
                .toList();
    }

    private com.webchat.dto.FriendRequestDTO toRequestDTO(FriendRequest req) {
        var from =
                userRepo.findById(req.getFromUserId()).orElseGet(() -> new User("已注销", "", "已注销"));
        return new com.webchat.dto.FriendRequestDTO(
                req.getId(),
                req.getFromUserId(),
                from.getUsername(),
                from.getNickname(),
                req.getCreatedAt());
    }

    @Transactional
    public void acceptFriendRequest(Long requestId) {
        acceptFriendRequest(requestId, null);
    }

    @Transactional
    public void acceptFriendRequest(Long requestId, Long currentUserId) {
        FriendRequest req = loadOwnedRequest(requestId, currentUserId);
        req.setStatus(FriendRequest.Status.ACCEPTED);
        requestRepo.save(req);
        // 幂等建好友：双向各一条，已存在的一侧不重复插入（否则唯一约束冲突/脏数据）。
        if (friendRepo.findByUserIdAndFriendId(req.getFromUserId(), req.getToUserId()).isEmpty()) {
            friendRepo.save(new Friend(req.getFromUserId(), req.getToUserId()));
        }
        if (friendRepo.findByUserIdAndFriendId(req.getToUserId(), req.getFromUserId()).isEmpty()) {
            friendRepo.save(new Friend(req.getToUserId(), req.getFromUserId()));
        }
    }

    @Transactional
    public void rejectFriendRequest(Long requestId) {
        rejectFriendRequest(requestId, null);
    }

    @Transactional
    public void rejectFriendRequest(Long requestId, Long currentUserId) {
        FriendRequest req = loadOwnedRequest(requestId, currentUserId);
        req.setStatus(FriendRequest.Status.REJECTED);
        requestRepo.save(req);
    }

    /** 加载请求并校验归属：只能处理「发给自己的」请求，他人请求 id 可枚举，放行即越权。 */
    private FriendRequest loadOwnedRequest(Long requestId, Long currentUserId) {
        FriendRequest req =
                requestRepo.findById(requestId).orElseThrow(() -> new BusinessException("请求不存在"));
        if (currentUserId != null && !req.getToUserId().equals(currentUserId)) {
            throw new ForbiddenException("无权处理该请求");
        }
        if (req.getStatus() != FriendRequest.Status.PENDING) {
            throw new BusinessException("请求已被处理");
        }
        return req;
    }

    private UserDTO toDTO(User user) {
        return new UserDTO(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getAvatar(),
                stateStore.isOnline(user.getId()),
                user.getLastOnline() != null ? user.getLastOnline().toString() : null);
    }
}
