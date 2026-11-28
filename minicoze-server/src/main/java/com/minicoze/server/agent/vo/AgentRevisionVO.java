package com.minicoze.server.agent.vo;

/** 返回草稿保存后可继续使用的最新 revision。 */
public record AgentRevisionVO(String revision, boolean changed, boolean hasUnpublishedChanges) {
    public AgentRevisionVO(String revision) {
        this(revision, true, true);
    }
}
