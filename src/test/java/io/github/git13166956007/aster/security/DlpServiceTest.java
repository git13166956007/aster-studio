package io.github.git13166956007.aster.security;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class DlpServiceTest {
    @Test
    void redactsSecretsPiiAndCustomPatternsWhenModeIsRedact() {
        DlpService service = new DlpService(new InMemoryDlpPolicyStore());
        service.updatePolicy("acme", new DlpPolicy(
                "acme", DlpPolicy.MODE_REDACT, true, true, List.of("PROJ-[0-9]{4}"), Instant.now()));

        String fakeApiKey = "sk-" + "1234567890abcdefghijklmnop";
        String input = "key=" + fakeApiKey + " phone=13800138000 mail=a@b.com code=PROJ-4242";
        DlpService.DlpResult result = service.inspect("acme", input);

        assertFalse(result.blocked());
        assertTrue(result.modified());
        assertTrue(result.sanitizedText().contains("[REDACTED:API_KEY]"));
        assertTrue(result.sanitizedText().contains("[REDACTED:CN_MOBILE]"));
        assertTrue(result.sanitizedText().contains("[REDACTED:EMAIL]"));
        assertTrue(result.sanitizedText().contains("[REDACTED:CUSTOM_1]"));
        assertFalse(result.sanitizedText().contains("13800138000"));
        assertEquals(4, result.matchedCategories().size());
    }

    @Test
    void blocksSensitiveContentWhenModeIsBlockAndIgnoresWhenOff() {
        DlpService service = new DlpService(new InMemoryDlpPolicyStore());
        String fakeApiKey = "sk-" + "1234567890abcdefghijklmnop";
        String fakeAwsKey = "AKIA" + "IOSFODNN7EXAMPLE";
        assertFalse(service.inspect("acme", fakeApiKey).blocked());

        service.updatePolicy("acme", new DlpPolicy(
                "acme", DlpPolicy.MODE_BLOCK, true, false, List.of(), Instant.now()));
        DlpService.DlpResult blocked = service.inspect("acme", "leak " + fakeAwsKey + " here");
        assertTrue(blocked.blocked());
        assertTrue(blocked.matchedCategories().contains("AWS_ACCESS_KEY"));

        assertThrows(IllegalArgumentException.class, () -> service.updatePolicy("acme", new DlpPolicy(
                "acme", DlpPolicy.MODE_REDACT, true, true, List.of("[invalid"), Instant.now())));
    }
}
