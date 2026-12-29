package com.teasmart.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.teasmart.common.BusinessException;
import com.teasmart.dto.CategoryDTO;
import com.teasmart.entity.Category;
import com.teasmart.entity.Product;
import com.teasmart.mapper.CategoryMapper;
import com.teasmart.mapper.ProductMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CategoryService {

    private final CategoryMapper categoryMapper;
    private final ProductMapper productMapper;

    public CategoryService(CategoryMapper categoryMapper, ProductMapper productMapper) {
        this.categoryMapper = categoryMapper;
        this.productMapper = productMapper;
    }

    public List<Category> listActive() {
        return categoryMapper.selectList(
                new LambdaQueryWrapper<Category>()
                        .eq(Category::getStatus, 1)
                        .eq(Category::getDeleted, 0)
                        .orderByAsc(Category::getSortOrder));
    }

    public List<Category> listAll() {
        return categoryMapper.selectList(
                new LambdaQueryWrapper<Category>()
                        .eq(Category::getDeleted, 0)
                        .orderByAsc(Category::getSortOrder));
    }

    public Category create(CategoryDTO dto) {
        Category cat = new Category();
        cat.setName(dto.getName());
        cat.setSortOrder(dto.getSortOrder() != null ? dto.getSortOrder() : 0);
        cat.setStatus(dto.getStatus() != null ? dto.getStatus() : 1);
        cat.setDeleted(0);
        categoryMapper.insert(cat);
        return cat;
    }

    @Transactional
    public Category update(Long id, CategoryDTO dto) {
        Category cat = categoryMapper.selectForUpdate(id);
        if (cat == null) {
            throw BusinessException.notFound("分类不存在");
        }
        cat.setName(dto.getName());
        if (dto.getSortOrder() != null) {
            cat.setSortOrder(dto.getSortOrder());
        }
        if (dto.getStatus() != null) {
            cat.setStatus(dto.getStatus());
        }
        categoryMapper.updateById(cat);
        return cat;
    }

    @Transactional
    public void delete(Long id) {
        Category cat = categoryMapper.selectForUpdate(id);
        if (cat == null) {
            throw BusinessException.notFound("分类不存在");
        }
        Long productCount = productMapper.selectCount(
                new LambdaQueryWrapper<Product>()
                        .eq(Product::getCategoryId, id)
                        .eq(Product::getDeleted, 0));
        if (productCount != null && productCount > 0) {
            throw BusinessException.conflict("该分类下仍有商品，请先移除或转移商品");
        }
        cat.setDeleted(1);
        categoryMapper.updateById(cat);
    }
}
