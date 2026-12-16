package com.leadspotting.expoconnect.commands;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.Csv;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.Messages;
import com.leadspotting.expoconnect.service.ReportService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.web.Call;

/** Organizer dashboard and operations (spec 11.3, 13, 19.1): registrations, reports, meetings, booking for others, exports. */
public final class AdminCommands {

	private AdminCommands() {
	}

	public record TableInput(Long resourceId, String reason) {
	}

	public record ReasonInput(String reason) {
	}

	public record OutcomeInput(String status) {
	}

	// ---------------------------------------------------------------- registrations (self sign-up approval)

	/** GetRegistrations [status = PENDING (default) | APPROVED | REJECTED]: people who signed up themselves. */
	public static Object registrations(Call c) {
		String lang = c.lang();
		Participant me = c.organizer();
		ApprovalStatus s;
		try {
			s = ApprovalStatus.valueOf(c.str("status", "PENDING").toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("validation");
		}
		Long eventId = me.getEvent().getId();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("pending", Daos.participants.countByEventAndApproval(eventId, ApprovalStatus.PENDING));
		out.put("items", Daos.participants.byEventAndApproval(eventId, s).stream().filter(p -> p.getRegisteredAt() != null)
				.map(p -> registration(p, lang)).toList());
		return out;
	}

	/** ApproveRegistration id. */
	public static Object approve(Call c) {
		return registration(AccountService.approve(c.organizer(), c.id("id")), c.lang());
	}

	/** RejectRegistration id, Data {reason} (optional). */
	public static Object reject(Call c) {
		return registration(AccountService.reject(c.organizer(), c.id("id"), c.data(ReasonInput.class).reason()), c.lang());
	}

	private static Map<String, Object> registration(Participant p, String lang) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("person", ViewMapper.person(p, lang));
		out.put("email", p.getEmail());
		out.put("approval", p.getApproval().name());
		out.put("registeredAt", p.getRegisteredAt() == null ? null : ViewMapper.local(p.getEvent(), p.getRegisteredAt()));
		out.put("rejectionReason", p.getRejectionReason());
		return out;
	}

	// ---------------------------------------------------------------- reports and meetings

	/** GetAdminDashboard [day]: the day's numbers, tables and meetings per hour (default: today, or the first event day). */
	public static Object report(Call c) {
		Event e = c.staff().getEvent();
		return ReportService.report(e, day(e, c.str("day")), c.lang());
	}

	/** GetInsights: whole-event breakdowns (spec 19.1): by country, participant type, zone and sector; profile completion; satisfaction. */
	public static Object insights(Call c) {
		return ReportService.insights(c.staff().getEvent(), c.lang());
	}

	/** ExportInsights: the insights as CSV. */
	public static Object exportInsights(Call c) {
		Participant staff = c.staff();
		ReportService.Insights i = ReportService.insights(staff.getEvent(), c.lang());
		AuditService.log(staff, "export.insights", "event", staff.getEvent().getId(), staff.getEvent().getName(), null);
		Csv csv = new Csv();
		csv.row("Measure", "Value");
		csv.row("Registered participants", i.registered());
		csv.row("Approved", i.approved());
		csv.row("Waiting for approval", i.pendingApproval());
		csv.row("Active (sent or got a request)", i.active());
		csv.row("Companies", i.companies());
		csv.row("Profile completion %", i.profileCompletePct());
		csv.row("Meeting requests", i.requests());
		csv.row("Agreed meetings", i.agreed());
		csv.row("Acceptance rate %", i.acceptancePct());
		csv.row("Decline rate %", i.declinePct());
		csv.row("Held", i.held());
		csv.row("No-shows", i.noShows());
		csv.row("No-show rate %", i.noShowPct());
		csv.row("Average rating (1-5)", i.averageRating());
		csv.row("Ratings given", i.ratings());
		csv.row("Leads recorded", i.leads());
		csv.row("Opportunities / closed", i.opportunities());
		csv.row("Average match score, agreed", i.matchScoreAgreed());
		csv.row("Average match score, declined", i.matchScoreDeclined());
		csv.row("", "");
		csv.row("Agreed meetings by country (each side counted)", "");
		i.byCountry().forEach(x -> csv.row(x.name(), x.count()));
		csv.row("", "");
		csv.row("Agreed meetings by participant types", "");
		i.byType().forEach(x -> csv.row(x.name(), x.count()));
		csv.row("", "");
		csv.row("Agreed meetings by zone", "");
		i.byZone().forEach(x -> csv.row(x.name(), x.count()));
		csv.row("", "");
		csv.row("Agreed meetings by sector", "");
		i.bySector().forEach(x -> csv.row(x.name(), x.count()));
		return csv.download("insights.csv");
	}

	/** GetEventMeetings [day, status, q, page, size]: the day's meetings of the whole event; paged when {@code page} is given. */
	public static Object meetings(Call c) {
		String lang = c.lang();
		Participant me = c.staff();
		Event e = me.getEvent();
		LocalDate d = day(e, c.str("day"));
		String status = c.str("status");
		String query = c.str("q", "").trim().toLowerCase(Locale.ROOT);
		List<Meeting> list = Daos.meetings.forEventBetween(e.getId(), EventTime.midnight(e, d), EventTime.midnight(e, d.plusDays(1))).stream()
				.filter(m -> status == null || status.isBlank() || m.getStatus().name().equalsIgnoreCase(status))
				.filter(m -> query.isEmpty() || (m.getRequester().getFullName() + " " + m.getRequester().getOrganization().getName() + " "
						+ m.getRecipient().getFullName() + " " + m.getRecipient().getOrganization().getName()).toLowerCase(Locale.ROOT).contains(query))
				.toList();
		Integer page = c.integer("page");
		return page == null ? list.stream().map(m -> ViewMapper.meeting(m, me, lang)).toList()
				: Paging.page(list, page, c.integer("size", 100), m -> ViewMapper.meeting(m, me, lang));
	}

	/** GetFreeTables id: tables free during the meeting's time (for manual reassignment). */
	public static Object freeTables(Call c) {
		Participant me = c.staff();
		Meeting m = Daos.meetings.get(c.id("id")).orElseThrow(() -> ApiException.notFound("Meeting"));
		if (!m.getEvent().getId().equals(me.getEvent().getId())) {
			throw ApiException.notFound("Meeting");
		}
		return Daos.resources.byEvent(me.getEvent().getId()).stream()
				.filter(r -> r.getType() == ResourceType.TABLE || r.getType() == ResourceType.VIP)
				.filter(r -> Daos.meetings.forResource(r.getId(), MeetingStatus.OCCUPYING, m.getStartAt(), m.getEndAt()).stream()
						.noneMatch(x -> !x.getId().equals(m.getId()) && x.occupiesSlot()))
				.map(AdminCommands::table).toList();
	}

	/** ReassignTable id, Data {resourceId, reason}. */
	public static Object reassign(Call c) {
		Participant me = c.staff();
		TableInput body = c.data(TableInput.class);
		return ViewMapper.meeting(SchedulingService.reassignTable(me, c.id("id"), body.resourceId(), body.reason()), me, c.lang());
	}

	/** SetMeetingOutcome id, Data {status}: COMPLETED / NO_SHOW etc. */
	public static Object outcome(Call c) {
		Participant me = c.staff();
		MeetingStatus status;
		try {
			status = MeetingStatus.valueOf(c.data(OutcomeInput.class).status());
		} catch (IllegalArgumentException | NullPointerException e) {
			throw ApiException.badRequest("validation");
		}
		return ViewMapper.meeting(SchedulingService.setOutcome(me, c.id("id"), status), me, c.lang());
	}

	// ---------------------------------------------------------------- booking on someone's behalf (organizer / coordinator)

	/** GetPairAvailability a, b, [date], [duration = 30]: slots where both participants are free (the "Book a meeting" dialog). */
	public static Object availability(Call c) {
		Participant me = c.staff();
		Participant pa = inEvent(me, c.id("a"));
		Participant pb = inEvent(me, c.id("b"));
		Event e = me.getEvent();
		int duration = c.integer("duration", 30);
		String date = c.str("date");
		List<Map<String, Object>> days = new ArrayList<>();
		for (LocalDate d : date == null ? e.days() : List.of(day(e, date))) {
			days.add(Map.of("date", d.toString(), "slots",
					SchedulingService.markFullTables(e, d, duration, AvailabilityService.sharedSlots(pa, pb, d, duration, null))));
		}
		return Map.of("days", days);
	}

	/** BookMeeting, Data {requesterId, recipientId, date, time, durationMinutes, subject, locationPreference, confirm, allowWaitlist}. */
	public static Object book(Call c) {
		Participant me = c.staff();
		return ViewMapper.meeting(SchedulingService.bookOnBehalf(me, c.data(SchedulingService.BookCommand.class)), me, c.lang());
	}

	// ---------------------------------------------------------------- exports (CSV, opens in Excel)

	/** ExportMeetings [day]: all meetings of the event, or of one day. */
	public static Object exportMeetings(Call c) {
		String lang = c.lang();
		Participant me = c.staff();
		Event e = me.getEvent();
		String day = c.str("day");
		if (day != null && day.isBlank()) {
			day = null;
		}
		List<Meeting> list = day == null ? Daos.meetings.byEvent(e.getId())
				: Daos.meetings.forEventBetween(e.getId(), EventTime.midnight(e, day(e, day)), EventTime.midnight(e, day(e, day).plusDays(1)));
		Csv csv = new Csv();
		csv.row("Date", "Start", "End", "Status", "Requester", "Requester company", "Recipient", "Recipient company", "Location", "Subject",
				"Requester checked in", "Recipient checked in", "Booked by staff", "Cancel / decline reason");
		for (Meeting m : list) {
			String location = m.getResource() != null ? m.getResource().getCode() + " · " + m.getResource().getZone()
					: m.getLocationLabel() != null ? Messages.get(lang, "location.booth", Map.of("code", m.getLocationLabel())) : "";
			csv.row(EventTime.localDate(e, m.getStartAt()).toString(), EventTime.hhmm(e, m.getStartAt()), EventTime.hhmm(e, m.getEndAt()),
					m.getStatus().name(), m.getRequester().getFullName(), m.getRequester().getOrganization().getName(), m.getRecipient().getFullName(),
					m.getRecipient().getOrganization().getName(), location, m.getSubject(), ViewMapper.local(e, m.getRequesterCheckedInAt()),
					ViewMapper.local(e, m.getRecipientCheckedInAt()), m.getBookedBy() == null ? "" : m.getBookedBy().getFullName(), m.getCancelReason());
		}
		AuditService.log(me, "export.meetings", "event", e.getId(), e.getName(), day == null ? "all days" : day);
		return csv.download("meetings" + (day == null ? "" : "-" + day) + ".csv");
	}

	/** ExportParticipants: everyone in the event. */
	public static Object exportParticipants(Call c) {
		Participant me = c.staff();
		Event e = me.getEvent();
		Csv csv = new Csv();
		csv.row("Name", "Email", "Type", "Title", "Company", "Country", "Booth", "Sectors of interest", "Business need", "LinkedIn", "Approval",
				"Registered", "Meetings", "Arrived", "Arrival marked by");
		for (Participant p : Daos.participants.byEvent(e.getId())) {
			csv.row(p.getFullName(), p.getEmail(), p.getType().name(), p.getTitle(), p.getOrganization().getName(), p.getCountry(),
					p.getOrganization().getBooth(), p.getInterests().stream().map(Category::getNameEn).collect(Collectors.joining("; ")),
					p.getBusinessNeed(), p.linkedinUrl(), p.getApproval().name(), ViewMapper.local(e, p.getRegisteredAt()),
					String.valueOf(Daos.meetings.countForParticipant(p.getId())), ViewMapper.local(e, p.getArrivedAt()), p.getArrivalMarkedBy());
		}
		AuditService.log(me, "export.participants", "event", e.getId(), e.getName(), null);
		return csv.download("participants.csv");
	}

	/** ExportSummary: the dashboard numbers of each event day. */
	public static Object exportSummary(Call c) {
		String lang = c.lang();
		Participant me = c.staff();
		Event e = me.getEvent();
		Csv csv = new Csv();
		csv.row("Day", "Planned", "Pending requests", "Acceptance rate %", "Held", "No-shows", "Cancelled", "Table occupancy %", "Participants",
				"Companies");
		for (LocalDate d : e.days()) {
			ReportService.Kpis k = ReportService.report(e, d, lang).kpis();
			csv.row(d.toString(), k.planned(), k.pendingRequests(), k.acceptanceRatePct(), k.completed(), k.noShows(), k.cancelled(),
					k.tableOccupancyPct(), k.participants(), k.companies());
		}
		AuditService.log(me, "export.summary", "event", e.getId(), e.getName(), null);
		return csv.download("summary.csv");
	}

	// ---------------------------------------------------------------- helpers

	private static Participant inEvent(Participant me, Long id) {
		Participant p = Daos.participants.get(id).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!p.getEvent().getId().equals(me.getEvent().getId())) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}

	/** The day asked for; none: today during the event, otherwise its first day. */
	private static LocalDate day(Event e, String day) {
		if (day == null || day.isBlank()) {
			LocalDate today = EventTime.localDate(e, App.now());
			return e.isEventDay(today) ? today : e.getStartDate();
		}
		try {
			return LocalDate.parse(day);
		} catch (DateTimeParseException ex) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}

	private static Map<String, Object> table(MeetingResource r) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", r.getId());
		out.put("code", r.getCode());
		out.put("zone", r.getZone());
		out.put("type", r.getType().name());
		out.put("capacity", r.getCapacity());
		return out;
	}
}
