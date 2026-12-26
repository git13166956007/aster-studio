package io.github.git13166956007.aster.attachment;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AwsSigV4SignerTest {
    @Test
    void producesDeterministicSigV4Headers() {
        Instant fixed = Instant.parse("2026-12-26T10:00:00Z");
        byte[] payload = "hello".getBytes(StandardCharsets.UTF_8);

        Map<String, String> h1 = AwsSigV4Signer.sign(
                "PUT", "minio.local:9000", "/aster/obj.bin", "", payload,
                "us-east-1", "s3", "TESTKEY", "TESTSECRET", fixed);
        Map<String, String> h2 = AwsSigV4Signer.sign(
                "PUT", "minio.local:9000", "/aster/obj.bin", "", payload,
                "us-east-1", "s3", "TESTKEY", "TESTSECRET", fixed);

        assertEquals("20261226T100000Z", h1.get("x-amz-date"));
        assertEquals(h1.get("Authorization"), h2.get("Authorization"));
        assertTrue(h1.get("Authorization").startsWith("AWS4-HMAC-SHA256 Credential=TESTKEY/20261226/us-east-1/s3/aws4_request,"));
        assertTrue(h1.get("Authorization").contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date"));
    }
}
