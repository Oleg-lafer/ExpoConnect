package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.HttpStatus;

/**
 * Table meeting, with its guests (meeting_guest) read along. An update checks the version column: when two changes
 * to the same meeting happen at once, the second one fails with 409 "duplicateRequest" instead of overwriting.
 */
public class MeetingDao extends Dao<Meeting> {

	MeetingDao() {
		super(Meeting.class, "expo_MEETING");
	}

	/** Meetings someone takes part in: as requester, recipient or invited guest. Three ? for the participant id. */
	private static final String MINE = "(m.requester_id = ? or m.recipient_id = ?"
			+ " or exists (select 1 from expo_MEETING_guest g where g.meeting_id = m.id and g.participant_id = ?))";

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "requester_id", "recipient_id", "resource_id", "proposed_by_id", "booked_by_id", "status", "start_at",
				"end_at", "proposed_start_at", "proposed_end_at", "previously_confirmed", "subject", "message", "location_preference",
				"location_label", "table_waitlisted", "waitlisted_at", "via_company", "cancel_reason", "idempotency_key", "expires_at",
				"requester_checked_in_at", "recipient_checked_in_at", "reminded24h", "reminded30m", "expiry_warned", "feedback_asked", "created_at",
				"updated_at" };
	}

	@Override
	protected Object[] values(Meeting m) {
		return new Object[] { id(m.getEvent()), id(m.getRequester()), id(m.getRecipient()), id(m.getResource()), id(m.getProposedBy()),
				id(m.getBookedBy()), m.getStatus(), m.getStartAt(), m.getEndAt(), m.getProposedStartAt(), m.getProposedEndAt(), m.isPreviouslyConfirmed(),
				m.getSubject(), m.getMessage(), m.getLocationPreference(), m.getLocationLabel(), m.isTableWaitlisted(), m.getWaitlistedAt(),
				m.isViaCompany(), m.getCancelReason(), m.getIdempotencyKey(), m.getExpiresAt(), m.getRequesterCheckedInAt(), m.getRecipientCheckedInAt(),
				m.isReminded24h(), m.isReminded30m(), m.isExpiryWarned(), m.isFeedbackAsked(), m.getCreatedAt(), m.getUpdatedAt() };
	}

	@Override
	protected Meeting read(Rows r, Map<String, Long> refs) throws SQLException {
		Meeting m = new Meeting();
		for (String c : new String[] { "event_id", "requester_id", "recipient_id", "resource_id", "proposed_by_id", "booked_by_id" }) {
			refs.put(c, r.lng(c));
		}
		m.setStatus(r.enumOf(MeetingStatus.class, "status"));
		m.setStartAt(r.instant("start_at"));
		m.setEndAt(r.instant("end_at"));
		m.setProposedStartAt(r.instant("proposed_start_at"));
		m.setProposedEndAt(r.instant("proposed_end_at"));
		m.setPreviouslyConfirmed(r.flag("previously_confirmed"));
		m.setSubject(r.str("subject"));
		m.setMessage(r.str("message"));
		m.setLocationPreference(r.enumOf(LocationPreference.class, "location_preference"));
		m.setLocationLabel(r.str("location_label"));
		m.setTableWaitlisted(r.flag("table_waitlisted"));
		m.setWaitlistedAt(r.instant("waitlisted_at"));
		m.setViaCompany(r.flag("via_company"));
		m.setCancelReason(r.str("cancel_reason"));
		m.setIdempotencyKey(r.str("idempotency_key"));
		m.setExpiresAt(r.instant("expires_at"));
		m.setRequesterCheckedInAt(r.instant("requester_checked_in_at"));
		m.setRecipientCheckedInAt(r.instant("recipient_checked_in_at"));
		m.setReminded24h(r.flag("reminded24h"));
		m.setReminded30m(r.flag("reminded30m"));
		m.setExpiryWarned(r.flag("expiry_warned"));
		m.setFeedbackAsked(r.flag("feedback_asked"));
		m.setCreatedAt(r.instant("created_at"));
		m.setUpdatedAt(r.instant("updated_at"));
		m.setVersion(r.lng("version"));
		return m;
	}

	/** Events, people, tables and guests of all these meetings, one query each. */
	@Override
	protected void link(List<Fresh<Meeting>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		Set<Long> people = new HashSet<>();
		for (String c : new String[] { "requester_id", "recipient_id", "proposed_by_id", "booked_by_id" }) {
			people.addAll(refIds(fresh, c));
		}
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		Map<Long, MeetingResource> tables = Daos.resources.byIds(refIds(fresh, "resource_id"));
		for (Fresh<Meeting> f : fresh) {
			Meeting m = f.object();
			m.setEvent(events.get(f.ref("event_id")));
			m.setRequester(ps.get(f.ref("requester_id")));
			m.setRecipient(ps.get(f.ref("recipient_id")));
			m.setProposedBy(ps.get(f.ref("proposed_by_id")));
			m.setBookedBy(ps.get(f.ref("booked_by_id")));
			m.setResource(tables.get(f.ref("resource_id")));
		}
		// guests by their meeting_id column, not by g.getMeeting(): when the guests are what is being loaded (guest →
		// meeting → its guests), those guest objects aren't linked to their meeting yet
		Map<Long, Meeting> byId = new HashMap<>();
		for (Fresh<Meeting> f : fresh) {
			byId.put(f.object().getId(), f.object());
		}
		List<long[]> pairs = Db.list("select id, meeting_id from expo_MEETING_guest where meeting_id in (?) order by id",
				r -> new long[] { r.lng(1), r.lng(2) }, ids(fresh));
		if (!pairs.isEmpty()) {
			Map<Long, MeetingGuest> guests = Daos.guests.byIds(pairs.stream().map(p -> p[0]).toList());
			for (long[] p : pairs) {
				MeetingGuest g = guests.get(p[0]);
				Meeting m = byId.get(p[1]);
				if (g != null && m != null) {
					m.getGuests().add(g);
				}
			}
		}
	}

	/** Adds the version check: 0 rows changed = someone else changed the meeting in the meantime. */
	@Override
	protected void writeUpdate(Meeting m, List<String> sets, List<Object> params) {
		sets.add("version = version + 1");
		params.add(m.getId());
		params.add(m.getVersion());
		int n = Db.update("update expo_MEETING set " + String.join(", ", sets) + " where id = ? and version = ?", params.toArray());
		if (n == 0) {
			throw new ApiException(HttpStatus.CONFLICT, "duplicateRequest");
		}
		m.setVersion(m.getVersion() + 1);
	}

	/** Deletes the meeting with its guests, history, notes and notifications. */
	@Override
	public void delete(Meeting m) {
		for (String t : new String[] { "expo_MEETING_guest", "expo_MEETING_history", "expo_MEETING_note", "expo_COMMUNICATION_notification" }) {
			Db.update("delete from " + t + " where meeting_id = ?", m.getId());
		}
		super.delete(m);
	}

	// ------------------------------------------------------------------ queries

	private static Object[] mine(Long pid, Object... more) {
		List<Object> p = new ArrayList<>(List.of(pid, pid, pid));
		p.addAll(List.of(more));
		return p.toArray();
	}

	public List<Meeting> forParticipantBetween(Long participantId, Instant from, Instant to) {
		return query("select * from expo_MEETING m where " + MINE + " and m.start_at < ? and m.end_at > ? order by m.start_at, m.id",
				mine(participantId, to, from));
	}

	public List<Meeting> forParticipant(Long participantId) {
		return query("select * from expo_MEETING m where " + MINE + " order by m.start_at, m.id", mine(participantId));
	}

	public List<Meeting> forParticipantWithStatus(Long participantId, Collection<MeetingStatus> statuses, Instant from, Instant to) {
		return query("select * from expo_MEETING m where " + MINE + " and m.status in (?) and m.start_at < ? and m.end_at > ? order by m.start_at, m.id",
				mine(participantId, statuses, to, from));
	}

	public long countForParticipant(Long participantId) {
		return Db.number("select count(*) from expo_MEETING m where " + MINE, mine(participantId));
	}

	public List<Meeting> forResource(Long resourceId, Collection<MeetingStatus> statuses, Instant from, Instant to) {
		return select("where resource_id = ? and status in (?) and start_at < ? and end_at > ? order by start_at, id", resourceId, statuses, to, from);
	}

	public List<Meeting> forEventBetween(Long eventId, Instant from, Instant to) {
		return select("where event_id = ? and start_at < ? and end_at > ? order by start_at, id", eventId, to, from);
	}

	public List<Meeting> byEvent(Long eventId) {
		return select("where event_id = ? order by start_at, id", eventId);
	}

	public long countByEvent(Long eventId) {
		return Db.number("select count(*) from expo_MEETING where event_id = ?", eventId);
	}

	public Optional<Meeting> byIdempotencyKey(String key) {
		return selectFirst("where idempotency_key = ?", key);
	}

	/** Open requests whose answer time ran out (or whose start time passed). */
	public List<Meeting> expired(Collection<MeetingStatus> statuses, Instant now) {
		return select("where status in (?) and (expires_at < ? or start_at < ?) order by id", statuses, now, now);
	}

	public List<Meeting> byStatusEndingBefore(MeetingStatus status, Instant now) {
		return select("where status = ? and end_at < ? order by id", status, now);
	}

	/** Meetings in these statuses that start in [from, to). */
	public List<Meeting> startingBetween(Collection<MeetingStatus> statuses, Instant from, Instant to) {
		return select("where status in (?) and start_at >= ? and start_at < ? order by start_at, id", statuses, from, to);
	}

	/** Meetings in these statuses that end in [from, to). */
	public List<Meeting> endingBetween(Collection<MeetingStatus> statuses, Instant from, Instant to) {
		return select("where status in (?) and end_at >= ? and end_at < ? order by end_at, id", statuses, from, to);
	}

	/** Requests in these statuses whose answer time runs out in [from, to). */
	public List<Meeting> expiringBetween(Collection<MeetingStatus> statuses, Instant from, Instant to) {
		return select("where status in (?) and expires_at >= ? and expires_at < ? order by expires_at, id", statuses, from, to);
	}

	/** Confirmed meetings still waiting for a free table, first come first served. */
	public List<Meeting> waitlisted(Instant now) {
		return select("where table_waitlisted = true and end_at > ? order by waitlisted_at, id", now);
	}
}
