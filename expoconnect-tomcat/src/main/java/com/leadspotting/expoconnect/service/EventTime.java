package com.leadspotting.expoconnect.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import com.leadspotting.expoconnect.model.Event;

/**
 * Conversions between UTC instants (how times are stored) and the event's local wall-clock
 * time (how people see them). Spec 15.3: store UTC, keep the event time zone as context.
 */
public final class EventTime {

	public static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

	private EventTime() {
	}

	public static Instant toInstant(Event event, LocalDate day, LocalTime time) {
		return ZonedDateTime.of(day, time, event.zone()).toInstant();
	}

	public static Instant toInstant(Event event, String day, String time) {
		try {
			return toInstant(event, LocalDate.parse(day), LocalTime.parse(time));
		} catch (DateTimeParseException | NullPointerException e) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}

	public static ZonedDateTime local(Event event, Instant instant) {
		return instant.atZone(event.zone());
	}

	public static LocalDate localDate(Event event, Instant instant) {
		return local(event, instant).toLocalDate();
	}

	public static String hhmm(Event event, Instant instant) {
		return local(event, instant).format(HHMM);
	}

	public static int minutesOfDay(Event event, Instant instant) {
		ZonedDateTime z = local(event, instant);
		return z.getHour() * 60 + z.getMinute();
	}

	public static Instant dayStart(Event event, LocalDate day) {
		return toInstant(event, day, event.getDayStart());
	}

	public static Instant dayEnd(Event event, LocalDate day) {
		return toInstant(event, day, event.getDayEnd());
	}

	public static Instant midnight(Event event, LocalDate day) {
		return day.atStartOfDay(event.zone()).toInstant();
	}
}
