package com.enterprise.policyqa.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@Configuration
public class RedisConfig {

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        // Using StringRedisTemplate + Jackson 3 JsonMapper avoids JDK/Jackson2 serializer coupling.
        return new StringRedisTemplate(connectionFactory);
    }
}
