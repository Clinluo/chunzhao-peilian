package com.peilian.resume.internal.storage;

/**
 * 文件存储异常（IO 失败、非法路径等）。面向用户统一由上层转为 90000/业务异常，不暴露路径。
 */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
