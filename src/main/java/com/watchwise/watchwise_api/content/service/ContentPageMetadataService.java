package com.watchwise.watchwise_api.content.service;

import com.watchwise.watchwise_api.content.dto.ContentPageMetadataDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;

public interface ContentPageMetadataService {

    ContentPageMetadataDTO getMetadata(Content content, String language, String region);

    ContentPageMetadataDTO getMovieMetadata(Content content, String language, String region, TmdbMovieFullDetails details);

    ContentPageMetadataDTO getSeriesMetadata(Content content, String language, String region, TmdbTvFullDetails details);

    ContentPageMetadataDTO getSeasonMetadata(Content content, String language, String region,
            TmdbSeasonFullDetails season, TmdbTvFullDetails series);

    ContentPageMetadataDTO getEpisodeMetadata(
            Content content, String language, String region,
            TmdbEpisodeFullDetails episode, TmdbTvFullDetails series);
}
