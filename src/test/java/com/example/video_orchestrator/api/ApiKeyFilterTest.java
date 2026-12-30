package com.example.video_orchestrator.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiKeyFilterTest {

    private int call(ApiKeyFilter filter, String method, String uri, String key) throws Exception {
        var request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        if (key != null) {
            request.addHeader("X-API-Key", key);
        }
        var response = new MockHttpServletResponse();
        var reached = new AtomicInteger();
        filter.doFilter(request, response, (a, b) -> reached.incrementAndGet());
        if (response.getStatus() == 200) {
            assertEquals(1, reached.get());
        } else {
            assertEquals(0, reached.get(), "a rejected request must not reach the controller");
        }
        return response.getStatus();
    }

    @Test
    void rejectsJobsRoutesWithoutKey() throws Exception {
        var filter = new ApiKeyFilter("secret");

        assertEquals(401, call(filter, "POST", "/jobs", null));
        assertEquals(401, call(filter, "GET", "/jobs/1", null));
        assertEquals(401, call(filter, "GET", "/jobs/1/download", null));
    }

    @Test
    void rejectsWrongKeyAcceptsRightKey() throws Exception {
        var filter = new ApiKeyFilter("secret");

        assertEquals(401, call(filter, "GET", "/jobs/1", "wrong"));
        assertEquals(200, call(filter, "GET", "/jobs/1", "secret"));
    }

    @Test
    void streamsStayPublic() throws Exception {
        var filter = new ApiKeyFilter("secret");

        assertEquals(200, call(filter, "GET", "/streams/video/1/index.m3u8", null));
    }

    @Test
    void disabledWhenKeyIsEmpty() throws Exception {
        assertEquals(200, call(new ApiKeyFilter(""), "GET", "/jobs/1", null));
        assertEquals(200, call(new ApiKeyFilter("  "), "POST", "/jobs", null));
    }
}
