package com.teasmart.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.teasmart.common.BusinessException;
import com.teasmart.dto.CartDTO;
import com.teasmart.entity.*;
import com.teasmart.mapper.*;
import com.teasmart.vo.CartItemVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CartService {

    public static final int MAX_ITEM_QUANTITY = 99;

    private final CartItemMapper cartItemMapper;
    private final CartItemSpecMapper cartItemSpecMapper;
    private final ProductMapper productMapper;
    private final ProductSpecMapper productSpecMapper;
    private final UserMapper userMapper;

    public CartService(CartItemMapper cartItemMapper,
                       CartItemSpecMapper cartItemSpecMapper,
                       ProductMapper productMapper,
                       ProductSpecMapper productSpecMapper,
                       UserMapper userMapper) {
        this.cartItemMapper = cartItemMapper;
        this.cartItemSpecMapper = cartItemSpecMapper;
        this.productMapper = productMapper;
        this.productSpecMapper = productSpecMapper;
        this.userMapper = userMapper;
    }

    @Transactional
    public CartItemVO add(Long userId, CartDTO dto) {
        Integer qty = dto.getQuantity();
        if (qty == null || qty < 1 || qty > MAX_ITEM_QUANTITY) {
            throw BusinessException.badRequest("数量必须在1到99之间");
        }

        List<Long> specIds = dto.getSpecIds() != null ? dto.getSpecIds() : Collections.emptyList();
        validateSpecIdList(specIds);

        // 锁定用户行，串行化同一用户的购物车修改与下单操作
        userMapper.lockUserById(userId);

        Product product = productMapper.selectById(dto.getProductId());
        if (product == null
                || !Integer.valueOf(0).equals(product.getDeleted())
                || !Integer.valueOf(1).equals(product.getStatus())) {
            throw BusinessException.badRequest("商品不存在或已下架");
        }

        List<ProductSpec> selectedSpecs = validateSpecs(product.getId(), specIds);

        // 生成 specKey（排序后拼接）
        List<Long> sorted = new ArrayList<>(specIds);
        Collections.sort(sorted);
        String specKey = sorted.stream().map(String::valueOf).collect(Collectors.joining(","));

        // 检查是否已存在相同商品+规格的购物车项
        CartItem existing = cartItemMapper.selectOne(
                new LambdaQueryWrapper<CartItem>()
                        .eq(CartItem::getUserId, userId)
                        .eq(CartItem::getProductId, product.getId())
                        .eq(CartItem::getSpecKey, specKey));

        if (existing != null) {
            int mergedQty = existing.getQuantity() + qty;
            if (mergedQty > MAX_ITEM_QUANTITY) {
                throw BusinessException.badRequest("单件商品数量不能超过99");
            }
            existing.setQuantity(mergedQty);
            cartItemMapper.updateById(existing);
            return buildVO(existing, product, selectedSpecs);
        }

        CartItem item = new CartItem();
        item.setUserId(userId);
        item.setProductId(product.getId());
        item.setSpecKey(specKey);
        item.setQuantity(qty);
        cartItemMapper.insert(item);

        // 保存规格关联
        for (Long specId : sorted) {
            CartItemSpec cis = new CartItemSpec();
            cis.setCartItemId(item.getId());
            cis.setSpecId(specId);
            cartItemSpecMapper.insert(cis);
        }

        return buildVO(item, product, selectedSpecs);
    }

    public List<CartItemVO> list(Long userId) {
        List<CartItem> items = cartItemMapper.selectList(
                new LambdaQueryWrapper<CartItem>()
                        .eq(CartItem::getUserId, userId)
                        .orderByDesc(CartItem::getCreatedAt));
        if (items.isEmpty()) {
            return Collections.emptyList();
        }

        // 批量加载商品、购物车规格关联与规格定义，避免 1 + 3N 查询
        Set<Long> productIds = items.stream()
                .map(CartItem::getProductId)
                .collect(Collectors.toSet());
        Map<Long, Product> productMap = productMapper.selectBatchIds(productIds).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity(), (a, b) -> a));

        List<Long> itemIds = items.stream().map(CartItem::getId).collect(Collectors.toList());
        List<CartItemSpec> allCartSpecs = cartItemSpecMapper.selectList(
                new LambdaQueryWrapper<CartItemSpec>().in(CartItemSpec::getCartItemId, itemIds));
        Map<Long, List<CartItemSpec>> cartSpecsByItem = allCartSpecs.stream()
                .collect(Collectors.groupingBy(CartItemSpec::getCartItemId));

        Set<Long> allSpecIds = allCartSpecs.stream()
                .map(CartItemSpec::getSpecId)
                .collect(Collectors.toSet());
        Map<Long, ProductSpec> specMap = allSpecIds.isEmpty()
                ? Collections.emptyMap()
                : productSpecMapper.selectBatchIds(allSpecIds).stream()
                        .collect(Collectors.toMap(ProductSpec::getId, Function.identity(), (a, b) -> a));

        return items.stream().map(item -> {
            Product product = productMap.get(item.getProductId());
            List<ProductSpec> specs = cartSpecsByItem.getOrDefault(item.getId(), Collections.emptyList())
                    .stream()
                    .map(cis -> specMap.get(cis.getSpecId()))
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(ProductSpec::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                    .collect(Collectors.toList());
            return buildVO(item, product, specs);
        }).collect(Collectors.toList());
    }

    @Transactional
    public void updateQuantity(Long cartItemId, Long userId, Integer quantity) {
        if (quantity == null || quantity < 1 || quantity > MAX_ITEM_QUANTITY) {
            throw BusinessException.badRequest("数量必须在1到99之间");
        }
        userMapper.lockUserById(userId);
        CartItem item = cartItemMapper.selectById(cartItemId);
        if (item == null || !item.getUserId().equals(userId)) {
            throw BusinessException.notFound("购物车项不存在");
        }
        item.setQuantity(quantity);
        cartItemMapper.updateById(item);
    }

    @Transactional
    public void deleteItem(Long cartItemId, Long userId) {
        userMapper.lockUserById(userId);
        CartItem item = cartItemMapper.selectById(cartItemId);
        if (item == null || !item.getUserId().equals(userId)) {
            throw BusinessException.notFound("购物车项不存在");
        }
        cartItemSpecMapper.delete(
                new LambdaQueryWrapper<CartItemSpec>().eq(CartItemSpec::getCartItemId, cartItemId));
        cartItemMapper.deleteById(cartItemId);
    }

    @Transactional
    public void clear(Long userId) {
        userMapper.lockUserById(userId);
        List<CartItem> items = cartItemMapper.selectList(
                new LambdaQueryWrapper<CartItem>().eq(CartItem::getUserId, userId));
        if (items.isEmpty()) {
            return;
        }
        List<Long> itemIds = items.stream().map(CartItem::getId).collect(Collectors.toList());
        cartItemSpecMapper.delete(
                new LambdaQueryWrapper<CartItemSpec>().in(CartItemSpec::getCartItemId, itemIds));
        cartItemMapper.delete(
                new LambdaQueryWrapper<CartItem>().in(CartItem::getId, itemIds));
    }

    private void validateSpecIdList(List<Long> specIds) {
        Set<Long> seen = new HashSet<>();
        for (Long specId : specIds) {
            if (specId == null || !seen.add(specId)) {
                throw BusinessException.badRequest("规格重复或无效");
            }
        }
    }

    private List<ProductSpec> validateSpecs(Long productId, List<Long> specIds) {
        if (specIds.isEmpty()) return Collections.emptyList();

        List<ProductSpec> specs = productSpecMapper.selectList(
                new LambdaQueryWrapper<ProductSpec>()
                        .eq(ProductSpec::getProductId, productId)
                        .eq(ProductSpec::getDeleted, 0));
        Map<Long, ProductSpec> validMap = specs.stream()
                .collect(Collectors.toMap(ProductSpec::getId, Function.identity()));

        List<ProductSpec> selected = new ArrayList<>(specIds.size());
        for (Long specId : specIds) {
            ProductSpec spec = validMap.get(specId);
            if (spec == null) {
                throw BusinessException.badRequest("规格ID " + specId + " 不属于该商品");
            }
            selected.add(spec);
        }

        // 检查每个 spec_type 最多选一个
        Map<String, Long> typeCount = selected.stream()
                .collect(Collectors.groupingBy(ProductSpec::getSpecType, Collectors.counting()));
        for (var entry : typeCount.entrySet()) {
            if (entry.getValue() > 1) {
                throw BusinessException.badRequest("每种规格类型最多选择一个");
            }
        }

        selected.sort(Comparator.comparing(ProductSpec::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        return selected;
    }

    private CartItemVO buildVO(CartItem item, Product product, List<ProductSpec> specs) {
        CartItemVO vo = new CartItemVO();
        vo.setId(item.getId());
        vo.setProductId(item.getProductId());
        vo.setQuantity(item.getQuantity());

        if (product != null) {
            vo.setProductName(product.getName());
            vo.setImage(product.getImage());
            vo.setUnitPrice(product.getPrice());
        }

        if (specs != null && !specs.isEmpty()) {
            String specInfo = specs.stream()
                    .map(ProductSpec::getSpecName)
                    .collect(Collectors.joining(" / "));
            vo.setSpecInfo(specInfo);

            BigDecimal specDiff = specs.stream()
                    .map(s -> s.getPriceDiff() != null ? s.getPriceDiff() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (product != null) {
                vo.setUnitPrice(product.getPrice().add(specDiff));
            }
        }

        if (vo.getUnitPrice() != null) {
            vo.setSubtotal(vo.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
        }

        return vo;
    }
}
