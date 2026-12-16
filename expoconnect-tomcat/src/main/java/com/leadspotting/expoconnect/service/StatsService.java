package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;


import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ProfileView;

/**
 * Exhibitor statistics (spec 19.2) for one person or a whole company in an event: profile views, requests received
 * and sent, meetings held, who they met (by country and sector), leads by status and follow-ups due.
 */
public final class StatsService {

	private StatsService() {
	}


	private static final Set<MeetingStatus> AGREED = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED,
			MeetingStatus.NO_SHOW);
	private static final Set<MeetingStatus> HELD = EnumSet.of(MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED);


	public record NamedCount(String name, String color, long count) {
	}

	public record DayCount(String day, long count) {
	}

	public record Stats(long profileViews, long uniqueViewers, long viewsLast24h, List<DayCount> viewsByDay, long requestsReceived,
			long requestsSent, long accepted, int acceptanceRatePct, long held, long noShows, long upcoming, Map<String, Long> leadsByStatus,
			long leads, long followUpsDue, long pipelineValue, Double averageRating, List<NamedCount> byCountry, List<NamedCount> bySector,
			List<NamedCount> viewersByType) {
	}

	/** Stats over these people (one person, or every colleague of a company) in their event. */
	public static Stats stats(List<Participant> people, String lang) {
		if (people.isEmpty()) {
			throw ApiException.notFound("Participant");
		}
		Event event = people.get(0).getEvent();
		Instant now = App.now();
		LocalDate today = EventTime.localDate(event, now);
		Set<Long> ids = people.stream().map(Participant::getId).collect(Collectors.toSet());

		List<ProfileView> pv = Daos.profileViews.byViewedIn(ids);
		long views24 = pv.stream().filter(v -> v.getAt().isAfter(now.minus(Duration.ofHours(24)))).count();
		long unique = pv.stream().map(v -> v.getViewer().getId()).distinct().count();
		Map<String, Long> perDay = new LinkedHashMap<>();
		for (LocalDate d = event.getStartDate().minusDays(2); !d.isAfter(event.getEndDate()); d = d.plusDays(1)) {
			perDay.put(d.toString(), 0L);
		}
		pv.forEach(v -> perDay.computeIfPresent(EventTime.localDate(event, v.getAt()).toString(), (k, n) -> n + 1));
		Map<String, Long> viewerTypes = pv.stream().collect(Collectors.groupingBy(v -> v.getViewer().getType().name(), LinkedHashMap::new,
				Collectors.counting()));

		// meetings where one of these people is a side (not a guest), counted once
		Map<Long, Meeting> all = new LinkedHashMap<>();
		for (Participant p : people) {
			Daos.meetings.forParticipant(p.getId()).stream().filter(m -> m.involves(p)).forEach(m -> all.putIfAbsent(m.getId(), m));
		}
		long received = 0, sent = 0, accepted = 0, held = 0, noShows = 0, upcoming = 0, answered = 0;
		Map<String, Long> countries = new LinkedHashMap<>();
		Map<Long, NamedCount> sectors = new LinkedHashMap<>();
		for (Meeting m : all.values()) {
			boolean weAsked = ids.contains(m.getRequester().getId());
			if (weAsked) {
				sent++;
			} else {
				received++;
			}
			boolean agreed = AGREED.contains(m.getStatus()) || (m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed());
			if (!weAsked && (agreed || m.getStatus() == MeetingStatus.DECLINED || m.getStatus() == MeetingStatus.EXPIRED)) {
				answered++;
			}
			if (agreed) {
				accepted++;
				Participant other = weAsked ? m.getRecipient() : m.getRequester();
				if (other.getCountry() != null) {
					countries.merge(other.getCountry(), 1L, Long::sum);
				}
				Category c = other.getOrganization().getCategories().stream().filter(x -> x.getEvent().getId().equals(event.getId())).findFirst()
						.orElse(null);
				if (c != null) {
					NamedCount prev = sectors.get(c.getId());
					sectors.put(c.getId(), new NamedCount(c.name(lang), c.getColor(), prev == null ? 1 : prev.count() + 1));
				}
				if (m.getEndAt().isAfter(now) && m.getStatus() != MeetingStatus.NO_SHOW) {
					upcoming++;
				}
			}
			if (HELD.contains(m.getStatus())) {
				held++;
			}
			if (m.getStatus() == MeetingStatus.NO_SHOW) {
				noShows++;
			}
		}
		long acceptedReceived = all.values().stream().filter(m -> !ids.contains(m.getRequester().getId()))
				.filter(m -> AGREED.contains(m.getStatus()) || (m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed()))
				.count();
		int acceptance = answered == 0 ? 0 : (int) Math.round(100.0 * acceptedReceived / answered);

		// leads owned by these people
		Set<Long> seen = new HashSet<>();
		List<MeetingNote> leads = new ArrayList<>();
		for (Participant p : people) {
			for (MeetingNote n : Daos.notes.mine(p.getId())) {
				if (ids.contains(n.getOwner().getId()) && seen.add(n.getId())) {
					leads.add(n);
				}
			}
		}
		Map<String, Long> byStatus = new LinkedHashMap<>();
		for (LeadStatus s : LeadStatus.values()) {
			byStatus.put(s.name(), 0L);
		}
		leads.forEach(n -> byStatus.merge(n.getLeadStatus().name(), 1L, Long::sum));
		long due = leads.stream().filter(n -> LeadService.isDue(n, today)).count();
		long pipeline = leads.stream().filter(n -> n.getLeadStatus().isOpen() && n.getEstimatedValue() != null).mapToLong(MeetingNote::getEstimatedValue)
				.sum();
		Double avgRating = leads.stream().filter(n -> n.getRating() != null).mapToInt(MeetingNote::getRating).average().stream().boxed().findFirst()
				.map(d -> Math.round(d * 10) / 10.0).orElse(null);

		return new Stats(pv.size(), unique, views24, perDay.entrySet().stream().map(e -> new DayCount(e.getKey(), e.getValue())).toList(), received,
				sent, accepted, acceptance, held, noShows, upcoming, byStatus, leads.size(), due, pipeline, avgRating,
				top(countries.entrySet().stream().map(e -> new NamedCount(e.getKey(), null, e.getValue())).toList()),
				top(new ArrayList<>(sectors.values())),
				viewerTypes.entrySet().stream().map(e -> new NamedCount(e.getKey(), null, e.getValue())).toList());
	}

	private static List<NamedCount> top(List<NamedCount> list) {
		return list.stream().sorted((a, b) -> Long.compare(b.count(), a.count())).limit(8).toList();
	}
}
