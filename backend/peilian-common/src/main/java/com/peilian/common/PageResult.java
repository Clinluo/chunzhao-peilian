package com.peilian.common;

import java.util.List;

/**
 * 分页结果：与 docs/04 1.2 约定一致。
 */
public final class PageResult<T> {

    private final List<T> list;
    private final long page;
    private final long size;
    private final long total;
    private final boolean hasMore;

    public PageResult(List<T> list, long page, long size, long total) {
        this.list = list == null ? List.of() : list;
        this.page = page;
        this.size = size;
        this.total = total;
        this.hasMore = page * size < total;
    }

    public static <T> PageResult<T> of(List<T> list, long page, long size, long total) {
        return new PageResult<>(list, page, size, total);
    }

    public static <T> PageResult<T> empty(long page, long size) {
        return new PageResult<>(List.of(), page, size, 0);
    }

    public List<T> getList() {
        return list;
    }

    public long getPage() {
        return page;
    }

    public long getSize() {
        return size;
    }

    public long getTotal() {
        return total;
    }

    public boolean isHasMore() {
        return hasMore;
    }
}
