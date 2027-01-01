package com.modulyard.platform.internal.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

class FileStoreTest {

    /** A new server has no place for files yet. The first people to send one may do so at the same moment, also through two servers. */
    @Test
    void theFirstFilesMayComeTogether() throws Exception {
        try (var server = new GenericContainer<>("rustfs/rustfs:1.1.0").withEnv("RUSTFS_ACCESS_KEY", "test-access").withEnv("RUSTFS_SECRET_KEY", "test-secret-key")
                .withExposedPorts(9000).waitingFor(Wait.forHttp("/health").forPort(9000)); var people = Executors.newFixedThreadPool(12)) {
            server.start();
            var url = URI.create("http://" + server.getHost() + ":" + server.getMappedPort(9000));
            var company = UUID.randomUUID();
            for (int round = 0; round < 15; round++) {
                var one = new FileStore(url, "test-access", "test-secret-key", "files-" + round);
                var two = new FileStore(url, "test-access", "test-secret-key", "files-" + round);
                var work = new ArrayList<Callable<UUID>>();
                for (int i = 0; i < 12; i++) {
                    var store = i % 2 == 0 ? one : two;
                    work.add(() -> {
                        var file = UUID.randomUUID();
                        store.save(company, file, file.toString().getBytes(), "text/plain");
                        return file;
                    });
                }
                for (var done : people.invokeAll(work)) {
                    var file = done.get();
                    try (var kept = one.open(company, file)) { assertThat(new String(kept.readAllBytes())).isEqualTo(file.toString()); }
                }
            }
        }
    }
}
