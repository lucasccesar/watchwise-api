package com.watchwise.watchwise_api.common.tmdb;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TmdbEpisodeSummary(
        @JsonProperty("episode_number") Integer episodeNumber,
        String name,
        String overview,
        @JsonProperty("air_date") String airDate,
        Integer runtime,
        @JsonProperty("still_path") String stillPath,
        @JsonProperty("guest_stars") List<TmdbGuestStar> guestStars,
        @JsonProperty("vote_average") Double voteAverage,
        Integer id,
        @JsonProperty("season_number") Integer seasonNumber,
        @JsonProperty("show_id") Integer showId) {

    public TmdbEpisodeSummary(
            Integer episodeNumber,
            String name,
            String overview,
            String airDate,
            Integer runtime,
            String stillPath,
            List<TmdbGuestStar> guestStars,
            Double voteAverage) {
        this(episodeNumber, name, overview, airDate, runtime, stillPath, guestStars, voteAverage,
                null, null, null);
    }

    public TmdbEpisodeSummary(
            Integer episodeNumber,
            String name,
            String overview,
            String airDate,
            Integer runtime,
            String stillPath,
            List<TmdbGuestStar> guestStars) {
        this(episodeNumber, name, overview, airDate, runtime, stillPath, guestStars, null, null, null, null);
    }
}
