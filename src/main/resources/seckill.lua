-- 1,参数列表
-- 1.1优惠券id
local voucherId=ARG[1]
-- 1.2用户id
local userId=ARG[2]

-- 2,数据key
-- 2.1库存key
local stockKey="seckill:stock:"..voucherId

--2.2订单key
local stockKey="seckill:order:"..voucherId

-- 3,业务逻辑
-- 3.1判断库存是否充足
if(tonumber(redis.call('get', stockKey))<=0) then
  -- 3.2库存不足，返回1
  return 1
end

-- 3.2判断用户是否下单
if(redis.call('sismember', stockKey, userId)==1) then
  -- 3.3已经下单，返回2
  return 2

end

-- 3.4扣减库存
redis.call('incrby', stockKey, -1)

-- 3.5保存用户
redis.call('sadd', stockKey, userId)

-- 3.6返回1
return 0