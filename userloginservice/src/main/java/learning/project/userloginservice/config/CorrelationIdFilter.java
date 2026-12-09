package learning.project.userloginservice.config;

import java.io.IOException;
import java.util.Enumeration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

// Registered only by RequestLoggingConfig, outside and before Spring Security.
public class CorrelationIdFilter extends OncePerRequestFilter {
    public static final String HEADER_NAME = "X-Request-ID";
    public static final String MDC_KEY = "requestId";
    private static final String REQUEST_ID_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".requestId";
    private static final String STARTED_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".started";
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Logger logger = LoggerFactory.getLogger(CorrelationIdFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String requestId;
        long started;
        if (request.getDispatcherType() == DispatcherType.ERROR
                && request.getAttribute(REQUEST_ID_ATTRIBUTE) instanceof String existing
                && request.getAttribute(STARTED_ATTRIBUTE) instanceof Long originalStart) {
            requestId = existing;
            started = originalStart;
        } else {
            requestId = resolveRequestId(request);
            started = System.nanoTime();
            request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
            request.setAttribute(STARTED_ATTRIBUTE, started);
        }
        boolean failed = false;
        MDC.put(MDC_KEY, requestId);
        try {
            response.setHeader(HEADER_NAME, requestId);
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error exception) {
            failed = true;
            throw exception;
        } finally {
            try {
                // The container may not have assigned its eventual 500 status yet.
                int status = failed && !response.isCommitted() && response.getStatus() < 400
                        ? 500 : response.getStatus();
                logger.info("HTTP dispatch completed dispatch={} status={} durationMs={} failed={}",
                        request.getDispatcherType(), status,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), failed);
            } finally {
                MDC.remove(MDC_KEY);
            }
        }
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    private String resolveRequestId(HttpServletRequest request) {
        Enumeration<String> values = request.getHeaders(HEADER_NAME);
        if (values != null && values.hasMoreElements()) {
            String candidate = values.nextElement();
            if (!values.hasMoreElements() && candidate != null && UUID_PATTERN.matcher(candidate).matches()) {
                return candidate;
            }
        }
        return UUID.randomUUID().toString();
    }
}
