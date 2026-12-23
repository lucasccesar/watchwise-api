package com.watchwise.watchwise_api.calendar.dto;

import com.watchwise.watchwise_api.content.dto.ReleaseStatus;
import com.watchwise.watchwise_api.content.dto.WatchStatus;
import com.watchwise.watchwise_api.content.dto.ContentCardDTO;

import java.time.LocalDate;
import java.util.Set;

public record CalendarEventDTO(
        LocalDate date,
        CalendarEventType eventType,
        ReleaseStatus releaseStatus,
        WatchStatus watchStatus,
        Set<CalendarSource> sources,
        CalendarEventContentDTO content,
        CalendarReleaseContext releaseContext,
        ContentCardDTO card) {

    public CalendarEventDTO(LocalDate date, CalendarEventType eventType, ReleaseStatus releaseStatus,
            WatchStatus watchStatus, Set<CalendarSource> sources, CalendarEventContentDTO content,
            CalendarReleaseContext releaseContext) {
        this(date, eventType, releaseStatus, watchStatus, sources, content, releaseContext, null);
    }

    public CalendarEventDTO withCard(ContentCardDTO value) {
        return new CalendarEventDTO(date, eventType, releaseStatus, watchStatus, sources, content, releaseContext, value);
    }

    public CalendarEventDTO(
            LocalDate date,
            CalendarEventType eventType,
            ReleaseStatus releaseStatus,
            WatchStatus watchStatus,
            Set<CalendarSource> sources,
            CalendarEventContentDTO content) {
        this(date, eventType, releaseStatus, watchStatus, sources, content,
                new CalendarReleaseContext(null, null));
    }
}
