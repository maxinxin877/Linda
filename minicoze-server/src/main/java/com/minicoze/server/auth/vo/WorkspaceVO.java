package com.minicoze.server.auth.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 个人空间出参 VO，作为 {@link CurrentUserVO} 的嵌套字段返回。
 */
@Schema(description = "当前用户的个人空间")
public class WorkspaceVO {

    @Schema(description = "空间 ID", example = "1")
    private Long id;

    @Schema(description = "空间名称", example = "张三 的空间")
    private String name;

    @Schema(description = "空间描述", example = "null")
    private String description;

    @Schema(description = "空间类型：personal / team", example = "personal")
    private String type;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }
}
