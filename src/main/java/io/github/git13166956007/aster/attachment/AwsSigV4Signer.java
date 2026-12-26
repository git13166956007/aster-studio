package io.github.git13166956007.aster.attachment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Minimal AWS Signature Version 4 signer for S3-compatible object stores (zero extra dependencies). */
public final class AwsSigV4Signer {
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private AwsSigV4Signer() {}

    public static Map<String, String> sign(
            String method,
            String host,
            String canonicalUri,
            String queryString,
            byte[] payload,
            String region,
            String service,
            String accessKey,
            String secretKey,
            Instant timestamp) {
        String amzDate = AMZ_DATE.format(timestamp);
        String dateStamp = DATE_STAMP.format(timestamp);
        String payloadHash = sha256Hex(payload == null ? new byte[0] : payload);

        TreeMap<String, String> headers = new TreeMap<>();
        headers.put("host", host);
        headers.put("x-amz-content-sha256", payloadHash);
        headers.put("x-amz-date", amzDate);

        StringBuilder canonicalHeaders = new StringBuilder();
        StringBuilder signedHeadersBuilder = new StringBuilder();
        for (var entry : headers.entrySet()) {
            canonicalHeaders.append(entry.getKey()).append(':').append(entry.getValue().trim()).append('\n');
            if (signedHeadersBuilder.length() > 0) signedHeadersBuilder.append(';');
            signedHeadersBuilder.append(entry.getKey());
        }
        String signedHeaders = signedHeadersBuilder.toString();

        String canonicalRequest = method.toUpperCase() + '\n'
                + (canonicalUri == null || canonicalUri.isEmpty() ? "/" : canonicalUri) + '\n'
                + (queryString == null ? "" : queryString) + '\n'
                + canonicalHeaders + '\n'
                + signedHeaders + '\n'
                + payloadHash;

        String credentialScope = dateStamp + "/" + region + "/" + service + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n"
                + amzDate + '\n'
                + credentialScope + '\n'
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, service);
        byte[] kSigning = hmacSha256(kService, "aws4_request");
        String signature = HexFormat.of().formatHex(hmacSha256(kSigning, stringToSign));

        String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;

        Map<String, String> result = new LinkedHashMap<>();
        result.put("x-amz-date", amzDate);
        result.put("x-amz-content-sha256", payloadHash);
        result.put("Authorization", authorization);
        return result;
    }

    static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}
