package io.github.git13166956007.aster.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TeamManagerTest {
    @Test
    void taskBoardBroadcastReachesTeamMailbox() {
        TeamManager manager = new TeamManager();
        TeamDefinition team = manager.createTeam("alpha", "desc", "goal",
                List.of("agent-1"), Set.of(), Set.of(), 2);

        TeamTask task = manager.board(team.id()).createTask("build", "run build", 50, null);
        List<TeamMailbox.Message> messages = manager.mailbox(team.id()).drain(TeamMailbox.teamMailbox(team.id()), 10);

        assertThat(task).isNotNull();
        assertThat(messages).hasSize(1);
        assertThat(messages.get(0).subject()).contains("build");
    }

    @Test
    void sendAndDrainDirectMessages() {
        TeamManager manager = new TeamManager();
        TeamDefinition team = manager.createTeam("beta", "desc", "goal",
                List.of("alice", "bob"), Set.of(), Set.of(), 2);

        manager.sendMessage(team.id(), "alice", TeamMailbox.memberMailbox("bob"), "hi", "hello bob");
        List<TeamMailbox.Message> drained = manager.drainMessages(team.id(), "bob", 10);

        assertThat(drained).hasSize(1);
        assertThat(drained.get(0).from()).isEqualTo("alice");
        assertThat(drained.get(0).content()).isEqualTo("hello bob");
    }
}
