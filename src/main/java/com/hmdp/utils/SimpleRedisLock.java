package com.hmdp.utils;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import javax.annotation.Resource;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import com.google.common.reflect.ClassPath;

import cn.hutool.core.lang.UUID;

public class SimpleRedisLock implements ILock{

  private StringRedisTemplate stringRedisTemplate;
  private static final String KEY_PREFIX = "lock:";
  private static final String ID_PREFIX=UUID.randomUUID().toString(true)+"-";

  private String name; //锁的名字

  //静态属性，在类加载时执行（要有初始值）
  private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;

  static {
    //初始化
    UNLOCK_SCRIPT = new DefaultRedisScript<>();
    //脚本路径
    UNLOCK_SCRIPT.setLocation(new ClassPathResource("unLock.lua"));
    //设置返回值类型
    UNLOCK_SCRIPT.setResultType(Long.class);
  }

  public SimpleRedisLock(String name,StringRedisTemplate stringRedisTemplate){
    this.name = name;
    this.stringRedisTemplate = stringRedisTemplate;
  }
  @Override
  public boolean tryLock(long timeoutSec) {
    //获取线程id
    String threadid=ID_PREFIX+Thread.currentThread().getId();

    //获取锁
    Boolean success = stringRedisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + name, threadid+"", timeoutSec, TimeUnit.SECONDS);;

    //sucess是包装类,可能能返回null。接受基本数据类型 所以需要用equals判断
    return Boolean.TRUE.equals(success); 
  }

  @Override 
  public void unLock(){
    //调用lua脚本
    stringRedisTemplate.execute(
      UNLOCK_SCRIPT,
      //key：list<String>集合
      Collections.singletonList(KEY_PREFIX+name),
      //args：Object数组
      ID_PREFIX+Thread.currentThread().getId()
    );
  }

  // @Override
  // public void unLock() {
  //   //获取线程ID
  //   String threadid=ID_PREFIX+Thread.currentThread().getId();

  //   //获取锁中的标识
  //   String id = stringRedisTemplate.opsForValue().get(KEY_PREFIX + name);

  //   //判断标识是否一致
  //   if(threadid.equals(id)){
  //     //释放锁
  //     stringRedisTemplate.delete(KEY_PREFIX + name);
  //   }
  // }
}
