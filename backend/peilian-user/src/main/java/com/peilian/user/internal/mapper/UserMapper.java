package com.peilian.user.internal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.peilian.user.internal.entity.User;
import org.apache.ibatis.annotations.Mapper;

/**
 * users 表访问。仅 peilian-user 内部使用；跨模块查询走 UserQueryService。
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {
}
