package com.modulyard.platform.internal.connections;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SftpException;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.UserInfo;
import com.modulyard.platform.connections.Connector;
import com.modulyard.platform.connections.OutsideWeb;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Files on an SFTP server, the usual way to exchange files with a large customer, a bank or an older program. Reads one list like a list at a
 * web address, puts files there, and picks up files that others left. The server must show the fingerprint that was agreed, so nobody can stand
 * in its place.
 */
@Component
class FileServer implements Connector {

    private static final int MOST_BYTES = 20_000_000;
    private static final int MOST_FILES = 200;

    private final OutsideWeb web;
    private final JsonMapper json;

    FileServer(OutsideWeb web, JsonMapper json) {
        this.web = web;
        this.json = json;
    }

    @Override public String key() { return "sftp"; }
    @Override public String title() { return "Files on an SFTP server"; }
    @Override public Kind kind() { return Kind.FILES; }
    @Override public String about() { return "Reports by email can also be put on this server, and other parts of the app exchange files here. Leave the fingerprint empty at first: the test then tells you which one the server shows. Compare it with what the owner of the server gave you."; }

    @Override
    public List<Setting> settings() {
        return List.of(new Setting("host", "Name of the server, such as sftp.example.com", false), new Setting("port", "Port, usually 22", false, true), new Setting("user", "User name", false),
                new Setting("password", "Password, or leave empty and use a private key", true, true), new Setting("key", "Private key, as text", true, true), new Setting("fingerprint", "Fingerprint of the server, such as SHA256:abc", false, true),
                new Setting("out", "Folder where we put files", false, true), new Setting("in", "Folder where we pick up files", false, true),
                new Setting("list", "A CSV or JSON list to read, such as prices/list.csv", false, true), new Setting("number", "Column of that list with a number or code that never changes", false, true), WebList.TOGETHER);
    }

    @Override
    public Map<String, String> wrongSettings(Map<String, String> s) {
        var wrong = new HashMap<String, String>();
        if (s.get("host") != null && !s.get("host").matches("[A-Za-z0-9.:-]{1,255}")) wrong.put("host", "Enter only the name, without sftp:// before it.");
        if (s.get("port") != null && !s.get("port").matches("[1-9]\\d{0,4}")) wrong.put("port", "Enter a number, such as 22.");
        if (s.get("password") == null && s.get("key") == null) wrong.put("password", "Enter a password or a private key.");
        if (s.get("fingerprint") != null && !s.get("fingerprint").matches("SHA256:[A-Za-z0-9+/]{43}=?")) wrong.put("fingerprint", "It starts with SHA256: and has 43 letters after that.");
        if (s.get("list") != null && s.get("number") == null) wrong.put("number", "Enter the column too.");
        return wrong;
    }

    @Override public List<Feed> feeds() { return List.of(new Feed("list", "Rows of the list", null)); }

    @Override
    public Page pull(Call call, String feed, String cursor) throws Exception {
        if (call.settings().get("list") == null) throw new Refused("Enter in the connection which file has the list.");
        return new Page(on(call.settings(), sftp -> WebList.items(json, read(sftp, call.settings().get("list")), call.settings())), null, false);
    }

    /**
     * put: name and content (Base64). waiting: names of the files to pick up. get: the content of one of them. done: moves one to the folder
     * "done" beside it, so it is not read again.
     */
    @Override
    public Map<String, Object> call(Call call) throws Exception {
        var s = call.settings();
        String out = folder(s.get("out")), in = folder(s.get("in"));
        return on(s, sftp -> switch (call.operation()) {
            case TEST -> {
                sftp.ls(out.isEmpty() ? "." : out);
                sftp.ls(in.isEmpty() ? "." : in);
                yield Map.of("ok", true);
            }
            case "put" -> {
                var name = name(call);
                // Another program must never pick up half a file.
                sftp.put(new ByteArrayInputStream(Base64.getDecoder().decode((String) call.data().get("content"))), out + name + ".part");
                remove(sftp, out + name);
                sftp.rename(out + name + ".part", out + name);
                yield Map.of("name", name);
            }
            case "waiting" -> {
                if (in.isEmpty()) yield Map.of("names", List.of());
                var names = new ArrayList<String>();
                sftp.ls(in, e -> {
                    if (e.getAttrs().isReg() && !e.getFilename().startsWith(".") && !e.getFilename().endsWith(".part")) names.add(e.getFilename());
                    return names.size() >= MOST_FILES ? ChannelSftp.LsEntrySelector.BREAK : ChannelSftp.LsEntrySelector.CONTINUE;
                });
                yield Map.of("names", names.stream().sorted().toList());
            }
            case "get" -> Map.of("content", Base64.getEncoder().encodeToString(read(sftp, in + name(call))));
            case "done" -> {
                try {
                    sftp.mkdir(in + "done");
                } catch (SftpException there) {
                    // It is there already. If not, the next step says so.
                }
                remove(sftp, in + "done/" + name(call));
                sftp.rename(in + name(call), in + "done/" + name(call));
                yield Map.of();
            }
            default -> throw new Refused("This service cannot do that.");
        });
    }

    private static String folder(String text) { return text == null || text.isBlank() ? "" : text.strip().replaceFirst("/*$", "/"); }

    /** A plain file name, never a way into another folder. */
    private static String name(Call call) {
        var name = String.valueOf(call.data().get("name"));
        if (name.isBlank() || name.length() > 200 || name.startsWith(".") || name.matches(".*[/\\\\*?\\p{Cntrl}].*")) throw new Refused("This name cannot be used for a file.");
        return name;
    }

    private static void remove(ChannelSftp sftp, String path) throws SftpException {
        try {
            sftp.rm(path);
        } catch (SftpException e) {
            if (e.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw e;
        }
    }

    private static byte[] read(ChannelSftp sftp, String path) throws SftpException, IOException {
        try (var file = sftp.get(path)) {
            var bytes = file.readNBytes(MOST_BYTES + 1);
            if (bytes.length > MOST_BYTES) throw new Refused("The file is larger than " + MOST_BYTES / 1_000_000 + " MB.");
            return bytes;
        }
    }

    private interface Work<T> { T with(ChannelSftp sftp) throws SftpException, IOException; }

    private <T> T on(Map<String, String> s, Work<T> work) throws Exception {
        var machine = web.machine(s.get("host"));
        int port = s.get("port") == null ? 22 : Integer.parseInt(s.get("port"));
        var shown = new String[1];
        var ssh = new JSch();
        Session session = null;
        try {
            if (s.get("key") != null) ssh.addIdentity("key", s.get("key").strip().concat("\n").getBytes(StandardCharsets.UTF_8), null, null);
            session = ssh.getSession(s.get("user"), s.get("host"), port);
            if (s.get("password") != null) session.setPassword(s.get("password"));
            session.setHostKeyRepository(new OnlyThis(s.get("fingerprint"), shown));
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("PreferredAuthentications", s.get("key") == null ? "password,keyboard-interactive" : "publickey,password");
            session.setSocketFactory(new To(machine));
            session.setTimeout(20_000);
            session.connect(15_000);
            var sftp = (ChannelSftp) session.openChannel("sftp");
            sftp.connect(15_000);
            return work.with(sftp);
        } catch (JSchException e) {
            if (shown[0] != null && s.get("fingerprint") == null) throw new Refused("The server shows the fingerprint " + shown[0] + ". Compare it with the one its owner gave you, then enter it.");
            if (shown[0] != null) throw new KeyRefused("The server shows another fingerprint, " + shown[0] + ". Ask its owner whether it really changed.");
            var said = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (said.contains("auth")) throw new KeyRefused("The server does not let us in. Check the user name and the password or key.");
            if (said.contains("invalid privatekey")) throw new KeyRefused("The private key cannot be read. Use one without a passphrase.");
            throw new IOException("The file server cannot be reached", e);
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) throw new Refused("A folder or file of this connection is not on the server.");
            if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) throw new Refused("This user may not do that on the server.");
            throw new IOException("The file server stopped", e);
        } finally {
            if (session != null) session.disconnect();
        }
    }

    /** Connects to the address that was checked, whatever the name points to a moment later. */
    private record To(java.net.InetAddress machine) implements SocketFactory {
        @Override
        public Socket createSocket(String host, int port) throws IOException {
            var socket = new Socket();
            socket.connect(new InetSocketAddress(machine, port), 10_000);
            return socket;
        }
        @Override public InputStream getInputStream(Socket socket) throws IOException { return socket.getInputStream(); }
        @Override public OutputStream getOutputStream(Socket socket) throws IOException { return socket.getOutputStream(); }
    }

    /** Knows one server, by its fingerprint. */
    private record OnlyThis(String fingerprint, String[] shown) implements HostKeyRepository {
        @Override
        public int check(String host, byte[] key) {
            try {
                var its = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key));
                if (fingerprint != null && its.equals(fingerprint.replaceFirst("=$", ""))) return OK;
                shown[0] = its;
                return fingerprint == null ? NOT_INCLUDED : CHANGED;
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
        @Override public void add(HostKey key, UserInfo ui) {}
        @Override public void remove(String host, String type) {}
        @Override public void remove(String host, String type, byte[] key) {}
        @Override public String getKnownHostsRepositoryID() { return "agreed fingerprint"; }
        @Override public HostKey[] getHostKey() { return new HostKey[0]; }
        @Override public HostKey[] getHostKey(String host, String type) { return new HostKey[0]; }
    }
}
