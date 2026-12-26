package io.github.git13166956007.aster.hook;

import java.util.List;

public record HookDecision(boolean blocked, String reason, List<String> matchedRuleIds) {
    public static HookDecision allow(List<String> matchedRuleIds) {
        return new HookDecision(false, null, List.copyOf(matchedRuleIds));
    }

    public static HookDecision block(String reason, List<String> matchedRuleIds) {
        return new HookDecision(true, reason, List.copyOf(matchedRuleIds));
    }
}
