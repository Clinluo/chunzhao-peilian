package com.peilian.resume.internal.storage;

import com.peilian.resume.internal.config.StorageProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 本地磁盘存储实现：根目录由 {@code peilian.storage.root} 配置。
 *
 * <p>安全约束：
 * <ul>
 *   <li>存储键由服务端生成（{@code {userId}/{uuid}.{ext}}），扩展名白名单小写字母数字；</li>
 *   <li>所有读写删路径都先规范化并校验仍位于根目录内，防止 {@code ../} 路径穿越与绝对路径注入；</li>
 *   <li>写入先落同目录临时文件再原子改名，避免读者看到半截文件。</li>
 * </ul>
 */
@Component
public class LocalFileStorage implements FileStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalFileStorage.class);

    private static final Pattern EXT_PATTERN = Pattern.compile("^[a-z0-9]{1,10}$");

    private final Path root;

    public LocalFileStorage(StorageProperties properties) {
        String configured = properties.getRoot();
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException("peilian.storage.root 不能为空");
        }
        this.root = Paths.get(configured).toAbsolutePath().normalize();
    }

    @Override
    public String store(Long userId, String ext, byte[] bytes) {
        if (userId == null) {
            throw new StorageException("userId 不能为空");
        }
        if (bytes == null) {
            throw new StorageException("文件内容不能为空");
        }
        if (ext == null || !EXT_PATTERN.matcher(ext).matches()) {
            throw new StorageException("非法文件扩展名");
        }
        String storageKey = userId + "/" + UUID.randomUUID() + "." + ext;
        Path target = resolve(storageKey);
        Path tmp = null;
        try {
            Files.createDirectories(target.getParent());
            tmp = Files.createTempFile(target.getParent(), "upload-", ".tmp");
            Files.write(tmp, bytes, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            tmp = null;
            return storageKey;
        } catch (IOException e) {
            throw new StorageException("写入简历文件失败", e);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException e) {
                    log.warn("清理临时文件失败 file={}", tmp.getFileName());
                }
            }
        }
    }

    @Override
    public byte[] load(String storageKey) {
        Path target = resolve(storageKey);
        if (!Files.isRegularFile(target)) {
            throw new StorageException("简历文件不存在");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException e) {
            throw new StorageException("读取简历文件失败", e);
        }
    }

    @Override
    public void delete(String storageKey) {
        Path target = resolve(storageKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new StorageException("删除简历文件失败", e);
        }
    }

    /** 把存储键解析为根目录内的绝对路径；任何越界（../、绝对路径、根目录本身）都拒绝。 */
    private Path resolve(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new StorageException("存储键不能为空");
        }
        String normalizedKey = storageKey.replace('\\', '/');
        // 不依赖操作系统语义的绝对路径拦截：以 / 开头或 Windows 盘符开头一律拒绝
        if (normalizedKey.startsWith("/") || normalizedKey.matches("^[A-Za-z]:.*")) {
            throw new StorageException("非法存储路径");
        }
        Path target;
        try {
            target = root.resolve(normalizedKey).normalize();
        } catch (InvalidPathException e) {
            throw new StorageException("非法存储键", e);
        }
        if (!target.startsWith(root) || target.equals(root)) {
            throw new StorageException("非法存储路径");
        }
        return target;
    }

    /** 供测试/排查：根目录的绝对规范化路径。 */
    Path rootPath() {
        return root;
    }
}
