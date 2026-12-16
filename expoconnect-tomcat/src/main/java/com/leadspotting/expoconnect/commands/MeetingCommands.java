package com.leadspotting.expoconnect.commands;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.IcsService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.FileResult;

/** Meeting requests and meetings (spec 16.3). */
public final class MeetingCommands {

	private MeetingCommands() {
	}

	public record ReasonInput(String reason) {
	}

	/**
	 * allowConflict: the user confirmed a clash with their own schedule; allowWaitlist: accept although no table is free
	 * (the meeting waits for one); locationPreference BOOTH / ONLINE: accept but meet there instead.
	 */
	public record AcceptInput(Boolean allowConflict, Boolean allowWaitlist, LocationPreference locationPreference) {
	}

	public record GuestInput(Long participantId) {
	}

	/** RequestMeeting [idempotencyKey], Data {recipientId | organizationId, date, time, durationMinutes, subject, message, locationPreference}. */
	public static Object request(Call c) {
		Participant me = c.me();
		if (me.getType().isStaff()) {
			c.staff();
		}
		return ViewMapper.meeting(SchedulingService.request(me, c.data(SchedulingService.RequestCommand.class), c.str("idempotencyKey")), me, c.lang());
	}

	/** AcceptMeetingRequest id, Data {allowConflict, allowWaitlist, locationPreference}. */
	public static Object accept(Call c) {
		Participant me = c.me();
		AcceptInput in = c.data(AcceptInput.class);
		return ViewMapper.meeting(SchedulingService.accept(me, c.id("id"), Boolean.TRUE.equals(in.allowConflict()), Boolean.TRUE.equals(in.allowWaitlist()),
				in.locationPreference()), me, c.lang());
	}

	/** DeclineMeetingRequest id, Data {reason}. */
	public static Object decline(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.decline(me, c.id("id"), c.data(ReasonInput.class).reason()), me, c.lang());
	}

	/** AddMeetingGuest id, Data {participantId}: invite someone else to join (they have to say yes). */
	public static Object addGuest(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.addGuest(me, c.id("id"), c.data(GuestInput.class).participantId()), me, c.lang());
	}

	/** RemoveMeetingGuest id, participantId. */
	public static Object removeGuest(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.removeGuest(me, c.id("id"), c.id("participantId")), me, c.lang());
	}

	/** CheckInAtTable code: scanned a table's QR code; check in to my meeting there. */
	public static Object checkInAtTable(Call c) {
		Participant me = c.me();
		SchedulingService.TableCheckIn r = SchedulingService.checkInAtTable(me, c.str("code"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("result", r.result());
		out.put("table", Map.of("code", r.table().getCode(), "zone", r.table().getZone()));
		out.put("meeting", r.meeting() == null ? null : ViewMapper.meeting(r.meeting(), me, c.lang()));
		out.put("next", r.next() == null ? null : ViewMapper.meeting(r.next(), me, c.lang()));
		return out;
	}

	/** GetMeetings [tab = upcoming | pending | cancelled | past | all]. */
	public static Object list(Call c) {
		Participant me = c.me();
		String tab = c.str("tab", "all");
		Instant now = App.now();
		List<Meeting> mine = Daos.meetings.forParticipant(me.getId());
		Map<String, Predicate<Meeting>> tabs = tabs(now);
		Predicate<Meeting> filter = tabs.getOrDefault(tab, m -> true);
		Comparator<Meeting> order = "past".equals(tab) || "cancelled".equals(tab) ? Comparator.comparing(Meeting::getStartAt).reversed()
				: Comparator.comparing(Meeting::getStartAt);
		Map<String, Long> counts = new LinkedHashMap<>();
		tabs.forEach((name, p) -> counts.put(name, mine.stream().filter(p).count()));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("counts", counts);
		out.put("meetings", mine.stream().filter(filter).sorted(order).map(m -> ViewMapper.meeting(m, me, c.lang())).toList());
		return out;
	}

	/** GetMeeting id: the meeting and its history. */
	public static Object get(Call c) {
		Participant me = c.me();
		Meeting m = visible(c.id("id"), me);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("meeting", ViewMapper.meeting(m, me, c.lang()));
		out.put("history", Daos.history.byMeeting(m.getId()).stream().map(ViewMapper::history).toList());
		return out;
	}

	/** RescheduleMeeting id, Data {date, time, durationMinutes}. */
	public static Object reschedule(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.reschedule(me, c.id("id"), c.data(SchedulingService.RescheduleCommand.class)), me, c.lang());
	}

	/** CancelMeeting id, Data {reason}. */
	public static Object cancel(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.cancel(me, c.id("id"), c.data(ReasonInput.class).reason()), me, c.lang());
	}

	/** CheckInMeeting id. */
	public static Object checkIn(Call c) {
		Participant me = c.me();
		return ViewMapper.meeting(SchedulingService.checkIn(me, c.id("id")), me, c.lang());
	}

	/** GetMeetingIcs id: the meeting as a calendar file. */
	public static Object ics(Call c) {
		Participant me = c.me();
		Meeting m = visible(c.id("id"), me);
		Participant viewer = m.involves(me) || m.guest(me).isPresent() ? me : m.getRequester();
		return FileResult.download("text/calendar; charset=UTF-8", "meeting-" + m.getId() + ".ics", IcsService.ics(m, viewer));
	}

	static Meeting visible(Long id, Participant me) {
		Meeting m = Daos.meetings.get(id).orElseThrow(() -> ApiException.notFound("Meeting"));
		boolean staff = me.getType().isStaff() && m.getEvent().getId().equals(me.getEvent().getId());
		boolean companyAdmin = me.isCompanyAdmin() && (me.isColleagueOf(m.getRequester()) || me.isColleagueOf(m.getRecipient()));
		if (!m.involves(me) && m.guest(me).isEmpty() && !staff && !companyAdmin) {
			throw ApiException.notFound("Meeting"); // do not reveal other people's meetings (spec 23.1)
		}
		return m;
	}

	static Map<String, Predicate<Meeting>> tabs(Instant now) {
		Map<String, Predicate<Meeting>> tabs = new LinkedHashMap<>();
		tabs.put("upcoming", m -> (m.getStatus() == MeetingStatus.CONFIRMED || m.getStatus() == MeetingStatus.CHECKED_IN
				|| (m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed())) && m.getEndAt().isAfter(now));
		tabs.put("pending", m -> MeetingStatus.OPEN.contains(m.getStatus()));
		tabs.put("cancelled", m -> m.getStatus() == MeetingStatus.CANCELLED || m.getStatus() == MeetingStatus.DECLINED
				|| m.getStatus() == MeetingStatus.EXPIRED);
		tabs.put("past", m -> m.getStatus() == MeetingStatus.COMPLETED || m.getStatus() == MeetingStatus.NO_SHOW
				|| ((m.getStatus() == MeetingStatus.CONFIRMED || m.getStatus() == MeetingStatus.CHECKED_IN) && !m.getEndAt().isAfter(now)));
		return tabs;
	}
}
