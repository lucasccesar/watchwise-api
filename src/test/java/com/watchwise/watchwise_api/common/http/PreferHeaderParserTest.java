package com.watchwise.watchwise_api.common.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PreferHeaderParserTest {

    @Test
    @DisplayName("[prefersMinimalRepresentation] Should Return False - When Headers Are Null Empty Or Blank")
    void shouldReturnFalseWhenHeadersAreNullEmptyOrBlank() {
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(null)).isFalse();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of())).isFalse();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of(" ", "\t"))).isFalse();
    }

    @Test
    @DisplayName("[prefersMinimalRepresentation] Should Recognize Minimal Return Preference - When Header Uses Valid Forms")
    void shouldRecognizeMinimalReturnPreferenceWhenHeaderUsesValidForms() {
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("return=minimal"))).isTrue();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("RETURN=MINIMAL"))).isTrue();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("return = \"minimal\""))).isTrue();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("return=minimal; handled=strict"))).isTrue();
    }

    @Test
    @DisplayName("[prefersMinimalRepresentation] Should Find Minimal Preference - When Preferences Span Headers")
    void shouldFindMinimalPreferenceWhenPreferencesSpanHeaders() {
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("respond-async, return=minimal"))).isTrue();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(List.of("respond-async", "return=minimal"))).isTrue();
    }

    @Test
    @DisplayName("[prefersMinimalRepresentation] Should Honor First Return Preference - When Return Preferences Repeat")
    void shouldHonorFirstReturnPreferenceWhenReturnPreferencesRepeat() {
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(
                List.of("return=representation, return=minimal"))).isFalse();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(
                List.of("return=minimal, return=representation"))).isTrue();
    }

    @Test
    @DisplayName("[prefersMinimalRepresentation] Should Ignore Quoted Commas - When Scanning Preferences")
    void shouldIgnoreQuotedCommasWhenScanningPreferences() {
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(
                List.of("foo=\"a,return=minimal\", return=representation"))).isFalse();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(
                List.of("foo=\"a,b\", return=minimal"))).isTrue();
        assertThat(PreferHeaderParser.prefersMinimalRepresentation(
                List.of("foo=\"a\\\",return=minimal\", return=representation"))).isFalse();
    }
}
