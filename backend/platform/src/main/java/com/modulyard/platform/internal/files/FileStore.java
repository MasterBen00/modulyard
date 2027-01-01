package com.modulyard.platform.internal.files;

import com.modulyard.platform.internal.transfer.ImportCheck;
import java.io.InputStream;
import java.net.URI;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Keeps file contents in S3-style storage. Files are private; the app checks access and passes them on. */
@Component
public class FileStore implements com.modulyard.platform.FileContents {

    private final S3Client s3;
    private final String bucket;
    /** Whether a file was kept since the start, so the bucket is there and the keys are right. */
    private volatile boolean used;

    FileStore(@Value("${modulyard.files.url}") URI url, @Value("${modulyard.files.access-key}") String accessKey,
            @Value("${modulyard.files.secret-key}") String secretKey, @Value("${modulyard.files.bucket}") String bucket) {
        this.bucket = bucket;
        this.s3 = S3Client.builder().endpointOverride(url).region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .httpClient(UrlConnectionHttpClient.create()).build();
    }

    private static String key(UUID company, UUID file) {
        return company + "/" + file;
    }

    @Override
    public void save(UUID company, UUID file, byte[] content, String type) {
        if (ImportCheck.active()) return;
        for (int tries = 0; ; tries++) {
            // Asked before the try: another file may be the first one while this one is still on its way.
            boolean ready = used;
            try {
                put(company, file, content, type);
                used = true;
                return;
            } catch (S3Exception e) {
                // Not always a NoSuchBucketException: for a large file the server can answer before it has read everything, without saying more than 404.
                // While the bucket is being made by somebody else, the server also says 403 for a moment.
                if (ready || tries == 20 || (e.statusCode() != 404 && e.statusCode() != 403)) throw e;
                if (tries == 0) makeBucket();
                else pause(e);
            }
        }
    }

    /** On the first use of a new server. Several people, or several servers, may come here at the same moment. */
    private synchronized void makeBucket() {
        if (used) return;
        try {
            s3.createBucket(b -> b.bucket(bucket));
        } catch (S3Exception e) {
            // Somebody else made it, or is making it now. If not, the next try says what is wrong.
        }
    }

    private static void pause(S3Exception e) {
        try {
            Thread.sleep(100);
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    private void put(UUID company, UUID file, byte[] content, String type) {
        s3.putObject(b -> b.bucket(bucket).key(key(company, file)).contentType(type), RequestBody.fromBytes(content));
    }

    @Override
    public InputStream open(UUID company, UUID file) {
        return s3.getObject(b -> b.bucket(bucket).key(key(company, file)));
    }

    @Override
    public void delete(UUID company, UUID file) {
        if (ImportCheck.active()) return;
        s3.deleteObject(b -> b.bucket(bucket).key(key(company, file)));
    }

    /** All files of a company, up to 1,000 at a time, until the work says that it is enough. */
    public void each(UUID company, java.util.function.Predicate<java.util.List<UUID>> work) {
        try {
            for (var page : s3.listObjectsV2Paginator(b -> b.bucket(bucket).prefix(company + "/"))) {
                var files = page.contents().stream().map(o -> UUID.fromString(o.key().substring(37))).toList();
                if (!files.isEmpty() && !work.test(files)) return;
            }
        } catch (S3Exception e) {
            // Without a bucket nobody has kept a file yet.
            if (e.statusCode() != 404) throw e;
        }
    }

    public void copy(UUID company, UUID file, UUID toCompany, UUID toFile) {
        if (ImportCheck.active()) return;
        s3.copyObject(b -> b.sourceBucket(bucket).sourceKey(key(company, file)).destinationBucket(bucket).destinationKey(key(toCompany, toFile)));
    }
}
