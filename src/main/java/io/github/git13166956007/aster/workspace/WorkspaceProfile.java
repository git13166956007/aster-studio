package io.github.git13166956007.aster.workspace;

import java.util.Set;

public record WorkspaceProfile(String id, String name, String directory, boolean enabled, boolean active,
                               boolean writeEnabled, long maxReadBytes, long maxWriteBytes,
                               int maxProcessTimeoutSeconds, long maxProcessOutputBytes,
                               Set<String> allowedCommands, String ownerUserId, String kind,
                               String networkName) {
    public WorkspaceProfile(String id, String name, String directory, boolean enabled, boolean active,
                            boolean writeEnabled, long maxReadBytes, long maxWriteBytes,
                            int maxProcessTimeoutSeconds, long maxProcessOutputBytes,
                            Set<String> allowedCommands) {
        this(id, name, directory, enabled, active, writeEnabled, maxReadBytes, maxWriteBytes,
                maxProcessTimeoutSeconds, maxProcessOutputBytes, allowedCommands, null, "legacy", null);
    }

    public static WorkspaceProfile from(WorkspaceProfileData data) {
        return new WorkspaceProfile(data.id(), data.name(), data.directory(), data.enabled(), data.active(),
                data.writeEnabled(), data.maxReadBytes(), data.maxWriteBytes(), data.maxProcessTimeoutSeconds(),
                data.maxProcessOutputBytes(), Set.copyOf(data.allowedCommands()), data.ownerUserId(), data.kind(),
                data.networkName());
    }
}
