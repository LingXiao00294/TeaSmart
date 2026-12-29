package com.teasmart.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.teasmart.common.BusinessException;
import com.teasmart.entity.*;
import com.teasmart.mapper.*;
import com.teasmart.vo.OrderVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderMapper orderMapper;
    @Mock
    private OrderItemMapper orderItemMapper;
    @Mock
    private CartItemMapper cartItemMapper;
    @Mock
    private CartItemSpecMapper cartItemSpecMapper;
    @Mock
    private ProductMapper productMapper;
    @Mock
    private ProductSpecMapper productSpecMapper;
    @Mock
    private UserMapper userMapper;

    @InjectMocks
    private OrderService orderService;

    private Product activeProduct;
    private ProductSpec activeSpec;
    private CartItem cartItem;
    private CartItemSpec cartItemSpec;

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Order.class);
        TableInfoHelper.initTableInfo(assistant, OrderItem.class);
        TableInfoHelper.initTableInfo(assistant, CartItem.class);
        TableInfoHelper.initTableInfo(assistant, CartItemSpec.class);
        TableInfoHelper.initTableInfo(assistant, Product.class);
        TableInfoHelper.initTableInfo(assistant, ProductSpec.class);
    }

    @BeforeEach
    void setUp() {
        activeProduct = new Product();
        activeProduct.setId(10L);
        activeProduct.setName("生椰拿铁");
        activeProduct.setPrice(new BigDecimal("11.00"));
        activeProduct.setStatus(1);
        activeProduct.setDeleted(0);

        activeSpec = new ProductSpec();
        activeSpec.setId(101L);
        activeSpec.setProductId(10L);
        activeSpec.setSpecType("cup_size");
        activeSpec.setSpecName("大杯");
        activeSpec.setPriceDiff(new BigDecimal("3.00"));
        activeSpec.setDeleted(0);

        cartItem = new CartItem();
        cartItem.setId(201L);
        cartItem.setUserId(1L);
        cartItem.setProductId(10L);
        cartItem.setQuantity(2);

        cartItemSpec = new CartItemSpec();
        cartItemSpec.setCartItemId(201L);
        cartItemSpec.setSpecId(101L);
    }

    @Test
    @DisplayName("下单拒绝已下架或已删除的商品")
    void createRejectsOffShelfOrDeletedProduct() {
        activeProduct.setStatus(0);
        when(cartItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItem));
        when(productMapper.selectBatchIds(any())).thenReturn(List.of(activeProduct));
        when(cartItemSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        assertThatThrownBy(() -> orderService.create(1L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已下架或不存在");

        verify(userMapper).lockUserById(1L);
        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    @DisplayName("下单拒绝已软删除的商品规格")
    void createRejectsDeletedSpec() {
        activeSpec.setDeleted(1);
        when(cartItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItem));
        when(productMapper.selectBatchIds(any())).thenReturn(List.of(activeProduct));
        when(cartItemSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItemSpec));
        when(productSpecMapper.selectBatchIds(any())).thenReturn(List.of(activeSpec));

        assertThatThrownBy(() -> orderService.create(1L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("规格已变更");

        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    @DisplayName("下单拒绝非正数数量的购物车项")
    void createRejectsNonPositiveQuantity() {
        cartItem.setQuantity(0);
        when(cartItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItem));
        when(productMapper.selectBatchIds(any())).thenReturn(List.of(activeProduct));
        when(cartItemSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        assertThatThrownBy(() -> orderService.create(1L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品数量无效");

        verify(orderMapper, never()).insert(any(Order.class));
    }

    @Test
    @DisplayName("下单成功：填充 createdAt、计算总价并仅删除消费的购物车项 ID")
    void createPopulatesCreatedAtAndDeletesOnlyConsumedCartIds() {
        when(cartItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItem));
        when(productMapper.selectBatchIds(any())).thenReturn(List.of(activeProduct));
        when(cartItemSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cartItemSpec));
        when(productSpecMapper.selectBatchIds(any())).thenReturn(List.of(activeSpec));
        doAnswer(inv -> {
            Order o = inv.getArgument(0);
            o.setId(500L);
            return 1;
        }).when(orderMapper).insert(any(Order.class));

        OrderVO vo = orderService.create(1L, "少冰");

        verify(userMapper).lockUserById(1L);
        assertThat(vo.getId()).isEqualTo(500L);
        assertThat(vo.getTotalAmount()).isEqualByComparingTo("28.00");
        assertThat(vo.getCreatedAt()).isNotNull();
        assertThat(vo.getItems()).hasSize(1);
        assertThat(vo.getItems().get(0).getSpecInfo()).isEqualTo("大杯");

        // 确认仅按 consumedIds 删除，而不是 user_id = ? 全清
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<CartItem>> deleteCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(cartItemMapper).delete(deleteCaptor.capture());
        String sqlSegment = deleteCaptor.getValue().getSqlSegment();
        assertThat(sqlSegment).contains("id IN").doesNotContain("user_id");
    }

    @Test
    @DisplayName("支付订单使用条件原子更新并写入 paid_at")
    void payUsesAtomicConditionalUpdateAndSetsPaidAt() {
        Order order = new Order();
        order.setId(500L);
        order.setUserId(1L);
        order.setStatus(0);
        order.setTotalAmount(new BigDecimal("28.00"));

        when(orderMapper.selectById(500L)).thenReturn(order);
        when(orderMapper.update(eq(null), any(LambdaUpdateWrapper.class))).thenReturn(1);
        when(orderItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        OrderVO vo = orderService.pay(500L, 1L);

        assertThat(vo.getStatus()).isEqualTo(1);
        assertThat(order.getPaidAt()).isNotNull();
        verify(orderMapper, never()).updateById(any(Order.class));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<Order>> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(orderMapper).update(eq(null), captor.capture());
        assertThat(captor.getValue().getSqlSet()).contains("paid_at").contains("updated_at");
    }

    @Test
    @DisplayName("支付并发冲突（影响行数为 0）抛出 409 冲突")
    void payConcurrentModificationThrowsConflict() {
        Order order = new Order();
        order.setId(500L);
        order.setUserId(1L);
        order.setStatus(0);

        when(orderMapper.selectById(500L)).thenReturn(order);
        when(orderMapper.update(eq(null), any(LambdaUpdateWrapper.class))).thenReturn(0);

        assertThatThrownBy(() -> orderService.pay(500L, 1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409))
                .hasMessageContaining("订单状态已变更");
    }

    @Test
    @DisplayName("取消订单并发冲突抛出 409 冲突")
    void cancelConcurrentModificationThrowsConflict() {
        Order order = new Order();
        order.setId(500L);
        order.setUserId(1L);
        order.setStatus(0);

        when(orderMapper.selectById(500L)).thenReturn(order);
        when(orderMapper.update(eq(null), any(LambdaUpdateWrapper.class))).thenReturn(0);

        assertThatThrownBy(() -> orderService.cancel(500L, 1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409));
    }

    @Test
    @DisplayName("后台更新订单状态拒绝 null 状态并安全格式化未知状态码")
    void updateStatusRejectsNullAndUnknownStatus() {
        assertThatThrownBy(() -> orderService.updateStatus(500L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("状态不能为空");

        Order order = new Order();
        order.setId(500L);
        order.setStatus(1);
        when(orderMapper.selectById(500L)).thenReturn(order);

        assertThatThrownBy(() -> orderService.updateStatus(500L, 99))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("99")
                .hasMessageNotContaining("null");
    }

    @Test
    @DisplayName("用户订单列表批量加载所有订单明细，避免 N+1 查询")
    void listByUserBatchLoadsOrderItems() {
        Order o1 = new Order();
        o1.setId(1L);
        o1.setStatus(1);
        Order o2 = new Order();
        o2.setId(2L);
        o2.setStatus(2);

        OrderItem item1 = new OrderItem();
        item1.setOrderId(1L);
        item1.setPrice(new BigDecimal("10.00"));
        item1.setQuantity(1);

        OrderItem item2 = new OrderItem();
        item2.setOrderId(2L);
        item2.setPrice(new BigDecimal("12.00"));
        item2.setQuantity(2);

        when(orderMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(o1, o2));
        when(orderItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(item1, item2));

        List<OrderVO> list = orderService.listByUser(1L, null);

        assertThat(list).hasSize(2);
        assertThat(list.get(0).getItems()).hasSize(1);
        assertThat(list.get(1).getItems()).hasSize(1);
        verify(orderItemMapper, times(1)).selectList(any(LambdaQueryWrapper.class));
    }
}
