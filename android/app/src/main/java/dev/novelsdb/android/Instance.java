package dev.novelsdb.android;

import java.net.URI;
import java.util.Locale;

final class Instance {
    final URI base;

    private Instance(URI base) {
        this.base = base;
    }

    static Instance parse(String address) {
        URI uri = URI.create(address.trim()).normalize();
        if (!isWeb(uri) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("请输入完整的 HTTP 或 HTTPS 实例地址，可包含部署路径。");
        }
        String value = uri.toASCIIString();
        return new Instance(URI.create(value.endsWith("/") ? value : value + "/"));
    }

    static boolean isWeb(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
            && uri.getHost() != null && uri.getRawUserInfo() == null
            && uri.getPort() != 0 && uri.getPort() <= 65535;
    }

    String libraryKey() {
        return base.getScheme().toLowerCase(Locale.ROOT) + "://"
            + base.getHost().toLowerCase(Locale.ROOT) + ":" + port(base) + base.getPath();
    }

    boolean sameOrigin(URI uri) {
        return isWeb(uri) && base.getScheme().equalsIgnoreCase(uri.getScheme())
            && base.getHost().equalsIgnoreCase(uri.getHost()) && port(base) == port(uri);
    }

    String route(URI uri) {
        if (!sameOrigin(uri)) return "";
        String prefix = base.getPath();
        String path = uri.normalize().getPath();
        return path.startsWith(prefix) ? "/" + path.substring(prefix.length()) : "";
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
}
