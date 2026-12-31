package com.peilian.resume.internal.storage;

/**
 * 简历文件存储抽象（docs/06 第 4 节）。
 * storageKey 形如 {@code {userId}/{uuid}.{ext}}，由实现生成；对外接口永不暴露 storageKey。
 */
public interface FileStorage {

    /**
     * 保存文件并返回存储键。
     *
     * @param userId 归属用户（作为一级目录）
     * @param ext    小写扩展名（pdf / docx）
     * @param bytes  文件字节（已通过类型与大小校验）
     */
    String store(Long userId, String ext, byte[] bytes);

    /** 读取文件内容；文件不存在或存储键非法时抛 {@link StorageException}。 */
    byte[] load(String storageKey);

    /** 删除文件；文件不存在时静默返回（幂等）。存储键非法时抛 {@link StorageException}。 */
    void delete(String storageKey);
}
