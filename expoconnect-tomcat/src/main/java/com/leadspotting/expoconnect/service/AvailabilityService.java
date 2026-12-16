package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;


import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.AvailabilityRule;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.integration.GoogleCalendarService;

/**
 * Answers "is this person free at this time?" (spec 7.4): event hours, personal meeting hours,
 * other meetings (+ buffer), personal blocks, Google Calendar busy times and the daily quota.
 */
public final class AvailabilityService {

	private AvailabilityService() {
	}



	/**
	 * Everything needed to check one participant's slots on one day, loaded once. open: their "open to meet" windows,
	 * free even outside their usual meeting hours (or on a day they marked as off).
	 */
	public record DaySnapshot(Participant participant, Event event, LocalDate day, Instant windowStart, Instant windowEnd,
			boolean attending, List<Interval> busy, List<Meeting> occupying, List<Interval> open) {

		/** [start, end) lies inside one of the "open to meet" windows. */
		public boolean openToMeet(Instant start, Instant end) {
			return open.stream().anyMatch(i -> !start.isBefore(i.start()) && !end.isAfter(i.end()));
		}
	}

	/** A conflict found for a slot: message code + parameters. */
	public record Problem(String code, Map<String, Object> params) {
	}

	/**
	 * open: the time is inside the other person's "open to meet" window (shown highlighted when picking a time).
	 * noTable: both are free but every meeting table is taken then (a booth or online meeting still works).
	 */
	public record Slot(String time, String end, boolean free, String reason, boolean open, boolean noTable) {

		public Slot(String time, String end, boolean free, String reason, boolean open) {
			this(time, end, free, reason, open, false);
		}

		public Slot withNoTable(boolean value) {
			return new Slot(time, end, free, reason, open, value);
		}
	}

	/**
	 * How a clash affects accepting a meeting:
	 * BLOCK = cannot be accepted (event rules, or the other person is no longer free);
	 * CONFIRM = clashes with your own schedule, can be accepted only after explicit confirmation;
	 * INFO = heads-up only (e.g. another open request for the same time).
	 */
	public enum ConflictLevel {
		BLOCK, CONFIRM, INFO
	}

	/** One clash at a given time, phrased for the person it belongs to (message code + parameters). */
	public record Conflict(String code, Map<String, Object> params, Long meetingId, ConflictLevel level) {
	}

	public static DaySnapshot snapshot(Participant p, LocalDate day, Long excludeMeetingId) {
		Event event = p.getEvent();
		Instant eventStart = EventTime.dayStart(event, day);
		Instant eventEnd = EventTime.dayEnd(event, day);
		Instant windowStart = eventStart;
		Instant windowEnd = eventEnd;
		boolean attending = true;
		Optional<AvailabilityRule> rule = Daos.rules.byParticipantAndDay(p.getId(), day);
		if (rule.isPresent()) {
			AvailabilityRule r = rule.get();
			attending = r.isAvailable();
			windowStart = max(eventStart, EventTime.toInstant(event, day, r.getStartTime()));
			windowEnd = min(eventEnd, EventTime.toInstant(event, day, r.getEndTime()));
		}
		Instant from = EventTime.midnight(event, day);
		Instant to = EventTime.midnight(event, day.plusDays(1));
		long buffer = event.getBufferMinutes() * 60L;

		List<Meeting> occupying = new ArrayList<>();
		List<Interval> busy = new ArrayList<>();
		for (Meeting m : Daos.meetings.forParticipantWithStatus(p.getId(), MeetingStatus.OCCUPYING, from, to)) {
			if ((excludeMeetingId != null && excludeMeetingId.equals(m.getId())) || !occupiesFor(m, p)) {
				continue;
			}
			occupying.add(m);
			busy.add(new Interval(m.getStartAt().minusSeconds(buffer), m.getEndAt().plusSeconds(buffer), "busy"));
		}
		if (event.isPendingHoldsTime()) {
			// the organizer chose "a pending request holds the time": it blocks both sides until it is answered
			for (Meeting m : Daos.meetings.forParticipant(p.getId())) {
				if (!MeetingStatus.OPEN.contains(m.getStatus()) || !m.involves(p) || m.getId().equals(excludeMeetingId)) {
					continue;
				}
				Instant hs = m.getProposedStartAt() != null ? m.getProposedStartAt() : m.getStartAt();
				Instant he = m.getProposedEndAt() != null ? m.getProposedEndAt() : m.getEndAt();
				if (hs.isBefore(to) && he.isAfter(from) && !(m.occupiesSlot() && hs.equals(m.getStartAt()))) {
					busy.add(new Interval(hs, he, "held"));
				}
			}
		}
		List<Interval> open = new ArrayList<>();
		for (AvailabilityBlock b : Daos.blocks.overlapping(p.getId(), from, to)) {
			if (b.isOpen()) {
				open.add(new Interval(b.getStartAt(), b.getEndAt(), "open"));
			} else {
				busy.add(new Interval(b.getStartAt(), b.getEndAt(), "blocked"));
			}
		}
		for (Interval g : GoogleCalendarService.busy(p.getId(), from, to)) {
			busy.add(new Interval(g.start(), g.end(), "googleBusy"));
		}
		return new DaySnapshot(p, event, day, windowStart, windowEnd, attending, busy, occupying, open);
	}

	/** Meetings per day: the person's package limit, or the event's. */
	public static int dailyLimit(Participant p) {
		var pkg = p.getParticipationPackage();
		return pkg != null && pkg.getMaxMeetingsPerDay() != null ? pkg.getMaxMeetingsPerDay() : p.getEvent().getMaxMeetingsPerDay();
	}

	/** The meeting takes p's time: p is one of the sides, or a guest who said yes. */
	public static boolean occupiesFor(Meeting m, Participant p) {
		return m.occupiesSlot() && m.attends(p);
	}

	/** First problem with [start, end) for this participant, or empty if the slot is fine. */
	public static Optional<Problem> check(DaySnapshot s, Instant start, Instant end) {
		Event e = s.event();
		Map<String, Object> who = Map.of("name", s.participant().getFullName());
		if (start.isBefore(EventTime.dayStart(e, s.day())) || end.isAfter(EventTime.dayEnd(e, s.day()))) {
			return Optional.of(new Problem("outsideEventHours",
					Map.of("start", e.getDayStart().format(EventTime.HHMM), "end", e.getDayEnd().format(EventTime.HHMM))));
		}
		if ((!s.attending() || start.isBefore(s.windowStart()) || end.isAfter(s.windowEnd())) && !s.openToMeet(start, end)) {
			return Optional.of(new Problem("notAvailable", who));
		}
		for (Interval i : s.busy()) {
			if (i.overlaps(start, end)) {
				return Optional.of(new Problem(i.kind(), who));
			}
		}
		int limit = dailyLimit(s.participant());
		if (s.occupying().size() >= limit) {
			return Optional.of(new Problem("dailyLimit", Map.of("name", s.participant().getFullName(), "limit", limit)));
		}
		return Optional.empty();
	}

	/** Checks the slot for one participant; throws a 409 with alternatives if it is not free. */
	public static Optional<Problem> check(Participant p, Instant start, Instant end, Long excludeMeetingId) {
		LocalDate day = EventTime.localDate(p.getEvent(), start);
		if (!p.getEvent().isEventDay(day)) {
			return Optional.of(new Problem("notEventDay", Map.of()));
		}
		return check(snapshot(p, day, excludeMeetingId), start, end);
	}

	/**
	 * Every clash between [start, end) and this person's own schedule (not just the first one),
	 * with enough detail to show it: which meeting, block or rule is in the way.
	 * Open requests at the same time are listed as INFO when {@code includeRequests} is set.
	 */
	public static List<Conflict> conflicts(Participant p, Instant start, Instant end, Long excludeMeetingId, boolean includeRequests) {
		Event e = p.getEvent();
		List<Conflict> out = new ArrayList<>();
		LocalDate day = EventTime.localDate(e, start);
		if (!e.isEventDay(day)) {
			out.add(new Conflict("c.notEventDay", Map.of(), null, ConflictLevel.BLOCK));
			return out;
		}
		DaySnapshot s = snapshot(p, day, excludeMeetingId);
		if (start.isBefore(EventTime.dayStart(e, day)) || end.isAfter(EventTime.dayEnd(e, day))) {
			out.add(new Conflict("c.outsideEventHours",
					Map.of("start", e.getDayStart().format(EventTime.HHMM), "end", e.getDayEnd().format(EventTime.HHMM)), null, ConflictLevel.BLOCK));
		}
		if (s.occupying().size() >= dailyLimit(p)) {
			out.add(new Conflict("c.dailyLimit", Map.of("limit", dailyLimit(p)), null, ConflictLevel.BLOCK));
		}
		if (s.openToMeet(start, end)) {
			// inside one of my "open to meet" windows: my usual meeting hours don't apply
		} else if (!s.attending()) {
			out.add(new Conflict("c.dayOff", Map.of(), null, ConflictLevel.CONFIRM));
		} else if (start.isBefore(s.windowStart()) || end.isAfter(s.windowEnd())) {
			out.add(new Conflict("c.outsideMyHours", Map.of("start", EventTime.hhmm(e, s.windowStart()), "end", EventTime.hhmm(e, s.windowEnd())),
					null, ConflictLevel.CONFIRM));
		}
		long buffer = e.getBufferMinutes() * 60L;
		for (Meeting m : s.occupying()) {
			Map<String, Object> params = Map.of("name", m.otherSideName(p), "start", EventTime.hhmm(e, m.getStartAt()),
					"end", EventTime.hhmm(e, m.getEndAt()), "buffer", e.getBufferMinutes());
			if (m.overlaps(start, end)) {
				out.add(new Conflict("c.meeting", params, m.getId(), ConflictLevel.CONFIRM));
			} else if (m.overlaps(start.minusSeconds(buffer), end.plusSeconds(buffer))) {
				out.add(new Conflict("c.buffer", params, m.getId(), ConflictLevel.CONFIRM));
			}
		}
		for (Interval i : s.busy()) {
			if (!"busy".equals(i.kind()) && i.overlaps(start, end)) {
				out.add(new Conflict("c." + i.kind(), Map.of("start", EventTime.hhmm(e, i.start()), "end", EventTime.hhmm(e, i.end())), null,
						ConflictLevel.CONFIRM));
			}
		}
		if (includeRequests && !e.isPendingHoldsTime()) { // with holds on, open requests are already listed as "held"
			for (Meeting r : Daos.meetings.forParticipant(p.getId())) {
				if (r.getId().equals(excludeMeetingId) || !MeetingStatus.OPEN.contains(r.getStatus()) || !r.involves(p)) {
					continue;
				}
				Instant rs = r.getProposedStartAt() != null ? r.getProposedStartAt() : r.getStartAt();
				Instant re = r.getProposedEndAt() != null ? r.getProposedEndAt() : r.getEndAt();
				if (rs.isBefore(end) && re.isAfter(start)) {
					out.add(new Conflict("c.request", Map.of("name", r.counterpartOf(p).getFullName(), "start", EventTime.hhmm(e, rs),
							"end", EventTime.hhmm(e, re)), r.getId(), ConflictLevel.INFO));
				}
			}
		}
		return out;
	}

	/**
	 * Clashes to show on a meeting for one of its participants. For an open request this is
	 * checked at the time that would be confirmed (the proposed time for a reschedule), and also
	 * says whether the other person is still free. Finished or past meetings have none.
	 */
	public static List<Conflict> conflictsFor(Meeting m, Participant viewer) {
		boolean open = MeetingStatus.OPEN.contains(m.getStatus());
		if (!m.getEndAt().isAfter(App.now()) || !(open || m.occupiesSlot())) {
			return List.of();
		}
		if (!m.involves(viewer)) {
			// a guest: what clashes with their own schedule at the meeting's (current) time
			if (m.guest(viewer).isEmpty()) {
				return List.of();
			}
			List<Conflict> out = conflicts(viewer, m.getStartAt(), m.getEndAt(), m.getId(), false);
			out.sort(java.util.Comparator.comparing(Conflict::level));
			return out;
		}
		Instant start = open && m.getProposedStartAt() != null ? m.getProposedStartAt() : m.getStartAt();
		Instant end = open && m.getProposedEndAt() != null ? m.getProposedEndAt() : m.getEndAt();
		List<Conflict> out = conflicts(viewer, start, end, m.getId(), open);
		if (open) {
			Participant other = m.counterpartOf(viewer);
			if (check(other, start, end, m.getId()).isPresent()) {
				Participant awaiting = m.awaiting();
				boolean awaitingMe = awaiting != null && awaiting.getId().equals(viewer.getId());
				out.add(new Conflict("c.them", Map.of("name", other.getFullName()), null, awaitingMe ? ConflictLevel.BLOCK : ConflictLevel.INFO));
			}
		}
		out.sort(java.util.Comparator.comparing(Conflict::level));
		return out;
	}

	/** Slots of one day for two people, each marked free or with the first reason it is not. */
	public static List<Slot> sharedSlots(Participant a, Participant b, LocalDate day, int durationMinutes, Long excludeMeetingId) {
		Event e = a.getEvent();
		DaySnapshot sa = snapshot(a, day, excludeMeetingId);
		DaySnapshot sb = b == null ? null : snapshot(b, day, excludeMeetingId);
		Instant now = App.now();
		List<Slot> result = new ArrayList<>();
		int firstMinute = e.getDayStart().toSecondOfDay() / 60;
		int lastMinute = e.getDayEnd().toSecondOfDay() / 60;
		for (int minute = firstMinute; minute + durationMinutes <= lastMinute; minute += e.getSlotMinutes()) {
			LocalTime t = LocalTime.ofSecondOfDay(minute * 60L);
			Instant start = EventTime.toInstant(e, day, t);
			Instant end = start.plusSeconds(durationMinutes * 60L);
			String reason = null;
			if (start.isBefore(now)) {
				reason = "inPast";
			} else {
				Optional<Problem> pa = check(sa, start, end);
				Optional<Problem> pb = sb == null ? Optional.empty() : check(sb, start, end);
				if (pa.isPresent()) {
					reason = "me:" + pa.get().code();
				} else if (pb.isPresent()) {
					reason = "them:" + pb.get().code();
				}
			}
			boolean open = (sb != null ? sb : sa).openToMeet(start, end);
			result.add(new Slot(t.format(EventTime.HHMM), t.plusMinutes(durationMinutes).format(EventTime.HHMM), reason == null, reason, open));
		}
		return result;
	}

	/**
	 * "Meet the company": a slot is free when I am free and at least one of the company's people is.
	 * The reason of a taken slot is mine first, otherwise "them:companyBusy".
	 */
	public static List<Slot> companySlots(Participant me, List<Participant> members, LocalDate day, int durationMinutes) {
		List<Slot> mine = sharedSlots(me, null, day, durationMinutes, null);
		List<DaySnapshot> theirs = members.stream().map(p -> snapshot(p, day, null)).toList();
		Event e = me.getEvent();
		List<Slot> out = new ArrayList<>();
		for (Slot s : mine) {
			if (!s.free()) {
				out.add(s);
				continue;
			}
			Instant start = EventTime.toInstant(e, day, LocalTime.parse(s.time()));
			Instant end = start.plusSeconds(durationMinutes * 60L);
			boolean anyone = theirs.stream().anyMatch(snap -> check(snap, start, end).isEmpty());
			boolean open = theirs.stream().anyMatch(snap -> snap.openToMeet(start, end) && check(snap, start, end).isEmpty());
			out.add(anyone ? new Slot(s.time(), s.end(), true, null, open) : new Slot(s.time(), s.end(), false, "them:companyBusy", false));
		}
		return out;
	}

	/** Up to {@code limit} times when I and at least one of the company's people are free. */
	public static List<ConflictException.SlotSuggestion> companyAlternatives(Participant me, List<Participant> members, Instant around, int durationMinutes,
			int limit) {
		Event e = me.getEvent();
		LocalDate firstDay = EventTime.localDate(e, around);
		List<ConflictException.SlotSuggestion> out = new ArrayList<>();
		for (LocalDate day : e.days()) {
			if (day.isBefore(firstDay)) {
				continue;
			}
			for (Slot s : companySlots(me, members, day, durationMinutes)) {
				if (s.free()) {
					out.add(new ConflictException.SlotSuggestion(day.toString(), s.time(), s.end()));
					if (out.size() >= limit) {
						return out;
					}
				}
			}
		}
		return out;
	}

	/** Up to {@code limit} free slots for both, starting from the day of {@code around}. */
	public static List<ConflictException.SlotSuggestion> alternatives(Participant a, Participant b, Instant around, int durationMinutes,
			Long excludeMeetingId, int limit) {
		return alternatives(a, b, around, durationMinutes, excludeMeetingId, limit, null);
	}

	/** Same, keeping only the slots that also pass {@code also} (start, end), e.g. "a table is free then". */
	public static List<ConflictException.SlotSuggestion> alternatives(Participant a, Participant b, Instant around, int durationMinutes,
			Long excludeMeetingId, int limit, java.util.function.BiPredicate<Instant, Instant> also) {
		Event e = a.getEvent();
		LocalDate firstDay = EventTime.localDate(e, around);
		List<ConflictException.SlotSuggestion> out = new ArrayList<>();
		for (LocalDate day : e.days()) {
			if (day.isBefore(firstDay)) {
				continue;
			}
			for (Slot s : sharedSlots(a, b, day, durationMinutes, excludeMeetingId)) {
				Instant start = EventTime.toInstant(e, day, LocalTime.parse(s.time()));
				if (s.free() && (also == null || also.test(start, start.plusSeconds(durationMinutes * 60L)))) {
					out.add(new ConflictException.SlotSuggestion(day.toString(), s.time(), s.end()));
					if (out.size() >= limit) {
						return out;
					}
				}
			}
		}
		return out;
	}

	/** Share of the remaining event hours each person still has free; whenFree for people without meetings. */
	public record FreeTime(Map<Long, Double> ratios, double whenFree) {
	}

	/** Free time for everyone in one pass over the event's meetings (matching scores thousands of people at once). */
	public static FreeTime freeRatios(Event e, List<Meeting> eventMeetings) {
		Instant now = App.now();
		List<Instant[]> windows = new ArrayList<>();
		long total = 0;
		for (LocalDate day : e.days()) {
			Instant ds = max(now, EventTime.dayStart(e, day));
			Instant de = EventTime.dayEnd(e, day);
			if (ds.isBefore(de)) {
				windows.add(new Instant[] { ds, de });
				total += de.getEpochSecond() - ds.getEpochSecond();
			}
		}
		if (total == 0) {
			return new FreeTime(Map.of(), 0);
		}
		Map<Long, Long> busy = new java.util.HashMap<>();
		for (Meeting m : eventMeetings) {
			if (!m.occupiesSlot() || !m.getEndAt().isAfter(now)) {
				continue;
			}
			long secs = 0;
			for (Instant[] w : windows) {
				if (m.overlaps(w[0], w[1])) {
					secs += min(m.getEndAt(), w[1]).getEpochSecond() - max(m.getStartAt(), w[0]).getEpochSecond();
				}
			}
			if (secs <= 0) {
				continue;
			}
			busy.merge(m.getRequester().getId(), secs, Long::sum);
			busy.merge(m.getRecipient().getId(), secs, Long::sum);
			for (com.leadspotting.expoconnect.model.MeetingGuest g : m.getGuests()) {
				if (g.isAccepted()) {
					busy.merge(g.getParticipant().getId(), secs, Long::sum);
				}
			}
		}
		Map<Long, Double> out = new java.util.HashMap<>();
		long t = total;
		busy.forEach((id, s) -> out.put(id, Math.max(0, 1.0 - (double) s / t)));
		return new FreeTime(out, 1.0);
	}

	/** Busy minutes vs. free minutes in the remaining event hours; used by matching. */
	public static double freeRatio(Participant p, List<Meeting> occupyingOfEvent) {
		Event e = p.getEvent();
		Instant now = App.now();
		long total = 0;
		long busy = 0;
		for (LocalDate day : e.days()) {
			Instant ds = max(now, EventTime.dayStart(e, day));
			Instant de = EventTime.dayEnd(e, day);
			if (!ds.isBefore(de)) {
				continue;
			}
			total += de.getEpochSecond() - ds.getEpochSecond();
			for (Meeting m : occupyingOfEvent) {
				if (occupiesFor(m, p) && m.overlaps(ds, de)) {
					busy += min(m.getEndAt(), de).getEpochSecond() - max(m.getStartAt(), ds).getEpochSecond();
				}
			}
		}
		return total == 0 ? 0 : Math.max(0, 1.0 - (double) busy / total);
	}

	private static Instant max(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}
}
