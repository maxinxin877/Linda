package com.minicoze.server.openapi.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 分页请求 DTO。
 *
 * <p>page 从 1 开始，pageSize 上限 100（超限直接返回 40000），见接口文档 §1.5。
 */
public class PageRequestDTO {

    /** 页码：大于1；不传时默认 1 */
    @Min(value = 1, message = "页码不能小于1")
    private Integer page = 1;

    /** 每页条数，最少1 最大100；不传时默认 20 */
    @Min(value = 1, message = "每页条数不能小于1")
    @Max(value = 100, message = "每页条数不能超过100")
    private Integer pageSize = 20;

    public Integer getPage() {
        return page;
    }

    public void setPage(Integer page) {
        this.page = page;
    }

    public Integer getPageSize() {
        return pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }
}
