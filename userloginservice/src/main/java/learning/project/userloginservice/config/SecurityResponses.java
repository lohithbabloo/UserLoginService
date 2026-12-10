package learning.project.userloginservice.config;

import java.io.IOException;
import java.util.Map;
import org.slf4j.MDC;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** Machine-readable security failures; never include exception messages or credentials. */
public final class SecurityResponses {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private SecurityResponses() {}

    public static void write(HttpServletResponse response, int status, String code,
            boolean rejectedBeforeExecution) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        // HEAD responses have no JSON body; keep the same distinguishable code.
        response.setHeader("X-Auth-Error", code);
        String requestId = MDC.get(CorrelationIdFilter.MDC_KEY);
        response.getWriter().write(JSON.writeValueAsString(Map.of(
                "code", code, "status", status, "rejectedBeforeExecution", rejectedBeforeExecution,
                "requestId", requestId == null ? "" : requestId)));
    }
}
