// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.explorerdesktop.api.common.AppProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SecurityConfigTest {

    @ParameterizedTest
    @CsvSource({"tenant,''", "tenant,", "'',client", ",client"})
    void doesNotStartWithoutKnowingWhoMaySignIn(String tenant, String client) {
        AppProperties app = new AppProperties(new AppProperties.Entra(tenant, client), null, null, null, false);
        SecurityConfig config = new SecurityConfig();
        assertThatIllegalStateException().isThrownBy(() -> config.entra(null, app)).withMessageContaining("ENTRA_CLIENT_ID");
    }
}
