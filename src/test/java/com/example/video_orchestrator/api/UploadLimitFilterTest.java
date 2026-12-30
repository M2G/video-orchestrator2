package com.example.video_orchestrator.api;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UploadLimitFilterTest {

    private static MockHttpServletRequest post() {
        return new MockHttpServletRequest("POST", "/jobs");
    }

    @Test
    void rejectsUploadBeyondTheLimit() throws Exception {
        var filter = new UploadLimitFilter(1);
        var reached = new AtomicInteger();

        FilterChain outer = (req, res) -> {
            var second = new MockHttpServletResponse();
            filter.doFilter(post(), second, (a, b) -> reached.incrementAndGet());
            assertEquals(429, second.getStatus());
            assertEquals("5", second.getHeader("Retry-After"));
        };

        var first = new MockHttpServletResponse();
        filter.doFilter(post(), first, outer);

        assertEquals(200, first.getStatus());
        assertEquals(0, reached.get());
    }

    @Test
    void releasesThePermitAfterFailure() throws Exception {
        var filter = new UploadLimitFilter(1);

        assertThrows(IllegalStateException.class, () ->
                filter.doFilter(post(), new MockHttpServletResponse(), (a, b) -> {
                    throw new IllegalStateException("boom");
                }));

        var reached = new AtomicInteger();
        var response = new MockHttpServletResponse();
        filter.doFilter(post(), response, (a, b) -> reached.incrementAndGet());

        assertEquals(1, reached.get());
        assertEquals(200, response.getStatus());
    }

    @Test
    void otherRequestsAreNotLimited() throws Exception {
        var filter = new UploadLimitFilter(1);
        var reached = new AtomicInteger();

        FilterChain outer = (req, res) ->
                filter.doFilter(new MockHttpServletRequest("GET", "/jobs/1"), new MockHttpServletResponse(),
                        (a, b) -> reached.incrementAndGet());

        filter.doFilter(post(), new MockHttpServletResponse(), outer);

        assertEquals(1, reached.get());
    }

    @Test
    void rejectsInvalidLimit() {
        assertThrows(IllegalArgumentException.class, () -> new UploadLimitFilter(0));
    }
}
