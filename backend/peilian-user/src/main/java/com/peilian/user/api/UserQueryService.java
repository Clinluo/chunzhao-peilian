package com.peilian.user.api;

import java.util.Optional;

/**
 * 用户查询服务：其他模块只通过本接口获取用户信息，不直接访问 peilian-user 的 Mapper/表。
 */
public interface UserQueryService {

    Optional<UserInfo> findById(Long userId);

    /** 邮箱按小写归一化后查询。 */
    Optional<UserInfo> findByEmail(String email);
}
