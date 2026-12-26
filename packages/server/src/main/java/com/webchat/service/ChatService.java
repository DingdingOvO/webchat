package com.webchat.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webchat.document.MessageDoc;
import com.webchat.dto.MessageDTO;
import com.webchat.kvstore.RedisStateStore;
import com.webchat.model.User;
import com.webchat.repository.MessageRepository;
import com.webchat.repository.UserRepository;
import com.webchat.util.BusinessException;
import com.webchat.util.ForbiddenException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

@Service
public class ChatService {

    private static final Logger LOG = LoggerFactory.getLogger(ChatService.class);

    private static final int HOT_MSG_COUNT = 50;

    /** 会话类型标识，与前端协议、MessageDoc.type 字段取值保持一致。 */
    private static final String GROUP = "GROUP";

    private static final String P2P = "P2P";

    private final MessageRepository msgRepo;
    private final UserRepository userRepo;
    private final GroupService groupService;
    private final RedisStateStore stateStore;
    private final ObjectMapper mapper;

    public ChatService(
            MessageRepository msgRepo,
            UserRepository userRepo,
            GroupService groupService,
            RedisStateStore stateStore,
            ObjectMapper mapper) {
        this.msgRepo = msgRepo;
        this.userRepo = userRepo;
        this.groupService = groupService;
        this.stateStore = stateStore;
        this.mapper = mapper;
    }

    public static String conversationKey(String type, Long id1, Long id2) {
        if (GROUP.equals(type)) {
            // 群会话只由群 ID 决定，与发起人无关。
            return "group:" + id2;
        }
        // P2P 会话键必须与「谁发给谁」无关，否则 A→B 与 B→A 会落进
        // 两个不同的会话，历史消息就被拆成两条线索。按大小排序归一化。
        long smaller = Math.min(id1, id2);
        long larger = Math.max(id1, id2);
        return "p2p:" + smaller + ":" + larger;
    }

    /** 单条消息内容上限（字符）。挡住超长帧把 WS 缓冲区打爆 / 把 Mongo 文档写成巨无霸。 */
    private static final int CONTENT_MAX_LENGTH = 4000;

    /** 图片消息上限（base64 字符）：512KB 图片 ≈ 680KB base64 文本。走 HTTP 上传不占 WS 帧。 */
    private static final int IMAGE_MAX_LENGTH = 700_000;

    /** 图片消息 content 必须是 data:image/ 的 base64 Data URL（拒绝外链——防外链追踪与混合内容）。 */
    private static final String IMAGE_PREFIX = "data:image/";

    /**
     * 发送群消息（带 @ 提及）。
     *
     * <p>契约：mentions 只在群消息里有效且每个被 @ 者必须是群成员（防借提醒通道
     * 注入任意打扰）；mentionAll（@全体成员）仅群主可用，服务端展开为除发送者外
     * 的全部成员。mentions 持久化并随消息返回——前端据此渲染高亮与「有人@我」。
     */
    public MessageDTO sendMessageWithMentions(
            Long senderId, Long receiverId, String type, String content,
            java.util.List<Long> rawMentions) {
        return sendMessageWithMentions(senderId, receiverId, type, content, rawMentions, false);
    }

    public MessageDTO sendMessageWithMentions(
            Long senderId, Long receiverId, String type, String content,
            java.util.List<Long> rawMentions, boolean mentionAll) {
        String protoType = switch (type == null ? "" : type.toLowerCase()) {
            case "group" -> GROUP;
            default -> P2P;
        };
        if (rawMentions != null && !rawMentions.isEmpty() && !GROUP.equals(protoType)) {
            throw new BusinessException("@ 提及只支持群消息");
        }
        java.util.List<Long> finalMentions = rawMentions;
        if (GROUP.equals(protoType)) {
            java.util.List<Long> memberIds = groupService.getGroupMemberIds(receiverId);
            if (mentionAll) {
                // @全体成员：仅群主。群主身份以群成员表里的 owner 为准。
                if (!groupService.isOwner(receiverId, senderId)) {
                    throw new ForbiddenException("仅群主可以 @全体成员");
                }
                finalMentions = memberIds.stream().filter(id -> !id.equals(senderId)).toList();
            }
            if (finalMentions != null && !finalMentions.isEmpty()) {
                for (Long m : finalMentions) {
                    if (!memberIds.contains(m)) {
                        throw new BusinessException("被 @ 的用户不在群内: " + m);
                    }
                }
            }
        }
        MessageDTO dto = sendMessage(senderId, receiverId, protoType, content);
        // 回填 mentions 并二次落库（sendMessage 已 save 无 mentions 的版本；
        // 为保持 sendMessage 单一职责，此处补写 mentions 的增量更新）
        java.util.List<Long> persisted = finalMentions;
        msgRepo.findById(dto.id()).ifPresent(doc -> {
            doc.setMentions(persisted);
            msgRepo.save(doc);
        });
        return new MessageDTO(
                dto.id(), dto.senderId(), dto.senderName(), dto.receiverId(),
                dto.type(), dto.content(), dto.createdAt(), dto.recalled(),
                dto.edited(), persisted);
    }

    /**
     * 发送图片消息。
     *
     * <p>图片走 HTTP POST 而不是 WS 帧：单张图即 ~700KB base64，塞进 WS 会撞 64KB 文本帧 缓冲（1009 断线）。HTTP 发送 +
     * 推送总线广播事件（与 WS 发文本消息的事件完全同构）， 前端两条路径收敛到同一个 message 事件处理器。
     */
    public MessageDTO sendMessageImage(
            Long senderId, Long receiverId, String type, String content) {
        if (content == null || !content.startsWith(IMAGE_PREFIX)) {
            throw new BusinessException("图片消息必须是 base64 图片（data:image/*）");
        }
        if (content.length() > IMAGE_MAX_LENGTH) {
            throw new BusinessException("图片过大，请压缩后发送（上限约 512KB）");
        }
        // 协议类型归一化：HTTP 请求体来自前端（"p2p"/"group" 小写），存储层用
        // "P2P"/"GROUP" 大写。此前图片群消息带着小写 "group" 进 sendMessage，
        // GROUP.equals(type) 全部失配——不校验成员、未读不计数、会话键走错归一化。
        String protoType =
                switch (type == null ? "" : type.toLowerCase()) {
                    case "group" -> GROUP;
                    default -> P2P;
                };
        return sendMessage(senderId, receiverId, protoType, content);
    }

    /** 会话里的图片消息渲染口径：content 以 data:image/ 开头即为图片。 */
    public static boolean isImageContent(String content) {
        return content != null && content.startsWith(IMAGE_PREFIX);
    }

    /**
     * 文件消息 content：元数据 JSON（kind/name/size/mime），本体经 HTTP 上传。 判定用解析而非前缀——JSON 键序不保证（requests/Docker
     * 不同实现顺序不同）。
     */
    private static final String FILE_KIND = "file";

    /** 文件大小上限：2MB（base64 之外的真实文件本体由 HTTP 分开传输）。 */
    private static final long FILE_MAX_BYTES = 2 * 1024 * 1024;

    /** 发送文件消息：content 为元数据 JSON（文件本体走 HTTP 上传另存）。 元数据必须是合法 JSON 且含 name/size（防任意字符串借道 file 通道）。 */
    public MessageDTO sendMessageFile(Long senderId, Long receiverId, String type, String content) {
        if (!isFileContent(content)) {
            throw new BusinessException("文件消息必须是元数据 JSON（kind=file）");
        }
        Long size = readFileField(content, "size");
        String name = readFileText(content, "name");
        if (name == null || name.isBlank() || size == null) {
            throw new BusinessException("文件消息元数据必须含 name 与 size");
        }
        if (size > FILE_MAX_BYTES) {
            throw new BusinessException("文件过大（上限 2MB）");
        }
        String protoType =
                switch (type == null ? "" : type.toLowerCase()) {
                    case "group" -> GROUP;
                    default -> P2P;
                };
        // 元数据 JSON 长度很短，直接复用 sendMessage（内容上限对其不构成约束）
        return sendMessage(senderId, receiverId, protoType, content);
    }

    /** 会话里的文件消息渲染口径：JSON 且 kind=file（键序无关）。 */
    public static boolean isFileContent(String content) {
        if (content == null || !content.trim().startsWith("{")) {
            return false;
        }
        try {
            var node = new ObjectMapper().readTree(content);
            return node.has("kind") && FILE_KIND.equals(node.get("kind").asText());
        } catch (java.io.IOException ex) {
            return false;
        }
    }

    private static Long readFileField(String json, String field) {
        try {
            var node = new ObjectMapper().readTree(json);
            var value = node.get(field);
            return value != null && value.canConvertToLong() ? value.longValue() : null;
        } catch (java.io.IOException ex) {
            throw new BusinessException("文件消息元数据非法");
        }
    }

    private static String readFileText(String json, String field) {
        try {
            var node = new ObjectMapper().readTree(json);
            var value = node.get(field);
            return value != null && value.isTextual() ? value.textValue() : null;
        } catch (java.io.IOException ex) {
            throw new BusinessException("文件消息元数据非法");
        }
    }

    /** 撤回时间窗口：2 分钟内可反悔，之后「撤回」就变成「编辑历史」了。 */
    private static final java.time.Duration RECALL_WINDOW = java.time.Duration.ofMinutes(2);

    /** 撤回消息：仅发送者本人、窗口期内。撤回即清空原文（隐私等价于删除）， 并向会话频道推送 message-recalled 事件（与消息推送同构，双方实时看到「已撤回」）。 */
    public void recallMessage(String messageId, Long currentUserId) {
        MessageDoc doc =
                msgRepo.findById(messageId).orElseThrow(() -> new BusinessException("消息不存在"));
        if (Boolean.TRUE.equals(doc.getRecalled())) {
            throw new BusinessException("消息已撤回");
        }
        if (!doc.getSenderId().equals(currentUserId)) {
            throw new ForbiddenException("只能撤回自己的消息");
        }
        if (doc.getCreatedAt() == null
                || doc.getCreatedAt().isBefore(Instant.now().minus(RECALL_WINDOW))) {
            throw new BusinessException("超过 2 分钟，无法撤回");
        }
        doc.setRecalled(true);
        doc.setContent("");
        msgRepo.save(doc);

        try {
            String json =
                    mapper.writeValueAsString(
                            Map.of(
                                    "action",
                                    "message-recalled",
                                    "data",
                                    Map.of(
                                            "id",
                                            messageId,
                                            "conversationKey",
                                            doc.getConversationKey())));
            publishToConversation(doc, json);
        } catch (JsonProcessingException ex) {
            // 撤回已落库，仅事件推送失败：留 ERROR（表现为「对方要刷新才看到已撤回」）。
            LOG.error("撤回事件推送失败: id={}", messageId, ex);
        }
    }

    /** 编辑消息：与撤回同构（仅发送者本人、2 分钟窗口），区别是保留消息存在的语义。 编辑事件走推送总线（message-edited），双方实时看到新内容 + 「已编辑」标记。 */
    public MessageDTO editMessage(String messageId, Long currentUserId, String newContent) {
        if (newContent == null || newContent.isBlank()) {
            throw new BusinessException("编辑内容不能为空（删除请走撤回）");
        }
        if (newContent.length() > CONTENT_MAX_LENGTH && !isImageContent(newContent)) {
            throw new BusinessException("消息内容过长（上限 4000 字符）");
        }
        MessageDoc doc =
                msgRepo.findById(messageId).orElseThrow(() -> new BusinessException("消息不存在"));
        if (Boolean.TRUE.equals(doc.getRecalled())) {
            throw new BusinessException("消息已撤回，无法编辑");
        }
        if (!doc.getSenderId().equals(currentUserId)) {
            throw new ForbiddenException("只能编辑自己的消息");
        }
        if (doc.getCreatedAt() == null
                || doc.getCreatedAt().isBefore(Instant.now().minus(RECALL_WINDOW))) {
            throw new BusinessException("超过 2 分钟，无法编辑");
        }
        doc.setContent(newContent);
        doc.setEdited(true);
        doc = msgRepo.save(doc);

        MessageDTO dto = toDTO(doc);
        try {
            String json =
                    mapper.writeValueAsString(
                            java.util.Map.of(
                                    "action",
                                    "message-edited",
                                    "data",
                                    java.util.Map.of(
                                            "id",
                                            messageId,
                                            "conversationKey",
                                            doc.getConversationKey(),
                                            "content",
                                            newContent)));
            publishToConversation(doc, json);
        } catch (JsonProcessingException ex) {
            // 编辑已落库，仅事件推送失败：留 ERROR（表现为「对方要刷新才看到新内容」）。
            LOG.error("编辑事件推送失败: id={}", messageId, ex);
        }
        return dto;
    }

    /** 按会话类型把事件发到正确频道（撤回/编辑共用）。 */
    private void publishToConversation(MessageDoc doc, String json) {
        if (GROUP.equals(doc.getType())) {
            stateStore.publish("group:" + doc.getReceiverId(), json);
        } else {
            stateStore.publish("user:" + doc.getReceiverId(), json);
            stateStore.publish("user:" + doc.getSenderId(), json);
        }
    }

    private MessageDTO toDTO(MessageDoc doc) {
        return new MessageDTO(
                doc.getId(),
                doc.getSenderId(),
                doc.getSenderName(),
                doc.getReceiverId(),
                doc.getType(),
                doc.getContent(),
                doc.getCreatedAt(),
                doc.getRecalled(),
                doc.getEdited(),
                doc.getMentions());
    }

    public MessageDTO sendMessage(Long senderId, Long receiverId, String type, String content) {
        String convKey = conversationKey(type, senderId, receiverId);
        User sender = userRepo.findById(senderId).orElseThrow();
        if (content.length() > CONTENT_MAX_LENGTH && !isImageContent(content)) { // 图片走独立上限
            throw new BusinessException("消息内容过长（上限 4000 字符）");
        }

        if (GROUP.equals(type)) {
            List<Long> memberIds = groupService.getGroupMemberIds(receiverId);
            if (!memberIds.contains(senderId)) {
                throw new BusinessException("你不是该群成员，无法发送消息");
            }
        }

        MessageDoc doc =
                new MessageDoc(senderId, sender.getNickname(), receiverId, convKey, type, content);
        doc = msgRepo.save(doc);

        MessageDTO dto = toDTO(doc);

        try {
            stateStore.pushHotMessage(convKey, mapper.writeValueAsString(dto));
        } catch (JsonProcessingException ex) {
            // 热消息只是缓存，写失败不影响消息已落 MongoDB 的事实，
            // 但会造成「最近消息列表缺一条」，需要留痕便于定位。
            if (LOG.isWarnEnabled()) {
                LOG.warn("热消息写入失败: conversationKey={}", convKey, ex);
            }
        }

        if (GROUP.equals(type)) {
            List<Long> memberIds = groupService.getGroupMemberIds(receiverId);
            for (Long uid : memberIds) {
                if (!uid.equals(senderId)) {
                    stateStore.incrementUnread(uid, convKey);
                    stateStore.touchContact(uid, convKey);
                }
            }
        } else {
            stateStore.incrementUnread(receiverId, convKey);
            stateStore.touchContact(receiverId, convKey);
        }
        stateStore.touchContact(senderId, convKey);

        return dto;
    }

    /**
     * 读取会话历史（带归属校验）。
     *
     * <p>会话历史是参与方的私密数据：调用方不是 p2p 参与者或群成员时必须拒绝，否则任何持有效 token 的用户都能枚举 convKey 遍历他人聊天记录（IDOR）。
     */
    /** 「@我的」聚合：提到我的全部消息（按时间倒序，仅群消息会有 mentions）。 */
    public List<MessageDTO> getMentionsForMe(Long userId) {
        return msgRepo.findByMentionsContaining(userId).stream()
                .sorted(java.util.Comparator.comparing(
                        MessageDoc::getCreatedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .map(this::toDTO)
                .toList();
    }

    /** 当前用户的全部未读数（会话键 → 数量），供前端挂载时回填徽标（刷新不丢）。 */
    public Map<String, Long> getUnreadCounts(Long userId) {
        return stateStore.getAllUnreadCounts(userId);
    }

    public List<MessageDTO> getMessages(String conversationKey, Long currentUserId) {
        return getMessages(requireAccess(conversationKey, currentUserId));
    }

    /**
     * 会话归属校验：先判权限、后查数据，返回归一化后的会话键供查询使用。
     *
     * <p>校验必须发生在任何仓储查询之前——否则「查出来是空」容易被误当成「校验通过」，也会对 无权用户的请求白白消耗数据库资源。
     *
     * <p>键在存储层始终是归一化形式（小 id 在前），请求方传乱序键（p2p:2:1）时按归一化键查询， 否则鉴权通过却查不到任何历史——同一个会话出现「有权限却看不到消息」的假象。
     */
    private String requireAccess(String convKey, Long userId) {
        if (convKey == null || convKey.isBlank()) {
            throw new BusinessException("会话键格式非法");
        }
        if (convKey.startsWith("p2p:")) {
            String[] parts = convKey.split(":");
            if (parts.length != 3) {
                throw new BusinessException("会话键格式非法");
            }
            Long idA = parseId(parts[1]);
            Long idB = parseId(parts[2]);
            if (!userId.equals(idA) && !userId.equals(idB)) {
                throw new ForbiddenException("无权访问该会话");
            }
            return conversationKey("P2P", idA, idB);
        }
        if (convKey.startsWith("group:")) {
            Long groupId = parseId(convKey.substring("group:".length()));
            List<Long> members = groupService.getGroupMemberIds(groupId);
            if (!members.contains(userId)) {
                throw new ForbiddenException("无权访问该会话");
            }
            return "group:" + groupId;
        }
        throw new BusinessException("会话键格式非法");
    }

    private static Long parseId(String raw) {
        try {
            return Long.valueOf(raw.trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException("会话键格式非法");
        }
    }

    public List<MessageDTO> getMessages(String conversationKey) {
        /* @why 历史完整性优先：MongoDB 是消息权威源，必须先取全量 Historical。
        旧逻辑「热缓存非空即短路」导致用户永远只能看到最近 50 条，MongoDB 里的更早消息不可见。
        热缓存仅作补充（覆盖刚写入、Mongo 尚未落库的最新消息），按 id 去重后按时间升序返回。 */
        List<MessageDoc> docs = msgRepo.findByConversationKeyOrderByCreatedAtAsc(conversationKey);
        Map<String, MessageDTO> byId =
                docs.stream()
                        .collect(
                                Collectors.toMap(
                                        MessageDoc::getId,
                                        d ->
                                                new MessageDTO(
                                                        d.getId(),
                                                        d.getSenderId(),
                                                        d.getSenderName(),
                                                        d.getReceiverId(),
                                                        d.getType(),
                                                        d.getContent(),
                                                        d.getCreatedAt(),
                                                        d.getRecalled(),
                                                        d.getEdited(),
                                                        d.getMentions()),
                                        (a, b) -> a,
                                        LinkedHashMap::new));

        List<String> hot = stateStore.getHotMessages(conversationKey, HOT_MSG_COUNT);
        for (String json : hot) {
            try {
                MessageDTO dto = mapper.readValue(json, MessageDTO.class);
                // putIfAbsent：MongoDB 已落库的以权威数据为准，热缓存只补缺失的那部分。
                byId.putIfAbsent(dto.id(), dto);
            } catch (JsonProcessingException ex) {
                // 热缓存脏数据不应阻断历史读取，留痕即可。
                if (LOG.isWarnEnabled()) {
                    LOG.warn("热消息反序列化失败，已跳过该条", ex);
                }
            }
        }

        return byId.values().stream()
                .sorted(
                        Comparator.comparing(
                                MessageDTO::createdAt,
                                // null 时间只可能来自脏的热缓存数据。这类消息不该用 nullsFirst
                                // 顶到聊天记录最上方（会显示成 1970 年），应沉到底部。
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.toList());
    }

    // ---- 消息搜索 -------------------------------------------------------

    /** 单次搜索返回上限：防「搜索」变成拖库接口，也避免超大结果拖垮前端渲染。 */
    private static final int SEARCH_HARD_LIMIT = 100;

    /**
     * 在指定会话内搜索消息（大小写不敏感）。
     *
     * <p>隐私底线：先做归属校验（复用 {@link #requireAccess}），非参与者直接 403，且
     * <b>绝不触碰仓储</b>——否则「搜一下」就能枚举他人会话内容（IDOR）。撤回消息由 仓储查询条件排除。关键词做正则转义，杜绝用户输入被当成正则（ReDoS / 通配匹配）。
     *
     * @param keyword 用户输入的关键词（原样，本方法负责转义）
     * @param currentUserId 当前登录用户，用于归属校验
     * @param convKey 会话键（p2p:x:y / group:z）
     * @param limit 期望条数，被 {@link #SEARCH_HARD_LIMIT} 截断
     */
    public List<MessageDTO> searchMessages(
            String keyword, Long currentUserId, String convKey, int limit) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        // 归属校验必须在任何仓储查询之前：无权者连数据库都不该碰。
        String normalizedKey = requireAccess(convKey, currentUserId);
        String escaped = escapeRegex(keyword.trim());
        int capped = Math.max(1, Math.min(limit, SEARCH_HARD_LIMIT));
        Pageable page = PageRequest.of(0, capped, Sort.by(Sort.Direction.DESC, "createdAt"));
        return msgRepo.searchByKeywordAndConversation(escaped, normalizedKey, page).stream()
                // 双保险：仓储查询已用 $ne:true 排除撤回，这里再过滤一层。
                // 撤回 = 隐私删除，绝不能因某个调用路径漏了查询条件而把原文泄漏到搜索结果。
                .filter(d -> !Boolean.TRUE.equals(d.getRecalled()))
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    /** 转义正则元字符：用户输入应当按字面匹配，而不是被当作正则执行。 例如输入 {@code .*} 若直接进 $regex 会匹配一切——既是逻辑错误，也是 ReDoS 向量。 */
    static String escapeRegex(String raw) {
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (char c : raw.toCharArray()) {
            if ("\\.[]{}()*+-?^$|".indexOf(c) >= 0) {
                sb.append('\\');
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
