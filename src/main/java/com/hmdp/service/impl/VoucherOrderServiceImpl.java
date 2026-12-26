package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.Voucher;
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
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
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

  private static final DefaultRedisScript<Long> SECKILL_SCRIPT;

  static{
    SECKILL_SCRIPT = new DefaultRedisScript<>();
    SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
    SECKILL_SCRIPT.setResultType(Long.class);
  }

  //阻塞队列
  private  BlockingQueue <VoucherOrder> orderTasks=new ArrayBlockingQueue<>(1024*1024);

  //线程池
  private static final ExecutorService SECKILL_ORDER_EXECUTOR= Executors.newSingleThreadExecutor();
  
  //当前类初始化完成之后执行
  @PostConstruct 
  private void init(){
    SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
  }

  private class VoucherOrderHandler implements Runnable{
    @Override 
    public void run() {
      while(true){
        
        try {
          //1-获取队列中订单信息
          VoucherOrder voucher = orderTasks.take();

          //2-创建订单
          handleVoucherOrder(voucher);

        } catch (Exception e) {
          e.printStackTrace();
        };
      }
    }
  }

  private void handleVoucherOrder(VoucherOrder voucherorder) {
    //1,获取用户ID
    Long userId = voucherorder.getUserId();

    //2，创建锁对象
    RLock lock = redissonClient.getLock("seckill:stock:" + userId);

    //3,判断是否获取成功
    boolean isLock = lock.tryLock();

    if (!isLock) {
        log.error("不允许重复下单");
        return ;
    }

    try {
        // 获取代理对象
        IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
        // 执行业务
        proxy.createVoucherORder(voucherorder);
    } finally {
        lock.unlock();
    }
  }

  private IVoucherOrderService proxy;
  @Override
  public Result seckillVoucher(Long voucherId) throws Exception {
    Long userId=UserHolder.getUser().getId();

    //1-执行lua脚本
    Long result=stringRedisTemplate.execute(
      SECKILL_SCRIPT,
      Collections.emptyList(),
      voucherId.toString(),userId.toString()
    );

    //2,判断结果
    int r=result.intValue();
    //2.1不为0，没有资格
    if(r!=0){
      return Result.fail(r==1?"库存不足":"不能重复下单");
    }
    
    //2.2为0，有资格，把下单信息保存到阻塞队列中
    long orderId=redisWorker.nextId("order");

    VoucherOrder voucherOrder=new VoucherOrder();
    voucherOrder.setId(orderId);
    voucherOrder.setUserId(userId);
    voucherOrder.setVoucherId(voucherId);

    //放入阻塞队列
    orderTasks.add(voucherOrder);

    //3，获取代理对象
    proxy = (IVoucherOrderService) AopContext.currentProxy();

    //3,返回订单id
    return Result.ok(orderId);
  }



    
  // @Override
  // public Result seckillVoucher(Long voucherId) throws Exception {
  //   //1-查询
  //   SeckillVoucher voucher = seckillVoucherService.getById(voucherId);

  //   //2,判断秒杀是否开始
  //   if(voucher.getBeginTime().isAfter(LocalDateTime.now())) {
  //     return Result.fail("秒杀尚未开始");
  //   }

  //   //3,判断秒杀是否结束
  //   if(voucher.getEndTime().isBefore(LocalDateTime.now())) {
  //     return Result.fail("秒杀已经结束");
  //   }

  //   //4,判断库存是否充足
  //   if(voucher.getStock() < 1) {
  //     return Result.fail("库存不足");
  //   }

  //   Long userId = UserHolder.getUser().getId();
    
  //   // 获取 Redisson 锁对象
  //   //SimpleRedisLock lock = new SimpleRedisLock("order:" + userId, stringRedisTemplate);
  //   RLock lock = redissonClient.getLock("lock:order:" + userId);

  //   // 尝试获取锁，参数：等待时间，时间单位
  //   boolean isLock = lock.tryLock(1200, TimeUnit.MILLISECONDS);

  //   if (!isLock) {
  //       // 获取锁失败
  //       return Result.fail("不能重复下单");
  //   }

  //   try {
  //       // 获取代理对象
  //       IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
  //       // 执行业务
  //       return proxy.createVoucherORder(voucherId);
  //   } finally {
  //       // 🚨 无论业务成功还是失败，必须在 finally 块里释放锁！
  //       lock.unlock();
  //   }
  // }




  @Transactional 
  public void createVoucherORder(VoucherOrder voucherOrder) { 
    //不在方法上加synchronized：不同用户使用同一把锁（性能下降）。因此给每一个用户添加一把锁。
    //5,一人一单
    Long userId = voucherOrder.getUserId();

    //5.1查询订单
    int count = query().eq("user_id", userId).eq("voucher_id",voucherOrder.getVoucherId()).count();

    //5.2判断是否存在
    if(count>0){
      log.error("用户已经购买");
      return ;
    }

    //6,扣减库存（查询同时修改）
    boolean success=seckillVoucherService.update()
      .setSql("stock = stock - 1")
      .eq("voucher_id", voucherOrder.getVoucherId())
      .gt("stock", 0)
      .update();  //乐观锁

    if(!success) {
      log.error("库存扣减失败");
      return ;
    }

    save(voucherOrder);
  }

}
