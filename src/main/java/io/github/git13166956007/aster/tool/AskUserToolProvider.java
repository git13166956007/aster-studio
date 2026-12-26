package io.github.git13166956007.aster.tool;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Registers the built-in ask_user tool for structured clarification cards in chat. */
public final class AskUserToolProvider {
    public static final String TOOL_NAME = "ask_user";
    private final ObjectMapper mapper;

    public AskUserToolProvider(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public void register(ToolRegistry registry) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("question")
                .put("type", "string")
                .put("description", "Clear clarification question to ask the user.");
        ObjectNode options = properties.putObject("options");
        options.put("type", "array")
                .put("description", "Between 2 and 6 concise answer choices.")
                .put("minItems", 2)
                .put("maxItems", 6);
        options.putObject("items").put("type", "string");
        properties.putObject("multiSelect")
                .put("type", "boolean")
                .put("description", "Whether the user may pick multiple options.");
        properties.putObject("recommended")
                .put("type", "string")
                .put("description", "Optional recommended option text matching one of the options.");
        ArrayNode required = schema.putArray("required");
        required.add("question");
        required.add("options");

        registry.register(new ToolDefinition(
                TOOL_NAME,
                "Ask the user a structured single- or multi-choice clarification question. "
                        + "Stop calling further tools after invoking this so the user can respond.",
                schema), this::execute);
    }

    private String execute(JsonNode arguments) throws Exception {
        String question = arguments == null ? "" : arguments.path("question").asText("").trim();
        if (question.isEmpty()) {
            throw new IllegalArgumentException("question must not be blank");
        }
        JsonNode optionsNode = arguments.path("options");
        if (!optionsNode.isArray()) {
            throw new IllegalArgumentException("options must be an array of 2 to 6 strings");
        }
        List<String> options = new ArrayList<>();
        for (JsonNode item : optionsNode) {
            String text = item == null ? "" : item.asText("").trim();
            if (!text.isEmpty()) {
                options.add(text);
            }
        }
        if (options.size() < 2 || options.size() > 6) {
            throw new IllegalArgumentException("options must contain between 2 and 6 non-blank entries");
        }
        boolean multiSelect = arguments.path("multiSelect").asBoolean(false);
        String recommended = arguments.path("recommended").asText("").trim();

        ObjectNode result = mapper.createObjectNode();
        result.put("type", "ask_user");
        result.put("status", "awaiting_user_response");
        result.put("question", question);
        ArrayNode outOptions = result.putArray("options");
        for (String option : options) {
            outOptions.add(option);
        }
        result.put("multiSelect", multiSelect);
        if (!recommended.isEmpty()) {
            result.put("recommended", recommended);
        }
        return mapper.writeValueAsString(result);
    }
}
