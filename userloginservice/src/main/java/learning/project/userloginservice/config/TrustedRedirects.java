package learning.project.userloginservice.config;

import java.net.URI;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TrustedRedirects {
    private static final Pattern ROUTE = Pattern.compile("/[A-Za-z0-9_.-]+/commits(?:/[a-fA-F0-9]{7,64})?/?");
    private final URI origin;

    public TrustedRedirects(@Value("${app.devsync.origin:http://localhost:3001}") String configuredOrigin) {
        URI parsed = URI.create(configuredOrigin);
        if (!isHttpOrigin(parsed) || (parsed.getRawPath() != null && !parsed.getRawPath().isEmpty()
                && !parsed.getRawPath().equals("/")) || parsed.getRawQuery() != null || parsed.getRawFragment() != null) {
            throw new IllegalArgumentException("app.devsync.origin must be an HTTP(S) origin");
        }
        origin = URI.create(parsed.getScheme() + "://" + parsed.getRawAuthority());
    }

    public String origin() { return origin.toString(); }

    public String destination(String candidate) {
        String fallback = origin + "/";
        if (candidate == null || candidate.length() > 4096 || candidate.contains("\\")
                || candidate.chars().anyMatch(c -> c <= 32 || c == 127)
                || Pattern.compile("(?i)%0[0-9a-f]|%1[0-9a-f]|%7f").matcher(candidate).find()) return fallback;
        try {
            URI target = URI.create(candidate);
            if (!isHttpOrigin(target) || !origin.getScheme().equalsIgnoreCase(target.getScheme())
                    || !origin.getHost().equalsIgnoreCase(target.getHost())
                    || effectivePort(origin) != effectivePort(target)) return fallback;
            String path = target.getRawPath();
            if (!"/".equals(path) && (path == null || !ROUTE.matcher(path).matches()
                    || path.startsWith("/./") || path.startsWith("/../"))) return fallback;
            // Rebuild with the configured origin; query and fragment remain opaque data.
            return origin + path + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery())
                    + (target.getRawFragment() == null ? "" : "#" + target.getRawFragment());
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }

    private static boolean isHttpOrigin(URI uri) {
        return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null;
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() == -1 ? ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80) : uri.getPort();
    }
}
