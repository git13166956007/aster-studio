package io.github.git13166956007.aster.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AskUserToolProviderTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void returnsStructuredAskUserPayloadAndIsPlanningSafe() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        new AskUserToolProvider(mapper).register(registry);

        assertThat(registry.isPlanningSafe(AskUserToolProvider.TOOL_NAME)).isTrue();

        JsonNode args = mapper.readTree("""
                {
                  "question": "Which database should we target?",
                  "options": ["MariaDB", "PostgreSQL", "SQLite"],
                  "multiSelect": false,
                  "recommended": "MariaDB"
                }
                """);
        String output = registry.execute(AskUserToolProvider.TOOL_NAME, args);
        JsonNode parsed = mapper.readTree(output);

        assertThat(parsed.path("type").asText()).isEqualTo("ask_user");
        assertThat(parsed.path("status").asText()).isEqualTo("awaiting_user_response");
        assertThat(parsed.path("question").asText()).isEqualTo("Which database should we target?");
        assertThat(parsed.path("options")).hasSize(3);
        assertThat(parsed.path("recommended").asText()).isEqualTo("MariaDB");
    }

    @Test
    void rejectsInvalidOptionCountsAndBlankQuestion() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        new AskUserToolProvider(mapper).register(registry);

        JsonNode tooFew = mapper.readTree("{\"question\":\"Pick one\",\"options\":[\"Only one\"]}");
        assertThatThrownBy(() -> registry.execute(AskUserToolProvider.TOOL_NAME, tooFew))
                .isInstanceOf(IllegalArgumentException.class);

        JsonNode blankQuestion = mapper.readTree("{\"question\":\"  \",\"options\":[\"A\",\"B\"]}");
        assertThatThrownBy(() -> registry.execute(AskUserToolProvider.TOOL_NAME, blankQuestion))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
