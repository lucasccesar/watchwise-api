package com.watchwise.watchwise_api.common.tmdb;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TmdbMovieScheduleDetails(
        String id,
        String title,
        @JsonProperty("poster_path") String posterPath,
        @JsonProperty("backdrop_path") String backdropPath,
        @JsonProperty("release_date") String releaseDate,
        Integer runtime,
        List<TmdbGenre> genres,
        String status,
        @JsonProperty("release_dates") TmdbMovieReleaseDates releaseDates,
        @JsonProperty("vote_average") Double voteAverage) {

    public TmdbMovieScheduleDetails(String id, String title, String status, TmdbMovieReleaseDates releaseDates) {
        this(id, title, null, null, null, null, null, status, releaseDates, null);
    }
}
