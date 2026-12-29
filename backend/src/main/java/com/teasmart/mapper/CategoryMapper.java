package com.teasmart.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.teasmart.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    @Select("SELECT * FROM category WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Category selectForUpdate(@Param("id") Long id);
}
