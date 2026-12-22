package com.watchwise.watchwise_api.content.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.exception.TmdbUnavailableException;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbGenre;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbProductionCountry;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.common.transaction.NewTransactionExecutor;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.mapper.ContentMapper;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContentServiceImplTest {

    @Mock
    private ContentMapper contentMapper;

    @Mock
    private ContentRepository contentRepository;

    @Mock
    private NewTransactionExecutor newTransactionExecutor;

    @Mock
    private TmdbClient tmdbClient;

    @InjectMocks
    private ContentServiceImpl contentService;

    @BeforeEach
    void setUp() {
        lenient().when(newTransactionExecutor.runInNewTransaction(any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(0)).get());
        lenient().when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class)))
                .thenAnswer(invocation -> {
                    ContentRefCreationDTO dto = invocation.getArgument(0);
                    return Content.builder().tmdbId(dto.tmdbId()).type(dto.type())
                            .seriesTmdbId(dto.seriesTmdbId()).seasonNumber(dto.seasonNumber())
                            .episodeNumber(dto.episodeNumber()).isSeasonFinale(dto.isSeasonFinale())
                            .isSeriesFinale(dto.isSeriesFinale()).runtimeMinutes(dto.runtimeMinutes())
                            .genres(dto.genres()).releaseYear(dto.releaseYear()).countries(dto.countries()).build();
                });
        lenient().when(contentRepository.saveAndFlush(any(Content.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(contentRepository.findByIdForUpdate(any()))
                .thenAnswer(invocation -> contentRepository.findById(invocation.getArgument(0)));
        lenient().when(tmdbClient.getMovieFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getTvFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getEpisodeFullDetails(any(), any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                        null, null, null, null, null, null, null, null, null)));
    }

    @Test
    @DisplayName("[getOrCreateReferenceFromVerifiedImport] Should Return Concurrent Verified Import Reference - When Ambient Transaction Is Used")
    void shouldReturnConcurrentVerifiedImportReferenceWhenAmbientTransactionIsUsed() {
        ContentRefCreationDTO input = new ContentRefCreationDTO(" 100 ", ContentType.MOVIE, null, null, null, null, null);
        Content concurrent = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO response = new ContentRefDTO(concurrent.getId(), "100", ContentType.MOVIE,
                null, null, null, null, null, null, null);
        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE))
                .thenReturn(Optional.empty(), Optional.of(concurrent));
        when(contentMapper.contentToContentRefDto(concurrent)).thenReturn(response);

        ContentRefDTO result = contentService.getOrCreateReferenceFromVerifiedImport(input);

        assertThat(result).isEqualTo(response);
        verify(contentRepository).insertReferenceIfAbsent("MOVIE", "100", null, null, null, null, null);
        verify(newTransactionExecutor, never()).runInNewTransaction(any());
        verify(contentRepository, never()).saveAndFlush(any(Content.class));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Null")
    void shouldThrowBadRequestExceptionWhenTypeIsNull() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, null, null, null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Type must be provided");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Movie And TmdbId Is Missing")
    void shouldThrowBadRequestExceptionWhenTypeIsMovieAndTmdbIdIsMissing() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.MOVIE, null, null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId must be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Series And TmdbId Is Empty")
    void shouldThrowBadRequestExceptionWhenTypeIsSeriesAndTmdbIdIsEmpty() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("", ContentType.SERIES, null, null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId must be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Series And TmdbId Is Whitespace Only")
    void shouldThrowBadRequestExceptionWhenTypeIsSeriesAndTmdbIdIsWhitespaceOnly() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("   ", ContentType.SERIES, null, null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId must be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Movie And SeriesTmdbId Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsMovieAndSeriesTmdbIdIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, "200", null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("seriesTmdbId, seasonNumber and episodeNumber must not be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And SeriesTmdbId Is Missing")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndSeriesTmdbIdIsMissing() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, null, 1, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("seriesTmdbId and seasonNumber must be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And SeasonNumber Is Missing")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndSeasonNumberIsMissing() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", null, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("seriesTmdbId and seasonNumber must be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And TmdbId Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndTmdbIdIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.SEASON, "200", 1, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId and episodeNumber must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And EpisodeNumber Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndEpisodeNumberIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, 3, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId and episodeNumber must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And EpisodeNumber Is Missing")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndEpisodeNumberIsMissing() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, null, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("seriesTmdbId, seasonNumber and episodeNumber must be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And SeriesTmdbId Is Missing")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndSeriesTmdbIdIsMissing() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, null, 1, 3, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("seriesTmdbId, seasonNumber and episodeNumber must be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And TmdbId Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndTmdbIdIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.EPISODE, "200", 1, 3, null, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("tmdbId must not be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Movie And IsSeasonFinale Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsMovieAndIsSeasonFinaleIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, true, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("isSeasonFinale and isSeriesFinale must not be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Series And IsSeriesFinale Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeriesAndIsSeriesFinaleIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, true);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("isSeasonFinale and isSeriesFinale must not be provided when type is MOVIE or SERIES");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And IsSeasonFinale Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndIsSeasonFinaleIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, true, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("isSeasonFinale must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Accept IsSeriesFinale - When Type Is Season")
    void shouldAcceptIsSeriesFinaleWhenTypeIsSeason() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, true);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).isSeriesFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.SEASON, "200", 1, null, null, true, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Accept IsSeasonFinale And IsSeriesFinale - When Type Is Episode")
    void shouldAcceptIsSeasonFinaleAndIsSeriesFinaleWhenTypeIsEpisode() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, true, true);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(true).isSeriesFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(true).isSeriesFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 3, true, true, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Movie Reference Already Exists")
    void shouldReturnExistingContentRefDtoWhenMovieReferenceAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, never()).saveAndFlush(any());
        verify(contentMapper, never()).contentRefCreationDtoToContent(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return ContentRefDTO - When Movie Reference Does Not Exist")
    void shouldCreateAndReturnContentRefDtoWhenMovieReferenceDoesNotExist() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository).saveAndFlush(mapped);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw NotFoundException - When Movie TmdbId Does Not Exist On TMDB")
    void shouldThrowNotFoundExceptionWhenMovieTmdbIdDoesNotExistOnTmdb() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("999999999", ContentType.MOVIE, null, null, null, null, null);
        when(contentRepository.findByTmdbIdAndType("999999999", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(tmdbClient.getMovieFullDetails("999999999", "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No movie found on TMDB for the given id");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw TmdbUnavailableException - When TMDB Is Unavailable While Verifying Existence")
    void shouldThrowTmdbUnavailableExceptionWhenTmdbIsUnavailableWhileVerifyingExistence() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(tmdbClient.getMovieFullDetails("100", "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(TmdbUnavailableException.class)
                .hasMessage("TMDB is currently unavailable");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw NotFoundException - When Series TmdbId Does Not Exist On TMDB")
    void shouldThrowNotFoundExceptionWhenSeriesTmdbIdDoesNotExistOnTmdb() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("999999999", ContentType.SERIES, null, null, null, null, null);
        when(contentRepository.findByTmdbIdAndType("999999999", ContentType.SERIES)).thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("999999999", "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No series found on TMDB for the given id");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw NotFoundException - When Season's SeriesTmdbId Does Not Exist On TMDB")
    void shouldThrowNotFoundExceptionWhenSeasonsSeriesTmdbIdDoesNotExistOnTmdb() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "999999999", 1, null, null, null);
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("999999999", 1, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("999999999", "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No series found on TMDB for the given id");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw NotFoundException - When Episode's SeriesTmdbId Does Not Exist On TMDB")
    void shouldThrowNotFoundExceptionWhenEpisodesSeriesTmdbIdDoesNotExistOnTmdb() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "999999999", 1, 1, null, null);
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("999999999", 1, 1, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("999999999", "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No series found on TMDB for the given id");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Verify Existence On TMDB - When Reference Already Exists")
    void shouldNotVerifyExistenceOnTmdbWhenReferenceAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE)
                .runtimeMinutes(120).genres(List.of("Drama")).releaseYear(1999).countries(List.of("US")).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verifyNoInteractions(tmdbClient);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Attempt Save In A New Transaction - When Reference Does Not Exist")
    void shouldAttemptSaveInANewTransactionWhenReferenceDoesNotExist() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        contentService.getOrCreateReference(dto);

        verify(newTransactionExecutor).runInNewTransaction(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Trim TmdbId Before Querying And Persisting - When TmdbId Has Surrounding Whitespace")
    void shouldTrimTmdbIdBeforeQueryingAndPersistingWhenTmdbIdHasSurroundingWhitespace() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("  100  ", ContentType.MOVIE, null, null, null, null, null);
        ContentRefCreationDTO normalizedDto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(normalizedDto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, org.mockito.Mockito.times(2)).findByTmdbIdAndType("100", ContentType.MOVIE);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Trim SeriesTmdbId Before Querying And Persisting - When SeriesTmdbId Has Surrounding Whitespace")
    void shouldTrimSeriesTmdbIdBeforeQueryingAndPersistingWhenSeriesTmdbIdHasSurroundingWhitespace() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "  200  ", 1, null, null, null);
        ContentRefCreationDTO normalizedDto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.SEASON, "200", 1, null, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(normalizedDto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, org.mockito.Mockito.times(2))
                .findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, null, ContentType.SEASON);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Set CreatedAt And UpdatedAt - When Creating New Reference")
    void shouldSetCreatedAtAndUpdatedAtWhenCreatingNewReference() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(mapped);
        when(contentMapper.contentToContentRefDto(mapped)).thenReturn(
                new ContentRefDTO(null, "100", ContentType.MOVIE, null, null, null, null, null, null, null));

        ArgumentCaptor<Content> captor = ArgumentCaptor.forClass(Content.class);

        contentService.getOrCreateReference(dto);

        verify(contentRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getCreatedAt()).isNotNull();
        assertThat(captor.getValue().getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Series Reference Already Exists")
    void shouldReturnExistingContentRefDtoWhenSeriesReferenceAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).tmdbId("300").type(ContentType.SERIES).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), "300", ContentType.SERIES, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("300", ContentType.SERIES)).thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Season Reference Already Exists")
    void shouldReturnExistingContentRefDtoWhenSeasonReferenceAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), null, ContentType.SEASON, "200", 1, null, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, null, ContentType.SEASON))
                .thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Query With Null EpisodeNumber - When Type Is Season")
    void shouldQueryWithNullEpisodeNumberWhenTypeIsSeason() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                eq("200"), eq(1), isNull(), eq(ContentType.SEASON)))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(Content.builder().build());
        when(contentRepository.saveAndFlush(any())).thenReturn(Content.builder().build());
        when(contentMapper.contentToContentRefDto(any())).thenReturn(
                new ContentRefDTO(null, null, ContentType.SEASON, "200", 1, null, null, null, null, null));

        contentService.getOrCreateReference(dto);

        verify(contentRepository, org.mockito.Mockito.times(2)).findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                eq("200"), eq(1), isNull(), eq(ContentType.SEASON));
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return ContentRefDTO - When Season Reference Does Not Exist")
    void shouldCreateAndReturnContentRefDtoWhenSeasonReferenceDoesNotExist() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.SEASON, "200", 1, null, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository).saveAndFlush(mapped);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Clear Previous Series Finale - When Creating A New Season Marked As The Series Finale")
    void shouldClearPreviousSeriesFinaleWhenCreatingANewSeasonMarkedAsTheSeriesFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 6, null, null, true);
        Content previousFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(5).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).isSeriesFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.SEASON, "200", 6, null, null, true, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 6, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue("200", ContentType.SEASON))
                .thenReturn(Optional.of(previousFinale));
        when(contentRepository.saveAndFlush(previousFinale)).thenReturn(previousFinale);
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(previousFinale.getIsSeriesFinale()).isFalse();
        assertThat(previousFinale.getUpdatedAt()).isNotNull();
        verify(contentRepository).saveAndFlush(previousFinale);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Defer Clearing The Previous Series Finale Until The Same REQUIRES_NEW Transaction As The New Content - When Creating A New Season Marked As The Series Finale")
    void shouldDeferClearingThePreviousSeriesFinaleUntilTheSameTransactionAsTheNewContentWhenCreatingANewSeasonMarkedAsTheSeriesFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 6, null, null, true);
        Content previousFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(5).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).isSeriesFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 6, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue("200", ContentType.SEASON))
                .thenReturn(Optional.of(previousFinale));
        when(contentRepository.saveAndFlush(previousFinale)).thenReturn(previousFinale);
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);

        ArgumentCaptor<Supplier<Content>> supplierCaptor = ArgumentCaptor.forClass(Supplier.class);
        doReturn(saved).when(newTransactionExecutor).runInNewTransaction(supplierCaptor.capture());

        contentService.getOrCreateReference(dto);

        assertThat(previousFinale.getIsSeriesFinale()).isTrue();
        verify(contentRepository, never()).saveAndFlush(previousFinale);

        supplierCaptor.getValue().get();

        assertThat(previousFinale.getIsSeriesFinale()).isFalse();
        verify(contentRepository).saveAndFlush(previousFinale);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Clear Previous Series Finale - When New Season Is Earlier Than The Current Finale")
    void shouldNotClearPreviousSeriesFinaleWhenNewSeasonIsEarlierThanTheCurrentFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 3, null, null, true);
        Content laterFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).isSeriesFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(3).type(ContentType.SEASON).isSeriesFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 3, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue("200", ContentType.SEASON))
                .thenReturn(Optional.of(laterFinale));
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_series_finale"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Another season is already marked as this series' finale");

        verify(contentRepository, never()).saveAndFlush(laterFinale);
        assertThat(laterFinale.getIsSeriesFinale()).isTrue();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Look Up Previous Series Finale - When New Season Is Not Marked As The Series Finale")
    void shouldNotLookUpPreviousSeriesFinaleWhenNewSeasonIsNotMarkedAsTheSeriesFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 6, null, null, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(6).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.SEASON, "200", 6, null, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 6, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        contentService.getOrCreateReference(dto);

        verify(contentRepository, never()).findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue(any(), any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Clear Previous Season Finale - When Creating A New Episode Marked As The Season Finale")
    void shouldClearPreviousSeasonFinaleWhenCreatingANewEpisodeMarkedAsTheSeasonFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 11, true, null);
        Content previousFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(10).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(11).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(11).type(ContentType.EPISODE).isSeasonFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 11, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 11, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue("200", 1, ContentType.EPISODE))
                .thenReturn(Optional.of(previousFinale));
        when(contentRepository.saveAndFlush(previousFinale)).thenReturn(previousFinale);
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(previousFinale.getIsSeasonFinale()).isFalse();
        assertThat(previousFinale.getUpdatedAt()).isNotNull();
        verify(contentRepository).saveAndFlush(previousFinale);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Also Clear Previous Series Finale - When The Superseded Season Finale Episode Was Also The Series Finale")
    void shouldAlsoClearPreviousSeriesFinaleWhenTheSupersededSeasonFinaleEpisodeWasAlsoTheSeriesFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 11, true, null);
        Content previousFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(10).type(ContentType.EPISODE).isSeasonFinale(true).isSeriesFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(11).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(11).type(ContentType.EPISODE).isSeasonFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 11, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 11, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue("200", 1, ContentType.EPISODE))
                .thenReturn(Optional.of(previousFinale));
        when(contentRepository.saveAndFlush(previousFinale)).thenReturn(previousFinale);
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        contentService.getOrCreateReference(dto);

        assertThat(previousFinale.getIsSeasonFinale()).isFalse();
        assertThat(previousFinale.getIsSeriesFinale()).isFalse();
        verify(contentRepository).saveAndFlush(previousFinale);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Clear Previous Season Finale - When New Episode Is Earlier Than The Current Finale")
    void shouldNotClearPreviousSeasonFinaleWhenNewEpisodeIsEarlierThanTheCurrentFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 5, true, null);
        Content laterFinale = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(10).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).isSeasonFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 5, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue("200", 1, ContentType.EPISODE))
                .thenReturn(Optional.of(laterFinale));
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_season_finale"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Another episode is already marked as this season's finale");

        verify(contentRepository, never()).saveAndFlush(laterFinale);
        assertThat(laterFinale.getIsSeasonFinale()).isTrue();
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Look Up Previous Season Finale - When New Episode Is Not Marked As The Season Finale")
    void shouldNotLookUpPreviousSeasonFinaleWhenNewEpisodeIsNotMarkedAsTheSeasonFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 5, null, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 5, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 5, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        contentService.getOrCreateReference(dto);

        verify(contentRepository, never()).findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue(any(), any(), any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Episode Reference Already Exists")
    void shouldReturnExistingContentRefDtoWhenEpisodeReferenceAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), null, ContentType.EPISODE, "200", 1, 3, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw ConflictException - When Existing Episode Has A Different IsSeasonFinale Value")
    void shouldThrowConflictExceptionWhenExistingEpisodeHasADifferentIsSeasonFinaleValue() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, true, null);
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(false).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        doReturn(Optional.of(existing)).when(contentRepository).findByIdForUpdate(existing.getId());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This content is already registered with a different isSeasonFinale value");

        verify(contentMapper, never()).contentToContentRefDto(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw ConflictException - When Existing Season Has A Different IsSeriesFinale Value")
    void shouldThrowConflictExceptionWhenExistingSeasonHasADifferentIsSeriesFinaleValue() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 4, null, null, false);
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(4).type(ContentType.SEASON).isSeriesFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 4, null, ContentType.SEASON))
                .thenReturn(Optional.of(existing));
        doReturn(Optional.of(existing)).when(contentRepository).findByIdForUpdate(existing.getId());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This content is already registered with a different isSeriesFinale value");

        verify(contentMapper, never()).contentToContentRefDto(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Requested Finale Flag Is Null Even Though The Existing Value Differs")
    void shouldReturnExistingContentRefDtoWhenRequestedFinaleFlagIsNullEvenThoughTheExistingValueDiffers() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null);
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), null, ContentType.EPISODE, "200", 1, 3, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Backfill IsSeriesFinale On The Existing Season - When It Was Never Set Before")
    void shouldBackfillIsSeriesFinaleOnTheExistingSeasonWhenItWasNeverSetBefore() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 5, null, null, true);
        Content existing = Content.builder().id(existingId).seriesTmdbId("200").seasonNumber(5).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.SEASON, "200", 5, null, null, true, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 5, null, ContentType.SEASON))
                .thenReturn(Optional.of(existing));
        when(contentRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue("200", ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentRepository.saveAndFlush(existing)).thenReturn(existing);
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getIsSeriesFinale()).isTrue();
        verify(contentRepository).saveAndFlush(existing);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Backfill IsSeasonFinale On The Existing Episode - When It Was Never Set Before")
    void shouldBackfillIsSeasonFinaleOnTheExistingEpisodeWhenItWasNeverSetBefore() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 7, true, null);
        Content existing = Content.builder().id(existingId).seriesTmdbId("200").seasonNumber(1).episodeNumber(7).type(ContentType.EPISODE).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.EPISODE, "200", 1, 7, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 7, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        when(contentRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndTypeAndIsSeasonFinaleTrue("200", 1, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentRepository.saveAndFlush(existing)).thenReturn(existing);
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getIsSeasonFinale()).isTrue();
        verify(contentRepository).saveAndFlush(existing);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Fall Back To The Existing Value - When Backfilling IsSeriesFinale Loses A Concurrent Race")
    void shouldFallBackToTheExistingValueWhenBackfillingIsSeriesFinaleLosesAConcurrentRace() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 5, null, null, true);
        Content existing = Content.builder().id(existingId).seriesTmdbId("200").seasonNumber(5).type(ContentType.SEASON).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.SEASON, "200", 5, null, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 5, null, ContentType.SEASON))
                .thenReturn(Optional.of(existing));
        when(contentRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(contentRepository.findBySeriesTmdbIdAndTypeAndIsSeriesFinaleTrue("200", ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentRepository.saveAndFlush(existing))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_series_finale"));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw ConflictException - When Concurrent Creation Recovery Finds A Different IsSeasonFinale Value")
    void shouldThrowConflictExceptionWhenConcurrentCreationRecoveryFindsADifferentIsSeasonFinaleValue() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, true, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).isSeasonFinale(false).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(existing));
        doReturn(Optional.of(existing)).when(contentRepository).findByIdForUpdate(existing.getId());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_tmdb_id_type"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This content is already registered with a different isSeasonFinale value");
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Create And Return ContentRefDTO - When Episode Reference Does Not Exist")
    void shouldCreateAndReturnContentRefDtoWhenEpisodeReferenceDoesNotExist() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(3).type(ContentType.EPISODE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 3, null, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verify(contentRepository).saveAndFlush(mapped);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Save Throws DataIntegrityViolationException Due To Concurrent Creation")
    void shouldReturnExistingContentRefDtoWhenSaveThrowsDataIntegrityViolationExceptionDueToConcurrentCreation() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        Content existing = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE))
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(existing));
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_tmdb_id_type"));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Return Existing ContentRefDTO - When Save Fails With Season Finale Constraint But The Same Episode Already Exists")
    void shouldReturnExistingContentRefDtoWhenSaveFailsWithSeasonFinaleConstraintButTheSameEpisodeAlreadyExists() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 5, true, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).isSeasonFinale(true).build();
        Content existing = Content.builder().id(UUID.randomUUID()).seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).isSeasonFinale(true).build();
        ContentRefDTO responseDto = new ContentRefDTO(existing.getId(), null, ContentType.EPISODE, "200", 1, 5, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 5, ContentType.EPISODE))
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(existing));
        doReturn(Optional.of(existing)).when(contentRepository).findByIdForUpdate(existing.getId());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_season_finale"));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw ConflictException - When Another Episode Is Already Marked As The Season Finale")
    void shouldThrowConflictExceptionWhenAnotherEpisodeIsAlreadyMarkedAsTheSeasonFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 5, true, null);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(1).episodeNumber(5).type(ContentType.EPISODE).isSeasonFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 5, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_season_finale"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Another episode is already marked as this season's finale");

        verify(contentMapper, never()).contentToContentRefDto(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw ConflictException - When Another Season Is Already Marked As The Series Finale")
    void shouldThrowConflictExceptionWhenAnotherSeasonIsAlreadyMarkedAsTheSeriesFinale() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 4, null, null, true);
        Content mapped = Content.builder().seriesTmdbId("200").seasonNumber(4).type(ContentType.SEASON).isSeriesFinale(true).build();

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 4, null, ContentType.SEASON))
                .thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped))
                .thenThrow(buildDataIntegrityViolationException("uq_contents_series_finale"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Another season is already marked as this series' finale");

        verify(contentMapper, never()).contentToContentRefDto(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Rethrow DataIntegrityViolationException - When Save Fails And Reference Is Still Not Found")
    void shouldRethrowDataIntegrityViolationExceptionWhenSaveFailsAndReferenceIsStillNotFound() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        DataIntegrityViolationException exception = buildDataIntegrityViolationException("uq_contents_tmdb_id_type");

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(contentMapper.contentRefCreationDtoToContent(dto)).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenThrow(exception);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isSameAs(exception);

        verify(contentMapper, never()).contentToContentRefDto(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Derive RuntimeMinutes, Genres, ReleaseYear And Countries From TMDB - When Creating A New Movie")
    void shouldDeriveMetadataFromTmdbWhenCreatingANewMovie() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        TmdbMovieFullDetails details = new TmdbMovieFullDetails(
                "100", null, null, null, null, null, "1999-05-20", 139,
                List.of(new TmdbGenre(1, "Thriller"), new TmdbGenre(2, "Drama")),
                List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("100").type(ContentType.MOVIE).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "100", ContentType.MOVIE, null, null, null, null, null, null, null,
                139, List.of("Drama", "Thriller"));

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.empty());
        when(tmdbClient.getMovieFullDetails("100", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class))).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        ArgumentCaptor<ContentRefCreationDTO> captor = ArgumentCaptor.forClass(ContentRefCreationDTO.class);
        verify(contentMapper).contentRefCreationDtoToContent(captor.capture());
        assertThat(captor.getValue().runtimeMinutes()).isEqualTo(139);
        assertThat(captor.getValue().genres()).containsExactly("Drama", "Thriller");
        assertThat(captor.getValue().releaseYear()).isEqualTo(1999);
        assertThat(captor.getValue().countries()).containsExactly("US");
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Movie And RuntimeMinutes Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsMovieAndRuntimeMinutesIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null, 45, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("runtimeMinutes must not be provided when type is MOVIE or SERIES, it is derived from TMDB");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Series And RuntimeMinutes Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeriesAndRuntimeMinutesIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, null, 45, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("runtimeMinutes must not be provided when type is MOVIE or SERIES, it is derived from TMDB");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And RuntimeMinutes Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndRuntimeMinutesIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null, 45, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("runtimeMinutes must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Backfill RuntimeMinutes, Genres, ReleaseYear And Countries On The Existing Movie From TMDB - When Never Set Before")
    void shouldBackfillMetadataFromTmdbOnTheExistingMovieWhenNeverSetBefore() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content existing = Content.builder().id(existingId).tmdbId("100").type(ContentType.MOVIE).build();
        TmdbMovieFullDetails details = new TmdbMovieFullDetails(
                "100", null, null, null, null, null, "1999-05-20", 139,
                List.of(new TmdbGenre(1, "Drama")), List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null);
        ContentRefDTO responseDto = new ContentRefDTO(existingId, "100", ContentType.MOVIE, null, null, null, null, null, null, null,
                139, List.of("Drama"));

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(existing));
        when(tmdbClient.getMovieFullDetails("100", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        when(contentRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(contentRepository.saveAndFlush(existing)).thenReturn(existing);
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getRuntimeMinutes()).isEqualTo(139);
        assertThat(existing.getGenres()).containsExactly("Drama");
        assertThat(existing.getReleaseYear()).isEqualTo(1999);
        assertThat(existing.getCountries()).containsExactly("US");
        verify(contentRepository).saveAndFlush(existing);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Reject Conflicting Locked Movie Metadata - When A Concurrent Backfill Wins")
    void shouldRejectConflictingLockedMovieMetadataWhenConcurrentBackfillWins() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content earlierRead = Content.builder().id(existingId).tmdbId("100").type(ContentType.MOVIE).build();
        Content lockedMovie = Content.builder().id(existingId).tmdbId("100").type(ContentType.MOVIE)
                .runtimeMinutes(211).genres(List.of("Crime", "Thriller")).releaseYear(1998).countries(List.of("CA", "GB")).build();
        TmdbMovieFullDetails details = new TmdbMovieFullDetails(
                "100", null, null, null, null, null, "1999-05-20", 139,
                List.of(new TmdbGenre(1, "Drama")), List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null);
        ContentRefDTO responseDto = new ContentRefDTO(existingId, "100", ContentType.MOVIE, null, null, null, null, null, null, null,
                211, List.of("Crime", "Thriller"));

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(earlierRead));
        when(tmdbClient.getMovieFullDetails("100", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        doReturn(Optional.of(lockedMovie)).when(contentRepository).findByIdForUpdate(existingId);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This content is already registered with a different runtimeMinutes value");

        assertThat(lockedMovie.getRuntimeMinutes()).isEqualTo(211);
        assertThat(lockedMovie.getGenres()).containsExactly("Crime", "Thriller");
        assertThat(lockedMovie.getReleaseYear()).isEqualTo(1998);
        assertThat(lockedMovie.getCountries()).containsExactly("CA", "GB");
        verify(contentRepository).findByIdForUpdate(existingId);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Accept Matching Finale Metadata From The Locked Episode - When The Earlier Read Conflicts")
    void shouldAcceptMatchingFinaleMetadataFromLockedEpisodeWhenEarlierReadConflicts() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, true, null);
        Content earlierRead = Content.builder().id(existingId).type(ContentType.EPISODE).seriesTmdbId("200")
                .seasonNumber(1).episodeNumber(3).isSeasonFinale(false).runtimeMinutes(25).build();
        Content lockedEpisode = Content.builder().id(existingId).type(ContentType.EPISODE).seriesTmdbId("200")
                .seasonNumber(1).episodeNumber(3).isSeasonFinale(true).runtimeMinutes(25).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.EPISODE, "200", 1, 3, true, null, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 3, ContentType.EPISODE))
                .thenReturn(Optional.of(earlierRead));
        doReturn(Optional.of(lockedEpisode)).when(contentRepository).findByIdForUpdate(existingId);
        when(contentMapper.contentToContentRefDto(lockedEpisode)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(lockedEpisode.getIsSeasonFinale()).isTrue();
        verify(contentRepository).findByIdForUpdate(existingId);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Call TMDB Or Change The Existing Movie - When It Already Has All Metadata")
    void shouldNotCallTmdbOrChangeTheExistingMovieWhenItAlreadyHasAllMetadata() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content existing = Content.builder().id(existingId).tmdbId("100").type(ContentType.MOVIE)
                .runtimeMinutes(139).genres(List.of("Drama")).releaseYear(1999).countries(List.of("US")).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, "100", ContentType.MOVIE, null, null, null, null, null, null, null,
                139, List.of("Drama"));

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        verifyNoInteractions(tmdbClient);
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Fail Or Overwrite The Existing Movie - When TMDB Backfill Is Unavailable")
    void shouldNotFailOrOverwriteTheExistingMovieWhenTmdbBackfillIsUnavailable() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO("100", ContentType.MOVIE, null, null, null, null, null);
        Content existing = Content.builder().id(existingId).tmdbId("100").type(ContentType.MOVIE).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, "100", ContentType.MOVIE, null, null, null, null, null, null, null);

        when(contentRepository.findByTmdbIdAndType("100", ContentType.MOVIE)).thenReturn(Optional.of(existing));
        when(tmdbClient.getMovieFullDetails("100", "en-US")).thenReturn(new TmdbLookupResult.Unavailable<>());
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getRuntimeMinutes()).isNull();
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Overwrite RuntimeMinutes On The Existing Content - When TrustedRuntimeMinutes Is True And Values Differ")
    void shouldOverwriteRuntimeMinutesOnTheExistingContentWhenTrustedRuntimeMinutesIsTrueAndValuesDiffer() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, null, null, 25, null);
        Content existing = Content.builder().id(existingId).type(ContentType.EPISODE).seriesTmdbId("200")
                .seasonNumber(1).episodeNumber(1).runtimeMinutes(20).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.EPISODE, "200", 1, 1, null, null, null, null, 25, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 1, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        when(contentRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(contentRepository.saveAndFlush(existing)).thenReturn(existing);
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto, true);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getRuntimeMinutes()).isEqualTo(25);
        verify(contentRepository).saveAndFlush(existing);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When TrustedRuntimeMinutes Is False And RuntimeMinutes Is Present For Episode")
    void shouldThrowBadRequestExceptionWhenTrustedRuntimeMinutesIsFalseAndRuntimeMinutesIsPresentForEpisode() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, null, null, 25, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto, false))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("runtimeMinutes must not be provided when type is EPISODE, it is derived from TMDB");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When IsSeriesFinale Is True And IsSeasonFinale Is Absent For Episode")
    void shouldThrowBadRequestExceptionWhenIsSeriesFinaleIsTrueAndIsSeasonFinaleIsAbsentForEpisode() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, null, true);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto, false))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("isSeriesFinale must not be true when isSeasonFinale is not true, "
                        + "a series finale episode is always its season's finale episode too");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When IsSeriesFinale Is True And IsSeasonFinale Is Explicitly False For Episode")
    void shouldThrowBadRequestExceptionWhenIsSeriesFinaleIsTrueAndIsSeasonFinaleIsExplicitlyFalseForEpisode() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, false, true);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto, false))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("isSeriesFinale must not be true when isSeasonFinale is not true, "
                        + "a series finale episode is always its season's finale episode too");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Not Call TMDB Or Change RuntimeMinutes - When TrustedRuntimeMinutes Is False And The Existing Episode Already Has A Value")
    void shouldNotCallTmdbOrChangeRuntimeMinutesWhenTrustedRuntimeMinutesIsFalseAndTheExistingEpisodeAlreadyHasAValue() {
        UUID existingId = UUID.randomUUID();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, null, null);
        Content existing = Content.builder().id(existingId).type(ContentType.EPISODE).seriesTmdbId("200")
                .seasonNumber(1).episodeNumber(1).runtimeMinutes(20).build();
        ContentRefDTO responseDto = new ContentRefDTO(existingId, null, ContentType.EPISODE, "200", 1, 1, null, null, null, null, 20, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 1, ContentType.EPISODE))
                .thenReturn(Optional.of(existing));
        when(contentMapper.contentToContentRefDto(existing)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto, false);

        assertThat(result).isEqualTo(responseDto);
        assertThat(existing.getRuntimeMinutes()).isEqualTo(20);
        verifyNoInteractions(tmdbClient);
        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Derive RuntimeMinutes From A New TMDB Call - When TrustedRuntimeMinutes Is False And Creating A New Episode")
    void shouldDeriveRuntimeMinutesFromANewTmdbCallWhenTrustedRuntimeMinutesIsFalseAndCreatingANewEpisode() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 1, null, null);
        Content mapped = Content.builder().type(ContentType.EPISODE).seriesTmdbId("200").seasonNumber(1).episodeNumber(1).build();
        Content saved = Content.builder().id(UUID.randomUUID()).type(ContentType.EPISODE).seriesTmdbId("200")
                .seasonNumber(1).episodeNumber(1).runtimeMinutes(42).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), null, ContentType.EPISODE, "200", 1, 1, null, null, null, null, 42, null);
        TmdbEpisodeFullDetails episodeDetails = new TmdbEpisodeFullDetails(null, null, null, null, 1, 1, 42, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 1, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(tmdbClient.getEpisodeFullDetails("200", 1, 1, "en-US")).thenReturn(new TmdbLookupResult.Found<>(episodeDetails));
        when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class))).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto, false);

        assertThat(result).isEqualTo(responseDto);
        ArgumentCaptor<ContentRefCreationDTO> captor = ArgumentCaptor.forClass(ContentRefCreationDTO.class);
        verify(contentMapper, org.mockito.Mockito.times(2)).contentRefCreationDtoToContent(captor.capture());
        assertThat(captor.getAllValues())
                .anySatisfy(reference -> {
                    assertThat(reference.type()).isEqualTo(ContentType.SERIES);
                    assertThat(reference.tmdbId()).isEqualTo("200");
                })
                .anySatisfy(reference -> {
                    assertThat(reference.type()).isEqualTo(ContentType.EPISODE);
                    assertThat(reference.runtimeMinutes()).isEqualTo(42);
                });
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw NotFoundException - When TrustedRuntimeMinutes Is False And The Episode Number Does Not Exist On TMDB")
    void shouldThrowNotFoundExceptionWhenTrustedRuntimeMinutesIsFalseAndTheEpisodeNumberDoesNotExistOnTmdb() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 99, null, null);

        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType("200", 1, 99, ContentType.EPISODE))
                .thenReturn(Optional.empty());
        when(tmdbClient.getEpisodeFullDetails("200", 1, 99, "en-US")).thenReturn(new TmdbLookupResult.NotFound<>());

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto, false))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No episode found on TMDB for the given id");

        verify(contentRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Derive Genres, ReleaseYear And Countries From TMDB - When Creating A New Series")
    void shouldDeriveMetadataFromTmdbWhenCreatingANewSeries() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, null);
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "300", null, null, null, null, null, "2010-03-14", null,
                List.of(new TmdbGenre(1, "Thriller"), new TmdbGenre(2, "Drama")),
                List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("300").type(ContentType.SERIES).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("300").type(ContentType.SERIES).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "300", ContentType.SERIES, null, null, null, null, null, null, null,
                null, List.of("Drama", "Thriller"));

        when(contentRepository.findByTmdbIdAndType("300", ContentType.SERIES)).thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("300", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class))).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        ArgumentCaptor<ContentRefCreationDTO> captor = ArgumentCaptor.forClass(ContentRefCreationDTO.class);
        verify(contentMapper).contentRefCreationDtoToContent(captor.capture());
        assertThat(captor.getValue().genres()).containsExactly("Drama", "Thriller");
        assertThat(captor.getValue().releaseYear()).isEqualTo(2010);
        assertThat(captor.getValue().countries()).containsExactly("US");
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Persist Parent Series Metadata - When Creating An Episode Reference")
    void shouldPersistParentSeriesMetadataWhenCreatingAnEpisodeReference() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "300", 1, 2, null, null);
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "300", null, null, null, null, null, "2010-03-14", null,
                List.of(new TmdbGenre(1, "Drama")),
                List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null, null, null, null, null);
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                "300", 1, 2, ContentType.EPISODE)).thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("300", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class)))
                .thenAnswer(invocation -> {
                    ContentRefCreationDTO creation = invocation.getArgument(0);
                    return Content.builder().tmdbId(creation.tmdbId()).type(creation.type())
                            .seriesTmdbId(creation.seriesTmdbId()).seasonNumber(creation.seasonNumber())
                            .episodeNumber(creation.episodeNumber()).genres(creation.genres())
                            .releaseYear(creation.releaseYear()).countries(creation.countries()).build();
                });
        when(contentRepository.saveAndFlush(any(Content.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        contentService.getOrCreateReference(dto);

        ArgumentCaptor<Content> savedContents = ArgumentCaptor.forClass(Content.class);
        verify(contentRepository, org.mockito.Mockito.times(2)).saveAndFlush(savedContents.capture());
        assertThat(savedContents.getAllValues())
                .anySatisfy(content -> {
                    assertThat(content.getType()).isEqualTo(ContentType.SERIES);
                    assertThat(content.getTmdbId()).isEqualTo("300");
                    assertThat(content.getGenres()).containsExactly("Drama");
                    assertThat(content.getReleaseYear()).isEqualTo(2010);
                    assertThat(content.getCountries()).containsExactly("US");
                })
                .anySatisfy(content -> {
                    assertThat(content.getType()).isEqualTo(ContentType.EPISODE);
                    assertThat(content.getSeriesTmdbId()).isEqualTo("300");
                });
        org.mockito.Mockito.verify(tmdbClient, org.mockito.Mockito.times(1))
                .getTvFullDetails("300", "en-US");
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Keep Existing Parent Metadata - When TMDB Metadata Has Changed")
    void shouldKeepExistingParentMetadataWhenTmdbMetadataHasChanged() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "400", 1, 2, null, null);
        Content existingSeries = Content.builder().id(UUID.randomUUID()).tmdbId("400").type(ContentType.SERIES)
                .genres(List.of("Comedy")).releaseYear(2015).countries(List.of("GB")).build();
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "400", null, null, null, null, null, "2020-01-01", null,
                List.of(new TmdbGenre(1, "Drama")),
                List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null, null, null, null, null);
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                "400", 1, 2, ContentType.EPISODE)).thenReturn(Optional.empty());
        when(contentRepository.findByTmdbIdAndType("400", ContentType.SERIES)).thenReturn(Optional.of(existingSeries));
        when(contentRepository.findByIdForUpdate(existingSeries.getId())).thenReturn(Optional.of(existingSeries));
        when(tmdbClient.getTvFullDetails("400", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));

        contentService.getOrCreateReference(dto);

        assertThat(existingSeries.getGenres()).containsExactly("Comedy");
        assertThat(existingSeries.getReleaseYear()).isEqualTo(2015);
        assertThat(existingSeries.getCountries()).containsExactly("GB");
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Preserve Locked Parent Metadata - When The Earlier Lookup Was Missing Metadata")
    void shouldPreserveLockedParentMetadataWhenEarlierLookupWasMissingMetadata() {
        UUID seriesId = UUID.randomUUID();
        Content staleSeries = Content.builder().id(seriesId).tmdbId("401").type(ContentType.SERIES).build();
        Content lockedSeries = Content.builder().id(seriesId).tmdbId("401").type(ContentType.SERIES)
                .genres(List.of("Comedy")).releaseYear(2015).countries(List.of("GB")).build();
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "401", 1, 2, null, null);
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "401", null, null, null, null, null, "2010-03-14", null,
                List.of(new TmdbGenre(1, "Drama")),
                List.of(new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null, null, null, null, null);
        when(contentRepository.findBySeriesTmdbIdAndSeasonNumberAndEpisodeNumberAndType(
                "401", 1, 2, ContentType.EPISODE)).thenReturn(Optional.empty());
        when(contentRepository.findByTmdbIdAndType("401", ContentType.SERIES)).thenReturn(Optional.of(staleSeries));
        doReturn(Optional.of(lockedSeries)).when(contentRepository).findByIdForUpdate(seriesId);
        when(tmdbClient.getTvFullDetails("401", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));

        contentService.getOrCreateReference(dto);

        assertThat(lockedSeries.getGenres()).containsExactly("Comedy");
        assertThat(lockedSeries.getReleaseYear()).isEqualTo(2015);
        assertThat(lockedSeries.getCountries()).containsExactly("GB");
        verify(contentRepository).findByIdForUpdate(seriesId);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Series And Genres Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeriesAndGenresIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, null, null, List.of("Drama"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("genres must not be provided when type is MOVIE or SERIES, it is derived from TMDB");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And Genres Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndGenresIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null, null, List.of("Drama"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("genres must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And Genres Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndGenresIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null, null, List.of("Drama"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("genres must not be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And ReleaseYear Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndReleaseYearIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null, null, null, 1999, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("releaseYear must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And ReleaseYear Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndReleaseYearIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null, null, null, 1999, null);

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("releaseYear must not be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Season And Countries Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsSeasonAndCountriesIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.SEASON, "200", 1, null, null, null, null, null, null, List.of("US"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("countries must not be provided when type is SEASON");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Throw BadRequestException - When Type Is Episode And Countries Is Present")
    void shouldThrowBadRequestExceptionWhenTypeIsEpisodeAndCountriesIsPresent() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO(null, ContentType.EPISODE, "200", 1, 3, null, null, null, null, null, List.of("US"));

        assertThatThrownBy(() -> contentService.getOrCreateReference(dto))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("countries must not be provided when type is EPISODE");

        verifyNoInteractions(contentRepository, contentMapper);
    }

    @Test
    @DisplayName("[getOrCreateReference] Should Normalize Genres And Countries Derived From TMDB - When Not Already Sorted")
    void shouldNormalizeGenresAndCountriesDerivedFromTmdbWhenNotAlreadySorted() {
        ContentRefCreationDTO dto = new ContentRefCreationDTO("300", ContentType.SERIES, null, null, null, null, null);
        TmdbTvFullDetails details = new TmdbTvFullDetails(
                "300", null, null, null, null, null, null, null,
                List.of(new TmdbGenre(1, "Thriller"), new TmdbGenre(2, "Drama")),
                List.of(new TmdbProductionCountry("gb", "United Kingdom"), new TmdbProductionCountry("us", "United States")),
                null, null, null, null, null, null, null, null, null, null, null);
        Content mapped = Content.builder().tmdbId("300").type(ContentType.SERIES).build();
        Content saved = Content.builder().id(UUID.randomUUID()).tmdbId("300").type(ContentType.SERIES).build();
        ContentRefDTO responseDto = new ContentRefDTO(saved.getId(), "300", ContentType.SERIES, null, null, null, null, null, null, null,
                null, List.of("Drama", "Thriller"));

        when(contentRepository.findByTmdbIdAndType("300", ContentType.SERIES)).thenReturn(Optional.empty());
        when(tmdbClient.getTvFullDetails("300", "en-US")).thenReturn(new TmdbLookupResult.Found<>(details));
        when(contentMapper.contentRefCreationDtoToContent(any(ContentRefCreationDTO.class))).thenReturn(mapped);
        when(contentRepository.saveAndFlush(mapped)).thenReturn(saved);
        when(contentMapper.contentToContentRefDto(saved)).thenReturn(responseDto);

        ContentRefDTO result = contentService.getOrCreateReference(dto);

        assertThat(result).isEqualTo(responseDto);
        ArgumentCaptor<ContentRefCreationDTO> captor = ArgumentCaptor.forClass(ContentRefCreationDTO.class);
        verify(contentMapper).contentRefCreationDtoToContent(captor.capture());
        assertThat(captor.getValue().genres()).containsExactly("Drama", "Thriller");
        assertThat(captor.getValue().countries()).containsExactly("GB", "US");
    }

    private DataIntegrityViolationException buildDataIntegrityViolationException(String constraintName) {
        ConstraintViolationException cve = new ConstraintViolationException(
                "constraint violated",
                null,
                constraintName
        );
        return new DataIntegrityViolationException("db error", cve);
    }

}
