package com.teasmart.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.teasmart.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserMapper extends BaseMapper<User> {

    @Select("SELECT id FROM app_user WHERE id = #{userId} FOR UPDATE")
    Long lockUserById(@Param("userId") Long userId);
}
