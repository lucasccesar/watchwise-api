package com.watchwise.watchwise_api.common.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CorsConfigTest {

    @Test
    @DisplayName("[corsConfigurationSource] Should Expose Preference Applied - When Configuring Cors")
    void shouldExposePreferenceAppliedWhenConfiguringCors() {
        CorsConfiguration configuration = new CorsConfig()
                .corsConfigurationSource(List.of("https://watchwise.example"))
                .getCorsConfiguration(new MockHttpServletRequest("GET", "/"));

        assertThat(configuration).isNotNull();
        assertThat(configuration.getExposedHeaders())
                .contains("X-XSRF-TOKEN", "Preference-Applied");
    }
}
