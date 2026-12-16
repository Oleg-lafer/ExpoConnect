package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.Map;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.ReportService;
import com.leadspotting.expoconnect.web.Call;

/**
 * Super-admins: their events, creating a new event (with its sign-up link), and "entering" an event — switching this
 * sign-in to their organizer seat there, so every organizer screen works for it.
 */
public final class SuperAdminCommands {

	private SuperAdminCommands() {
	}

	/** GetMyEvents: the events I own, newest first, with their numbers side by side. */
	public static Object mine(Call c) {
		SignedInUser admin = c.requireSuperAdmin();
		return Daos.events.byOwner(admin.accountId()).stream().map(e -> view(e, admin, c.lang())).toList();
	}

	/**
	 * CreateEvent, Data {name, nameHe, startDate, endDate, venue, city, country, timezone}: a new event in DRAFT; this
	 * sign-in moves to my organizer seat in it. Answers the event, plus {next: "event.html"}.
	 */
	public static Object create(Call c) {
		SignedInUser admin = c.requireSuperAdmin();
		UserAccount owner = AccountService.account(admin.accountId());
		Event e = EventSetupService.createEvent(owner, c.data(EventSetupService.NewEvent.class));
		Participant seat = EventSetupService.seatFor(e, owner);
		AuditService.log(admin, e.getId(), "event.create", "event", e.getId(), e.getName(), e.getStartDate() + " – " + e.getEndDate());
		moveTo(c, admin, seat);
		Map<String, Object> out = view(e, admin, c.lang());
		out.put("next", "event.html");
		return out;
	}

	/** EnterEvent id: open one of my events (this sign-in moves to my organizer seat there). Answers {next: "admin.html"}. */
	public static Object enter(Call c) {
		SignedInUser admin = c.requireSuperAdmin();
		Event e = owned(c.id("id"), admin);
		Participant seat = EventSetupService.seatFor(e, AccountService.account(admin.accountId()));
		moveTo(c, admin, seat);
		return Map.of("next", "admin.html");
	}

	/** FindEventOrganizerAccount eventId, email: find an existing account for a managed event. */
	public static Object findOrganizerAccount(Call c) {
		owned(c.id("eventId"), c.requireSuperAdmin());
		UserAccount account = Daos.accounts.byEmail(AccountService.validEmail(c.str("email")))
				.orElseThrow(() -> ApiException.notFound("Account"));
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("accountId", account.getId());
		result.put("name", account.getDisplayName());
		result.put("email", account.getEmail());
		result.put("emailVerified", account.isEmailVerified());
		return result;
	}

	/** AssignEventOrganizer eventId, accountId: grant organizer access to an existing account. */
	public static Object assignOrganizer(Call c) {
		SignedInUser admin = c.requireSuperAdmin();
		Event event = owned(c.id("eventId"), admin);
		UserAccount account = Daos.accounts.lock(c.id("accountId")).orElseThrow(() -> ApiException.notFound("Account"));
		var assignment = EventSetupService.assignOrganizer(event, account);
		Participant participant = assignment.participant();
		if (assignment.changed()) {
			AuditService.log(admin, event.getId(), "event.assignOrganizer", "participant", participant.getId(),
					participant.getFullName(), "accountId=" + account.getId());
		}
		return Map.of("eventId", event.getId(), "accountId", account.getId(), "participantId", participant.getId(),
				"type", participant.getType().name(), "approval", participant.getApproval().name());
	}

	private static void moveTo(Call c, SignedInUser admin, Participant seat) {
		SignedInUser user = AccountService.switchTo(admin, seat.getId());
		Sessions.setParticipant(c.token(), user.participantId());
	}

	private static Event owned(Long id, SignedInUser admin) {
		Event e = Daos.events.get(id).orElseThrow(() -> ApiException.notFound("Event"));
		if (e.getOwner() == null || !e.getOwner().getId().equals(admin.accountId())) {
			throw ApiException.notFound("Event");
		}
		return e;
	}

	private static Map<String, Object> view(Event e, SignedInUser admin, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", e.getId());
		m.put("name", "he".equals(lang) && e.getNameHe() != null ? e.getNameHe() : e.getName());
		m.put("venue", "he".equals(lang) && e.getVenueHe() != null ? e.getVenueHe() : e.getVenue());
		m.put("city", "he".equals(lang) && e.getCityHe() != null ? e.getCityHe() : e.getCity());
		m.put("startDate", e.getStartDate().toString());
		m.put("endDate", e.getEndDate().toString());
		m.put("status", e.getStatus().name());
		m.put("slug", e.getSlug());
		m.put("signupLink", EmailService.link("/index.html?event=" + e.getSlug()));
		m.put("participants", Daos.participants.countByEvent(e.getId()));
		m.put("pending", Daos.participants.countByEventAndApproval(e.getId(), ApprovalStatus.PENDING));
		m.put("meetings", Daos.meetings.countByEvent(e.getId()));
		// side-by-side comparison of my events (spec 19.1, 4.2)
		ReportService.Insights i = ReportService.insights(e, lang);
		m.put("agreed", i.agreed());
		m.put("acceptancePct", i.acceptancePct());
		m.put("held", i.held());
		m.put("noShowPct", i.noShowPct());
		m.put("averageRating", i.averageRating());
		m.put("companies", i.companies());
		m.put("brandColor", e.getBrandColor());
		m.put("logoUrl", ViewMapper.eventLogoUrl(e));
		m.put("current", admin.participantId() != null
				&& Daos.participants.get(admin.participantId()).map(p -> p.getEvent().getId().equals(e.getId())).orElse(false));
		return m;
	}
}
