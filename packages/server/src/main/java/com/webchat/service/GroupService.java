package com.webchat.service;


import com.webchat.dto.GroupDTO;
import com.webchat.dto.UserDTO;
import com.webchat.model.ChatGroup;
import com.webchat.model.ChatGroupMember;
import com.webchat.model.User;
import com.webchat.repository.ChatGroupMemberRepository;
import com.webchat.repository.ChatGroupRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.LogSanitizer;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GroupService {

    private static final Logger LOG = LoggerFactory.getLogger(GroupService.class);

    /** Redis 中群成员列表的键前缀。集中管理，避免字面量散落在读写两处而写错。 */
    private static final String GROUP_MEMBERS_KEY_PREFIX = "group:members:";

    private final ChatGroupRepository groupRepo;
    private final ChatGroupMemberRepository memberRepo;
    private final UserRepository userRepo;
    private final com.webchat.kvstore.StateStore stateStore;

    public GroupService(
            ChatGroupRepository groupRepo,
            ChatGroupMemberRepository memberRepo,
            UserRepository userRepo,
            com.webchat.kvstore.StateStore stateStore) {
        this.groupRepo = groupRepo;
        this.memberRepo = memberRepo;
        this.userRepo = userRepo;
        this.stateStore = stateStore;
    }

    @Transactional
    public GroupDTO createGroup(String name, Long ownerId, Collection<Long> memberIds) {
        if (name == null || name.isBlank()) {
            throw new BusinessException("群名不能为空");
        }
        if (name.length() > 100) {
            throw new BusinessException("群名过长（上限 100 字符）");
        }
        if (memberIds != null) {
            // 拒绝「幽灵成员」：指向不存在的用户照样入库会让群消息投递永远找不到人。
            List<Long> missing =
                    memberIds.stream().filter(id -> userRepo.findById(id).isEmpty()).toList();
            if (!missing.isEmpty()) {
                throw new BusinessException("成员不存在: " + missing);
            }
        }
        ChatGroup group = groupRepo.save(new ChatGroup(name, ownerId));
        Set<Long> added = new HashSet<>();
        added.add(ownerId);
        memberRepo.save(new ChatGroupMember(group, ownerId));

        if (memberIds != null) {
            // 先把待插入的成员收集成列表，再一次性 saveAll。
            // 逐个 save 会在循环里反复开事务/发出 INSERT，成员多时是 N 次往返。
            List<ChatGroupMember> toInsert = new ArrayList<>();
            for (Long memberId : memberIds) {
                if (!memberId.equals(ownerId) && added.add(memberId)) {
                    toInsert.add(new ChatGroupMember(group, memberId));
                }
            }
            memberRepo.saveAll(toInsert);
        }

        stateStore.cacheGroupMembers(group.getId(), memberRepo.findByGroupId(group.getId()).stream().map(ChatGroupMember::getUserId).toList());
        int count = (int) memberRepo.countByGroupId(group.getId());
        return new GroupDTO(group.getId(), group.getName(), group.getAvatar(), ownerId, count);
    }

    public List<GroupDTO> getUserGroups(Long userId) {
        return memberRepo.findByUserId(userId).stream()
                .map(
                        membership -> {
                            ChatGroup group = membership.getGroup();
                            int count = (int) memberRepo.countByGroupId(group.getId());
                            return new GroupDTO(
                                    group.getId(),
                                    group.getName(),
                                    group.getAvatar(),
                                    group.getOwnerId(),
                                    count);
                        })
                .toList();
    }

    public List<UserDTO> getGroupMembers(Long groupId) {
        return memberRepo.findByGroupId(groupId).stream()
                .map(m -> userRepo.findById(m.getUserId()).orElse(null))
                .filter(Objects::nonNull)
                .map(this::toDTO)
                .toList();
    }

    /** 群主判定（@全体成员权限、群管理入口共用）。 */
    public boolean isOwner(Long groupId, Long userId) {
        return groupRepo.findById(groupId)
                .map(g -> userId != null && userId.equals(g.getOwnerId()))
                .orElse(false);
    }

    public List<Long> getGroupMemberIds(Long groupId) {
        // 缓存命中（TTL 内）直接返回；损坏/过期由存储层自行视作未命中
        java.util.Optional<List<Long>> cached = stateStore.getCachedGroupMembers(groupId);
        if (cached.isPresent()) {
            return cached.get();
        }
        List<Long> ids =
                memberRepo.findByGroupId(groupId).stream().map(ChatGroupMember::getUserId).toList();
        stateStore.cacheGroupMembers(groupId, ids);
        return ids;
    }


    private UserDTO toDTO(User user) {
        return new UserDTO(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getAvatar(),
                false,
                user.getLastOnline() != null ? user.getLastOnline().toString() : null);
    }
}
