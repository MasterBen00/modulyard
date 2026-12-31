package com.modulyard.platform.connections;

import com.modulyard.platform.Problem;
import com.modulyard.platform.Trial;
import com.modulyard.platform.internal.transfer.ImportCheck;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads an address that a person typed. It never reaches this server's own network: the address is checked at the moment of
 * connecting, so a name that suddenly points somewhere else does not help an attacker.
 */
@Component
public class OutsideWeb implements AutoCloseable {

    private static final Duration LONGEST = Duration.ofSeconds(60);
    private final boolean localToo;
    private final CloseableHttpClient http;
    private final Trial trial;

    OutsideWeb(@Value("${modulyard.local-addresses:false}") boolean localToo, Trial trial) {
        this.trial = trial;
        this.localToo = localToo;
        var resolver = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                var all = InetAddress.getAllByName(host);
                for (var address : all) if (!localToo && !outside(address)) throw new UnknownHostException("This address is inside our own network");
                return all;
            }

            @Override
            public String resolveCanonicalHostname(String host) { return host; }
        };
        this.http = HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(resolver)
                        .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(10)).setSocketTimeout(Timeout.ofSeconds(20)).build()).build())
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(20)).build())
                .disableRedirectHandling().disableCookieManagement().disableAutomaticRetries().disableAuthCaching().setUserAgent("Modulyard").build();
    }

    /** For services that are not web pages, such as a file server. Connect to the address this gives, not to the name again. */
    public InetAddress machine(String host) throws UnknownHostException {
        real();
        var all = InetAddress.getAllByName(host);
        for (var address : all) if (!localToo && !outside(address)) throw new Connector.Refused("This address is inside a private network.");
        return all[0];
    }

    public record Answer(String type, byte[] body) {}

    private void real() {
        if (ImportCheck.active()) throw Problem.invalid("This record needs to contact an outside service and cannot be checked.");
        if (trial.here()) throw new Connector.Refused("This is a copy to try things in. It never contacts anything outside.");
    }

    /** @param most bytes; a longer answer is refused */
    public Answer get(String address, Map<String, String> headers, int most) throws IOException {
        var request = new HttpGet(checked(address));
        return ask(request, headers, most, "Nothing was found at this address", "The list is larger than ");
    }

    /**
     * Asks a service to do something and reads its answer. Give our own reference along, so that a repeated call is done once.
     *
     * @param most bytes; a longer answer is refused
     */
    public Answer send(String address, Map<String, String> headers, byte[] body, int most) throws IOException {
        var request = new HttpPost(checked(address));
        request.setEntity(new ByteArrayEntity(body, null));
        return ask(request, headers, most, "The service said no", "The answer is larger than ");
    }

    /** @param code of the answer; a service often explains a no in what it says */
    public record Reply(int code, String type, byte[] body) {
        public boolean good() { return code / 100 == 2; }
    }

    /** Like {@link #get}, but a clear no comes back too, so the connector can say why. A service that is down or busy is still an error. */
    public Reply look(String address, Map<String, String> headers, int most) throws IOException {
        return reply(new HttpGet(checked(address)), headers, most, "The answer is larger than ");
    }

    /** Like {@link #send}, but a clear no comes back too, so the connector can say why. A service that is down or busy is still an error. */
    public Reply tell(String address, Map<String, String> headers, byte[] body, int most) throws IOException {
        var request = new HttpPost(checked(address));
        request.setEntity(new ByteArrayEntity(body, null));
        return reply(request, headers, most, "The answer is larger than ");
    }

    /** Like {@link #tell} with another method, such as PUT, PATCH or DELETE. */
    public Reply ask(String method, String address, Map<String, String> headers, byte[] body, int most) throws IOException {
        var request = new HttpUriRequestBase(method, checked(address));
        if (body.length > 0) request.setEntity(new ByteArrayEntity(body, null));
        return reply(request, headers, most, "The answer is larger than ");
    }

    private Answer ask(HttpUriRequestBase request, Map<String, String> headers, int most, String no, String large) throws IOException {
        var reply = reply(request, headers, most, large);
        if (!reply.good()) throw new Connector.Refused(no + " (" + reply.code() + ").");
        return new Answer(reply.type(), reply.body());
    }

    private Reply reply(HttpUriRequestBase request, Map<String, String> headers, int most, String large) throws IOException {
        real();
        headers.forEach(request::setHeader);
        long end = System.nanoTime() + LONGEST.toNanos();
        try {
            return http.execute(request, answer -> {
                int code = answer.getCode();
                if (code == 429 && request instanceof HttpGet) {
                    var after = answer.getFirstHeader("Retry-After");
                    throw new Connector.RateLimited(after == null ? null : retryAfter(after.getValue()));
                }
                if (code == 401 || code == 403) throw new Connector.KeyRefused("The address does not let us in. Check the key.");
                if (code >= 300 && code < 400) throw new Connector.Refused("The address sends us on to another one. Use the last address.");
                boolean no = code >= 400 && code < 500 && code != 408 && code != 429;
                if (!no && code / 100 != 2) throw new IOException("The address answered " + code);
                var body = new ByteArrayOutputStream();
                try (var in = answer.getEntity() == null ? InputStream.nullInputStream() : answer.getEntity().getContent()) {
                    var part = new byte[16_384];
                    for (int n; (n = in.read(part)) > 0; ) {
                        if (body.size() + n > most) throw new Connector.Refused(large + most / 1_000_000 + " MB.");
                        if (System.nanoTime() > end) throw new IOException("The answer took too long");
                        body.write(part, 0, n);
                    }
                }
                var type = answer.getFirstHeader("Content-Type");
                return new Reply(code, type == null ? "" : type.getValue(), body.toByteArray());
            });
        } catch (UnknownHostException e) {
            throw new IOException("This address was not found, or it is inside a private network");
        }
    }

    static Duration retryAfter(String value) {
        var token = value.strip();
        if (token.matches("[0-9]+")) {
            try {
                return Duration.ofSeconds(Long.parseLong(token));
            } catch (NumberFormatException e) {
                return Duration.ofSeconds(Long.MAX_VALUE);
            }
        }
        try {
            var delay = Duration.between(Instant.now(), ZonedDateTime.parse(token, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Sends something and gives the code of the answer. Anything but a 2xx answer is an error. */
    public int post(String address, Map<String, String> headers, byte[] body) throws IOException {
        real();
        var request = new HttpPost(checked(address));
        headers.forEach(request::setHeader);
        request.setEntity(new ByteArrayEntity(body, null));
        try {
            return http.execute(request, answer -> {
                // What it says is of no use to us, and could be endless.
                request.abort();
                if (answer.getCode() / 100 != 2) throw new IOException("The address answered " + answer.getCode());
                return answer.getCode();
            });
        } catch (UnknownHostException e) {
            throw new IOException("This address was not found, or it is inside a private network");
        }
    }

    /** Stops with a message when this cannot be an address outside. */
    public URI checked(String address) {
        URI uri;
        try {
            uri = URI.create(address.strip());
        } catch (IllegalArgumentException e) {
            throw new Connector.Refused("This is not a web address.");
        }
        if (uri.getHost() == null || uri.getUserInfo() != null || !("https".equals(uri.getScheme()) || localToo && "http".equals(uri.getScheme()))) {
            throw new Connector.Refused("Use an address that starts with https://");
        }
        return uri;
    }

    public static boolean outside(InetAddress address) {
        if (address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        var b = address.getAddress();
        int first = b[0] & 255, second = b[1] & 255;
        // Only the public part of IPv6, without the ranges that carry an IPv4 address inside.
        if (address instanceof Inet6Address) return (first & 0xe0) == 0x20 && !(first == 0x20 && second == 2) && !(first == 0x20 && second == 1 && b[2] == 0);
        return first != 0 && first < 240 && !(first == 100 && second >= 64 && second < 128) && !(first == 192 && second == 0 && b[2] == 0) && !(first == 198 && (second & 254) == 18);
    }

    @Override
    public void close() throws IOException { http.close(); }
}
