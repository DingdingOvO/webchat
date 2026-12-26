package com.webchat;

import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration;
import org.springframework.boot.autoconfigure.data.mongo.MongoRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

@SpringBootApplication
public class WebChatApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(WebChatApplication.class);
        app.addInitializers(context -> {
            if (context.getEnvironment().getProperty("webchat.embedded", Boolean.class, false)) {
                // 受限托管（无外网/只读 FS）：不装配 Mongo/Redis 客户端——
                // 内嵌 StateStore + JPA 消息存储接管，JPA 用 H2。
                context.getEnvironment()
                        .getPropertySources()
                        .addFirst(
                                new MapPropertySource(
                                        "embeddedExcludes",
                                        Map.of(
                                                "spring.autoconfigure.exclude",
                                                String.join(
                                                        ",",
                                                        MongoAutoConfiguration.class.getName(),
                                                        MongoDataAutoConfiguration.class.getName(),
                                                        MongoRepositoriesAutoConfiguration.class
                                                                .getName(),
                                                        RedisAutoConfiguration.class.getName(),
                                                        RedisRepositoriesAutoConfiguration.class
                                                                .getName()))));
            }
        });
        app.run(args);
    }
}
