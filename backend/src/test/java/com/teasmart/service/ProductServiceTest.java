package com.teasmart.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.teasmart.common.BusinessException;
import com.teasmart.dto.ProductDTO;
import com.teasmart.dto.SpecDTO;
import com.teasmart.entity.Category;
import com.teasmart.entity.Product;
import com.teasmart.entity.ProductSpec;
import com.teasmart.mapper.CategoryMapper;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.mapper.ProductSpecMapper;
import com.teasmart.vo.ProductVO;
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
class ProductServiceTest {

    @Mock
    private ProductMapper productMapper;
    @Mock
    private ProductSpecMapper productSpecMapper;
    @Mock
    private CategoryMapper categoryMapper;

    @InjectMocks
    private ProductService productService;

    private Product existingProduct;
    private Category existingCategory;

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Product.class);
        TableInfoHelper.initTableInfo(assistant, ProductSpec.class);
        TableInfoHelper.initTableInfo(assistant, Category.class);
    }

    @BeforeEach
    void setUp() {
        existingCategory = new Category();
        existingCategory.setId(1L);
        existingCategory.setName("奶茶");
        existingCategory.setDeleted(0);

        existingProduct = new Product();
        existingProduct.setId(10L);
        existingProduct.setCategoryId(1L);
        existingProduct.setName("珍珠奶茶");
        existingProduct.setImage("/teasmart/uploads/old.jpg");
        existingProduct.setPrice(new BigDecimal("12.00"));
        existingProduct.setStatus(1);
        existingProduct.setDeleted(0);
    }

    @Test
    @DisplayName("更新商品规格时保留匹配 ID 原地更新、新增未匹配规格并软删除移除的规格（不物理删除）")
    void updatePreservesKeptSpecsAndSoftDeletesRemoved() {
        ProductSpec specKeep = new ProductSpec();
        specKeep.setId(101L);
        specKeep.setProductId(10L);
        specKeep.setSpecType("cup_size");
        specKeep.setSpecName("中杯");
        specKeep.setPriceDiff(BigDecimal.ZERO);
        specKeep.setDeleted(0);

        ProductSpec specRemove = new ProductSpec();
        specRemove.setId(102L);
        specRemove.setProductId(10L);
        specRemove.setSpecType("cup_size");
        specRemove.setSpecName("大杯");
        specRemove.setPriceDiff(new BigDecimal("2.00"));
        specRemove.setDeleted(0);

        SpecDTO keepDto = new SpecDTO();
        keepDto.setId(101L);
        keepDto.setSpecType("cup_size");
        keepDto.setSpecName("标准杯");
        keepDto.setPriceDiff(new BigDecimal("1.00"));

        SpecDTO newDto = new SpecDTO();
        newDto.setSpecType("ice");
        newDto.setSpecName("少冰");
        newDto.setPriceDiff(BigDecimal.ZERO);

        ProductDTO dto = new ProductDTO();
        dto.setCategoryId(1L);
        dto.setName("珍珠奶茶升级版");
        dto.setPrice(new BigDecimal("13.00"));
        dto.setStatus(1);
        dto.setSpecs(List.of(keepDto, newDto));

        when(productMapper.selectById(10L)).thenReturn(existingProduct);
        when(categoryMapper.selectForUpdate(1L)).thenReturn(existingCategory);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class)))
                .thenReturn(List.of(specKeep, specRemove))
                .thenReturn(List.of(specKeep));

        productService.update(10L, dto);

        // 绝不能物理删除 product_spec
        verify(productSpecMapper, never()).delete(any());

        // 保留的规格原地更新
        ArgumentCaptor<ProductSpec> updateCaptor = ArgumentCaptor.forClass(ProductSpec.class);
        verify(productSpecMapper).updateById(updateCaptor.capture());
        assertThat(updateCaptor.getValue().getId()).isEqualTo(101L);
        assertThat(updateCaptor.getValue().getSpecName()).isEqualTo("标准杯");
        assertThat(updateCaptor.getValue().getPriceDiff()).isEqualByComparingTo("1.00");

        // 新增规格设置 deleted = 0
        ArgumentCaptor<ProductSpec> insertCaptor = ArgumentCaptor.forClass(ProductSpec.class);
        verify(productSpecMapper).insert(insertCaptor.capture());
        assertThat(insertCaptor.getValue().getProductId()).isEqualTo(10L);
        assertThat(insertCaptor.getValue().getSpecName()).isEqualTo("少冰");
        assertThat(insertCaptor.getValue().getDeleted()).isEqualTo(0);

        // 移除的规格走软删除 update
        verify(productSpecMapper).update(eq(null), any(LambdaUpdateWrapper.class));
    }

    @Test
    @DisplayName("更新商品时 specs 为 null 应保留原有规格不做改动")
    void updateWithNullSpecsLeavesExistingIntact() {
        ProductDTO dto = new ProductDTO();
        dto.setCategoryId(1L);
        dto.setName("珍珠奶茶");
        dto.setPrice(new BigDecimal("12.00"));
        dto.setStatus(1);
        dto.setSpecs(null);

        when(productMapper.selectById(10L)).thenReturn(existingProduct);
        when(categoryMapper.selectForUpdate(1L)).thenReturn(existingCategory);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        productService.update(10L, dto);

        verify(productSpecMapper, never()).delete(any());
        verify(productSpecMapper, never()).insert(any(ProductSpec.class));
        verify(productSpecMapper, never()).updateById(any(ProductSpec.class));
        verify(productSpecMapper, never()).update(eq(null), any(LambdaUpdateWrapper.class));
    }

    @Test
    void createRejectsCategoryDeletedBeforeLock() {
        ProductDTO dto = new ProductDTO();
        dto.setCategoryId(1L);
        when(categoryMapper.selectForUpdate(1L)).thenReturn(null);
        assertThatThrownBy(() -> productService.create(dto))
                .isInstanceOf(BusinessException.class).hasMessageContaining("分类不存在");
        verify(productMapper, never()).insert(any(Product.class));
    }

    @Test
    @DisplayName("更新商品时分类不存在或已删除应拒绝")
    void updateRejectsMissingCategory() {
        ProductDTO dto = new ProductDTO();
        dto.setCategoryId(999L);
        dto.setName("珍珠奶茶");
        dto.setPrice(new BigDecimal("12.00"));

        when(productMapper.selectById(10L)).thenReturn(existingProduct);
        when(categoryMapper.selectForUpdate(999L)).thenReturn(null);

        assertThatThrownBy(() -> productService.update(10L, dto))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分类不存在");

        verify(productMapper, never()).updateById(any(Product.class));
    }

    @Test
    @DisplayName("更新商品时 image 与 status 为 null 应保留原值")
    void updatePreservesImageAndStatusWhenNull() {
        existingProduct.setStatus(0);
        existingProduct.setImage("/teasmart/uploads/keep.jpg");

        ProductDTO dto = new ProductDTO();
        dto.setCategoryId(1L);
        dto.setName("珍珠奶茶");
        dto.setPrice(new BigDecimal("12.00"));
        dto.setImage(null);
        dto.setStatus(null);
        dto.setSpecs(null);

        when(productMapper.selectById(10L)).thenReturn(existingProduct);
        when(categoryMapper.selectForUpdate(1L)).thenReturn(existingCategory);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        ProductVO vo = productService.update(10L, dto);

        assertThat(vo.getImage()).isEqualTo("/teasmart/uploads/keep.jpg");
        assertThat(vo.getStatus()).isEqualTo(0);
    }

    @Test
    @DisplayName("用户端查看下架商品详情应返回 404")
    void getDetailForUserRejectsOffShelfProduct() {
        existingProduct.setStatus(0);
        when(productMapper.selectById(10L)).thenReturn(existingProduct);

        assertThatThrownBy(() -> productService.getDetailForUser(10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在或已下架");
    }

    @Test
    @DisplayName("用户端查看在售商品详情正常返回")
    void getDetailForUserReturnsOnShelfProduct() {
        when(productMapper.selectById(10L)).thenReturn(existingProduct);
        when(categoryMapper.selectById(1L)).thenReturn(existingCategory);
        when(productSpecMapper.selectList(any(LambdaQueryWrapper.class))).thenReturn(List.of());

        ProductVO vo = productService.getDetailForUser(10L);

        assertThat(vo.getId()).isEqualTo(10L);
        assertThat(vo.getCategoryName()).isEqualTo("奶茶");
    }
}
