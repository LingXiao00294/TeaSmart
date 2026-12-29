package com.teasmart.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.teasmart.common.BusinessException;
import com.teasmart.dto.CartDTO;
import com.teasmart.entity.CartItem;
import com.teasmart.entity.CartItemSpec;
import com.teasmart.entity.Product;
import com.teasmart.entity.ProductSpec;
import com.teasmart.mapper.CartItemMapper;
import com.teasmart.mapper.CartItemSpecMapper;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.mapper.ProductSpecMapper;
import com.teasmart.mapper.UserMapper;
import com.teasmart.vo.CartItemVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CartServiceTest {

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
    private CartService cartService;

    private Product activeProduct;
    private ProductSpec largeCupSpec;

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, CartItem.class);
        TableInfoHelper.initTableInfo(assistant, CartItemSpec.class);
        TableInfoHelper.initTableInfo(assistant, Product.class);
        TableInfoHelper.initTableInfo(assistant, ProductSpec.class);
    }

    @BeforeEach
    void setUp() {
        activeProduct = new Product();
        activeProduct.setId(10L);
        activeProduct.setName("珍珠奶茶");
        activeProduct.setPrice(new BigDecimal("10.00"));
        activeProduct.setStatus(1);
        activeProduct.setDeleted(0);

        largeCupSpec = new ProductSpec();
        largeCupSpec.setId(101L);
        largeCupSpec.setProductId(10L);
        largeCupSpec.setSpecType("cup_size");
        largeCupSpec.setSpecName("大杯");
        largeCupSpec.setPriceDiff(new BigDecimal("2.00"));
        largeCupSpec.setDeleted(0);
    }

    @Test
    @DisplayName("加入购物车拒绝 null/0/负数/超99 数量")
    void addRejectsInvalidQuantities() {
        for (Integer badQty : Arrays.asList(null, 0, -1, 100)) {
            CartDTO dto = new CartDTO();
            dto.setProductId(10L);
            dto.setQuantity(badQty);

            assertThatThrownBy(() -> cartService.add(1L, dto))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("数量必须在1到99之间");
        }
        verify(userMapper, never()).lockUserById(any());
    }

    @Test
    @DisplayName("修改购物车数量拒绝 null/0/负数/超99")
    void updateQuantityRejectsInvalidQuantities() {
        for (Integer badQty : Arrays.asList(null, 0, -5, 100)) {
            assertThatThrownBy(() -> cartService.updateQuantity(5L, 1L, badQty))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("数量必须在1到99之间");
        }
        verify(userMapper, never()).lockUserById(any());
    }

    @Test
    @DisplayName("加入购物车拒绝重复或含 null 的 specIds")
    void addRejectsDuplicateOrNullSpecIds() {
        CartDTO dupDto = new CartDTO();
        dupDto.setProductId(10L);
        dupDto.setQuantity(1);
        dupDto.setSpecIds(List.of(101L, 101L));

        assertThatThrownBy(() -> cartService.add(1L, dupDto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("规格重复或无效");

        CartDTO nullElemDto = new CartDTO();
        nullElemDto.setProductId(10L);
        nullElemDto.setQuantity(1);
        nullElemDto.setSpecIds(Arrays.asList(101L, null));

        assertThatThrownBy(() -> cartService.add(1L, nullElemDto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("规格重复或无效");
    }

    @Test
    @DisplayName("加入购物车拒绝已下架或已删除商品")
    void addRejectsOffShelfOrDeletedProduct() {
        Product offShelf = new Product();
        offShelf.setId(10L);
        offShelf.setStatus(0);
        offShelf.setDeleted(0);

        CartDTO dto = new CartDTO();
        dto.setProductId(10L);
        dto.setQuantity(1);

        when(productMapper.selectById(10L)).thenReturn(offShelf);

        assertThatThrownBy(() -> cartService.add(1L, dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在或已下架");

        verify(userMapper).lockUserById(1L);
    }

    @Test
    @DisplayName("加入新商品到购物车时加用户行锁并保存项与规格")
    void addNewItemLocksUserAndInserts() {
        CartDTO dto = new CartDTO();
        dto.setProductId(10L);
        dto.setQuantity(2);
        dto.setSpecIds(List.of(101L));

        when(productMapper.selectById(10L)).thenReturn(activeProduct);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(largeCupSpec));
        when(cartItemMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        doAnswer(inv -> {
            CartItem ci = inv.getArgument(0);
            ci.setId(50L);
            return 1;
        }).when(cartItemMapper).insert(any(CartItem.class));

        CartItemVO vo = cartService.add(1L, dto);

        verify(userMapper).lockUserById(1L);
        verify(cartItemMapper).insert(any(CartItem.class));
        verify(cartItemSpecMapper).insert(any(CartItemSpec.class));
        assertThat(vo.getUnitPrice()).isEqualByComparingTo("12.00");
        assertThat(vo.getSubtotal()).isEqualByComparingTo("24.00");
        assertThat(vo.getSpecInfo()).isEqualTo("大杯");
    }

    @Test
    @DisplayName("合并已有购物车项超过99件时拒绝")
    void addMergeOverflowRejected() {
        CartDTO dto = new CartDTO();
        dto.setProductId(10L);
        dto.setQuantity(10);
        dto.setSpecIds(List.of(101L));

        CartItem existing = new CartItem();
        existing.setId(50L);
        existing.setUserId(1L);
        existing.setProductId(10L);
        existing.setSpecKey("101");
        existing.setQuantity(95);

        when(productMapper.selectById(10L)).thenReturn(activeProduct);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(largeCupSpec));
        when(cartItemMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existing);

        assertThatThrownBy(() -> cartService.add(1L, dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("单件商品数量不能超过99");

        verify(cartItemMapper, never()).updateById(any(CartItem.class));
    }

    @Test
    @DisplayName("删除购物车项时加用户行锁并先删规格再删项")
    void deleteItemLocksUserAndDeletes() {
        CartItem existing = new CartItem();
        existing.setId(50L);
        existing.setUserId(1L);
        when(cartItemMapper.selectById(50L)).thenReturn(existing);

        cartService.deleteItem(50L, 1L);

        verify(userMapper).lockUserById(1L);
        verify(cartItemSpecMapper).delete(any(LambdaQueryWrapper.class));
        verify(cartItemMapper).deleteById(50L);
    }

    @Test
    @DisplayName("查询购物车列表使用批量加载避免 N+1 查询")
    void listBatchLoadsRelations() {
        CartItem item1 = new CartItem();
        item1.setId(1L);
        item1.setUserId(1L);
        item1.setProductId(10L);
        item1.setQuantity(2);

        CartItem item2 = new CartItem();
        item2.setId(2L);
        item2.setUserId(1L);
        item2.setProductId(10L);
        item2.setQuantity(1);

        CartItemSpec cis = new CartItemSpec();
        cis.setCartItemId(1L);
        cis.setSpecId(101L);

        when(cartItemMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(item1, item2));
        when(productMapper.selectBatchIds(any())).thenReturn(List.of(activeProduct));
        when(cartItemSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of(cis));
        when(productSpecMapper.selectBatchIds(any())).thenReturn(List.of(largeCupSpec));

        List<CartItemVO> result = cartService.list(1L);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).getSubtotal()).isEqualByComparingTo("24.00");
        assertThat(result.get(1).getSubtotal()).isEqualByComparingTo("10.00");
        verify(productMapper, times(1)).selectBatchIds(any());
        verify(productMapper, never()).selectById(any());
        verify(cartItemSpecMapper, times(1)).selectList(any());
        verify(productSpecMapper, times(1)).selectBatchIds(any());
    }
}
