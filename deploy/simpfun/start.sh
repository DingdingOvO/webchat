#!/bin/bash

# WebChat 后端自举脚本（SimpFun SFE 托管环境）
# ---------------------------------------------------------------
# 面板约定：本脚本由面板启动；SERVER_MEMORY（MB）由面板注入。
# 环境是受限实例：无预装数据库 → 本脚本自动安装/初始化 MySQL(MariaDB)、MongoDB、Redis。
# 全程日志写 logs/ 目录（SFTP 可读，便于远程排查）。
# 公共端口：面板若有 SERVER_PORT 变量则优先；否则用 app.env 里的 PORT（可 SFTP 改）。

set -u
cd "$(dirname "$0")"
mkdir -p logs data files run

LOG=logs/boot.log
exec >>"$LOG" 2>&1   # 从这里开始一切输出进日志
echo "==== WebChat 自举 $(date) ===="
echo "SERVER_MEMORY=${SERVER_MEMORY:-未设置}  SERVER_PORT=${SERVER_PORT:-未设置}"

# ---- 0. 环境探测（写给 SFTP 排查用） ----
{
  echo "--- os-release ---"; cat /etc/os-release 2>/dev/null | head -5
  echo "--- uname ---"; uname -a
  echo "--- id ---"; id
  echo "--- java 25 ---"; /usr/bin/jdk/jdk-25.0.2/bin/java -version 2>&1 | head -1
  echo "--- 磁盘 ---"; df -h . | tail -1
  echo "--- 网络 ---"; curl -sI https://dlcdn.apache.org -o /dev/null -w '%{http_code}\n' --max-time 10
} > logs/probe.txt 2>&1

JAVA=/usr/bin/jdk/jdk-25.0.2/bin/java
command -v java >/dev/null && JAVA=java || true
[ -x "$JAVA" ] || JAVA=$(ls /usr/bin/jdk/jdk-25*/bin/java 2>/dev/null | head -1)
[ -x "$JAVA" ] || JAVA=$(ls /usr/bin/jdk/jdk-21*/bin/java 2>/dev/null | head -1)
echo "JAVA=$JAVA"

# ---- 1. 数据库：能装则装（apt），装不了给出明确日志 ----
PKG_OK=0
if command -v apt-get >/dev/null 2>&1; then
  echo "--- apt-get 安装数据库（一次性，已装会跳过）---"
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -y || true
  apt-get install -y mariadb-server mongodb redis-server || PKG_OK=$?
  echo "apt 安装退出码: $PKG_OK"
else
  echo "无 apt-get（非 Debian 系或无权限）——数据库需手工处理，见 logs/probe.txt"
fi

# Redis
if command -v redis-server >/dev/null 2>&1; then
  redis-server --daemonize yes --port 6379 --save '' --appendonly no --dir "$PWD/run" 2>&1 | head -2
  echo "redis: $(redis-cli ping 2>&1)"
else
  echo "!! redis-server 不可用"
fi

# MongoDB（本地 mongod，数据落在 ./data/mongo）
if command -v mongod >/dev/null 2>&1; then
  mkdir -p data/mongo
  mongod --dbpath "$PWD/data/mongo" --bind_ip 127.0.0.1 --port 27017 \
         --fork --logpath "$PWD/logs/mongod.log" 2>&1 | head -2
  echo "mongod: 已 fork（logs/mongod.log）"
else
  echo "!! mongod 不可用"
fi

# MariaDB（本地实例，socket 落在 ./run；首次做库表初始化）
MDB_INIT=0
if command -v mariadbd >/dev/null 2>&1; then
  mkdir -p run/mysql
  if [ ! -d run/mysql/mysql ]; then
    mariadb-install-db --basedir=$(dirname $(dirname $(command -v mariadbd))) \
        --datadir="$PWD/run/mysql" --auth-root-authentication-method=normal --skip-test-db >/dev/null 2>&1
    MDB_INIT=$?
    echo "mariadb-init: $MDB_INIT"
  fi
  mariadbd --datadir="$PWD/run/mysql" --socket="$PWD/run/mysql.sock" --port 3306 \
           --bind-address=127.0.0.1 --skip-networking=0 >/dev/null 2>&1 &
  echo "mariadbd: 后台启动（logs 见 systemd/journal）"
  sleep 5
  mariadb --socket="$PWD/run/mysql.sock" -u root <<'SQL'
CREATE DATABASE IF NOT EXISTS webchat CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'webchat'@'127.0.0.1' IDENTIFIED BY 'webchat2026';
SET PASSWORD FOR 'webchat'@'127.0.0.1' = PASSWORD('webchat2026');
GRANT ALL PRIVILEGES ON webchat.* TO 'webchat'@'127.0.0.1';
FLUSH PRIVILEGES;
SQL
  echo "mariadb: 库表就绪"
else
  echo "!! mariadbd 不可用（尝试 mysqld 同名路径）"
fi

# ---- 2. 应用配置（app.env 可经 SFTP 随时改，无需重打包）----
# 首次生成默认 app.env；已存在（用户改过）不覆盖
if [ ! -f app.env ]; then
cat > app.env <<'ENV'
# 公共端口：面板给的对外端口改这里（或设 SERVER_PORT 变量）
PORT=8080
# 前端静态托管的域名（Cloudflare Pages 地址——部署后 SFTP 改这里）
ALLOWED_ORIGINS=*
# JWT 密钥（建议换成自己的强随机串）
JWT_SECRET=WebChat2026SecretKeyMustBe256BitsLongForHS512Algorithm!!_ChangeMe
ENV
fi
. ./app.env
PORT="${SERVER_PORT:-${PORT:-8080}}"

# ---- 3. 启动后端（Spring Boot 直跑）----
JAR=webchat-server.jar
maxmem=$(( ( ${SERVER_MEMORY:-2048} ) - 400 ))
[ "$maxmem" -lt 512 ] && maxmem=512

echo "启动: $JAVA -Xmx${maxmem}M -jar $JAR --server.port=$PORT"
exec "$JAVA" -Xmx${maxmem}M -jar "$JAR" \
  --server.port="$PORT" \
  --spring.datasource.url='jdbc:mysql://127.0.0.1:3306/webchat?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=UTF-8' \
  --spring.datasource.username=webchat \
  --spring.datasource.password=webchat2026 \
  --spring.data.mongodb.host=127.0.0.1 \
  --spring.data.redis.host=127.0.0.1 \
  --webchat.allowed-origins="${ALLOWED_ORIGINS}" \
  --jwt.secret="${JWT_SECRET}" \
  --spring.servlet.multipart.max-file-size=3MB \
  --spring.web.resources.static-locations='file:./frontend-dist/,classpath:/static/'
echo "==== 退出（如非预期，查看 logs/boot.log 与上方输出）===="
