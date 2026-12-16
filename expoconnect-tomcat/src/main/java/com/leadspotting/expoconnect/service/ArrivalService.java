package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;


import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;

/**
 * Arrivals: the event team marks who physically arrived (at the entrance or registration desk). Only approved
 * attendees are expected; event staff aren't counted. Marking twice keeps the first time, so two desks can't
 * overwrite each other.
 */
public final class ArrivalService {

	private ArrivalService() {
	}


	public record TypeCount(ParticipantType type, long expected, long arrived) {
	}

	/** Expected = approved attendees; pending = waiting for approval (not on the list until approved). */
	public record Stats(long expected, long arrived, long arrivedToday, long pending, List<TypeCount> byType) {
	}
	public static Participant markArrived(Participant me, Long id) {
		Participant p = locked(me, id);
		if (!p.isApproved() || p.getType().isStaff()) {
			throw new ApiException(HttpStatus.CONFLICT, "arrivalNotApproved");
		}
		if (p.getArrivedAt() == null) {
			p.setArrivedAt(App.now());
			p.setArrivalMarkedBy(me.getFullName());
			Daos.participants.update(p);
			AuditService.log(me, "person.arrived", "participant", p.getId(), p.getFullName(), null);
		}
		return p;
	}
	public static Participant undo(Participant me, Long id) {
		Participant p = locked(me, id);
		if (p.getArrivedAt() != null) {
			AuditService.log(me, "person.arrivalUndone", "participant", p.getId(), p.getFullName(),
					"was marked " + EventTime.localDate(p.getEvent(), p.getArrivedAt()) + " " + EventTime.hhmm(p.getEvent(), p.getArrivedAt())
							+ " by " + p.getArrivalMarkedBy());
			p.setArrivedAt(null);
			p.setArrivalMarkedBy(null);
			Daos.participants.update(p);
		}
		return p;
	}

	private static Participant locked(Participant me, Long id) {
		Participant p = id == null ? null : Daos.participants.lock(id);
		if (p == null || !p.getEvent().getId().equals(me.getEvent().getId())) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}
	public static Stats stats(Event e) {
		LocalDate today = LocalDate.now(App.clock().withZone(ZoneId.of(e.getTimezone())));
		Instant since = EventTime.midnight(e, today);
		long expected = 0;
		long arrived = 0;
		long arrivedToday = 0;
		List<TypeCount> byType = new ArrayList<>();
		for (Object[] row : Daos.participants.arrivalCounts(e.getId(), since)) {
			long n = ((Number) row[1]).longValue();
			long a = ((Number) row[2]).longValue();
			expected += n;
			arrived += a;
			arrivedToday += row[3] == null ? 0 : ((Number) row[3]).longValue();
			byType.add(new TypeCount((ParticipantType) row[0], n, a));
		}
		byType.sort(java.util.Comparator.comparing(TypeCount::type));
		return new Stats(expected, arrived, arrivedToday, Daos.participants.countByEventAndApproval(e.getId(), ApprovalStatus.PENDING), byType);
	}
}
