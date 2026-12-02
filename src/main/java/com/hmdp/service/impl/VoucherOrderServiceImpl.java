package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.hmdp.utils.RedisWorker;
import com.hmdp.utils.SimpleRedisLock;
import com.hmdp.utils.UserHolder;

import lombok.Synchronized;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import javax.annotation.Resource;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

  @Resource 
  private ISeckillVoucherService seckillVoucherService;

  @Resource 
  private RedisWorker redisWorker;

  @Resource 
  private StringRedisTemplate stringRedisTemplate;

  @Resource
  private RedissonClient redissonClient;

  @Override
  public Result seckillVoucher(Long voucherId) throws Exception {
    //1-查询
    SeckillVoucher voucher = seckillVoucherService.getById(voucherId);

    //2,判断秒杀是否开始
    if(voucher.getBeginTime().isAfter(LocalDateTime.now())) {
      return Result.fail("秒杀尚未开始");
    }

    //3,判断秒杀是否结束
    if(voucher.getEndTime().isBefore(LocalDateTime.now())) {
      return Result.fail("秒杀已经结束");
    }

    //4,判断库存是否充足
    if(voucher.getStock() < 1) {
      return Result.fail("库存不足");
    }

    Long userId = UserHolder.getUser().getId();
    
    // 获取 Redisson 锁对象
    //SimpleRedisLock lock = new SimpleRedisLock("order:" + userId, stringRedisTemplate);
    RLock lock = redissonClient.getLock("lock:order:" + userId);

    // 尝试获取锁，参数：等待时间，时间单位
    boolean isLock = lock.tryLock(1200, TimeUnit.MILLISECONDS);

    if (!isLock) {
        // 获取锁失败
        return Result.fail("不能重复下单");
    }

    try {
        // 获取代理对象
        IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
        // 执行业务
        return proxy.createVoucherORder(voucherId);
    } finally {
        // 🚨 无论业务成功还是失败，必须在 finally 块里释放锁！
        lock.unlock();
    }
  }

  @Transactional 
  public Result createVoucherORder(Long voucherId) { 
    //不在方法上加synchronized：不同用户使用同一把锁（性能下降）。因此给每一个用户添加一把锁。
    //5,一人一单
    Long userId = UserHolder.getUser().getId();

    //5.1查询订单
    int count = query().eq("user_id", userId).eq("voucher_id", voucherId).count();

    //5.2判断是否存在
    if(count>0){
      return Result.fail("不能重复下单");
    }

    //6,扣减库存（查询同时修改）
    boolean success=seckillVoucherService.update()
      .setSql("stock = stock - 1")
      .eq("voucher_id", voucherId)
      .gt("stock", 0)
      .update();  //乐观锁

    if(!success) {
      return Result.fail("库存不足");
    }
    //7,创建订单
    VoucherOrder voucherOrder = new VoucherOrder();
    //订单ID（唯一：通过redisworker实现）
    long orderId = redisWorker.nextId("order");
    voucherOrder.setId(orderId);

    //用户ID
    voucherOrder.setUserId(userId);

    //代金券ID
    voucherOrder.setVoucherId(voucherId);

    save(voucherOrder);

    //7,返回订单id
    return Result.ok(orderId);
  }

}
