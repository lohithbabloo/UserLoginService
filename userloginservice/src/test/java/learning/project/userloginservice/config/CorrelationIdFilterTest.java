package learning.project.userloginservice.config;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.ServletException;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;

class CorrelationIdFilterTest {
    private final CorrelationIdFilter filter = new CorrelationIdFilter();
    private final Logger logger = (Logger) LoggerFactory.getLogger(CorrelationIdFilter.class);
    private ListAppender<ILoggingEvent> events;

    @BeforeEach
    void captureLogs() {
        events = new ListAppender<>() {
            @Override
            protected void append(ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        events.start();
        logger.addAppender(events);
    }

    @AfterEach
    void cleanup() {
        logger.detachAppender(events);
        MDC.clear();
    }

    @Test
    void preservesValidIdAndOtherMdcWhileLoggingOnlySafeCompletionFields() throws Exception {
        String id = UUID.randomUUID().toString().toUpperCase();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sensitive-path");
        request.addHeader("x-request-id", id);
        request.addHeader("Authorization", "sensitive-credential");
        request.setQueryString("token=sensitive-query");
        request.setContent("sensitive-body".getBytes());
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put("otherContext", "keep-me");

        filter.doFilter(request, response, (req, res) -> {
            assertEquals(id, MDC.get("requestId"));
            assertEquals(id, response.getHeader("X-Request-ID"));
            response.setStatus(403);
        });

        assertNull(MDC.get("requestId"));
        assertEquals("keep-me", MDC.get("otherContext"));
        assertEquals(1, events.list.size());
        ILoggingEvent event = events.list.get(0);
        assertEquals(id, event.getMDCPropertyMap().get("requestId"));
        assertTrue(event.getFormattedMessage().matches(
                "HTTP dispatch completed dispatch=REQUEST status=403 durationMs=\\d+ failed=false"));
        assertFalse(event.getFormattedMessage().contains("sensitive"));
        assertNull(event.getThrowableProxy());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "not-a-uuid", "1-1-1-1-1",
            "fd9d140c-2650-49af-8d94-481841328025\r\nInjected: value",
            "fd9d140c-2650-49af-8d94-481841328025,fd9d140c-2650-49af-8d94-481841328025"})
    void generatesUuidForAbsentOrInvalidHeaders(String incoming) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (incoming != null) request.addHeader("X-Request-ID", incoming);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            assertEquals(response.getHeader("X-Request-ID"), MDC.get("requestId"));
        });
        String id = response.getHeader("X-Request-ID");
        assertEquals(id, UUID.fromString(id).toString());
        assertNotEquals(incoming, id);
        assertNull(MDC.get("requestId"));
    }

    @Test
    void rejectsMultipleHeaderValuesAndDoesNotReuseIdsBetweenRequests() throws Exception {
        MockHttpServletRequest first = new MockHttpServletRequest();
        String supplied = UUID.randomUUID().toString();
        first.addHeader("X-Request-ID", supplied);
        first.addHeader("X-Request-ID", supplied);
        MockHttpServletResponse firstResponse = new MockHttpServletResponse();
        filter.doFilter(first, firstResponse, (req, res) -> {});
        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest(), secondResponse, (req, res) -> {});
        assertNotEquals(supplied, firstResponse.getHeader("X-Request-ID"));
        assertNotEquals(firstResponse.getHeader("X-Request-ID"), secondResponse.getHeader("X-Request-ID"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"io", "servlet", "runtime", "error"})
    void cleansMdcAndLogsFailureWithoutExceptionDetails(String kind) {
        Throwable failure = switch (kind) {
            case "io" -> new IOException("sensitive-exception");
            case "servlet" -> new ServletException("sensitive-exception");
            case "runtime" -> new IllegalStateException("sensitive-exception");
            default -> new AssertionError("sensitive-exception");
        };
        MockHttpServletResponse response = new MockHttpServletResponse();
        Throwable actual = assertThrows(failure.getClass(), () -> filter.doFilter(
                new MockHttpServletRequest(), response, (req, res) -> {
                    assertNotNull(MDC.get("requestId"));
                    if (failure instanceof IOException e) throw e;
                    if (failure instanceof ServletException e) throw e;
                    if (failure instanceof RuntimeException e) throw e;
                    throw (Error) failure;
                }));
        assertSame(failure, actual);
        assertNull(MDC.get("requestId"));
        assertNotNull(response.getHeader("X-Request-ID"));
        assertTrue(events.list.get(0).getFormattedMessage().matches(
                "HTTP dispatch completed dispatch=REQUEST status=500 durationMs=\\d+ failed=true"));
        assertNull(events.list.get(0).getThrowableProxy());
    }

    @Test
    void errorDispatchRetainsGeneratedIdAndLogsFinalStatusWithMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(403));
        String id = response.getHeader("X-Request-ID");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/original");
        filter.doFilter(request, response, (req, res) -> {
            assertEquals(id, MDC.get("requestId"));
            response.setStatus(401);
        });
        assertEquals(id, response.getHeader("X-Request-ID"));
        assertNull(MDC.get("requestId"));
        assertEquals(2, events.list.size());
        assertEquals(id, events.list.get(1).getMDCPropertyMap().get("requestId"));
        assertTrue(events.list.get(1).getFormattedMessage().matches(
                "HTTP dispatch completed dispatch=ERROR status=401 durationMs=\\d+ failed=false"));
    }
}
