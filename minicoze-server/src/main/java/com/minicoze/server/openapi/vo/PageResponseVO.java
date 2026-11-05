package com.minicoze.server.openapi.vo;

import java.util.List;

/*
 * 统一分页响应结构
 *
 * @param <T>列表元素类型
 * */
public class PageResponseVO<T> {
    private List<T> list;//当前页面数据
    private long total;//总条数
    private int page;//当前页码
    private int pageSize;//每页条数
    private boolean hasMore;//是否哦还有下一页

    public PageResponseVO() {

    }

    public PageResponseVO(List<T> list, long total, int page, int pageSize) {
        this.list = list;
        this.total = total;
        this.page = page;
        this.pageSize = pageSize;
        this.hasMore = (long) page * pageSize < total;
    }

    public List<T> getList() {
        return list;
    }

    public void setList(List<T> list) {
        this.list = list;
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    public boolean isHasMore() {
        return hasMore;
    }

    public void setHasMore(boolean hasMore) {
        this.hasMore = hasMore;
    }
}
