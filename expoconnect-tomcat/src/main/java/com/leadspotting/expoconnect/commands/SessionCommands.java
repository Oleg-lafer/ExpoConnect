package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.Map;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.LinkedIn;
import com.leadspotting.expoconnect.web.Call;

/** The signed-in user ("me"). */
public final class SessionCommands {

	private SessionCommands() {
	}

	/**
	 * GetMe [event]: who is signed in. Without an event profile, {@code registration: "REQUIRED"} (or a super-admin who
	 * hasn't opened an event). {@code approval} says whether the organizer has let them in yet; {@code events} lists every
	 * event the account has joined.
	 */
	public static Object me(Call c) {
		String lang = c.lang();
		SignedInUser user = c.requireUser();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("account", account(user));
		out.put("events", AccountService.memberships(user).stream().map(p -> membership(p, user, lang)).toList());
		if (user.participantId() == null) {
			Event e;
			try {
				e = AccountService.event(c.str("event"));
			} catch (ApiException ex) {
				e = null;
			}
			out.put("participant", null);
			out.put("registration", "REQUIRED");
			out.put("organizerEmail", AccountService.isOrganizerEmail(user.email()));
			out.put("event", e == null ? null : ViewMapper.event(e, Daos.categories.byEvent(e.getId()), lang));
			return out;
		}
		Participant me = c.me();
		out.put("participant", ViewMapper.person(me, lang));
		out.put("registration", "DONE");
		out.put("approval", me.getApproval().name());
		out.put("rejectionReason", me.getRejectionReason());
		out.put("profileComplete", me.hasInterests() || me.getType().isStaff());
		out.put("event", ViewMapper.event(me.getEvent(), Daos.categories.byEvent(me.getEvent().getId()), lang));
		out.put("google", Map.of("enabled", com.leadspotting.expoconnect.integration.GoogleCalendarService.isEnabled(),
				"connected", com.leadspotting.expoconnect.integration.GoogleCalendarService.isConnected(me.getId())));
		if (me.getApproval() == ApprovalStatus.REJECTED) {
			return out; // nothing more about the event
		}
		ParticipationPackage pkg = me.getParticipationPackage();
		if (pkg != null) {
			Map<String, Object> pk = new LinkedHashMap<>();
			pk.put("name", pkg.name(lang));
			pk.put("maxRequests", pkg.getMaxRequests());
			pk.put("requestsSent", Daos.packages.requestsSent(me.getId()));
			pk.put("maxMeetingsPerDay", pkg.getMaxMeetingsPerDay());
			pk.put("sponsored", pkg.isSponsored());
			pk.put("color", pkg.getColor());
			out.put("package", pk);
		}
		out.put("chatUnread", com.leadspotting.expoconnect.service.ChatService.unread(me));
		return out;
	}

	/** SetLinkedin username: set or clear the LinkedIn username (a full profile URL works too). */
	public static Object setLinkedin(Call c) {
		Participant me = c.me();
		me.setLinkedinUsername(LinkedIn.normalizeUsername(c.str("username")));
		Daos.participants.update(me);
		return ViewMapper.person(me, c.lang());
	}

	private static Map<String, Object> account(SignedInUser user) {
		UserAccount a = AccountService.account(user.accountId());
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("email", user.email());
		out.put("method", user.method());
		out.put("name", a == null ? null : a.getDisplayName());
		out.put("picture", a == null ? null : a.getPictureUrl());
		out.put("hasPassword", a != null && a.getPasswordHash() != null);
		out.put("hasGoogle", a != null && a.getGoogleSubject() != null);
		out.put("emailVerified", a != null && a.isEmailVerified());
		out.put("superAdmin", user.superAdmin());
		return out;
	}

	private static Map<String, Object> membership(Participant p, SignedInUser user, String lang) {
		Event e = p.getEvent();
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("participantId", p.getId());
		m.put("eventId", e.getId());
		m.put("eventName", "he".equals(lang) && e.getNameHe() != null ? e.getNameHe() : e.getName());
		m.put("startDate", e.getStartDate().toString());
		m.put("endDate", e.getEndDate().toString());
		m.put("type", p.getType().name());
		m.put("approval", p.getApproval().name());
		m.put("current", p.getId().equals(user.participantId()));
		return m;
	}
}
