package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;


import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.integration.GoogleCalendarService;

/**
 * Meeting engine (spec 7). Every write locks the event row first, then re-checks availability
 * of everyone involved and the table inside the same transaction, so two parallel accepts can never
 * double-book anyone (spec 7.4 "critical requirement").
 */
public final class SchedulingService {

	private SchedulingService() {
	}


	private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(SchedulingService.class.getName());
	public static final Set<Integer> DURATIONS = Set.of(15, 20, 30, 45, 60);
	private static final Duration CHECK_IN_OPENS = Duration.ofMinutes(30);
	/** Two sides plus at most this many guests. */
	public static final int MAX_GUESTS = 4;


	/**
	 * A meeting request to one person ({@code recipientId}) or to a company as a whole ({@code organizationId}): then
	 * the system picks a colleague who is free at that time and fits best (spec 5.4).
	 */
	public record RequestCommand(Long recipientId, String date, String time, Integer durationMinutes, String subject, String message,
			LocationPreference locationPreference, Long organizationId) {

		public RequestCommand(Long recipientId, String date, String time, Integer durationMinutes, String subject, String message,
				LocationPreference locationPreference) {
			this(recipientId, date, time, durationMinutes, subject, message, locationPreference, null);
		}
	}

	/** Staff books for two participants: confirmed right away, or sent as a request from the first one. */
	public record BookCommand(Long requesterId, Long recipientId, String date, String time, Integer durationMinutes, String subject,
			LocationPreference locationPreference, Boolean confirm, Boolean allowWaitlist) {

		public BookCommand(Long requesterId, Long recipientId, String date, String time, Integer durationMinutes, String subject,
				LocationPreference locationPreference, Boolean confirm) {
			this(requesterId, recipientId, date, time, durationMinutes, subject, locationPreference, confirm, null);
		}
	}

	public record RescheduleCommand(String date, String time, Integer durationMinutes) {
	}

	/** What happened when someone scanned a table's QR code. */
	public record TableCheckIn(MeetingResource table, Meeting meeting, String result, Meeting next) {
	}

	// ---------------------------------------------------------------- participant actions
	public static Meeting request(Participant me, RequestCommand cmd, String idempotencyKey) {
		if (idempotencyKey != null && !idempotencyKey.isBlank()) {
			Optional<Meeting> existing = Daos.meetings.byIdempotencyKey(idempotencyKey);
			if (existing.isPresent() && existing.get().getRequester().getId().equals(me.getId())) {
				return existing.get();
			}
		}
		requireApproved(me);
		Event event = lockEvent(me);
		if (!me.getType().canMeet()) {
			throw ApiException.badRequest("cannotMeet");
		}
		var pkg = me.getParticipationPackage();
		if (pkg != null && pkg.getMaxRequests() != null && Daos.packages.requestsSent(me.getId()) >= pkg.getMaxRequests()) {
			throw new ApiException(HttpStatus.CONFLICT, "requestQuota", Map.of("max", pkg.getMaxRequests(), "package", pkg.getName()));
		}
		int duration = duration(cmd.durationMinutes(), event.getDefaultDurationMinutes());
		Instant start = EventTime.toInstant(event, cmd.date(), cmd.time());
		Instant end = start.plus(Duration.ofMinutes(duration));
		Instant now = App.now();
		if (start.isBefore(now)) {
			throw new ApiException(HttpStatus.CONFLICT, "inPast");
		}
		boolean viaCompany = cmd.recipientId() == null && cmd.organizationId() != null;
		Participant other;
		if (viaCompany) {
			other = pickColleague(me, event, cmd.organizationId(), start, end, duration);
		} else {
			if (cmd.recipientId() == null) {
				throw ApiException.badRequest("validation");
			}
			other = Daos.participants.get(cmd.recipientId()).orElseThrow(() -> ApiException.notFound("Participant"));
			if (!other.getEvent().getId().equals(event.getId()) || !other.isApproved()) {
				throw ApiException.notFound("Participant");
			}
		}
		if (other.getId().equals(me.getId())) {
			throw ApiException.badRequest("selfMeeting");
		}
		if (other.getOrganization().getId().equals(me.getOrganization().getId())) {
			throw ApiException.badRequest("sameCompany");
		}
		if (!other.getType().canMeet()) {
			throw ApiException.badRequest("cannotMeet");
		}
		ensureFree(me, other, start, end, null, needsTable(cmd.locationPreference(), me, other), 2);
		boolean duplicate = Daos.meetings.forParticipantWithStatus(me.getId(), MeetingStatus.OPEN, start, end).stream()
				.anyMatch(m -> m.involves(me) && m.involves(other));
		if (duplicate) {
			throw new ApiException(HttpStatus.CONFLICT, "duplicateRequest");
		}

		Meeting m = new Meeting();
		m.setEvent(event);
		m.setRequester(me);
		m.setRecipient(other);
		m.setStartAt(start);
		m.setEndAt(end);
		m.setStatus(MeetingStatus.PENDING);
		m.setSubject(blankToNull(cmd.subject()));
		m.setMessage(blankToNull(cmd.message()));
		m.setLocationPreference(cmd.locationPreference() == null ? LocationPreference.TABLE : cmd.locationPreference());
		m.setCreatedAt(now);
		m.setUpdatedAt(now);
		m.setExpiresAt(expiry(event, now, start));
		m.setIdempotencyKey(blankToNull(idempotencyKey));
		m.setViaCompany(viaCompany);
		Daos.meetings.save(m);
		record(m, me, "REQUESTED", null, MeetingStatus.PENDING, null, start, viaCompany ? other.getOrganization().getName() : null);
		NotificationService.requestReceived(m);
		WebhookService.meeting("meeting.requested", m);
		return m;
	}

	/**
	 * "Meet the company": the colleague who is free at that time and fits best — most shared sectors with the
	 * requester, then the fewest meetings that day (spreads the load).
	 */
	private static Participant pickColleague(Participant me, Event event, Long organizationId, Instant start, Instant end, int duration) {
		List<Participant> members = companyMembers(event, organizationId);
		if (members.isEmpty()) {
			throw ApiException.notFound("Company");
		}
		if (members.get(0).getOrganization().getId().equals(me.getOrganization().getId())) {
			throw ApiException.badRequest("sameCompany");
		}
		LocalDate day = EventTime.localDate(event, start);
		Participant best = null;
		int bestFit = -1;
		long bestLoad = Long.MAX_VALUE;
		for (Participant p : members) {
			if (AvailabilityService.check(p, start, end, null).isPresent()) {
				continue;
			}
			int fit = overlap(me, p);
			long load = Daos.meetings.forParticipantWithStatus(p.getId(), MeetingStatus.OCCUPYING, EventTime.midnight(event, day),
					EventTime.midnight(event, day.plusDays(1))).stream().filter(x -> AvailabilityService.occupiesFor(x, p)).count();
			if (fit > bestFit || (fit == bestFit && load < bestLoad)) {
				best = p;
				bestFit = fit;
				bestLoad = load;
			}
		}
		if (best == null) {
			throw new ConflictException("companyBusy", Map.of("company", members.get(0).getOrganization().getName()),
					AvailabilityService.companyAlternatives(me, members, start, duration, 4));
		}
		return best;
	}

	/** People of a company in this event who take meetings. */
	public static List<Participant> companyMembers(Event event, Long organizationId) {
		return Daos.participants.byEventAndOrganization(event.getId(), organizationId).stream()
				.filter(Participant::isApproved).filter(p -> p.getType().canMeet()).toList();
	}

	private static int overlap(Participant me, Participant p) {
		int n = 0;
		for (Category c : me.getInterests()) {
			if (p.getInterests().contains(c) || p.getOrganization().getCategories().contains(c)) {
				n++;
			}
		}
		for (Category c : me.getOrganization().getCategories()) {
			if (p.getInterests().contains(c)) {
				n++;
			}
		}
		return n;
	}

	/**
	 * Staff (organizer or coordinator) books a meeting for two participants (spec 13.2). Both people must be
	 * free — staff can't double-book anyone. With {@code confirm} the meeting is confirmed and a table assigned;
	 * otherwise it is sent as a request from the first participant.
	 */
	public static Meeting bookOnBehalf(Participant staff, BookCommand cmd) {
		requireStaff(staff);
		Event event = lockEvent(staff);
		if (cmd.requesterId() == null || cmd.recipientId() == null || cmd.requesterId().equals(cmd.recipientId())) {
			throw ApiException.badRequest("validation");
		}
		Participant a = Daos.participants.get(cmd.requesterId()).orElseThrow(() -> ApiException.notFound("Participant"));
		Participant b = Daos.participants.get(cmd.recipientId()).orElseThrow(() -> ApiException.notFound("Participant"));
		for (Participant p : List.of(a, b)) {
			if (!p.getEvent().getId().equals(event.getId()) || !p.isApproved() || !p.getType().canMeet()) {
				throw ApiException.notFound("Participant");
			}
		}
		if (a.getOrganization().getId().equals(b.getOrganization().getId())) {
			throw ApiException.badRequest("sameCompany");
		}
		int duration = duration(cmd.durationMinutes(), event.getDefaultDurationMinutes());
		Instant start = EventTime.toInstant(event, cmd.date(), cmd.time());
		Instant end = start.plus(Duration.ofMinutes(duration));
		Instant now = App.now();
		if (start.isBefore(now)) {
			throw new ApiException(HttpStatus.CONFLICT, "inPast");
		}
		ensureFree(a, b, start, end, null, needsTable(cmd.locationPreference(), a, b), 2);
		boolean confirm = cmd.confirm() == null || cmd.confirm();
		Meeting m = new Meeting();
		m.setEvent(event);
		m.setRequester(a);
		m.setRecipient(b);
		m.setStartAt(start);
		m.setEndAt(end);
		m.setSubject(blankToNull(cmd.subject()));
		m.setLocationPreference(cmd.locationPreference() == null ? LocationPreference.TABLE : cmd.locationPreference());
		m.setCreatedAt(now);
		m.setUpdatedAt(now);
		m.setBookedBy(staff);
		if (confirm) {
			m.setStatus(MeetingStatus.CONFIRMED);
			assignLocation(m, Boolean.TRUE.equals(cmd.allowWaitlist()));
		} else {
			m.setStatus(MeetingStatus.PENDING);
			m.setExpiresAt(expiry(event, now, start));
		}
		Daos.meetings.save(m);
		record(m, staff, "BOOKED_BY_STAFF", null, m.getStatus(), null, start, a.getFullName() + " × " + b.getFullName());
		if (m.isTableWaitlisted()) {
			record(m, staff, "TABLE_WAITLISTED", m.getStatus(), m.getStatus(), null, null, null);
		}
		NotificationService.bookedOnBehalf(m, staff, confirm);
		WebhookService.meeting(confirm ? "meeting.confirmed" : "meeting.requested", m);
		AuditService.log(staff, confirm ? "meeting.book" : "meeting.requestForSomeone", "meeting", m.getId(), a.getFullName() + " × " + b.getFullName(),
				EventTime.localDate(event, start) + " " + EventTime.hhmm(event, start));
		if (confirm) {
			afterCommit(() -> GoogleCalendarService.push(m));
		}
		return m;
	}

	public static Meeting accept(Participant me, Long meetingId) {
		return accept(me, meetingId, false, false);
	}
	public static Meeting accept(Participant me, Long meetingId, boolean allowConflict) {
		return accept(me, meetingId, allowConflict, false);
	}

	/**
	 * Accept a request or a proposed new time (or, for an invited guest, join the meeting). The other person must
	 * still be free (they never get double-booked without their own consent) and event rules always apply. A clash
	 * with my own schedule (another meeting, blocked time, my hours, Google busy) is allowed only when I confirm it
	 * explicitly with {@code allowConflict}; otherwise a 409 "conflictConfirm" lists the clashes. When no table is
	 * free, a 409 "noTable" offers other times with a free table (and the booth, if there is one) — or, with
	 * {@code allowWaitlist}, the meeting is confirmed and waits for the first table that frees up (spec 9.2).
	 */
	public static Meeting accept(Participant me, Long meetingId, boolean allowConflict, boolean allowWaitlist) {
		return accept(me, meetingId, allowConflict, allowWaitlist, null);
	}

	/** Accept and, with {@code location}, meet somewhere else than asked: at the booth or online (e.g. when no table is free). */
	public static Meeting accept(Participant me, Long meetingId, boolean allowConflict, boolean allowWaitlist, LocationPreference location) {
		requireApproved(me);
		lockEvent(me);
		Meeting m = load(meetingId);
		if (!m.involves(me) && m.guest(me).isPresent()) {
			return acceptGuest(me, m, allowConflict);
		}
		requireAwaiting(m, me);
		if (location != null) {
			if (location == LocationPreference.BOOTH && booth(m.getRequester(), m.getRecipient()) == null) {
				throw ApiException.badRequest("noBooth");
			}
			m.setLocationPreference(location);
			save(m); // before the availability checks below read the database (rolled back if they refuse)
		}
		boolean proposal = m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED;
		Instant start = proposal ? m.getProposedStartAt() : m.getStartAt();
		Instant end = proposal ? m.getProposedEndAt() : m.getEndAt();
		Instant now = App.now();
		if (start.isBefore(now) || (m.getExpiresAt() != null && m.getExpiresAt().isBefore(now))) {
			throw new ApiException(HttpStatus.CONFLICT, "expired");
		}
		int minutes = (int) Duration.between(start, end).toMinutes();
		Optional<AvailabilityService.Problem> theirs = AvailabilityService.check(m.counterpartOf(me), start, end, m.getId());
		if (theirs.isPresent()) {
			throw new ConflictException(theirs.get().code(), theirs.get().params(), alternatives(m, start, minutes));
		}
		List<AvailabilityService.Conflict> mine = AvailabilityService.conflicts(me, start, end, m.getId(), false);
		Optional<AvailabilityService.Conflict> blocking = mine.stream()
				.filter(c -> c.level() == AvailabilityService.ConflictLevel.BLOCK).findFirst();
		if (blocking.isPresent()) {
			throw new ConflictException(blocking.get().code(), blocking.get().params(), alternatives(m, start, minutes), mine);
		}
		List<AvailabilityService.Conflict> clashes = mine.stream()
				.filter(c -> c.level() == AvailabilityService.ConflictLevel.CONFIRM).toList();
		if (!clashes.isEmpty() && !allowConflict) {
			throw new ConflictException("conflictConfirm", Map.of(), alternatives(m, start, minutes), clashes);
		}

		MeetingStatus from = m.getStatus();
		Instant oldStart = m.getStartAt();
		boolean moved = !oldStart.equals(start);
		m.setStartAt(start);
		m.setEndAt(end);
		clearProposal(m);
		save(m); // the new time, before looking for a free table
		assignLocation(m, allowWaitlist);
		m.setStatus(MeetingStatus.CONFIRMED);
		m.setExpiresAt(null);
		m.setUpdatedAt(now);
		m.setReminded24h(false);
		m.setReminded30m(false);
		save(m);
		record(m, me, proposal ? "RESCHEDULE_ACCEPTED" : "ACCEPTED", from, MeetingStatus.CONFIRMED, oldStart, start, null);
		if (!clashes.isEmpty()) {
			String note = String.join(", ", clashes.stream().map(c -> c.params().containsKey("name")
					? c.params().get("name") + " " + c.params().get("start") + "–" + c.params().get("end")
					: c.params().containsKey("start") ? c.params().get("start") + "–" + c.params().get("end") : c.code().substring(2)).toList());
			record(m, me, "CONFLICT_ACCEPTED", MeetingStatus.CONFIRMED, MeetingStatus.CONFIRMED, null, null, note);
		}
		if (m.isTableWaitlisted()) {
			record(m, me, "TABLE_WAITLISTED", MeetingStatus.CONFIRMED, MeetingStatus.CONFIRMED, null, null, null);
		}
		NotificationService.accepted(m, me, proposal);
		WebhookService.meeting(proposal ? "meeting.rescheduled" : "meeting.confirmed", m);
		if (moved) {
			resetGuests(m, me);
			fillWaitlist(m.getEvent()); // the old time may have freed a table
		}
		afterCommit(() -> GoogleCalendarService.push(m));
		return m;
	}
	public static Meeting decline(Participant me, Long meetingId, String reason) {
		lockEvent(me);
		Meeting m = load(meetingId);
		if (!m.involves(me) && m.guest(me).isPresent()) {
			return leave(me, m, "GUEST_DECLINED", reason);
		}
		requireAwaiting(m, me);
		MeetingStatus from = m.getStatus();
		if (from == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed()) {
			// Rejecting a proposed new time keeps the meeting at its original time.
			clearProposal(m);
			m.setStatus(MeetingStatus.CONFIRMED);
			m.setExpiresAt(null);
			m.setUpdatedAt(App.now());
			save(m);
			record(m, me, "RESCHEDULE_DECLINED", from, MeetingStatus.CONFIRMED, null, null, blankToNull(reason));
			NotificationService.declined(m, me, true);
		} else {
			clearProposal(m);
			m.setStatus(MeetingStatus.DECLINED);
			m.setCancelReason(blankToNull(reason));
			m.setUpdatedAt(App.now());
			save(m);
			record(m, me, "DECLINED", from, MeetingStatus.DECLINED, null, null, blankToNull(reason));
			NotificationService.declined(m, me, false);
			WebhookService.meeting("meeting.declined", m);
		}
		return m;
	}
	public static Meeting cancel(Participant me, Long meetingId, String reason) {
		lockEvent(me);
		Meeting m = load(meetingId);
		boolean staff = isStaffOf(me, m);
		if (!m.involves(me) && !staff) {
			if (m.guest(me).isPresent()) {
				return leave(me, m, "GUEST_LEFT", reason);
			}
			throw ApiException.forbidden();
		}
		if (staff && !m.involves(me) && (reason == null || reason.isBlank())) {
			throw ApiException.badRequest("reasonRequired");
		}
		requireTransition(m, MeetingStatus.CANCELLED);
		MeetingStatus from = m.getStatus();
		boolean wasInCalendar = m.occupiesSlot();
		clearProposal(m);
		m.setStatus(MeetingStatus.CANCELLED);
		m.setCancelReason(blankToNull(reason));
		m.setTableWaitlisted(false);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, "CANCELLED", from, MeetingStatus.CANCELLED, null, null, blankToNull(reason));
		NotificationService.cancelled(m, me);
		WebhookService.meeting("meeting.cancelled", m);
		if (staff && !m.involves(me)) {
			AuditService.log(me, "meeting.cancelByStaff", "meeting", m.getId(), m.getRequester().getFullName() + " × " + m.getRecipient().getFullName(),
					blankToNull(reason));
		}
		if (wasInCalendar) {
			afterCommit(() -> GoogleCalendarService.remove(m));
			fillWaitlist(m.getEvent()); // its table is free now
		}
		return m;
	}

	/**
	 * Move a meeting. The requester can move their own pending request directly; in every other
	 * case this becomes a proposal the other side must accept (spec 7.6).
	 */
	public static Meeting reschedule(Participant me, Long meetingId, RescheduleCommand cmd) {
		requireApproved(me);
		Event event = lockEvent(me);
		Meeting m = load(meetingId);
		if (!m.involves(me)) {
			throw ApiException.forbidden();
		}
		if (!EnumSet.of(MeetingStatus.PENDING, MeetingStatus.CONFIRMED, MeetingStatus.RESCHEDULE_PROPOSED).contains(m.getStatus())) {
			throw invalidTransition(m);
		}
		int currentLength = (int) Duration.between(m.getStartAt(), m.getEndAt()).toMinutes();
		int duration = duration(cmd.durationMinutes(), currentLength);
		Instant start = EventTime.toInstant(event, cmd.date(), cmd.time());
		Instant end = start.plus(Duration.ofMinutes(duration));
		Instant now = App.now();
		if (start.isBefore(now)) {
			throw new ApiException(HttpStatus.CONFLICT, "inPast");
		}
		ensureFree(m.getRequester(), m.getRecipient(), start, end, m.getId(), needsTable(m.getLocationPreference(), m.getRequester(), m.getRecipient()),
				m.headcount());

		MeetingStatus from = m.getStatus();
		Instant oldStart = m.getStartAt();
		if (from == MeetingStatus.PENDING && m.getRequester().getId().equals(me.getId())) {
			m.setStartAt(start);
			m.setEndAt(end);
			m.setExpiresAt(expiry(event, now, start));
			m.setExpiryWarned(false);
			m.setUpdatedAt(now);
			save(m);
			record(m, me, "MOVED", from, from, oldStart, start, null);
			NotificationService.moved(m, me);
			if (!oldStart.equals(start)) {
				resetGuests(m, me);
			}
		} else {
			m.setPreviouslyConfirmed(from == MeetingStatus.CONFIRMED || (from == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed()));
			m.setProposedStartAt(start);
			m.setProposedEndAt(end);
			m.setProposedBy(me);
			m.setStatus(MeetingStatus.RESCHEDULE_PROPOSED);
			m.setExpiresAt(expiry(event, now, start));
			m.setExpiryWarned(false);
			m.setUpdatedAt(now);
			save(m);
			record(m, me, "RESCHEDULE_PROPOSED", from, MeetingStatus.RESCHEDULE_PROPOSED, oldStart, start, null);
			NotificationService.proposed(m, me);
		}
		return m;
	}
	public static Meeting checkIn(Participant me, Long meetingId) {
		lockEvent(me);
		Meeting m = load(meetingId);
		boolean organizer = isStaffOf(me, m) && !m.attends(me);
		if (!m.attends(me) && !organizer) {
			throw ApiException.forbidden();
		}
		if (m.getStatus() != MeetingStatus.CONFIRMED && m.getStatus() != MeetingStatus.CHECKED_IN) {
			throw invalidTransition(m);
		}
		Instant now = App.now();
		if (!organizer && (now.isBefore(m.getStartAt().minus(CHECK_IN_OPENS)) || now.isAfter(m.getEndAt()))) {
			throw new ApiException(HttpStatus.CONFLICT, "checkInWindow");
		}
		if (organizer || m.getRequester().getId().equals(me.getId())) {
			m.setRequesterCheckedInAt(now);
		}
		if (organizer || m.getRecipient().getId().equals(me.getId())) {
			m.setRecipientCheckedInAt(now);
		}
		m.guest(me).filter(MeetingGuest::isAccepted).ifPresent(g -> g.setCheckedInAt(now));
		MeetingStatus from = m.getStatus();
		m.setStatus(MeetingStatus.CHECKED_IN);
		m.setUpdatedAt(now);
		save(m);
		record(m, me, "CHECKED_IN", from, MeetingStatus.CHECKED_IN, null, null, organizer ? null : me.getFullName());
		WebhookService.meeting("meeting.checked_in", m);
		if (organizer) {
			AuditService.log(me, "meeting.checkInByStaff", "meeting", m.getId(), m.getRequester().getFullName() + " × " + m.getRecipient().getFullName(), null);
		}
		return m;
	}

	/**
	 * Someone scanned a table's QR code (spec 11.1): check them in to their meeting at that table that is
	 * starting or running now. Otherwise say where their next meeting is.
	 */
	public static TableCheckIn checkInAtTable(Participant me, String code) {
		MeetingResource table = Daos.resources.byCheckinCode(code == null ? "" : code.trim())
				.filter(r -> r.getEvent().getId().equals(me.getEvent().getId()))
				.orElseThrow(() -> ApiException.notFound("Table"));
		Instant now = App.now();
		List<Meeting> mine = Daos.meetings.forParticipantBetween(me.getId(), now.minus(Duration.ofHours(2)), now.plus(Duration.ofHours(14))).stream()
				.filter(m -> m.attends(me) && (m.getStatus() == MeetingStatus.CONFIRMED || m.getStatus() == MeetingStatus.CHECKED_IN))
				.sorted(Comparator.comparing(Meeting::getStartAt)).toList();
		Meeting current = mine.stream().filter(m -> !now.isBefore(m.getStartAt().minus(CHECK_IN_OPENS)) && !now.isAfter(m.getEndAt())).findFirst()
				.orElse(null);
		Meeting next = mine.stream().filter(m -> m.getStartAt().isAfter(now)).findFirst().orElse(null);
		if (current == null) {
			return new TableCheckIn(table, null, "NO_MEETING", next);
		}
		if (current.getResource() == null || !current.getResource().getId().equals(table.getId())) {
			return new TableCheckIn(table, current, "WRONG_TABLE", next);
		}
		if (alreadyCheckedIn(current, me)) {
			return new TableCheckIn(table, current, "ALREADY", next);
		}
		return new TableCheckIn(table, checkIn(me, current.getId()), "CHECKED_IN", next);
	}

	private static boolean alreadyCheckedIn(Meeting m, Participant me) {
		if (m.getRequester().getId().equals(me.getId())) {
			return m.getRequesterCheckedInAt() != null;
		}
		if (m.getRecipient().getId().equals(me.getId())) {
			return m.getRecipientCheckedInAt() != null;
		}
		return m.guest(me).map(g -> g.getCheckedInAt() != null).orElse(false);
	}

	public static boolean canCheckIn(Meeting m, Participant me, Instant now) {
		boolean notYet;
		if (m.involves(me)) {
			notYet = m.getRequester().getId().equals(me.getId()) ? m.getRequesterCheckedInAt() == null : m.getRecipientCheckedInAt() == null;
		} else {
			notYet = m.guest(me).map(g -> g.isAccepted() && g.getCheckedInAt() == null).orElse(false);
		}
		return notYet && (m.getStatus() == MeetingStatus.CONFIRMED || m.getStatus() == MeetingStatus.CHECKED_IN)
				&& !now.isBefore(m.getStartAt().minus(CHECK_IN_OPENS)) && !now.isAfter(m.getEndAt());
	}

	// ---------------------------------------------------------------- group meetings (guests)

	/**
	 * One of the two sides invites another person (a colleague, or anyone in the event) to join. The guest must
	 * be free at that time and has to say yes before it counts as busy for them.
	 */
	public static Meeting addGuest(Participant me, Long meetingId, Long guestId) {
		requireApproved(me);
		lockEvent(me);
		Meeting m = load(meetingId);
		if (!m.involves(me)) {
			throw ApiException.forbidden();
		}
		if (!canAddGuests(m, App.now())) {
			throw invalidTransition(m);
		}
		Participant guest = Daos.participants.get(guestId == null ? -1L : guestId).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!guest.getEvent().getId().equals(m.getEvent().getId()) || !guest.isApproved() || !guest.getType().canMeet()) {
			throw ApiException.notFound("Participant");
		}
		if (m.involves(guest) || m.guest(guest).isPresent()) {
			throw new ApiException(HttpStatus.CONFLICT, "alreadyInMeeting", Map.of("name", guest.getFullName()));
		}
		if (m.getGuests().size() >= MAX_GUESTS) {
			throw new ApiException(HttpStatus.CONFLICT, "tooManyGuests", Map.of("max", MAX_GUESTS));
		}
		Optional<AvailabilityService.Problem> problem = AvailabilityService.check(guest, m.getStartAt(), m.getEndAt(), m.getId());
		if (problem.isPresent()) {
			throw new ConflictException(problem.get().code(), problem.get().params(), List.of());
		}
		MeetingGuest g = Daos.guests.insert(new MeetingGuest(m, guest, me, App.now()));
		m.getGuests().add(g);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, "GUEST_INVITED", m.getStatus(), m.getStatus(), null, null, guest.getFullName());
		NotificationService.guestInvited(m, guest, me);
		return m;
	}

	/** A side of the meeting takes a guest off it (the guest is told). */
	public static Meeting removeGuest(Participant me, Long meetingId, Long guestId) {
		lockEvent(me);
		Meeting m = load(meetingId);
		if (!m.involves(me) && !isStaffOf(me, m)) {
			throw ApiException.forbidden();
		}
		MeetingGuest g = m.getGuests().stream().filter(x -> x.getParticipant().getId().equals(guestId)).findFirst()
				.orElseThrow(() -> ApiException.notFound("Participant"));
		m.getGuests().remove(g);
		Daos.guests.delete(g);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, "GUEST_REMOVED", m.getStatus(), m.getStatus(), null, null, g.getParticipant().getFullName());
		NotificationService.guestRemoved(m, g.getParticipant(), me);
		return m;
	}

	public static boolean canAddGuests(Meeting m, Instant now) {
		return m.getEndAt().isAfter(now) && (MeetingStatus.OPEN.contains(m.getStatus()) || m.getStatus() == MeetingStatus.CONFIRMED
				|| m.getStatus() == MeetingStatus.CHECKED_IN);
	}

	private static Meeting acceptGuest(Participant me, Meeting m, boolean allowConflict) {
		MeetingGuest g = m.guest(me).orElseThrow();
		if (g.isAccepted()) {
			throw new ApiException(HttpStatus.CONFLICT, "notAwaitingYou");
		}
		Instant now = App.now();
		if (m.getStatus().isFinal() || !m.getEndAt().isAfter(now)) {
			throw invalidTransition(m);
		}
		List<AvailabilityService.Conflict> mine = AvailabilityService.conflicts(me, m.getStartAt(), m.getEndAt(), m.getId(), false);
		Optional<AvailabilityService.Conflict> blocking = mine.stream().filter(c -> c.level() == AvailabilityService.ConflictLevel.BLOCK).findFirst();
		if (blocking.isPresent()) {
			throw new ConflictException(blocking.get().code(), blocking.get().params(), List.of(), mine);
		}
		List<AvailabilityService.Conflict> clashes = mine.stream().filter(c -> c.level() == AvailabilityService.ConflictLevel.CONFIRM).toList();
		if (!clashes.isEmpty() && !allowConflict) {
			throw new ConflictException("conflictConfirm", Map.of(), List.of(), clashes);
		}
		g.setAccepted(true);
		g.setAnsweredAt(now);
		m.setUpdatedAt(now);
		save(m);
		record(m, me, "GUEST_ACCEPTED", m.getStatus(), m.getStatus(), null, null, me.getFullName());
		ensureCapacity(m, me);
		NotificationService.guestAccepted(m, me);
		return m;
	}

	/** A guest says no, or leaves: they are taken off the meeting and the person who invited them is told. */
	private static Meeting leave(Participant me, Meeting m, String action, String reason) {
		MeetingGuest g = m.guest(me).orElseThrow();
		m.getGuests().remove(g);
		Daos.guests.delete(g);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, action, m.getStatus(), m.getStatus(), null, null, blankToNull(reason));
		NotificationService.guestDeclined(m, me, g.getAddedBy(), reason);
		return m;
	}

	/** The meeting moved: guests who had said yes have to confirm the new time. */
	private static void resetGuests(Meeting m, Participant by) {
		for (MeetingGuest g : m.getGuests()) {
			if (g.isAccepted()) {
				g.setAccepted(false);
				g.setAnsweredAt(null);
				Daos.guests.update(g);
			}
			NotificationService.guestTimeChanged(m, g.getParticipant(), by);
		}
	}

	/** More people than seats: move to a free table that is big enough, if there is one. */
	private static void ensureCapacity(Meeting m, Participant by) {
		MeetingResource r = m.getResource();
		if (r == null || r.getCapacity() >= m.headcount()) {
			return;
		}
		for (MeetingResource t : Daos.resources.byEvent(m.getEvent().getId())) {
			if ((t.getType() == ResourceType.TABLE || t.getType() == ResourceType.VIP || t.getType() == ResourceType.ROOM)
					&& t.getCapacity() >= m.headcount() && resourceFree(t, m.getStartAt(), m.getEndAt(), m.getId())) {
				m.setResource(t);
				save(m);
				record(m, by, "LOCATION_CHANGED", m.getStatus(), m.getStatus(), null, null, r.getCode() + " → " + t.getCode());
				NotificationService.locationChanged(m, by);
				fillWaitlist(m.getEvent());
				return;
			}
		}
	}

	// ---------------------------------------------------------------- organizer actions
	public static Meeting setOutcome(Participant me, Long meetingId, MeetingStatus outcome) {
		requireStaff(me);
		lockEvent(me);
		Meeting m = loadInEvent(me, meetingId);
		if (outcome != MeetingStatus.COMPLETED && outcome != MeetingStatus.NO_SHOW) {
			throw ApiException.badRequest("validation");
		}
		requireTransition(m, outcome);
		MeetingStatus from = m.getStatus();
		m.setStatus(outcome);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, outcome.name(), from, outcome, null, null, null);
		WebhookService.meeting(outcome == MeetingStatus.COMPLETED ? "meeting.completed" : "meeting.no_show", m);
		AuditService.log(me, "meeting.outcome", "meeting", m.getId(), m.getRequester().getFullName() + " × " + m.getRecipient().getFullName(), outcome.name());
		return m;
	}
	public static Meeting reassignTable(Participant me, Long meetingId, Long resourceId, String reason) {
		requireStaff(me);
		if (reason == null || reason.isBlank()) {
			throw ApiException.badRequest("reasonRequired");
		}
		lockEvent(me);
		Meeting m = loadInEvent(me, meetingId);
		if (!m.occupiesSlot()) {
			throw invalidTransition(m);
		}
		MeetingResource r = Daos.resources.get(resourceId).filter(x -> x.getEvent().getId().equals(m.getEvent().getId()))
				.orElseThrow(() -> ApiException.notFound("Table"));
		if (!resourceFree(r, m.getStartAt(), m.getEndAt(), m.getId())) {
			throw new ConflictException("tableBusy", Map.of("code", r.getCode()), List.of());
		}
		String old = m.getResource() != null ? m.getResource().getCode() : m.getLocationLabel();
		m.setResource(r);
		m.setLocationLabel(null);
		m.setLocationPreference(LocationPreference.TABLE);
		m.setTableWaitlisted(false);
		m.setUpdatedAt(App.now());
		save(m);
		record(m, me, "LOCATION_CHANGED", m.getStatus(), m.getStatus(), null, null, old + " → " + r.getCode() + ": " + reason);
		NotificationService.locationChanged(m, me);
		AuditService.log(me, "meeting.table", "meeting", m.getId(), m.getRequester().getFullName() + " × " + m.getRecipient().getFullName(),
				old + " → " + r.getCode() + ": " + reason);
		fillWaitlist(m.getEvent()); // the old table may be free for someone waiting
		return m;
	}

	// ---------------------------------------------------------------- housekeeping

	/** Expire unanswered requests, close finished checked-in meetings and seat waiting meetings (spec 7.5 / 9.2 / 11). */
	public static void housekeeping() {
		Db.tx(() -> {
			Instant now = App.now();
			for (Meeting m : Daos.meetings.expired(MeetingStatus.OPEN, now)) {
				MeetingStatus from = m.getStatus();
				if (from == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed()) {
					clearProposal(m);
					m.setStatus(MeetingStatus.CONFIRMED);
					m.setExpiresAt(null);
					m.setUpdatedAt(now);
					save(m);
					record(m, null, "RESCHEDULE_EXPIRED", from, MeetingStatus.CONFIRMED, null, null, null);
				} else {
					m.setStatus(MeetingStatus.EXPIRED);
					m.setUpdatedAt(now);
					save(m);
					record(m, null, "EXPIRED", from, MeetingStatus.EXPIRED, null, null, null);
					NotificationService.expired(m);
				}
			}
			for (Meeting m : Daos.meetings.byStatusEndingBefore(MeetingStatus.CHECKED_IN, now)) {
				m.setStatus(MeetingStatus.COMPLETED);
				m.setUpdatedAt(now);
				save(m);
				record(m, null, "COMPLETED", MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED, null, null, null);
				WebhookService.meeting("meeting.completed", m);
			}
			fillWaitlist(null);
		});
	}

	/**
	 * Give waiting meetings (oldest first) a table that is free for their whole time. {@code event} null = all events.
	 * Each one that gets a table is told where to go.
	 */
	public static int fillWaitlist(Event event) {
		int seated = 0;
		Instant now = App.now();
		for (Meeting m : Daos.meetings.waitlisted(now)) {
			if (event != null && !m.getEvent().getId().equals(event.getId())) {
				continue;
			}
			if (!m.occupiesSlot()) {
				m.setTableWaitlisted(false);
				save(m);
				continue;
			}
			MeetingResource table = freeTable(m);
			if (table == null) {
				continue;
			}
			m.setResource(table);
			m.setLocationLabel(null);
			m.setLocationPreference(LocationPreference.TABLE);
			m.setTableWaitlisted(false);
			m.setUpdatedAt(now);
			save(m);
			record(m, null, "TABLE_ASSIGNED", m.getStatus(), m.getStatus(), null, null, table.getCode());
			NotificationService.locationChanged(m, null);
			seated++;
		}
		return seated;
	}

	/** Position in the queue for a table among waiting meetings that overlap this one (1 = next). */
	public static int waitlistPosition(Meeting m) {
		int pos = 1;
		for (Meeting x : Daos.meetings.waitlisted(App.now())) {
			if (x.getId().equals(m.getId())) {
				return pos;
			}
			if (x.getEvent().getId().equals(m.getEvent().getId()) && x.overlaps(m.getStartAt(), m.getEndAt())) {
				pos++;
			}
		}
		return pos;
	}

	// ---------------------------------------------------------------- helpers

	private static Event lockEvent(Participant me) {
		Event e = Daos.events.lock(me.getEvent().getId());
		if (e == null) {
			throw ApiException.notFound("Event");
		}
		return e;
	}

	private static Meeting load(Long id) {
		return Daos.meetings.get(id).orElseThrow(() -> ApiException.notFound("Meeting"));
	}

	/** A meeting of the staff member's own event (another event's meetings are "not found"). */
	private static Meeting loadInEvent(Participant me, Long id) {
		return Daos.meetings.get(id).filter(m -> m.getEvent().getId().equals(me.getEvent().getId()))
				.orElseThrow(() -> ApiException.notFound("Meeting"));
	}

	private static void ensureFree(Participant a, Participant b, Instant start, Instant end, Long excludeMeetingId, boolean needsTable, int headcount) {
		int minutes = (int) Duration.between(start, end).toMinutes();
		for (Participant p : List.of(a, b)) {
			Optional<AvailabilityService.Problem> problem = AvailabilityService.check(p, start, end, excludeMeetingId);
			if (problem.isPresent()) {
				throw new ConflictException(problem.get().code(), problem.get().params(),
						alternatives(a, b, start, minutes, excludeMeetingId, needsTable, headcount));
			}
		}
	}

	private static void assignLocation(Meeting m, boolean allowWaitlist) {
		LocationPreference pref = m.getLocationPreference() == null ? LocationPreference.TABLE : m.getLocationPreference();
		if (pref == LocationPreference.ONLINE) {
			m.setResource(null);
			m.setLocationLabel(null);
			m.setTableWaitlisted(false);
			return;
		}
		if (pref == LocationPreference.BOOTH) {
			String booth = booth(m.getRequester(), m.getRecipient());
			if (booth != null) {
				m.setResource(null);
				m.setLocationLabel(booth);
				m.setTableWaitlisted(false);
				return;
			}
		}
		if (m.getResource() != null && m.getResource().getCapacity() >= m.headcount()
				&& resourceFree(m.getResource(), m.getStartAt(), m.getEndAt(), m.getId())) {
			return;
		}
		MeetingResource table = freeTable(m);
		if (table != null) {
			m.setResource(table);
			m.setLocationLabel(null);
			m.setLocationPreference(LocationPreference.TABLE);
			m.setTableWaitlisted(false);
			return;
		}
		if (allowWaitlist) {
			m.setResource(null);
			m.setLocationLabel(null);
			m.setLocationPreference(LocationPreference.TABLE);
			if (!m.isTableWaitlisted()) {
				m.setTableWaitlisted(true);
				m.setWaitlistedAt(App.now());
			}
			return;
		}
		// no table: other times when a table is free, and the booth if there is one (meeting online always works)
		int minutes = (int) Duration.between(m.getStartAt(), m.getEndAt()).toMinutes();
		String booth = booth(m.getRequester(), m.getRecipient());
		throw new ConflictException("noTable", booth == null ? Map.of() : Map.of("booth", booth),
				alternatives(m.getRequester(), m.getRecipient(), m.getStartAt(), minutes, m.getId(), true, m.headcount()));
	}

	/** True when the meeting will need a B2B table: not online, and not at a booth that exists. */
	private static boolean needsTable(LocationPreference pref, Participant a, Participant b) {
		if (pref == LocationPreference.ONLINE) {
			return false;
		}
		return pref != LocationPreference.BOOTH || booth(a, b) == null;
	}

	/** The booth a booth meeting would use: the recipient's company's, else the requester's (null if neither has one). */
	private static String booth(Participant requester, Participant recipient) {
		String booth = recipient.getOrganization().getBooth();
		return booth != null ? booth : requester.getOrganization().getBooth();
	}

	/**
	 * Other times for a meeting: both people free, and, when the meeting needs a table, a table big enough free
	 * for the whole time (otherwise the suggestion would hit the same "no table" problem).
	 */
	private static List<ConflictException.SlotSuggestion> alternatives(Participant a, Participant b, Instant around, int minutes, Long excludeMeetingId,
			boolean needsTable, int headcount) {
		if (!needsTable) {
			return AvailabilityService.alternatives(a, b, around, minutes, excludeMeetingId, 4);
		}
		Event e = a.getEvent();
		TableMap tables = tableMap(e, EventTime.midnight(e, EventTime.localDate(e, around)), EventTime.dayEnd(e, e.getEndDate()), excludeMeetingId);
		return AvailabilityService.alternatives(a, b, around, minutes, excludeMeetingId, 4, (s, en) -> tables.anyFree(headcount, s, en));
	}

	private static List<ConflictException.SlotSuggestion> alternatives(Meeting m, Instant around, int minutes) {
		return alternatives(m.getRequester(), m.getRecipient(), around, minutes, m.getId(),
				needsTable(m.getLocationPreference(), m.getRequester(), m.getRecipient()), m.headcount());
	}

	/** The event's tables and what occupies them in a time range: answers "is a table free?" without a query per slot. */
	public static final class TableMap {
		private final List<MeetingResource> tables;
		private final Map<Long, List<Meeting>> taken = new java.util.HashMap<>();

		TableMap(Event e, Instant from, Instant to, Long excludeMeetingId) {
			tables = Daos.resources.byEventAndType(e.getId(), ResourceType.TABLE);
			for (Meeting x : Daos.meetings.forEventBetween(e.getId(), from, to)) {
				if (x.getResource() != null && !x.getId().equals(excludeMeetingId) && x.occupiesSlot()) {
					taken.computeIfAbsent(x.getResource().getId(), k -> new ArrayList<>()).add(x);
				}
			}
		}

		public boolean anyFree(int headcount, Instant start, Instant end) {
			return tables.stream().anyMatch(t -> t.getCapacity() >= headcount
					&& taken.getOrDefault(t.getId(), List.of()).stream().noneMatch(x -> x.overlaps(start, end)));
		}
	}

	public static TableMap tableMap(Event e, Instant from, Instant to, Long excludeMeetingId) {
		return new TableMap(e, from, to, excludeMeetingId);
	}

	/** Marks the free slots of one day at which every table is taken (for two people), so the request dialog can show it. */
	public static List<AvailabilityService.Slot> markFullTables(Event e, LocalDate day, int minutes, List<AvailabilityService.Slot> slots) {
		TableMap tables = tableMap(e, EventTime.midnight(e, day), EventTime.midnight(e, day.plusDays(1)), null);
		return slots.stream().map(s -> {
			if (!s.free()) {
				return s;
			}
			Instant start = EventTime.toInstant(e, day, java.time.LocalTime.parse(s.time()));
			return s.withNoTable(!tables.anyFree(2, start, start.plusSeconds(minutes * 60L)));
		}).toList();
	}

	/** First B2B table (smallest code) free for the whole meeting and big enough for everyone. */
	private static MeetingResource freeTable(Meeting m) {
		for (MeetingResource r : Daos.resources.byEventAndType(m.getEvent().getId(), ResourceType.TABLE)) {
			if (r.getCapacity() >= m.headcount() && resourceFree(r, m.getStartAt(), m.getEndAt(), m.getId())) {
				return r;
			}
		}
		return null;
	}

	private static boolean resourceFree(MeetingResource r, Instant start, Instant end, Long excludeMeetingId) {
		return Daos.meetings.forResource(r.getId(), MeetingStatus.OCCUPYING, start, end).stream()
				.noneMatch(x -> !x.getId().equals(excludeMeetingId) && x.occupiesSlot());
	}

	/** Writes the meeting and its guests now, so the checks that follow in this transaction see the change. */
	private static void save(Meeting m) {
		Daos.meetings.save(m);
		for (MeetingGuest g : m.getGuests()) {
			Daos.guests.save(g);
		}
	}

	private static void requireAwaiting(Meeting m, Participant me) {
		Participant awaiting = m.awaiting();
		if (awaiting == null || !awaiting.getId().equals(me.getId())) {
			if (m.getStatus().isFinal()) {
				throw invalidTransition(m);
			}
			throw new ApiException(HttpStatus.CONFLICT, "notAwaitingYou");
		}
	}

	private static void requireTransition(Meeting m, MeetingStatus next) {
		if (!m.getStatus().canMoveTo(next)) {
			throw invalidTransition(m);
		}
	}

	private static ApiException invalidTransition(Meeting m) {
		return new ApiException(HttpStatus.CONFLICT, "invalidTransition", Map.of("status", m.getStatus().name()));
	}

	/** Organizer or meeting coordinator of an event (approved). */
	private static void requireStaff(Participant me) {
		if (!me.getType().isStaff() || !me.isApproved()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "organizerOnly");
		}
	}

	private static boolean isStaffOf(Participant me, Meeting m) {
		return me.getType().isStaff() && me.isApproved() && me.getEvent().getId().equals(m.getEvent().getId());
	}

	/** New sign-ups can look around but book nothing until the organizer approves them. */
	private static void requireApproved(Participant me) {
		if (!me.isApproved()) {
			throw new ApiException(HttpStatus.FORBIDDEN,
					me.getApproval() == com.leadspotting.expoconnect.model.ApprovalStatus.REJECTED ? "registrationRejected" : "notApproved");
		}
	}

	private static int duration(Integer requested, int fallback) {
		int d = requested == null ? fallback : requested;
		if (!DURATIONS.contains(d)) {
			throw ApiException.badRequest("invalidDuration");
		}
		return d;
	}

	private static Instant expiry(Event event, Instant now, Instant start) {
		Instant ttl = now.plus(Duration.ofHours(event.getRequestTtlHours()));
		return ttl.isBefore(start) ? ttl : start;
	}

	private static void clearProposal(Meeting m) {
		m.setProposedStartAt(null);
		m.setProposedEndAt(null);
		m.setProposedBy(null);
		m.setPreviouslyConfirmed(false);
	}

	private static void record(Meeting m, Participant actor, String action, MeetingStatus from, MeetingStatus to, Instant oldStart,
			Instant newStart, String note) {
		Daos.history.insert(new MeetingHistory(m, actor, action, from, to, oldStart, newStart, note, App.now()));
		ExpoMetrics.meetingChange(action);
	}


	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}

	private static void afterCommit(Runnable task) {
		Runnable safe = () -> {
			try {
				task.run();
			} catch (RuntimeException e) {
				log.warning("Post-commit task failed: " + e.getMessage());
			}
		};
		Db.afterCommit(safe);
	}

	/** For tests and the seeder: meetings of one event that wait for a table. */
	public static List<Meeting> waitlisted(Event event) {
		List<Meeting> out = new ArrayList<>();
		for (Meeting m : Daos.meetings.waitlisted(App.now())) {
			if (m.getEvent().getId().equals(event.getId())) {
				out.add(m);
			}
		}
		return out;
	}
}
