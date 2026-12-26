package io.github.git13166956007.aster.attachment;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** S3/MinIO-compatible BlobStorage backed by JDK HttpClient and AWS SigV4 signing. */
public final class S3CompatibleBlobStorage implements BlobStorage {
    private final String baseUrl;
    private final String host;
    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final HttpClient httpClient;

    public S3CompatibleBlobStorage(String endpoint, String region, String bucket,
                                   String accessKey, String secretKey) {
        if (endpoint == null || endpoint.isBlank()) throw new IllegalArgumentException("S3 endpoint is required");
        if (bucket == null || bucket.isBlank()) throw new IllegalArgumentException("S3 bucket is required");
        if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("S3 accessKey and secretKey are required");
        }
        String trimmed = endpoint.trim();
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        URI uri = URI.create(trimmed);
        this.baseUrl = trimmed;
        this.host = uri.getRawAuthority();
        this.bucket = bucket.trim();
        this.region = (region == null || region.isBlank()) ? "us-east-1" : region.trim();
        this.accessKey = accessKey.trim();
        this.secretKey = secretKey.trim();
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    @Override
    public void put(String key, byte[] bytes, String contentType) throws IOException {
        String path = "/" + bucket + "/" + normalizeKey(key);
        Map<String, String> headers = AwsSigV4Signer.sign(
                "PUT", host, path, "", bytes, region, "s3", accessKey, secretKey, Instant.now());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        headers.forEach(builder::header);
        if (contentType != null && !contentType.isBlank()) {
            builder.header("Content-Type", contentType);
        }
        HttpResponse<Void> response = send(builder.build(), HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("S3 PUT failed with status " + response.statusCode());
        }
    }

    @Override
    public byte[] get(String key) throws IOException {
        String path = "/" + bucket + "/" + normalizeKey(key);
        Map<String, String> headers = AwsSigV4Signer.sign(
                "GET", host, path, "", new byte[0], region, "s3", accessKey, secretKey, Instant.now());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30))
                .GET();
        headers.forEach(builder::header);
        HttpResponse<byte[]> response = send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() == 404) {
            throw new IllegalArgumentException("附件不存在或不可访问");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("S3 GET failed with status " + response.statusCode());
        }
        return response.body();
    }

    @Override
    public boolean exists(String key) throws IOException {
        String path = "/" + bucket + "/" + normalizeKey(key);
        Map<String, String> headers = AwsSigV4Signer.sign(
                "HEAD", host, path, "", new byte[0], region, "s3", accessKey, secretKey, Instant.now());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(15))
                .method("HEAD", HttpRequest.BodyPublishers.noBody());
        headers.forEach(builder::header);
        HttpResponse<Void> response = send(builder.build(), HttpResponse.BodyHandlers.discarding());
        return response.statusCode() >= 200 && response.statusCode() < 300;
    }

    @Override
    public void delete(String key) throws IOException {
        String path = "/" + bucket + "/" + normalizeKey(key);
        Map<String, String> headers = AwsSigV4Signer.sign(
                "DELETE", host, path, "", new byte[0], region, "s3", accessKey, secretKey, Instant.now());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(15))
                .DELETE();
        headers.forEach(builder::header);
        send(builder.build(), HttpResponse.BodyHandlers.discarding());
    }

    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) throws IOException {
        try {
            return httpClient.send(request, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("S3 request interrupted", e);
        }
    }

    private static String normalizeKey(String key) {
        String normalized = key == null ? "" : key.replace('\\', '/');
        while (normalized.startsWith("/")) normalized = normalized.substring(1);
        if (normalized.isEmpty() || normalized.contains("..")) {
            throw new IllegalArgumentException("invalid storage key");
        }
        return normalized;
    }
}
