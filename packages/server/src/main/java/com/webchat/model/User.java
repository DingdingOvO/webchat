package com.webchat.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/**
 * 用户实体，对应 users 表。
 *
 * <p>PMD 的 ShortClassName 提示「类名过短」。此处的 {@code User} 是与数据库表 {@code users} 一一对应的领域实体名， 若改名为
 * UserEntity 之类反而会与仓储/服务层的命名割裂，故有意保留。
 */
@Entity
@Table(name = "users")
@SuppressWarnings("PMD.ShortClassName")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Column(nullable = false)
    private String password;

    @Column(length = 100)
    private String nickname;

    /** 头像以 base64 Data URL 存储，体积远超 VARCHAR(200)——用 TEXT，否则任何真实图片必触发列宽冲突。 */
    @Column(columnDefinition = "TEXT")
    private String avatar;

    /** 个性签名（个人主页展示的公开自述）。 */
    @Column(length = 60)
    private String signature;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    private LocalDateTime lastOnline;

    public User() {}

    public User(String username, String password, String nickname) {
        this.username = username;
        this.password = password;
        this.nickname = nickname;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public String getSignature() {
        return signature;
    }

    public void setSignature(String signature) {
        this.signature = signature;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getLastOnline() {
        return lastOnline;
    }

    public void setLastOnline(LocalDateTime lastOnline) {
        this.lastOnline = lastOnline;
    }
}
