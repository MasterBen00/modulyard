package com.modulyard;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;

/** A small SFTP server on this computer. User "shop", password "open". */
class SftpBox implements AutoCloseable {

    final Path root;
    final String fingerprint;
    private final SshServer server = SshServer.setUpDefaultServer();

    SftpBox(Path root) throws Exception {
        this.root = root;
        var keys = new SimpleGeneratorHostKeyProvider();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(keys);
        server.setPasswordAuthenticator((user, password, session) -> user.equals("shop") && password.equals("open"));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        server.setFileSystemFactory(new VirtualFileSystemFactory(root));
        server.start();
        fingerprint = KeyUtils.getFingerPrint(keys.loadKeys(null).iterator().next().getPublic());
        for (var folder : List.of("in", "out")) Files.createDirectory(root.resolve(folder));
    }

    Map<String, String> settings(String... more) {
        var all = new HashMap<>(Map.of("host", "127.0.0.1", "port", String.valueOf(server.getPort()), "user", "shop", "password", "open", "fingerprint", fingerprint, "in", "in", "out", "out"));
        for (int i = 0; i < more.length; i += 2) if (more[i + 1] == null) all.remove(more[i]); else all.put(more[i], more[i + 1]);
        return all;
    }

    @Override public void close() throws IOException { server.stop(true); }
}
