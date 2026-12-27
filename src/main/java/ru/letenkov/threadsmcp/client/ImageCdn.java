package ru.letenkov.threadsmcp.client;

import java.net.URI;
import java.util.Locale;

import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.ADDRESS_REJECTED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.CDN_BODY_INVALID;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.CDN_PEER_MISMATCH;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.CDN_URL_REJECTED;
import static ru.letenkov.threadsmcp.client.ImageExchange.Key;
import static ru.letenkov.threadsmcp.client.ImageExchange.Request;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step;

/** Accept only explicit, public IPv4 routes. IPv6 and ambiguous address forms fail closed. */
final class ImageCdn {
    private ImageCdn() {}

    static URI link(String value, boolean threads) {
        if (value == null || value.length() > 8192 || !value.matches("[!-~]+")) {
            throw invalid();
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException unsafe) {
            throw invalid();
        }
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme())
                || host == null
                || !host.equals(uri.getRawAuthority())
                || uri.getRawFragment() != null
                || uri.getRawPath().length() < 2
                || !uri.normalize().equals(uri)
                || host.length() > 253) {
            throw invalid();
        }
        String domain = host.toLowerCase(Locale.ROOT);
        if (!domain.endsWith(".fbcdn.net") && !(threads && domain.endsWith(".cdninstagram.com"))) {
            throw invalid();
        }
        return uri;
    }

    static boolean allowed(String ip) {
        if (ip == null || !ip.matches("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}")) {
            return false;
        }
        int n = 0;
        for (String part : ip.split("\\.")) {
            int octet = Integer.parseInt(part);
            if (octet > 255) {
                return false;
            }
            n = n << 8 | octet;
        }
        int a = n >>> 24;
        int b = n >>> 16 & 255;
        int c = n >>> 8 & 255;
        return a > 0
                && a < 224
                && a != 10
                && a != 127
                && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 169 && b == 254)
                && !(a == 172 && b >= 16 && b <= 31)
                && !(a == 192 && (b == 168 || b == 0 || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                && !(a == 203 && b == 0 && c == 113);
    }

    static byte[] read(ImageExchange wire, URI uri, Step step) {
        var addresses = wire.resolve(uri.getHost());
        if (addresses.isEmpty() || addresses.size() > 16 || !addresses.stream().allMatch(ImageCdn::allowed)) {
            throw ImageDiagnostic.stop(ADDRESS_REJECTED);
        }
        String pin = addresses.getFirst();
        var response = wire.exchange(new Request(step, "GET", uri, Key.NONE, null, null, pin));
        if (response.status() != 200) {
            throw ImageDiagnostic.graph(response.status(), null);
        }
        if (!pin.equals(response.peer())) {
            throw ImageDiagnostic.stop(CDN_PEER_MISMATCH);
        }
        byte[] body = response.body();
        if (body == null
                || body.length < 8
                || body.length > 8_000_000
                || !(body[0] == (byte) 0x89 && "image/png".equals(response.type())
                        || body[0] == (byte) 0xff && "image/jpeg".equals(response.type()))) {
            throw ImageDiagnostic.rejectedImage(CDN_BODY_INVALID);
        }
        return body;
    }

    private static ImageDiagnostic.Stop invalid() {
        return ImageDiagnostic.stop(CDN_URL_REJECTED);
    }
}
