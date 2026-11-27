package com.devmind.ai.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CurlResponseTest {
    @Test
    void parsesBodyStatusAndTiming() {
        String output = "{\"total\":42}\nWASKEL_STATUS:200\nWASKEL_TIME:0.153\n";

        CurlResponse response = CurlResponse.parse(output).orElseThrow();

        assertThat(response.httpStatus()).isEqualTo(200);
        assertThat(response.durationMs()).isEqualTo(153);
        assertThat(response.body()).isEqualTo("{\"total\":42}");
    }

    @Test
    void emptyBodyStaysNull() {
        CurlResponse response = CurlResponse.parse("\nWASKEL_STATUS:204\nWASKEL_TIME:0.010\n").orElseThrow();

        assertThat(response.httpStatus()).isEqualTo(204);
        assertThat(response.body()).isNull();
    }

    @Test
    void missingMarkersReturnEmpty() {
        assertThat(CurlResponse.parse("curl: (7) Failed to connect")).isEmpty();
        assertThat(CurlResponse.parse(null)).isEmpty();
    }
}
