package com.teasmart.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.teasmart.common.BusinessException;
import com.teasmart.entity.Category;
import com.teasmart.entity.Product;
import com.teasmart.entity.User;
import com.teasmart.mapper.CategoryMapper;
import com.teasmart.mapper.OrderMapper;
import com.teasmart.mapper.ProductMapper;
import com.teasmart.mapper.UserMapper;
import com.teasmart.vo.UserVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminServiceHardeningTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Category.class);
        TableInfoHelper.initTableInfo(assistant, Product.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
    }

    @Test
    @DisplayName("CategoryService 删除仍有在售/未删商品的分类应返回 409 冲突")
    void categoryDeleteRejectsNonEmptyCategory() {
        CategoryMapper categoryMapper = mock(CategoryMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        CategoryService service = new CategoryService(categoryMapper, productMapper);

        Category cat = new Category();
        cat.setId(1L);
        cat.setName("奶茶");
        cat.setDeleted(0);

        when(categoryMapper.selectForUpdate(1L)).thenReturn(cat);
        when(productMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(2L);

        assertThatThrownBy(() -> service.delete(1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo(409))
                .hasMessageContaining("该分类下仍有商品");

        verify(categoryMapper, never()).updateById(any(Category.class));
    }

    @Test
    @DisplayName("DashboardService 使用数据库聚合查询统计今日已支付订单与销售额")
    void dashboardUsesSqlAggregation() {
        OrderMapper orderMapper = mock(OrderMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        DashboardService service = new DashboardService(orderMapper, userMapper, productMapper);

        when(orderMapper.countPaidOrdersSince(any(LocalDateTime.class))).thenReturn(5L);
        when(orderMapper.sumPaidSalesSince(any(LocalDateTime.class))).thenReturn(new BigDecimal("88.50"));
        when(userMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(12L);
        when(productMapper.selectCount(any(LambdaQueryWrapper.class))).thenReturn(8L);

        Map<String, Object> stats = service.getStats();

        assertThat(stats.get("todayOrderCount")).isEqualTo(5L);
        assertThat(stats.get("todaySalesAmount")).isEqualTo(new BigDecimal("88.50"));
        assertThat(stats.get("totalUserCount")).isEqualTo(12L);
        assertThat(stats.get("totalProductCount")).isEqualTo(8L);
        verify(orderMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("UserService.listAdmin 限制分页范围并转换为不包含密码的 UserVO")
    void userServiceClampsPaginationAndMapsToVO() {
        UserMapper userMapper = mock(UserMapper.class);
        UserService service = new UserService(userMapper);

        User u = new User();
        u.setId(3L);
        u.setUsername("tea_lover");
        u.setPassword("$2b$secret");
        u.setPhone("13800001234");
        u.setRole("USER");
        u.setCreatedAt(LocalDateTime.of(2026, 12, 1, 10, 0));

        Page<User> mockPage = new Page<>(1, 100, 1);
        mockPage.setRecords(List.of(u));
        when(userMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(mockPage);

        Page<UserVO> result = service.listAdmin(-5, 9999);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Page<User>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        verify(userMapper).selectPage(pageCaptor.capture(), any(LambdaQueryWrapper.class));
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(1L);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(100L);

        assertThat(result.getRecords()).hasSize(1);
        UserVO vo = result.getRecords().get(0);
        assertThat(vo.getUsername()).isEqualTo("tea_lover");
        assertThat(vo.getCreatedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 10, 0));
    }
}
