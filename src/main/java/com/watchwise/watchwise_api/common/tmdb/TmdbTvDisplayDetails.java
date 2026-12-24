package com.watchwise.watchwise_api.common.tmdb;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TmdbTvDisplayDetails(
        String id,
        String name,
        @JsonProperty("first_air_date") String firstAirDate,
        @JsonProperty("poster_path") String posterPath,
        @JsonProperty("backdrop_path") String backdropPath,
        List<TmdbSeasonSummary> seasons,
        @JsonProperty("vote_average") Double voteAverage,
        String status,
        List<TmdbNetwork> networks,
        @JsonProperty("episode_run_time") List<Integer> episodeRunTime,
        List<TmdbGenre> genres,
        @JsonProperty("number_of_seasons") Integer numberOfSeasons,
        @JsonProperty("number_of_episodes") Integer numberOfEpisodes) {

    public TmdbTvDisplayDetails(String id, String name, String firstAirDate, String posterPath,
            String backdropPath, List<TmdbSeasonSummary> seasons, Double voteAverage) {
        this(id, name, firstAirDate, posterPath, backdropPath, seasons, voteAverage,
                null, null, null, null, null, null);
    }

    public TmdbTvDisplayDetails(String id, String name, String firstAirDate, String posterPath,
            String backdropPath, List<TmdbSeasonSummary> seasons) {
        this(id, name, firstAirDate, posterPath, backdropPath, seasons, null);
    }

    public TmdbTvDisplayDetails(String id, String name, String firstAirDate, String posterPath, String backdropPath) {
        this(id, name, firstAirDate, posterPath, backdropPath, List.of(), null);
    }
}
