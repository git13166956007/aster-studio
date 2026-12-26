package io.github.git13166956007.aster.team;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.git13166956007.aster.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TeamManagerTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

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

    @Test
    void isolatesTeamsAcrossTenantsAndSupportsDelete() {
        InMemoryTeamStore store = new InMemoryTeamStore();
        TeamManager manager = new TeamManager(store);

        TenantContext.set("tenant-a");
        TeamDefinition teamA = manager.createTeam("team-a", "d", "g", List.of(), Set.of(), Set.of(), 2);
        manager.board(teamA.id()).createTask("t1", "task 1", 50, null);

        TenantContext.set("tenant-b");
        assertThat(manager.listAll()).isEmpty();
        assertThat(manager.find(teamA.id())).isEmpty();
        assertThat(manager.deleteTeam(teamA.id())).isFalse();

        // Reloading from the same store restores tasks.
        TenantContext.set("tenant-a");
        TeamManager restarted = new TeamManager(store);
        assertThat(restarted.listAll()).hasSize(1);
        assertThat(restarted.board(teamA.id()).allTasks()).hasSize(1);
        assertThat(restarted.deleteTeam(teamA.id())).isTrue();
        assertThat(restarted.listAll()).isEmpty();
    }
}
