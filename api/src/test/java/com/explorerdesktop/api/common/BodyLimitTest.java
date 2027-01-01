// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

class BodyLimitTest {

    private static final int MEGABYTE = 1024 * 1024;

    /** A request that does not say how long it is. */
    private static MockHttpServletRequest unmeasured(int length) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/tools") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(new byte[length]);
        return request;
    }

    private static long read(MockHttpServletRequest request) throws Exception {
        long[] read = new long[1];
        new BodyLimit().doFilter(request, new MockHttpServletResponse(), (limited, response) -> read[0] = limited.getInputStream().readAllBytes().length);
        return read[0];
    }

    @Test
    void countsWhatIsReadWhenTheLengthIsNotKnown() throws Exception {
        assertThat(read(unmeasured(6 * MEGABYTE))).isEqualTo(6L * MEGABYTE);
        MockHttpServletRequest large = unmeasured(6 * MEGABYTE + 1);
        assertThatThrownBy(() -> read(large)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("At most 6 MB");
    }
}
