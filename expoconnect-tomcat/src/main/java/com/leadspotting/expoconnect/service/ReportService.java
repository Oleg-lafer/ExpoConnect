package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;


import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ResourceType;

/** Organizer dashboard numbers (spec 11.3 and 19.1). */
public final class ReportService {

	private ReportService() {
	}


	/** Meetings both sides agreed to, whatever happened afterwards. */
	private static final Set<MeetingStatus> AGREED = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN,
			MeetingStatus.COMPLETED, MeetingStatus.NO_SHOW);
	private static final Set<MeetingStatus> HELD = EnumSet.of(MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED);


	public record Kpis(int planned, int activeNow, int tableOccupancyPct, int pendingRequests, int acceptanceRatePct, int completed,
			int noShows, int cancelled, int needsReview, int participants, int companies, int waitlisted) {
	}

	public record HourBucket(String hour, int planned, int held) {
	}

	public record TableCell(Long meetingId, String label, String status) {
	}

	public record TableRow(Long id, String code, String zone, List<TableCell> cells) {
	}

	public record NamedCount(String name, String color, int count) {
	}

	public record Report(String day, List<String> days, Kpis kpis, List<HourBucket> perHour, List<String> slotTimes, List<TableRow> tables,
			List<NamedCount> byCategory, Map<String, Integer> byStatus) {
	}

	public static Report report(Event event, LocalDate day, String lang) {
		Instant now = App.now();
		List<Meeting> all = Daos.meetings.byEvent(event.getId());

		int planned = 0, active = 0, pending = 0, completed = 0, noShows = 0, cancelled = 0, declinedOrExpired = 0, review = 0;
		Map<String, Integer> byStatus = new LinkedHashMap<>();
		for (MeetingStatus s : MeetingStatus.values()) {
			byStatus.put(s.name(), 0);
		}
		Map<Long, NamedCount> byCategory = new LinkedHashMap<>();
		for (Meeting m : all) {
			MeetingStatus s = m.getStatus();
			byStatus.merge(s.name(), 1, Integer::sum);
			boolean agreed = AGREED.contains(s) || (s == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed());
			if (agreed) {
				planned++;
				Category c = sectorOf(m);
				if (c != null) {
					NamedCount prev = byCategory.get(c.getId());
					byCategory.put(c.getId(), new NamedCount(c.name(lang), c.getColor(), prev == null ? 1 : prev.count() + 1));
				}
			}
			if (s == MeetingStatus.CHECKED_IN || (m.occupiesSlot() && s != MeetingStatus.COMPLETED && m.overlaps(now, now.plusSeconds(1)))) {
				active++;
			}
			if (MeetingStatus.OPEN.contains(s)) {
				pending++; // requests and reschedule proposals waiting for an answer
			}
			if (s == MeetingStatus.COMPLETED) {
				completed++;
			}
			if (s == MeetingStatus.NO_SHOW) {
				noShows++;
			}
			if (s == MeetingStatus.CANCELLED) {
				cancelled++;
			}
			if (s == MeetingStatus.DECLINED || s == MeetingStatus.EXPIRED) {
				declinedOrExpired++;
			}
			if (s == MeetingStatus.CONFIRMED && m.getEndAt().isBefore(now)) {
				review++;
			}
		}
		int acceptance = planned + declinedOrExpired == 0 ? 0 : Math.round(100f * planned / (planned + declinedOrExpired));

		// Per-hour chart and table grid for the selected day
		LocalTime dayStart = event.getDayStart();
		LocalTime dayEnd = event.getDayEnd();
		List<HourBucket> perHour = new ArrayList<>();
		for (LocalTime h = dayStart; h.isBefore(dayEnd); h = h.plusHours(1)) {
			Instant hs = EventTime.toInstant(event, day, h);
			Instant he = hs.plusSeconds(3600);
			int p = 0, held = 0;
			for (Meeting m : all) {
				if (!m.getStartAt().isBefore(hs) && m.getStartAt().isBefore(he)) {
					if (AGREED.contains(m.getStatus()) || m.occupiesSlot()) {
						p++;
					}
					if (HELD.contains(m.getStatus())) {
						held++;
					}
				}
			}
			perHour.add(new HourBucket(h.format(EventTime.HHMM), p, held));
			if (h.plusHours(1).isBefore(h)) {
				break;
			}
		}

		List<String> slotTimes = new ArrayList<>();
		List<Instant> slotStarts = new ArrayList<>();
		for (LocalTime t = dayStart; t.isBefore(dayEnd); t = t.plusMinutes(30)) {
			slotTimes.add(t.format(EventTime.HHMM));
			slotStarts.add(EventTime.toInstant(event, day, t));
		}
		List<MeetingResource> tables = Daos.resources.byEventAndType(event.getId(), ResourceType.TABLE);
		Instant dayFrom = EventTime.dayStart(event, day);
		Instant dayTo = EventTime.dayEnd(event, day);
		List<Meeting> dayMeetings = all.stream().filter(m -> m.getResource() != null && m.occupiesSlot() && m.overlaps(dayFrom, dayTo)).toList();
		List<TableRow> rows = new ArrayList<>();
		long usedSeconds = 0;
		for (MeetingResource r : tables) {
			List<TableCell> cells = new ArrayList<>();
			for (Instant s : slotStarts) {
				Instant e = s.plusSeconds(1800);
				Meeting hit = dayMeetings.stream().filter(m -> m.getResource().getId().equals(r.getId()) && m.overlaps(s, e)).findFirst().orElse(null);
				cells.add(hit == null ? new TableCell(null, null, null)
						: new TableCell(hit.getId(), hit.getRequester().getOrganization().getName() + " × " + hit.getRecipient().getOrganization().getName(),
								hit.getStatus().name()));
			}
			for (Meeting m : dayMeetings) {
				if (m.getResource().getId().equals(r.getId())) {
					Instant s = m.getStartAt().isBefore(dayFrom) ? dayFrom : m.getStartAt();
					Instant e = m.getEndAt().isAfter(dayTo) ? dayTo : m.getEndAt();
					usedSeconds += Math.max(0, e.getEpochSecond() - s.getEpochSecond());
				}
			}
			rows.add(new TableRow(r.getId(), r.getCode(), r.getZone(), cells));
		}
		long capacitySeconds = (long) tables.size() * (dayTo.getEpochSecond() - dayFrom.getEpochSecond());
		int occupancy = capacitySeconds == 0 ? 0 : (int) Math.round(100.0 * usedSeconds / capacitySeconds);

		// counted by the database: loading every person would take seconds with 20,000 people
		long companies = Daos.participants.countAttendeeCompanies(event.getId());
		int attendees = (int) Daos.participants.countAttendees(event.getId());

		int waiting = (int) all.stream().filter(m -> m.isTableWaitlisted() && m.occupiesSlot() && m.getEndAt().isAfter(now)).count();
		Kpis kpis = new Kpis(planned, active, occupancy, pending, acceptance, completed, noShows, cancelled, review, attendees, (int) companies, waiting);
		List<NamedCount> categories = byCategory.values().stream().sorted((a, b) -> b.count() - a.count()).toList();
		return new Report(day.toString(), event.days().stream().map(LocalDate::toString).toList(), kpis, perHour, slotTimes, rows, categories, byStatus);
	}

	// ---------------------------------------------------------------- event insights (spec 19.1), all days together

	public record Count(String name, String color, int count) {
	}

	public record DayLine(String day, int planned, int held, int requests) {
	}

	/**
	 * Organizer report across the whole event. Ratings and leads are totals only — the organizer never sees anyone's
	 * notes or deal values (spec 12.2).
	 */
	public record Insights(int registered, int approved, int pendingApproval, int active, int activePct, int companies, int profileCompletePct,
			int requests, int agreed, int declined, int expired, int cancelled, int acceptancePct, int declinePct, int held, int noShows,
			int noShowPct, Double averageRating, int ratings, List<Integer> ratingCounts, int leads, int opportunities, int waitlisted,
			Integer matchScoreAgreed, Integer matchScoreDeclined, List<Count> byCountry, List<Count> byType, List<Count> byZone,
			List<Count> bySector, List<DayLine> perDay) {
	}

	public static Insights insights(Event event, String lang) {
		Instant now = App.now();
		List<Meeting> all = Daos.meetings.byEvent(event.getId());
		List<Participant> people = Daos.participants.byEvent(event.getId()).stream().filter(p -> !p.getType().isStaff()).toList();
		List<Participant> approvedPeople = people.stream().filter(Participant::isApproved).toList();
		java.util.Set<Long> activeIds = new java.util.HashSet<>();
		int agreed = 0, declined = 0, expired = 0, cancelled = 0, held = 0, noShows = 0, waitlisted = 0;
		Map<String, Integer> byCountry = new LinkedHashMap<>();
		Map<String, Integer> byType = new LinkedHashMap<>();
		Map<String, Integer> byZone = new LinkedHashMap<>();
		Map<Long, Count> bySector = new LinkedHashMap<>();
		Map<String, int[]> perDay = new LinkedHashMap<>();
		event.days().forEach(d -> perDay.put(d.toString(), new int[3]));
		MatchingService.Context ctx = MatchingService.context(event);
		long agreedScore = 0, declinedScore = 0;
		int agreedScored = 0, declinedScored = 0;
		for (Meeting m : all) {
			activeIds.add(m.getRequester().getId());
			activeIds.add(m.getRecipient().getId());
			MeetingStatus s = m.getStatus();
			int[] day = perDay.get(EventTime.localDate(event, m.getStartAt()).toString());
			if (day != null) {
				day[2]++;
			}
			boolean ok = AGREED.contains(s) || (s == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed());
			if (ok) {
				agreed++;
				if (day != null) {
					day[0]++;
				}
				for (Participant p : List.of(m.getRequester(), m.getRecipient())) {
					if (p.getCountry() != null) {
						byCountry.merge(p.getCountry(), 1, Integer::sum);
					}
				}
				String a = m.getRequester().getType().name();
				String b = m.getRecipient().getType().name();
				byType.merge(a.compareTo(b) <= 0 ? a + "×" + b : b + "×" + a, 1, Integer::sum);
				String zone = m.getResource() != null ? m.getResource().getZone() : m.getLocationLabel() != null ? "BOOTH"
						: m.isTableWaitlisted() ? "WAITLIST" : "ONLINE";
				byZone.merge(zone, 1, Integer::sum);
				Category c = sectorOf(m);
				if (c != null) {
					Count prev = bySector.get(c.getId());
					bySector.put(c.getId(), new Count(c.name(lang), c.getColor(), prev == null ? 1 : prev.count() + 1));
				}
				if (m.isTableWaitlisted() && m.getEndAt().isAfter(now)) {
					waitlisted++;
				}
			}
			if (HELD.contains(s)) {
				held++;
				if (day != null) {
					day[1]++;
				}
			}
			if (s == MeetingStatus.NO_SHOW) {
				noShows++;
			}
			if (s == MeetingStatus.DECLINED) {
				declined++;
			}
			if (s == MeetingStatus.EXPIRED) {
				expired++;
			}
			if (s == MeetingStatus.CANCELLED) {
				cancelled++;
			}
			// match quality: did the engine's score predict which requests were accepted?
			if (ok || s == MeetingStatus.DECLINED) {
				int score = MatchingService.score(m.getRequester(), m.getRecipient(), ctx, lang).score();
				if (ok) {
					agreedScore += score;
					agreedScored++;
				} else {
					declinedScore += score;
					declinedScored++;
				}
			}
		}
		int answered = agreed + declined + expired;
		int registered = people.size();
		int approved = approvedPeople.size();
		int pending = (int) people.stream().filter(p -> p.getApproval() == com.leadspotting.expoconnect.model.ApprovalStatus.PENDING).count();
		int active = (int) approvedPeople.stream().filter(p -> activeIds.contains(p.getId())).count();
		int complete = (int) approvedPeople.stream().filter(p -> p.hasInterests() && p.getBusinessNeed() != null && !p.getBusinessNeed().isBlank()).count();
		int companies = (int) approvedPeople.stream().map(p -> p.getOrganization().getId()).distinct().count();

		List<com.leadspotting.expoconnect.model.MeetingNote> eventNotes = Daos.notes.forEvent(event.getId());
		List<Integer> ratingCounts = new ArrayList<>(List.of(0, 0, 0, 0, 0));
		int ratings = 0;
		long ratingSum = 0;
		for (var n : eventNotes) {
			if (n.getRating() != null) {
				ratingCounts.set(n.getRating() - 1, ratingCounts.get(n.getRating() - 1) + 1);
				ratings++;
				ratingSum += n.getRating();
			}
		}
		int opportunities = (int) eventNotes.stream().filter(n -> n.getLeadStatus() == com.leadspotting.expoconnect.model.LeadStatus.OPPORTUNITY
				|| n.getLeadStatus() == com.leadspotting.expoconnect.model.LeadStatus.CLOSED).count();

		return new Insights(registered, approved, pending, active, pct(active, approved), companies, pct(complete, approved), all.size(), agreed,
				declined, expired, cancelled, pct(agreed, answered), pct(declined, answered), held, noShows, pct(noShows, held + noShows),
				ratings == 0 ? null : Math.round(10.0 * ratingSum / ratings) / 10.0, ratings, ratingCounts, eventNotes.size(), opportunities, waitlisted,
				agreedScored == 0 ? null : (int) Math.round((double) agreedScore / agreedScored),
				declinedScored == 0 ? null : (int) Math.round((double) declinedScore / declinedScored),
				counts(byCountry, 10), counts(byType, 10), counts(byZone, 10),
				bySector.values().stream().sorted((x, y) -> y.count() - x.count()).toList(),
				perDay.entrySet().stream().map(e -> new DayLine(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2])).toList());
	}

	private static int pct(int part, int whole) {
		return whole == 0 ? 0 : Math.round(100f * part / whole);
	}

	private static List<Count> counts(Map<String, Integer> map, int limit) {
		return map.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(limit).map(e -> new Count(e.getKey(), null, e.getValue()))
				.toList();
	}

	/** The sector of a meeting = first category of the exhibitor side (or the recipient's company). */
	private static Category sectorOf(Meeting m) {
		Participant side = m.getRecipient().getType() == ParticipantType.EXHIBITOR ? m.getRecipient()
				: m.getRequester().getType() == ParticipantType.EXHIBITOR ? m.getRequester() : m.getRecipient();
		return side.getOrganization().getCategories().stream().findFirst().orElse(null);
	}
}
