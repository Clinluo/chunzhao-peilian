package com.peilian.resume.internal.storage;

import com.peilian.resume.internal.config.StorageProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalFileStorageTest {

    @TempDir
    Path tempDir;

    private Path root;
    private LocalFileStorage storage;

    @BeforeEach
    void setUp() {
        root = tempDir.resolve("resumes");
        StorageProperties properties = new StorageProperties();
        properties.setRoot(root.toString());
        storage = new LocalFileStorage(properties);
    }

    private static long regularFileCount(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return 0;
        }
        try (Stream<Path> stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile).count();
        }
    }

    @Test
    void storeWritesUnderRootAndLoadReturnsSameBytes() {
        byte[] content = "%PDF-1.7 测试内容".getBytes(StandardCharsets.UTF_8);

        String key = storage.store(7L, "pdf", content);

        assertTrue(key.matches("7/[0-9a-f-]{36}\\.pdf"), "存储键格式应为 {userId}/{uuid}.{ext}，实际: " + key);
        Path file = root.resolve(key);
        assertTrue(Files.isRegularFile(file));
        assertTrue(file.startsWith(root));
        assertArrayEquals(content, storage.load(key));
        assertEquals(List.of(), listTmpFiles());
    }

    @Test
    void storeSameBytesTwiceProducesDifferentKeys() {
        byte[] content = "same".getBytes(StandardCharsets.UTF_8);

        String first = storage.store(7L, "docx", content);
        String second = storage.store(7L, "docx", content);

        assertNotEquals(first, second);
        assertArrayEquals(content, storage.load(first));
        assertArrayEquals(content, storage.load(second));
    }

    @Test
    void deleteIsIdempotentAndLoadAfterDeleteFails() {
        String key = storage.store(8L, "pdf", "abc".getBytes(StandardCharsets.UTF_8));

        storage.delete(key);
        storage.delete(key); // 幂等

        assertThrows(StorageException.class, () -> storage.load(key));
    }

    @Test
    void deleteMissingFileIsNoOp() {
        // 文件不存在时不抛异常；但键必须是根目录内的合法相对路径
        storage.delete("9/not-exists.pdf");
    }

    @Test
    void rejectsPathTraversalAndAbsoluteKeys() {
        for (String key : new String[]{
                "../secret.txt",
                "7/../../secret.txt",
                "..",
                "7/..",
                "/etc/passwd",
                "C:/Windows/win.ini",
                "\\\\server\\share\\x.pdf",
                "",
                "   ",
                null}) {
            assertThrows(StorageException.class, () -> storage.load(key), "load 应拒绝: " + key);
            assertThrows(StorageException.class, () -> storage.delete(key), "delete 应拒绝: " + key);
        }
    }

    @Test
    void rejectsRootItselfAsKey() {
        assertThrows(StorageException.class, () -> storage.delete("."));
        assertThrows(StorageException.class, () -> storage.load("./"));
    }

    @Test
    void rejectsInvalidStoreArguments() {
        assertThrows(StorageException.class, () -> storage.store(null, "pdf", new byte[]{1}));
        assertThrows(StorageException.class, () -> storage.store(7L, null, new byte[]{1}));
        assertThrows(StorageException.class, () -> storage.store(7L, "pdf", null));
        assertThrows(StorageException.class, () -> storage.store(7L, "../pdf", new byte[]{1}));
        assertThrows(StorageException.class, () -> storage.store(7L, "PDF", new byte[]{1}));
        assertThrows(StorageException.class, () -> storage.store(7L, "toolongextension", new byte[]{1}));
        assertEquals(0, assertDoesNotThrowCount());
    }

    private long assertDoesNotThrowCount() {
        try {
            return regularFileCount(root);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void blankRootRejectedOnConstruction() {
        StorageProperties properties = new StorageProperties();
        properties.setRoot("  ");
        assertThrows(IllegalStateException.class, () -> new LocalFileStorage(properties));
    }

    private List<String> listTmpFiles() {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".tmp"))
                    .toList();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
