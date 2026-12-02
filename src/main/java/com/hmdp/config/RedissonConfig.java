package com.hmdp.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration 
public class RedissonConfig {
  @Bean 
  public RedissonClient redissonClient() {
    Config config = new Config();
    // 🚨 改成你本地的 Redis 地址
    config.useSingleServer().setAddress("redis://127.0.0.1:6379");
    // 如果你本地 redis 有密码，放开下面这行
    // config.useSingleServer().setPassword("123456");
    return Redisson.create(config);
  }
}