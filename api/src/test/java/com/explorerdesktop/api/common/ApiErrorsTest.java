// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

class ApiErrorsTest {

    private final ApiErrors errors = new ApiErrors();

    @Test
    void passesOnWhatIsWordedForPeople() {
        assertThat(errors.badRequest(new IllegalArgumentException("Choose a date"))).extracting(ProblemDetail::getStatus, ProblemDetail::getDetail)
                .containsExactly(400, "Choose a date");
        assertThat(errors.notFound(new NoSuchElementException("Run not found")).getStatus()).isEqualTo(404);
    }

    @Test
    void doesNotBlamePeopleForFaultsInTheProgram() {
        var wrong = catchThrowableOfType(IllegalArgumentException.class, () -> UUID.fromString("secret text"));
        assertThat(errors.badRequest(wrong)).satisfies(p -> assertThat(p.getStatus()).isEqualTo(500)).satisfies(p -> assertThat(p.getDetail()).doesNotContain("secret"));
        var empty = catchThrowableOfType(NoSuchElementException.class, () -> List.of().iterator().next());
        assertThat(errors.notFound(empty).getStatus()).isEqualTo(500);
    }
}
