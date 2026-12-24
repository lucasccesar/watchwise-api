package com.watchwise.watchwise_api.common.tmdb;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TmdbClientTest {

    private MockRestServiceServer mockServer;
    private TmdbClient tmdbClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.themoviedb.org/3");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        tmdbClient = new TmdbClient(builder.build(), Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build(), Caffeine.newBuilder().build(),
                Caffeine.newBuilder().build());
    }

    @Test
    @DisplayName("[getEpisodeImages] Should Parse All Stills - When The Episode Images Endpoint Returns Them")
    void shouldParseAllStillsWhenTheEpisodeImagesEndpointReturnsThem() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/tv/1396/season/1/episode/3/images"))
                .andRespond(withSuccess("""
                        {"id":123,"stills":[{"file_path":"/first.jpg"},{"file_path":"/second.jpg"}]}
                        """, MediaType.APPLICATION_JSON));

        TmdbEpisodeImages images = tmdbClient.getEpisodeImages("1396", 1, 3).toOptional().orElseThrow();

        assertThat(images.stills()).extracting(TmdbStill::filePath)
                .containsExactly("/first.jpg", "/second.jpg");
        mockServer.verify();
    }

    @Test
    @DisplayName("[getPersonAggregate] Should Load Person Details And Combined Credits With One Request")
    void shouldLoadPersonDetailsAndCombinedCreditsWithOneRequest() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/person/6193?language=pt-BR&append_to_response=combined_credits"))
                .andRespond(withSuccess("""
                        {"id":6193,"name":"Leonardo DiCaprio","biography":"Bio","birthday":"1974-11-11",
                         "deathday":null,"place_of_birth":"Los Angeles","profile_path":"/leo.jpg",
                         "known_for_department":"Acting","combined_credits":{
                           "cast":[{"id":1,"media_type":"movie","title":"Inception","poster_path":"/inception.jpg",
                             "release_date":"2010-07-16","character":"Cobb"}],
                           "crew":[{"id":2,"media_type":"tv","name":"Show","poster_path":"/show.jpg",
                             "first_air_date":"2020-01-01","job":"Producer"}]}}
                        """, MediaType.APPLICATION_JSON));

        var aggregate = tmdbClient.getPersonAggregate("6193", "pt-BR").toOptional().orElseThrow();

        assertThat(aggregate.id()).isEqualTo("6193");
        assertThat(aggregate.name()).isEqualTo("Leonardo DiCaprio");
        assertThat(aggregate.biography()).isEqualTo("Bio");
        assertThat(aggregate.birthday()).isEqualTo("1974-11-11");
        assertThat(aggregate.placeOfBirth()).isEqualTo("Los Angeles");
        assertThat(aggregate.profilePath()).isEqualTo("/leo.jpg");
        assertThat(aggregate.knownForDepartment()).isEqualTo("Acting");
        assertThat(aggregate.combinedCredits().cast()).singleElement().satisfies(credit -> {
            assertThat(credit.title()).isEqualTo("Inception");
            assertThat(credit.posterPath()).isEqualTo("/inception.jpg");
            assertThat(credit.releaseDate()).isEqualTo("2010-07-16");
            assertThat(credit.character()).isEqualTo("Cobb");
        });
        assertThat(aggregate.combinedCredits().crew()).singleElement().satisfies(credit -> {
            assertThat(credit.name()).isEqualTo("Show");
            assertThat(credit.posterPath()).isEqualTo("/show.jpg");
            assertThat(credit.firstAirDate()).isEqualTo("2020-01-01");
            assertThat(credit.job()).isEqualTo("Producer");
        });
        mockServer.verify();
    }

    @Test
    @DisplayName("[searchMovies] Should Parse Movie Page - When TMDB Responds")
    void shouldParseMoviePageWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/movie?")))
                .andExpect(queryParam("query", "The%20Matrix"))
                .andExpect(queryParam("language", "pt-BR"))
                .andExpect(queryParam("page", "2"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":2,"total_pages":3,"total_results":42,"results":[
                          {"id":603,"title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31","vote_average":8.4}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.searchMovies(" The Matrix ", "pt-BR", 2).toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(2);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.totalResults()).isEqualTo(42);
        assertThat(result.results().getFirst().voteAverage()).isEqualTo(8.4d);
        assertThat(result.results()).containsExactly(
                new TmdbMovieSearchResult("603", "The Matrix", "/matrix.jpg", "1999-03-31", null, 8.4d));
        mockServer.verify();
    }

    @Test
    @DisplayName("[searchMovies] Should Send Preferred Region - When Region Is Provided")
    void shouldSendPreferredRegionWhenRegionIsProvided() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/movie?")))
                .andExpect(queryParam("query", "The%20Matrix"))
                .andExpect(queryParam("language", "pt-BR"))
                .andExpect(queryParam("region", "BR"))
                .andExpect(queryParam("page", "1"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":1,"total_results":1,"results":[
                          {"id":603,"title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.searchMovies(" The Matrix ", "pt-BR", "BR", 1).toOptional().orElseThrow();

        assertThat(result.results()).extracting(TmdbMovieSearchResult::id).containsExactly("603");
        mockServer.verify();
    }

    @Test
    @DisplayName("[searchTv] Should Parse Series Page - When TMDB Responds")
    void shouldParseSeriesPageWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/tv?")))
                .andExpect(queryParam("query", "Dark"))
                .andExpect(queryParam("language", "de-DE"))
                .andExpect(queryParam("page", "3"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":3,"total_pages":4,"total_results":61,"results":[
                          {"id":70523,"name":"Dark","poster_path":"/dark.jpg","first_air_date":"2017-12-01","vote_average":7.9}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.searchTv(" Dark ", "de-DE", 3).toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(3);
        assertThat(result.totalPages()).isEqualTo(4);
        assertThat(result.totalResults()).isEqualTo(61);
        assertThat(result.results().getFirst().voteAverage()).isEqualTo(7.9d);
        assertThat(result.results()).containsExactly(
                new TmdbTvSearchResult("70523", "Dark", "/dark.jpg", "2017-12-01", null, 7.9d));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getPopularMovies] Should Parse Movie Page And Request Popular Endpoint - When TMDB Responds")
    void shouldParseMoviePageAndRequestPopularEndpointWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/movie/popular?")))
                .andExpect(queryParam("page", "2"))
                .andExpect(queryParam("language", "pt-BR"))
                .andRespond(withSuccess("""
                        {"page":2,"total_pages":8,"total_results":150,"results":[
                          {"id":603,"title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getPopularMovies(2, "pt-BR").toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(2);
        assertThat(result.results()).containsExactly(
                new TmdbMovieSearchResult("603", "The Matrix", "/matrix.jpg", "1999-03-31"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTopRatedMovies] Should Parse Movie Page And Request Top Rated Endpoint - When TMDB Responds")
    void shouldParseMoviePageAndRequestTopRatedEndpointWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/movie/top_rated?")))
                .andExpect(queryParam("page", "3"))
                .andExpect(queryParam("language", "en-US"))
                .andRespond(withSuccess("""
                        {"page":3,"total_pages":4,"total_results":75,"results":[
                          {"id":680,"title":"Pulp Fiction","poster_path":"/pulp.jpg","release_date":"1994-09-10","original_language":"en"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTopRatedMovies(3, "en-US").toOptional().orElseThrow();

        assertThat(result.results()).containsExactly(
                new TmdbMovieSearchResult("680", "Pulp Fiction", "/pulp.jpg", "1994-09-10", "en"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getPopularSeries] Should Parse Series Page And Request Popular Endpoint - When TMDB Responds")
    void shouldParseSeriesPageAndRequestPopularEndpointWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/tv/popular?")))
                .andExpect(queryParam("page", "4"))
                .andExpect(queryParam("language", "de-DE"))
                .andRespond(withSuccess("""
                        {"page":4,"total_pages":12,"total_results":230,"results":[
                          {"id":70523,"name":"Dark","poster_path":"/dark.jpg","first_air_date":"2017-12-01"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getPopularSeries(4, "de-DE").toOptional().orElseThrow();

        assertThat(result.results()).containsExactly(
                new TmdbTvSearchResult("70523", "Dark", "/dark.jpg", "2017-12-01"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTopRatedSeries] Should Parse Series Page And Request Top Rated Endpoint - When TMDB Responds")
    void shouldParseSeriesPageAndRequestTopRatedEndpointWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/tv/top_rated?")))
                .andExpect(queryParam("page", "5"))
                .andExpect(queryParam("language", "en-US"))
                .andRespond(withSuccess("""
                        {"page":5,"total_pages":7,"total_results":120,"results":[
                          {"id":1396,"name":"Breaking Bad","poster_path":"/breaking-bad.jpg","first_air_date":"2008-01-20","original_language":"en"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTopRatedSeries(5, "en-US").toOptional().orElseThrow();

        assertThat(result.results()).containsExactly(
                new TmdbTvSearchResult("1396", "Breaking Bad", "/breaking-bad.jpg", "2008-01-20", "en"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTrendingMovies] Should Parse Movie Page - When TMDB Responds")
    void shouldParseTrendingMoviePageWhenTmdbResponds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/trending/movie/day?language=pt-BR&page=1"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":5,"total_results":90,"results":[
                          {"id":603,"title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTrendingMovies("day", "pt-BR").toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(5);
        assertThat(result.results()).containsExactly(
                new TmdbTrendingMovieResult("603", "The Matrix", "/matrix.jpg", "1999-03-31"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTrendingSeries] Should Parse Series Page - When TMDB Responds")
    void shouldParseTrendingSeriesPageWhenTmdbResponds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/trending/tv/week?language=de-DE&page=1"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":8,"total_results":120,"results":[
                          {"id":1396,"name":"Breaking Bad","poster_path":"/breaking-bad.jpg","first_air_date":"2008-01-20"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTrendingSeries("week", "de-DE").toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(8);
        assertThat(result.results()).containsExactly(
                new TmdbTrendingTvResult("1396", "Breaking Bad", "/breaking-bad.jpg", "2008-01-20"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[trending] Should Not Cache Unavailable Results - When TMDB Fails Twice")
    void shouldNotCacheUnavailableTrendingResultWhenTmdbFailsTwice() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/trending/movie/day?language=pt-BR&page=1"))
                .andRespond(withServerError());
        mockServer.expect(requestTo("https://api.themoviedb.org/3/trending/movie/day?language=pt-BR&page=1"))
                .andRespond(withServerError());
        mockServer.expect(requestTo("https://api.themoviedb.org/3/trending/movie/day?language=pt-BR&page=1"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":1,"total_results":1,"results":[
                          {"id":603,"title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(tmdbClient.getTrendingMovies("day", "pt-BR").isUnavailable()).isTrue();
        assertThat(tmdbClient.getTrendingMovies("day", "pt-BR").toOptional()).isPresent();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTvContentRatings] Should Parse Regional Ratings - When TMDB Responds")
    void shouldParseRegionalRatingsWhenTmdbResponds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/tv/1396/content_ratings"))
                .andRespond(withSuccess("""
                        {"id":1396,"results":[
                          {"iso_3166_1":"BR","rating":"16"},
                          {"iso_3166_1":"US","rating":"TV-14"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTvContentRatings("1396", "pt-BR").toOptional().orElseThrow();

        assertThat(result.id()).isEqualTo("1396");
        assertThat(result.results()).containsExactly(
                new TmdbTvContentRating("BR", "16"),
                new TmdbTvContentRating("US", "TV-14"));
        mockServer.verify();
    }

    @ParameterizedTest
    @MethodSource("newEndpointCases")
    @DisplayName("[new TMDB endpoint] Should Retry Once And Recover - When The First Request Fails")
    void shouldRetryOnceAndRecoverForEveryNewEndpoint(String method, String uri, String body) {
        mockServer.expect(requestTo(uri)).andRespond(withServerError());
        mockServer.expect(requestTo(uri)).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        assertThat(invokeNewEndpoint(method).toOptional()).isPresent();
        mockServer.verify();
    }

    @ParameterizedTest
    @MethodSource("newEndpointCases")
    @DisplayName("[new TMDB endpoint] Should Return NotFound Without Retrying - When TMDB Responds With 404")
    void shouldReturnNotFoundWithoutRetryingForEveryNewEndpoint(String method, String uri, String body) {
        mockServer.expect(requestTo(uri)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status_message\":\"The resource you requested could not be found.\"}"));

        assertThat(invokeNewEndpoint(method).isNotFound()).isTrue();
        mockServer.verify();
    }

    private static Stream<Arguments> newEndpointCases() {
        String page = "{\"page\":1,\"total_pages\":1,\"total_results\":0,\"results\":[]}";
        String ratings = "{\"id\":1396,\"results\":[]}";
        return Stream.of(
                Arguments.of("popular-movies", "https://api.themoviedb.org/3/movie/popular?page=1&language=en-US", page),
                Arguments.of("top-rated-movies", "https://api.themoviedb.org/3/movie/top_rated?page=1&language=en-US", page),
                Arguments.of("popular-series", "https://api.themoviedb.org/3/tv/popular?page=1&language=en-US", page),
                Arguments.of("top-rated-series", "https://api.themoviedb.org/3/tv/top_rated?page=1&language=en-US", page),
                Arguments.of("tv-content-ratings", "https://api.themoviedb.org/3/tv/1396/content_ratings", ratings));
    }

    private TmdbLookupResult<?> invokeNewEndpoint(String method) {
        return switch (method) {
            case "popular-movies" -> tmdbClient.getPopularMovies(1, "en-US");
            case "top-rated-movies" -> tmdbClient.getTopRatedMovies(1, "en-US");
            case "popular-series" -> tmdbClient.getPopularSeries(1, "en-US");
            case "top-rated-series" -> tmdbClient.getTopRatedSeries(1, "en-US");
            case "tv-content-ratings" -> tmdbClient.getTvContentRatings("1396", "en-US");
            default -> throw new IllegalArgumentException("Unknown endpoint: " + method);
        };
    }

    @Test
    @DisplayName("[searchPeople] Should Parse Person Page - When TMDB Responds")
    void shouldParsePersonPageWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/person?")))
                .andExpect(queryParam("query", "Keanu"))
                .andExpect(queryParam("language", "en-US"))
                .andExpect(queryParam("page", "1"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":1,"total_results":1,"results":[
                          {"id":6384,"name":"Keanu Reeves","profile_path":"/keanu.jpg","known_for_department":"Acting"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.searchPeople(" Keanu ", "en-US", 1).toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.totalResults()).isEqualTo(1);
        assertThat(result.results().getFirst().knownForDepartment()).isEqualTo("Acting");
        assertThat(result.results()).containsExactly(
                new TmdbPersonSearchResult("6384", "Keanu Reeves", "/keanu.jpg", "Acting"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[searchMulti] Should Preserve Mixed Result Order - When TMDB Responds")
    void shouldPreserveMixedResultOrderWhenTmdbResponds() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/multi?")))
                .andExpect(queryParam("query", "Matrix"))
                .andExpect(queryParam("language", "pt-BR"))
                .andExpect(queryParam("page", "2"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":2,"total_pages":2,"total_results":23,"results":[
                          {"id":603,"media_type":"movie","title":"The Matrix","poster_path":"/matrix.jpg","release_date":"1999-03-31"},
                          {"id":6384,"media_type":"person","name":"Keanu Reeves","profile_path":"/keanu.jpg"},
                          {"id":70523,"media_type":"tv","name":"Dark","poster_path":"/dark.jpg","first_air_date":"2017-12-01"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.searchMulti(" Matrix ", "pt-BR", 2).toOptional().orElseThrow();

        assertThat(result.page()).isEqualTo(2);
        assertThat(result.totalPages()).isEqualTo(2);
        assertThat(result.totalResults()).isEqualTo(23);
        assertThat(result.results()).containsExactly(
                new TmdbMultiSearchResult("603", "movie", "The Matrix", null, "/matrix.jpg", null, "1999-03-31", null),
                new TmdbMultiSearchResult("6384", "person", null, "Keanu Reeves", null, "/keanu.jpg", null, null),
                new TmdbMultiSearchResult("70523", "tv", null, "Dark", "/dark.jpg", null, null, "2017-12-01"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[searchMovies] Should Return Unavailable - When TMDB Fails Twice")
    void shouldReturnUnavailableWhenMovieSearchFailsTwice() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/movie?")))
                .andRespond(withServerError());
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/search/movie?")))
                .andRespond(withServerError());

        assertThat(tmdbClient.searchMovies("Matrix", "pt-BR", 1).isUnavailable()).isTrue();
        mockServer.verify();
    }

    @ParameterizedTest
    @EnumSource(TmdbSearchType.class)
    @DisplayName("[search] Should Encode Literal Query Once - When Query Contains Braces Plus And Spaces")
    void shouldEncodeLiteralQueryOnceWhenQueryContainsBracesPlusAndSpaces(TmdbSearchType type) {
        String path = switch (type) {
            case MOVIE -> "/search/movie";
            case TV -> "/search/tv";
            case PERSON -> "/search/person";
            case MULTI -> "/search/multi";
        };
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3" + path + "?")))
                .andExpect(queryParam("query", "C%2B%2B%20%7BMatrix%7D"))
                .andExpect(queryParam("language", "en-US"))
                .andExpect(queryParam("page", "1"))
                .andExpect(queryParam("include_adult", "false"))
                .andRespond(withSuccess("""
                        {"page":1,"total_pages":0,"total_results":0,"results":[]}
                        """, MediaType.APPLICATION_JSON));

        var result = switch (type) {
            case MOVIE -> tmdbClient.searchMovies(" C++ {Matrix} ", "en-US", 1);
            case TV -> tmdbClient.searchTv(" C++ {Matrix} ", "en-US", 1);
            case PERSON -> tmdbClient.searchPeople(" C++ {Matrix} ", "en-US", 1);
            case MULTI -> tmdbClient.searchMulti(" C++ {Matrix} ", "en-US", 1);
        };

        assertThat(result.toOptional().orElseThrow().results()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieDetails] Should Return Parsed Details - When TMDB Responds With A Released Movie")
    void shouldReturnParsedDetailsWhenTmdbRespondsWithAReleasedMovie() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603"))
                .andRespond(withSuccess("""
                        {"id": 603, "release_date": "1999-03-31", "status": "Released"}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbMovieDetails> result = tmdbClient.getMovieDetails("603");

        assertThat(result).isPresent();
        assertThat(result.get().releaseDate()).isEqualTo("1999-03-31");
        assertThat(result.get().status()).isEqualTo("Released");
    }

    @Test
    @DisplayName("[getMovieDetails] Should Return Empty - When TMDB Fails Twice In A Row")
    void shouldReturnEmptyWhenTmdbFailsTwiceInARow() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603")).andRespond(withServerError());
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603")).andRespond(withServerError());

        Optional<TmdbMovieDetails> result = tmdbClient.getMovieDetails("603");

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("[getMovieDetails] Should Retry Once And Succeed - When First Call Fails")
    void shouldRetryOnceAndSucceedWhenFirstCallFails() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603")).andRespond(withServerError());
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603"))
                .andRespond(withSuccess("""
                        {"id": 603, "release_date": "1999-03-31", "status": "Released"}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbMovieDetails> result = tmdbClient.getMovieDetails("603");

        assertThat(result).isPresent();
    }

    @Test
    @DisplayName("[getTvDetails] Should Parse NextEpisodeToAir - When Series Has One Scheduled")
    void shouldParseNextEpisodeToAirWhenSeriesHasOneScheduled() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/tv/1396"))
                .andRespond(withSuccess("""
                        {"id": 1396, "status": "Returning Series",
                         "next_episode_to_air": {"air_date": "2026-09-01", "season_number": 6, "episode_number": 1}}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbTvDetails> result = tmdbClient.getTvDetails("1396");

        assertThat(result).isPresent();
        assertThat(result.get().nextEpisodeToAir().airDate()).isEqualTo("2026-09-01");
        assertThat(result.get().nextEpisodeToAir().seasonNumber()).isEqualTo(6);
    }

    @Test
    @DisplayName("[getPersonCombinedCredits] Should Parse Cast And Crew Credit Ids - When TMDB Responds")
    void shouldParseCastAndCrewCreditIdsWhenTmdbResponds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/person/6193/combined_credits"))
                .andRespond(withSuccess("""
                        {"cast": [{"id": 603, "media_type": "movie"}], "crew": [{"id": 1396, "media_type": "tv"}]}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbPersonCredits> result = tmdbClient.getPersonCombinedCredits("6193");

        assertThat(result).isPresent();
        assertThat(result.get().cast()).extracting(TmdbCredit::id).containsExactly("603");
        assertThat(result.get().crew()).extracting(TmdbCredit::id).containsExactly("1396");
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Request Credits Watch Providers And Alternative Titles Appended - When Called")
    void shouldRequestCreditsWatchProvidersAndAlternativeTitlesAppendedWhenCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": "603", "title": "The Matrix", "release_date": "1999-03-31", "runtime": 136}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbMovieFullDetails> result = tmdbClient.getMovieFullDetails("603", "en-US").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().title()).isEqualTo("The Matrix");
        assertThat(result.get().runtime()).isEqualTo(136);
    }

    @Test
    @DisplayName("[getMovieRuntimeDetails] Should Return Cached Runtime Details Without HTTP - When Full Details Are Cached")
    void shouldReturnCachedMovieRuntimeDetailsWithoutHttpWhenFullDetailsCached() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"603","title":"The Matrix","runtime":136}
                        """, MediaType.APPLICATION_JSON));

        tmdbClient.getMovieFullDetails("603", "en-US");
        TmdbLookupResult<TmdbMovieRuntimeDetails> result = tmdbClient.getMovieRuntimeDetails("603", "en-US");

        assertThat(result).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.value()).isEqualTo(new TmdbMovieRuntimeDetails("603", 136));
            assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.CACHE);
        });
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieRuntimeDetails] Should Request Bare Movie Endpoint Without Appends - When Runtime Cache Misses")
    void shouldRequestBareMovieEndpointWithoutAppendsWhenMovieRuntimeDetailsCacheMisses() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603?language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"603","runtime":136}
                        """, MediaType.APPLICATION_JSON));
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"603","title":"The Matrix","runtime":136}
                        """, MediaType.APPLICATION_JSON));

        TmdbLookupResult<TmdbMovieRuntimeDetails> result = tmdbClient.getMovieRuntimeDetails("603", "en-US");
        TmdbLookupResult<TmdbMovieFullDetails> fullDetails = tmdbClient.getMovieFullDetails("603", "en-US");

        assertThat(result).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found ->
                assertThat(found.value()).isEqualTo(new TmdbMovieRuntimeDetails("603", 136)));
        assertThat(fullDetails.toOptional()).isPresent();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieRuntimeDetails] Should Return NotFound Without Retrying - When TMDB Responds With 404")
    void shouldReturnNotFoundWithoutRetryingWhenMovieRuntimeDetailsReturns404() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/999999999?language=en-US"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status_message\": \"The resource you requested could not be found.\"}"));

        TmdbLookupResult<TmdbMovieRuntimeDetails> result = tmdbClient.getMovieRuntimeDetails("999999999", "en-US");

        assertThat(result.isNotFound()).isTrue();
        assertThat(result.toOptional()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieRuntimeDetails] Should Return Unavailable - When TMDB Fails Twice In A Row")
    void shouldReturnUnavailableWhenMovieRuntimeDetailsFailsTwice() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603?language=en-US"))
                .andRespond(withServerError());
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603?language=en-US"))
                .andRespond(withServerError());

        TmdbLookupResult<TmdbMovieRuntimeDetails> result = tmdbClient.getMovieRuntimeDetails("603", "en-US");

        assertThat(result.isUnavailable()).isTrue();
        assertThat(result.toOptional()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getCardMetadata] Should Map Movie Fields - When A Lightweight Lookup Succeeds")
    void shouldMapMovieFieldsWhenCardMetadataLookupSucceeds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/movie/603?language=en-US"))
                .andRespond(withSuccess("""
                        {"id": 603, "title": "The Matrix", "poster_path": "/matrix.jpg",
                         "release_date": "1999-03-31", "runtime": 136,
                         "vote_average": 8.7,
                         "genres": [{"id":878,"name":"Science Fiction"},{"id":28,"name":"Action"}]}
                        """, MediaType.APPLICATION_JSON));

        TmdbLookupResult<TmdbCardMetadata> result = tmdbClient.getCardMetadata(
                new TmdbCardMetadataKey(TmdbCardMetadataKey.Type.MOVIE, "603", null, null, null), "en-US");

        assertThat(result).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.value()).isEqualTo(new TmdbCardMetadata(
                    "The Matrix", "/matrix.jpg", "1999-03-31", 136,
                    List.of("Science Fiction", "Action"), null, null, 8.7));
        });
        mockServer.verify();
    }

    @Test
    @DisplayName("[getCardMetadata] Should Map Series Genres And Season Count - When A Lightweight Lookup Succeeds")
    void shouldMapSeriesGenresAndSeasonCountWhenCardMetadataLookupSucceeds() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/tv/1396?language=pt-BR"))
                .andRespond(withSuccess("""
                        {"id":1396,"name":"Breaking Bad","poster_path":"/breaking-bad.jpg",
                         "first_air_date":"2008-01-20","episode_run_time":[47],
                         "genres":[{"id":18,"name":"Drama"},{"id":80,"name":"Crime"}],
                         "vote_average":9.1,
                         "number_of_seasons":5}
                        """, MediaType.APPLICATION_JSON));

        TmdbLookupResult<TmdbCardMetadata> result = tmdbClient.getCardMetadata(
                new TmdbCardMetadataKey(TmdbCardMetadataKey.Type.SERIES, "1396", null, null, null), "pt-BR");

        assertThat(result).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found ->
                assertThat(found.value()).isEqualTo(new TmdbCardMetadata(
                        "Breaking Bad", "/breaking-bad.jpg", "2008-01-20", 47,
                        List.of("Drama", "Crime"), 5, null, 9.1)));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Return Unavailable - When TMDB Fails Twice In A Row")
    void shouldReturnUnavailableWhenMovieFullDetailsFailsTwiceInARow() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withServerError());
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withServerError());

        TmdbLookupResult<TmdbMovieFullDetails> result = tmdbClient.getMovieFullDetails("603", "en-US");

        assertThat(result.isUnavailable()).isTrue();
        assertThat(result.toOptional()).isEmpty();
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Return NotFound Without Retrying - When TMDB Responds With 404")
    void shouldReturnNotFoundWithoutRetryingWhenMovieFullDetailsRespondsWith404() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/999999999?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status_message\": \"The resource you requested could not be found.\"}"));

        TmdbLookupResult<TmdbMovieFullDetails> result = tmdbClient.getMovieFullDetails("999999999", "en-US");

        assertThat(result.isNotFound()).isTrue();
        assertThat(result.toOptional()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTvFullDetails] Should Request Aggregate Credits Watch Providers And Alternative Titles Appended - When Called")
    void shouldRequestAggregateCreditsWatchProvidersAndAlternativeTitlesAppendedWhenCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396?append_to_response=aggregate_credits,watch/providers,alternative_titles,videos,external_ids&language=pt-BR"))
                .andRespond(withSuccess("""
                        {"id": "1396", "name": "Breaking Bad", "first_air_date": "2008-01-20"}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbTvFullDetails> result = tmdbClient.getTvFullDetails("1396", "pt-BR").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().name()).isEqualTo("Breaking Bad");
    }

    @Test
    @DisplayName("[getSeasonFullDetails] Should Request Aggregate Credits And Watch Providers Appended - When Called")
    void shouldRequestAggregateCreditsAndWatchProvidersAppendedWhenSeasonFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1?append_to_response=aggregate_credits,watch/providers&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": 3572, "name": "Season 1", "season_number": 1, "vote_average": 8.4,
                         "episodes": [{"episode_number": 1, "vote_average": 9.1}]}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbSeasonFullDetails> result = tmdbClient.getSeasonFullDetails("1396", 1, "en-US").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().name()).isEqualTo("Season 1");
        assertThat(result.get().voteAverage()).isEqualTo(8.4);
        assertThat(result.get().episodes()).singleElement()
                .satisfies(episode -> assertThat(episode.voteAverage()).isEqualTo(9.1));
    }

    @Test
    @DisplayName("[getEpisodeFullDetails] Should Parse Guest Stars - When Called Without Append")
    void shouldParseGuestStarsWhenEpisodeFullDetailsCalledWithoutAppend() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1/episode/1?append_to_response=external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": 62085, "name": "Pilot", "episode_number": 1, "season_number": 1,
                         "vote_average": 8.6,
                         "guest_stars": [{"id": 17419, "name": "John Doe", "character": "Neighbor"}]}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbEpisodeFullDetails> result = tmdbClient.getEpisodeFullDetails("1396", 1, 1, "en-US").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().name()).isEqualTo("Pilot");
        assertThat(result.get().voteAverage()).isEqualTo(8.6);
        assertThat(result.get().guestStars()).extracting(TmdbGuestStar::name).containsExactly("John Doe");
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Append External IDs - When Called")
    void shouldAppendExternalIdsWhenMovieFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"603","external_ids":{"imdb_id":"tt0133093"}}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getMovieFullDetails("603", "en-US").toOptional().orElseThrow();

        assertThat(result.externalIds().imdbId()).isEqualTo("tt0133093");
        mockServer.verify();
    }

    @Test
    @DisplayName("[getTvFullDetails] Should Append External IDs - When Called")
    void shouldAppendExternalIdsWhenTvFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396?append_to_response=aggregate_credits,watch/providers,alternative_titles,videos,external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"1396","external_ids":{"imdb_id":"tt0903747"}}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTvFullDetails("1396", "en-US").toOptional().orElseThrow();

        assertThat(result.externalIds().imdbId()).isEqualTo("tt0903747");
        mockServer.verify();
    }

    @Test
    @DisplayName("[getEpisodeFullDetails] Should Append External IDs - When Called")
    void shouldAppendExternalIdsWhenEpisodeFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1/episode/1?append_to_response=external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":62085,"external_ids":{"imdb_id":"tt0959621"}}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getEpisodeFullDetails("1396", 1, 1, "en-US").toOptional().orElseThrow();

        assertThat(result.externalIds().imdbId()).isEqualTo("tt0959621");
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieReleaseDates] Should Parse All Regions - When TMDB Responds")
    void shouldParseAllRegionsWhenTmdbRespondsWithMovieReleaseDates() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603/release_dates?language=en-US"))
                .andRespond(withSuccess("""
                        {"id":603,"results":[
                          {"iso_3166_1":"US","release_dates":[
                            {"certification":"R","iso_639_1":"en","release_date":"1999-03-31T00:00:00.000Z","note":"wide","type":3}]},
                          {"iso_3166_1":"BR","release_dates":[
                            {"certification":"18","iso_639_1":"pt","release_date":"1999-04-02T00:00:00.000Z","note":null,"type":3}]}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getMovieReleaseDates("603", "en-US").toOptional().orElseThrow();

        assertThat(result.id()).isEqualTo("603");
        assertThat(result.results()).extracting(TmdbRegionReleaseDates::isoCode)
                .containsExactly("US", "BR");
        assertThat(result.results().get(0).releaseDates().get(0))
                .isEqualTo(new TmdbMovieReleaseDate("R", "en", "1999-03-31T00:00:00.000Z", "wide", 3));
        assertThat(result.results().get(1).releaseDates().get(0).note()).isNull();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieReleaseDates] Should Preserve Empty Regions - When TMDB Has No Regional Data")
    void shouldPreserveEmptyRegionsWhenTmdbHasNoRegionalReleaseData() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603/release_dates?language=en-US"))
                .andRespond(withSuccess("{\"id\":603,\"results\":[]}", MediaType.APPLICATION_JSON));

        var result = tmdbClient.getMovieReleaseDates("603", "en-US").toOptional().orElseThrow();

        assertThat(result.results()).isEmpty();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getCalendarSeasonDetails] Should Parse Schedule Fields - When TMDB Responds")
    void shouldParseScheduleFieldsWhenTmdbRespondsWithSeasonDetails() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1?language=en-US"))
                .andRespond(withSuccess("""
                        {"id":3572,"name":"Season 1","overview":"First season",
                         "poster_path":"/season.jpg","air_date":"2008-01-20","season_number":1,
                         "episodes":[{"episode_number":1,"name":"Pilot","air_date":"2008-01-20",
                         "still_path":"/pilot.jpg"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getCalendarSeasonDetails("1396", 1, "en-US").toOptional().orElseThrow();

        assertThat(result.id()).isEqualTo(3572);
        assertThat(result.name()).isEqualTo("Season 1");
        assertThat(result.airDate()).isEqualTo("2008-01-20");
        assertThat(result.episodes()).extracting(TmdbEpisodeSummary::name).containsExactly("Pilot");
        assertThat(result.episodes().get(0).stillPath()).isEqualTo("/pilot.jpg");
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieReleaseDates] Should Return NotFound - When TMDB Responds With 404")
    void shouldReturnNotFoundWhenMovieReleaseDatesRespondsWith404() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/999999999/release_dates?language=en-US"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status_message\":\"The resource you requested could not be found.\"}"));

        var result = tmdbClient.getMovieReleaseDates("999999999", "en-US");

        assertThat(result.isNotFound()).isTrue();
        mockServer.verify();
    }

    @Test
    @DisplayName("[getCalendarSeasonDetails] Should Return Unavailable - When TMDB Fails Twice")
    void shouldReturnUnavailableWhenCalendarSeasonDetailsFailsTwice() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1?language=en-US"))
                .andRespond(withServerError());
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396/season/1?language=en-US"))
                .andRespond(withServerError());

        var result = tmdbClient.getCalendarSeasonDetails("1396", 1, "en-US");

        assertThat(result.isUnavailable()).isTrue();
        mockServer.verify();
    }

    @Test
    @DisplayName("[Found] Should Default Origin To Remote - When Using The Existing Constructor")
    void shouldDefaultOriginToRemoteWhenUsingExistingFoundConstructor() {
        var result = new TmdbLookupResult.Found<>("value");

        assertThat(result.value()).isEqualTo("value");
        assertThat(result.origin()).isEqualTo(TmdbLookupOrigin.REMOTE);
        assertThat(result.toOptional()).contains("value");
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Request Videos Appended - When Called")
    void shouldRequestVideosAppendedWhenMovieFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": "603", "title": "The Matrix"}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbMovieFullDetails> result = tmdbClient.getMovieFullDetails("603", "en-US").toOptional();

        assertThat(result).isPresent();
    }

    @Test
    @DisplayName("[getMovieFullDetails] Should Parse Budget Revenue Production Companies Crew And Videos - When TMDB Responds")
    void shouldParseBudgetRevenueProductionCompaniesCrewAndVideosWhenMovieFullDetailsResponds() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/603?append_to_response=credits,watch/providers,alternative_titles,videos,external_ids,release_dates&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": "603", "title": "The Matrix", "budget": 63000000, "revenue": 463500000,
                         "production_companies": [{"id": 79, "name": "Village Roadshow Pictures", "logo_path": "/village.png", "origin_country": "US"}],
                         "credits": {"cast": [], "crew": [
                            {"id": 10, "name": "Lana Wachowski", "job": "Director", "profile_path": "/lana.jpg"},
                            {"id": 11, "name": "Best Boy Grip", "job": "Best Boy Grip", "profile_path": null}]},
                         "videos": {"results": [
                            {"key": "vKQi3bBA1y8", "name": "Trailer", "site": "YouTube", "type": "Trailer",
                             "official": true, "iso_639_1": "en", "published_at": "1999-03-01T00:00:00.000Z"}]}}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbMovieFullDetails> result = tmdbClient.getMovieFullDetails("603", "en-US").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().budget()).isEqualTo(63000000L);
        assertThat(result.get().revenue()).isEqualTo(463500000L);
        assertThat(result.get().productionCompanies()).extracting("id", "name", "logoPath", "originCountry")
                .containsExactly(org.assertj.core.groups.Tuple.tuple(79, "Village Roadshow Pictures", "/village.png", "US"));
        assertThat(result.get().credits().crew()).extracting("id", "name", "job")
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(10, "Lana Wachowski", "Director"),
                        org.assertj.core.groups.Tuple.tuple(11, "Best Boy Grip", "Best Boy Grip"));
        assertThat(result.get().videos().results()).extracting("key", "name", "site", "type", "official", "isoCode639_1")
                .containsExactly(org.assertj.core.groups.Tuple.tuple("vKQi3bBA1y8", "Trailer", "YouTube", "Trailer", true, "en"));
        assertThat(result.get().videos().results().get(0).publishedAt()).isEqualTo("1999-03-01T00:00:00.000Z");
    }

    @Test
    @DisplayName("[getTvFullDetails] Should Request Videos Appended - When Called")
    void shouldRequestVideosAppendedWhenTvFullDetailsCalled() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396?append_to_response=aggregate_credits,watch/providers,alternative_titles,videos,external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": "1396", "name": "Breaking Bad"}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbTvFullDetails> result = tmdbClient.getTvFullDetails("1396", "en-US").toOptional();

        assertThat(result).isPresent();
    }

    @Test
    @DisplayName("[getTvFullDetails] Should Parse Production Companies And Aggregate Crew Jobs - When TMDB Responds")
    void shouldParseProductionCompaniesAndAggregateCrewJobsWhenTvFullDetailsResponds() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396?append_to_response=aggregate_credits,watch/providers,alternative_titles,videos,external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id": "1396", "name": "Breaking Bad",
                         "production_companies": [{"id": 11073, "name": "Sony Pictures Television", "logo_path": "/sony.png", "origin_country": "US"}],
                         "aggregate_credits": {"cast": [], "crew": [
                            {"id": 66633, "name": "Vince Gilligan", "profile_path": "/vince.jpg",
                             "jobs": [{"job": "Director"}, {"job": "Executive Producer"}]},
                            {"id": 99999, "name": "Random Grip", "profile_path": null,
                             "jobs": [{"job": "Grip"}]}]}}
                        """, MediaType.APPLICATION_JSON));

        Optional<TmdbTvFullDetails> result = tmdbClient.getTvFullDetails("1396", "en-US").toOptional();

        assertThat(result).isPresent();
        assertThat(result.get().productionCompanies()).extracting("id", "name")
                .containsExactly(org.assertj.core.groups.Tuple.tuple(11073, "Sony Pictures Television"));
        assertThat(result.get().aggregateCredits().crew()).extracting("id", "name")
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(66633, "Vince Gilligan"),
                        org.assertj.core.groups.Tuple.tuple(99999, "Random Grip"));
        assertThat(result.get().aggregateCredits().crew().get(0).jobs()).extracting("job")
                .containsExactly("Director", "Executive Producer");
    }

    @Test
    @DisplayName("[getTvFullDetails] Should Parse Networks - When TMDB Responds")
    void shouldParseNetworksWhenTvFullDetailsResponds() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/tv/1396?append_to_response=aggregate_credits,watch/providers,alternative_titles,videos,external_ids&language=en-US"))
                .andRespond(withSuccess("""
                        {"id":"1396","name":"Breaking Bad","networks":[
                          {"id":174,"name":"AMC","logo_path":"/amc.png","origin_country":"US"}]}
                        """, MediaType.APPLICATION_JSON));

        var result = tmdbClient.getTvFullDetails("1396", "en-US").toOptional().orElseThrow();

        assertThat(result.networks()).containsExactly(
                new TmdbNetwork(174, "AMC", "/amc.png", "US"));
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieScheduleDetails] Should Fetch Release Dates Only And Warm Card Metadata Cache - When Full Details Are Not Cached")
    void shouldFetchReleaseDatesOnlyAndWarmCardMetadataCacheWhenFullDetailsAreNotCached() {
        mockServer.expect(requestTo(
                        "https://api.themoviedb.org/3/movie/550?append_to_response=release_dates&language=pt-BR"))
                .andRespond(withSuccess("""
                        {"id":550,"title":"Clube da Luta","poster_path":"/poster.jpg","backdrop_path":"/backdrop.jpg",
                         "release_date":"1999-10-15","runtime":139,"status":"Released","vote_average":8.4,
                         "genres":[{"id":18,"name":"Drama"}],
                         "release_dates":{"results":[{"iso_3166_1":"BR","release_dates":[{"release_date":"1999-10-29T00:00:00.000Z","type":3}]}]}}
                        """, MediaType.APPLICATION_JSON));

        var remote = tmdbClient.getMovieScheduleDetails("550", "pt-BR");
        var cached = tmdbClient.getMovieScheduleDetails("550", "pt-BR");
        var card = tmdbClient.getCardMetadata(
                new TmdbCardMetadataKey(TmdbCardMetadataKey.Type.MOVIE, "550", null, null, null), "pt-BR");

        assertThat(remote).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.REMOTE);
            TmdbMovieScheduleDetails details = (TmdbMovieScheduleDetails) found.value();
            assertThat(details.status()).isEqualTo("Released");
            assertThat(details.releaseDates().results()).hasSize(1);
        });
        assertThat(cached).isInstanceOfSatisfying(TmdbLookupResult.Found.class,
                found -> assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.CACHE));
        assertThat(card).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.CACHE);
            TmdbCardMetadata metadata = (TmdbCardMetadata) found.value();
            assertThat(metadata.title()).isEqualTo("Clube da Luta");
            assertThat(metadata.backdropPath()).isEqualTo("/backdrop.jpg");
            assertThat(metadata.voteAverage()).isEqualTo(8.4);
        });
        mockServer.verify();
    }

    @Test
    @DisplayName("[getMovieScheduleDetails] Should Reuse Cached Full Details Without HTTP - When Full Details Are Already Cached")
    void shouldReuseCachedFullDetailsWithoutHttpWhenFullDetailsAreAlreadyCached() {
        mockServer.expect(requestTo(startsWith("https://api.themoviedb.org/3/movie/550?")))
                .andExpect(queryParam("append_to_response",
                        "credits,watch/providers,alternative_titles,videos,external_ids,release_dates"))
                .andExpect(queryParam("language", "en-US"))
                .andRespond(withSuccess("""
                        {"id":550,"title":"Fight Club","status":"Released",
                         "release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"release_date":"1999-10-15T00:00:00.000Z","type":3}]}]}}
                        """, MediaType.APPLICATION_JSON));

        tmdbClient.getMovieFullDetails("550", "en-US");
        var schedule = tmdbClient.getMovieScheduleDetails("550", "en-US");

        assertThat(schedule).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.CACHE);
            assertThat(((TmdbMovieScheduleDetails) found.value()).title()).isEqualTo("Fight Club");
        });
        mockServer.verify();
    }

    @Test
    @DisplayName("[getCalendarSeasonDetails] Should Warm Episode Card Metadata Cache - When Season Includes Regular Episodes")
    void shouldWarmEpisodeCardMetadataCacheWhenSeasonIncludesRegularEpisodes() {
        mockServer.expect(requestTo("https://api.themoviedb.org/3/tv/1396/season/1?language=pt-BR"))
                .andRespond(withSuccess("""
                        {"id":3572,"name":"Temporada 1","poster_path":"/s1.jpg","air_date":"2008-01-20","season_number":1,
                         "vote_average":8.2,"episodes":[
                           {"episode_number":1,"season_number":1,"name":"Piloto","air_date":"2008-01-20","runtime":58,
                            "still_path":"/ep1.jpg","vote_average":8.5}]}
                        """, MediaType.APPLICATION_JSON));

        tmdbClient.getCalendarSeasonDetails("1396", 1, "pt-BR");
        var episodeCard = tmdbClient.getCardMetadata(
                new TmdbCardMetadataKey(TmdbCardMetadataKey.Type.EPISODE, null, "1396", 1, 1), "pt-BR");

        assertThat(episodeCard).isInstanceOfSatisfying(TmdbLookupResult.Found.class, found -> {
            assertThat(found.origin()).isEqualTo(TmdbLookupOrigin.CACHE);
            TmdbCardMetadata metadata = (TmdbCardMetadata) found.value();
            assertThat(metadata.title()).isEqualTo("Piloto");
            assertThat(metadata.posterPath()).isEqualTo("/ep1.jpg");
            assertThat(metadata.releaseDate()).isEqualTo("2008-01-20");
            assertThat(metadata.runtimeMinutes()).isEqualTo(58);
            assertThat(metadata.voteAverage()).isEqualTo(8.5);
        });
        mockServer.verify();
    }
}
