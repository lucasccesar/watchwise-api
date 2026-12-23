package com.watchwise.watchwise_api.top5entry.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record Top5ReplaceRequestDTO(@NotNull @Size(max = 5) List<@NotNull @Valid Item> items) {

    public static final String POSTER_URL_PREFIX = "https://image.tmdb.org/t/p/w342";

    public record Item(
            @NotBlank @Size(max = 20) String tmdbId,
            @Size(max = 2048) @Pattern(regexp = "^https://image\\.tmdb\\.org/t/p/w342/.+$") String customPosterUrl) {
    }
}
