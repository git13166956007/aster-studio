package io.github.git13166956007.aster.skill;

import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import tools.jackson.databind.ObjectMapper;

/** Read-only bounded resource access, scoped to the run's authorized workspace. */
public final class SkillToolProvider {
    private final SkillRegistry skills;
    private final WorkspaceRegistry workspaces;
    private final ObjectMapper mapper;

    public SkillToolProvider(SkillRegistry skills, WorkspaceRegistry workspaces, ObjectMapper mapper) {
        this.skills = skills; this.workspaces = workspaces; this.mapper = mapper;
    }

    public void register(ToolRegistry registry) {
        var schema = mapper.createObjectNode();
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        properties.putObject("skillId").put("type", "string");
        properties.putObject("path").put("type", "string");
        properties.putObject("offset").put("type", "integer").put("minimum", 0);
        properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 4000);
        schema.putArray("required").add("skillId").add("path");
        registry.register(new ToolDefinition("skill_read_resource",
                "Read a bounded byte page of an enabled Skill resource. Use nextOffset until hasMore is false. "
                        + "text contains UTF-8 where possible; base64 represents the same bytes. Never execute scripts automatically.", schema), args -> {
            String id = args.path("skillId").asText("");
            String path = args.path("path").asText("");
            long offset = args.path("offset").asLong(0);
            int limit = args.path("limit").asInt(2000);
            if (id.startsWith("workspace:")) {
                String workspace = workspaces.current().id();
                var skill = skills.listWorkspace(workspace).stream().filter(item -> item.id().equals(id)).findFirst().orElse(null);
                if (skill == null || !skill.enabled()) throw new IllegalArgumentException("unknown or disabled skill");
                return mapper.writeValueAsString(skills.readWorkspaceResource(workspace, id.substring(10), path, offset, limit));
            }
            var skill = skills.find(id);
            if (skill == null || !skill.enabled()) throw new IllegalArgumentException("unknown or disabled skill");
            return mapper.writeValueAsString(skills.readResource(id, path, offset, limit));
        });
    }
}
