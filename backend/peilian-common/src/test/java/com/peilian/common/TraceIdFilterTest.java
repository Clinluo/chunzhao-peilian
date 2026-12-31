package com.peilian.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TraceIdFilterTest {

    @RestController
    static class PingController {
        @GetMapping("/ping")
        String ping() {
            return "pong:" + TraceIdHolder.current();
        }
    }

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new PingController())
            .addFilters(new TraceIdFilter())
            .build();

    @AfterEach
    void tearDown() {
        TraceIdHolder.clear();
    }

    @Test
    void generates16HexTraceId_whenAbsent() throws Exception {
        String body = mockMvc.perform(get("/ping"))
                .andExpect(status().isOk())
                .andExpect(header().exists(TraceIdHolder.RESPONSE_HEADER))
                .andReturn().getResponse().getContentAsString();

        String header = mockMvc.perform(get("/ping"))
                .andReturn().getResponse().getHeader(TraceIdHolder.RESPONSE_HEADER);
        assertThat(header).matches("[0-9a-f]{16}");
        assertThat(body).startsWith("pong:");
        assertThat(TraceIdHolder.current()).as("MDC 应在请求结束后清理").isNull();
    }

    @Test
    void reusesValidIncomingRequestId() throws Exception {
        mockMvc.perform(get("/ping").header(TraceIdHolder.REQUEST_HEADER, "req-12345678"))
                .andExpect(status().isOk())
                .andExpect(header().string(TraceIdHolder.RESPONSE_HEADER, "req-12345678"));
    }

    @Test
    void replacesUnsafeIncomingId() throws Exception {
        String header = mockMvc.perform(get("/ping").header(TraceIdHolder.REQUEST_HEADER, "<script>alert(1)</script>"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader(TraceIdHolder.RESPONSE_HEADER);
        assertThat(header).matches("[0-9a-f]{16}");
    }

    @Test
    void generatedIdsAreDistinct() {
        assertThat(TraceIdFilter.generate()).isNotEqualTo(TraceIdFilter.generate());
    }
}
