package com.eucaliptus.client.ai;

import java.util.Collections;
import java.util.List;

/**
 * Result returned by the AI module tuning process.
 */
public class AiResult {
    private final boolean success;
    private final String summary;
    private final List<AiChange> changes;
    private final String error;

    public AiResult(boolean success, String summary, List<AiChange> changes, String error) {
        this.success = success;
        this.summary = summary != null ? summary : "";
        this.changes = changes != null ? List.copyOf(changes) : Collections.emptyList();
        this.error = error;
    }

    public static AiResult ok(String summary, List<AiChange> changes) {
        return new AiResult(true, summary, changes, null);
    }

    public static AiResult fail(String error) {
        return new AiResult(false, null, Collections.emptyList(), error);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getSummary() {
        return summary;
    }

    public List<AiChange> getChanges() {
        return changes;
    }

    public String getError() {
        return error;
    }

    public boolean hasChanges() {
        return !changes.isEmpty();
    }
}
