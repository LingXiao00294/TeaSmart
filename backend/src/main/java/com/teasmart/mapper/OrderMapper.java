package com.teasmart.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.teasmart.entity.Order;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Mapper
public interface OrderMapper extends BaseMapper<Order> {

    @Select("SELECT COALESCE(SUM(total_amount), 0) FROM tea_order WHERE status IN (1, 2, 3) AND COALESCE(paid_at, created_at) >= #{since}")
    BigDecimal sumPaidSalesSince(@Param("since") LocalDateTime since);

    @Select("SELECT COUNT(*) FROM tea_order WHERE status IN (1, 2, 3) AND COALESCE(paid_at, created_at) >= #{since}")
    Long countPaidOrdersSince(@Param("since") LocalDateTime since);
}
