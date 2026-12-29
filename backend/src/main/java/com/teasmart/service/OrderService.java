package com.teasmart.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.teasmart.common.BusinessException;
import com.teasmart.entity.*;
import com.teasmart.mapper.*;
import com.teasmart.vo.OrderItemVO;
import com.teasmart.vo.OrderVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private static final Map<Integer, String> STATUS_TEXT = Map.of(
            0, "待支付", 1, "已支付", 2, "制作中", 3, "已完成", 4, "已取消");

    private static final Map<Integer, Set<Integer>> ALLOWED_TRANSITIONS = Map.of(
            0, Set.of(1, 4),  // 待支付 → 已支付/已取消
            1, Set.of(2),     // 已支付 → 制作中
            2, Set.of(3)      // 制作中 → 已完成
    );

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final CartItemMapper cartItemMapper;
    private final CartItemSpecMapper cartItemSpecMapper;
    private final ProductMapper productMapper;
    private final ProductSpecMapper productSpecMapper;
    private final UserMapper userMapper;

    private static final AtomicLong ORDER_SEQ = new AtomicLong(System.currentTimeMillis() % 10000);

    public OrderService(OrderMapper orderMapper,
                        OrderItemMapper orderItemMapper,
                        CartItemMapper cartItemMapper,
                        CartItemSpecMapper cartItemSpecMapper,
                        ProductMapper productMapper,
                        ProductSpecMapper productSpecMapper,
                        UserMapper userMapper) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.cartItemMapper = cartItemMapper;
        this.cartItemSpecMapper = cartItemSpecMapper;
        this.productMapper = productMapper;
        this.productSpecMapper = productSpecMapper;
        this.userMapper = userMapper;
    }

    @Transactional
    public OrderVO create(Long userId, String remark) {
        // 锁定用户行，串行化同一用户的下单与购物车修改
        userMapper.lockUserById(userId);

        List<CartItem> cartItems = cartItemMapper.selectList(
                new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId));
        if (cartItems.isEmpty()) {
            throw BusinessException.badRequest("购物车为空");
        }

        List<Long> consumedIds = cartItems.stream().map(CartItem::getId).collect(Collectors.toList());

        // 批量加载商品、购物车规格与商品规格
        Set<Long> productIds = cartItems.stream().map(CartItem::getProductId).collect(Collectors.toSet());
        Map<Long, Product> productMap = productMapper.selectBatchIds(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));

        List<CartItemSpec> allCartSpecs = cartItemSpecMapper.selectList(
                new LambdaQueryWrapper<CartItemSpec>().in(CartItemSpec::getCartItemId, consumedIds));
        Map<Long, List<CartItemSpec>> cartSpecsByItem = allCartSpecs.stream()
                .collect(Collectors.groupingBy(CartItemSpec::getCartItemId));

        Set<Long> allSpecIds = allCartSpecs.stream().map(CartItemSpec::getSpecId).collect(Collectors.toSet());
        Map<Long, ProductSpec> specMap = allSpecIds.isEmpty()
                ? Collections.emptyMap()
                : productSpecMapper.selectBatchIds(allSpecIds).stream()
                        .collect(Collectors.toMap(ProductSpec::getId, Function.identity(), (a, b) -> a));

        // 生成订单号
        String orderNo = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%04d", ORDER_SEQ.incrementAndGet() % 10000);

        BigDecimal totalAmount = BigDecimal.ZERO;
        List<OrderItem> orderItems = new ArrayList<>(cartItems.size());

        for (CartItem ci : cartItems) {
            if (ci.getQuantity() == null || ci.getQuantity() <= 0) {
                throw BusinessException.badRequest("商品数量无效");
            }

            Product product = productMap.get(ci.getProductId());
            if (product == null
                    || !Integer.valueOf(0).equals(product.getDeleted())
                    || !Integer.valueOf(1).equals(product.getStatus())) {
                String label = (product != null && product.getName() != null)
                        ? product.getName()
                        : String.valueOf(ci.getProductId());
                throw BusinessException.badRequest("商品「" + label + "」已下架或不存在");
            }

            List<CartItemSpec> itemCartSpecs = cartSpecsByItem.getOrDefault(ci.getId(), Collections.emptyList());
            List<ProductSpec> specs = new ArrayList<>(itemCartSpecs.size());
            for (CartItemSpec cis : itemCartSpecs) {
                ProductSpec spec = specMap.get(cis.getSpecId());
                if (spec == null
                        || !Integer.valueOf(0).equals(spec.getDeleted())
                        || (spec.getProductId() != null && !product.getId().equals(spec.getProductId()))) {
                    throw BusinessException.badRequest("商品「" + product.getName() + "」规格已变更，请重新选择");
                }
                specs.add(spec);
            }
            specs.sort(Comparator.comparing(ProductSpec::getId, Comparator.nullsLast(Comparator.naturalOrder())));

            String specInfo = specs.stream()
                    .map(ProductSpec::getSpecName)
                    .collect(Collectors.joining(" / "));
            BigDecimal specDiff = specs.stream()
                    .map(s -> s.getPriceDiff() != null ? s.getPriceDiff() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal basePrice = product.getPrice() != null ? product.getPrice() : BigDecimal.ZERO;
            BigDecimal unitPrice = basePrice.add(specDiff);
            if (unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                throw BusinessException.badRequest("商品价格异常");
            }

            BigDecimal subtotal = unitPrice.multiply(BigDecimal.valueOf(ci.getQuantity()));
            totalAmount = totalAmount.add(subtotal);

            OrderItem oi = new OrderItem();
            oi.setProductId(product.getId());
            oi.setProductName(product.getName());
            oi.setSpecInfo(specInfo);
            oi.setPrice(unitPrice);
            oi.setQuantity(ci.getQuantity());
            orderItems.add(oi);
        }

        if (totalAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw BusinessException.badRequest("订单金额异常");
        }

        LocalDateTime now = LocalDateTime.now();
        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(userId);
        order.setTotalAmount(totalAmount);
        order.setStatus(0);
        order.setRemark(remark);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        orderMapper.insert(order);

        for (OrderItem oi : orderItems) {
            oi.setOrderId(order.getId());
            orderItemMapper.insert(oi);
        }

        // 仅删除本次下单实际消费的购物车项及其规格关联，避免误删并发新增项
        cartItemSpecMapper.delete(
                new LambdaQueryWrapper<CartItemSpec>().in(CartItemSpec::getCartItemId, consumedIds));
        cartItemMapper.delete(
                new LambdaQueryWrapper<CartItem>().in(CartItem::getId, consumedIds));

        return toVO(order, orderItems);
    }

    @Transactional
    public OrderVO pay(Long orderId, Long userId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw BusinessException.notFound("订单不存在");
        }
        Integer currentStatus = order.getStatus();
        checkTransition(currentStatus, 1);

        LocalDateTime now = LocalDateTime.now();
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .eq(Order::getStatus, currentStatus)
                .set(Order::getStatus, 1)
                .set(Order::getPaidAt, now)
                .set(Order::getUpdatedAt, now));
        if (updated == 0) {
            throw BusinessException.conflict("订单状态已变更，请刷新后重试");
        }

        order.setStatus(1);
        order.setPaidAt(now);
        order.setUpdatedAt(now);
        return toVO(order);
    }

    @Transactional
    public OrderVO cancel(Long orderId, Long userId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw BusinessException.notFound("订单不存在");
        }
        Integer currentStatus = order.getStatus();
        checkTransition(currentStatus, 4);

        LocalDateTime now = LocalDateTime.now();
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .eq(Order::getStatus, currentStatus)
                .set(Order::getStatus, 4)
                .set(Order::getUpdatedAt, now));
        if (updated == 0) {
            throw BusinessException.conflict("订单状态已变更，请刷新后重试");
        }

        order.setStatus(4);
        order.setUpdatedAt(now);
        return toVO(order);
    }

    public List<OrderVO> listByUser(Long userId, Integer status) {
        LambdaQueryWrapper<Order> qw = new LambdaQueryWrapper<Order>()
                .eq(Order::getUserId, userId)
                .orderByDesc(Order::getCreatedAt);
        if (status != null) {
            qw.eq(Order::getStatus, status);
        }
        List<Order> orders = orderMapper.selectList(qw);
        if (orders.isEmpty()) {
            return Collections.emptyList();
        }

        List<Long> orderIds = orders.stream().map(Order::getId).collect(Collectors.toList());
        List<OrderItem> allItems = orderItemMapper.selectList(
                new LambdaQueryWrapper<OrderItem>().in(OrderItem::getOrderId, orderIds));
        Map<Long, List<OrderItem>> itemsByOrderId = allItems.stream()
                .collect(Collectors.groupingBy(OrderItem::getOrderId));

        return orders.stream()
                .map(o -> toVO(o, itemsByOrderId.getOrDefault(o.getId(), Collections.emptyList())))
                .collect(Collectors.toList());
    }

    public OrderVO getDetail(Long orderId, Long userId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw BusinessException.notFound("订单不存在");
        }
        return toVO(order);
    }

    public Page<Order> listAdmin(Integer status, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        LambdaQueryWrapper<Order> qw = new LambdaQueryWrapper<Order>()
                .orderByDesc(Order::getCreatedAt);
        if (status != null) {
            qw.eq(Order::getStatus, status);
        }
        return orderMapper.selectPage(new Page<>(safePage, safeSize), qw);
    }

    @Transactional
    public OrderVO updateStatus(Long orderId, Integer newStatus) {
        if (newStatus == null) {
            throw BusinessException.badRequest("状态不能为空");
        }
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        Integer currentStatus = order.getStatus();
        checkTransition(currentStatus, newStatus);

        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<Order> wrapper = new LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .eq(Order::getStatus, currentStatus)
                .set(Order::getStatus, newStatus)
                .set(Order::getUpdatedAt, now);
        if (Integer.valueOf(1).equals(newStatus)) {
            wrapper.set(Order::getPaidAt, now);
        }

        int updated = orderMapper.update(null, wrapper);
        if (updated == 0) {
            throw BusinessException.conflict("订单状态已变更，请刷新后重试");
        }

        order.setStatus(newStatus);
        if (Integer.valueOf(1).equals(newStatus)) {
            order.setPaidAt(now);
        }
        order.setUpdatedAt(now);
        return toVO(order);
    }

    private void checkTransition(Integer from, Integer to) {
        if (to == null) {
            throw BusinessException.badRequest("状态不能为空");
        }
        Set<Integer> allowed = from == null ? Set.of() : ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(to)) {
            throw BusinessException.badRequest(
                    "不允许从「" + STATUS_TEXT.getOrDefault(from, String.valueOf(from))
                            + "」变更为「" + STATUS_TEXT.getOrDefault(to, String.valueOf(to)) + "」");
        }
    }

    private OrderVO toVO(Order order) {
        List<OrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, order.getId()));
        return toVO(order, items);
    }

    private OrderVO toVO(Order order, List<OrderItem> items) {
        OrderVO vo = new OrderVO();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setTotalAmount(order.getTotalAmount());
        vo.setStatus(order.getStatus());
        vo.setStatusText(STATUS_TEXT.getOrDefault(order.getStatus(), "未知"));
        vo.setRemark(order.getRemark());
        vo.setCreatedAt(order.getCreatedAt());
        vo.setItems(items.stream().map(this::toItemVO).collect(Collectors.toList()));
        return vo;
    }

    private OrderItemVO toItemVO(OrderItem item) {
        OrderItemVO vo = new OrderItemVO();
        vo.setProductId(item.getProductId());
        vo.setProductName(item.getProductName());
        vo.setSpecInfo(item.getSpecInfo());
        vo.setPrice(item.getPrice());
        vo.setQuantity(item.getQuantity());
        vo.setSubtotal(item.getPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
        return vo;
    }
}
