package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.AuditEntry;
import com.leadspotting.expoconnect.model.Conversation;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.UserAccount;

/**
 * Privacy tools (spec 17.2, GDPR / Israeli privacy law): download everything stored about me, and delete my account.
 * Deleting cancels my upcoming meetings (the other side is told), removes my notes, chats, marks and searches, and
 * anonymizes my event profiles — past meetings stay in organizers' totals as "Deleted user".
 */
public final class PrivacyService {

	private PrivacyService() {
	}


	public static final String DELETED = "Deleted user";


	/** Everything stored about the signed-in person, as one JSON document. */
	public static Map<String, Object> export(SignedInUser user) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("exportedAt", App.now().toString());
		UserAccount a = user.accountId() == null ? null : Daos.accounts.get(user.accountId()).orElse(null);
		if (a != null) {
			Map<String, Object> acc = new LinkedHashMap<>();
			acc.put("email", a.getEmail());
			acc.put("name", a.getDisplayName());
			acc.put("createdAt", str(a.getCreatedAt()));
			acc.put("lastLoginAt", str(a.getLastLoginAt()));
			acc.put("googleLinked", a.getGoogleSubject() != null);
			acc.put("passwordSet", a.getPasswordHash() != null);
			acc.put("emailVerified", a.isEmailVerified());
			acc.put("twoFactor", a.isTotpEnabled());
			acc.put("termsAcceptedAt", str(a.getTermsAcceptedAt()));
			acc.put("newsEmails", a.isMarketingOptIn());
			out.put("account", acc);
			out.put("signIns", Daos.audit.byActorAccount(a.getId()).stream().filter(x -> x.getAction().startsWith("auth."))
					.limit(200).map(x -> Map.of("at", x.getAt().toString(), "how", x.getDetails() == null ? "" : x.getDetails(), "ip",
							x.getIp() == null ? "" : x.getIp())).toList());
		}
		List<Map<String, Object>> profiles = new ArrayList<>();
		for (Participant p : profilesOf(user)) {
			profiles.add(profile(p));
		}
		out.put("eventProfiles", profiles);
		return out;
	}

	private static Map<String, Object> profile(Participant p) {
		Event e = p.getEvent();
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("event", e.getName());
		m.put("fullName", p.getFullName());
		m.put("title", p.getTitle());
		m.put("email", p.getEmail());
		m.put("type", p.getType().name());
		m.put("company", p.getOrganization().getName());
		m.put("country", p.getCountry());
		m.put("languages", p.getLanguages());
		m.put("businessNeed", p.getBusinessNeed());
		m.put("linkedinUsername", p.getLinkedinUsername());
		m.put("interests", p.getInterests().stream().map(c -> c.getNameEn()).toList());
		m.put("approval", p.getApproval().name());
		m.put("registeredAt", str(p.getRegisteredAt()));
		m.put("companyAdmin", p.isCompanyAdmin());
		m.put("meetings", Daos.meetings.forParticipant(p.getId()).stream().map(x -> {
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("start", EventTime.local(e, x.getStartAt()).toString());
			r.put("end", EventTime.local(e, x.getEndAt()).toString());
			r.put("with", x.otherSideName(p));
			r.put("status", x.getStatus().name());
			r.put("subject", x.getSubject());
			r.put("message", x.getRequester().getId().equals(p.getId()) ? x.getMessage() : null);
			return r;
		}).toList());
		m.put("notes", Daos.notes.mine(p.getId()).stream().filter(n -> n.getOwner().getId().equals(p.getId())).map(n -> {
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("meetingStart", EventTime.local(e, n.getMeeting().getStartAt()).toString());
			r.put("with", n.getMeeting().otherSideName(p));
			r.put("rating", n.getRating());
			r.put("interest", n.getInterest() == null ? null : n.getInterest().name());
			r.put("notes", n.getNotes());
			r.put("followUp", n.getFollowUp());
			r.put("followUpDate", n.getFollowUpDate() == null ? null : n.getFollowUpDate().toString());
			r.put("leadStatus", n.getLeadStatus().name());
			r.put("estimatedValue", n.getEstimatedValue());
			return r;
		}).toList());
		m.put("messages", Daos.chatMessages.involving(p.getId()).stream().map(x -> Map.of("at", x.getSentAt().toString(), "from",
				x.getSender().getFullName(), "to", x.getConversation().other(x.getSender()).getFullName(), "text", x.isHidden() ? "" : x.getBody()))
				.toList());
		m.put("notifications", Daos.notifications.byRecipient(p.getId(), (500)).stream()
				.map(n -> Map.of("at", n.getCreatedAt().toString(), "type", n.getType())).toList());
		m.put("favoritesAndHidden", Daos.marks.byOwner(p.getId()).stream().map(x -> Map.of("person", x.getTarget().getFullName(), "mark",
				x.getKind().name())).toList());
		m.put("savedSearches", Daos.savedSearches.byOwner(p.getId()).stream().map(x -> Map.of("name", x.getName(), "query",
				x.getQuery())).toList());
		m.put("profileViewsReceived", Daos.profileViews.byViewedIn(List.of(p.getId())).size());
		return m;
	}

	/**
	 * Deletes the signed-in account (confirm must be "DELETE"). Super-admins who still own events must hand them over
	 * first; fictional demo people can't be deleted.
	 */
	public static void deleteAccount(SignedInUser user, String confirm) {
		if (!"DELETE".equals(confirm)) {
			throw ApiException.badRequest("confirmDelete");
		}
		if ("demo".equals(user.method())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "demoAccount");
		}
		UserAccount a = Daos.accounts.get(user.accountId() == null ? -1L : user.accountId())
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		if (!Daos.events.byOwner(a.getId()).isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "ownsEvents");
		}
		Instant now = App.now();
		for (Participant p : Daos.participants.byAccount(a.getId())) {
			AuditService.log(p, "privacy.deleteAccount", "participant", p.getId(), null, null);
			for (Meeting m : Daos.meetings.forParticipant(p.getId())) {
				boolean upcoming = m.getEndAt().isAfter(now) && (MeetingStatus.OPEN.contains(m.getStatus()) || m.occupiesSlot());
				boolean cancellable = m.involves(p) ? m.getStatus().canMoveTo(MeetingStatus.CANCELLED)
						: m.guest(p).isPresent() && !m.getStatus().isFinal();
				if (upcoming && cancellable) {
					SchedulingService.cancel(p, m.getId(), "Account deleted"); // the other side is told; a guest just leaves
				}
			}
			for (MeetingNote n : Daos.notes.mine(p.getId())) {
				if (n.getOwner().getId().equals(p.getId())) {
					Daos.notes.delete(n);
				} else {
					n.setAssignee(n.getOwner());
					Daos.notes.update(n);
				}
			}
			for (Conversation c : Daos.conversations.mine(p.getId())) {
				Daos.chatMessages.deleteAll(Daos.chatMessages.byConversation(c.getId(), Integer.MAX_VALUE));
				Daos.conversations.delete(c);
			}
			Daos.marks.deleteAll(Daos.marks.byOwner(p.getId()));
			Daos.marks.deleteAll(Daos.marks.byTarget(p.getId()));
			Daos.savedSearches.deleteAll(Daos.savedSearches.byOwner(p.getId()));
			Daos.profileViews.deleteAll(Daos.profileViews.byViewerOrViewed(p.getId(), p.getId()));
			Daos.pushSubscriptions.deleteAll(Daos.pushSubscriptions.byParticipant(p.getId()));
			Daos.notifications.byRecipient(p.getId(), Integer.MAX_VALUE).forEach(Daos.notifications::delete);
			anonymize(p);
		}
		Daos.authTokens.deleteAll(Daos.authTokens.byAccount(a.getId()));
		for (AuditEntry e : Daos.audit.byActorAccount(a.getId())) {
			// keep the security trail, without the person's name or email
			Daos.audit.save(new AuditEntry(e.getEventId(), null, e.getActorParticipantId(), DELETED + " #" + a.getId(), e.getAction(), e.getTargetType(),
					e.getTargetId(), e.getTargetName() != null && e.getTargetName().equals(a.getEmail()) ? null : e.getTargetName(), e.getDetails(), null,
					e.getAt()));
			Daos.audit.delete(e);
		}
		com.leadspotting.expoconnect.auth.Sessions.deleteForAccount(a.getId()); // signed out everywhere
		Daos.accounts.delete(a);
	}

	private static void anonymize(Participant p) {
		p.setFullName(DELETED);
		p.setTitle(null);
		p.setEmail(null);
		p.setLinkedinUsername(null);
		p.setBusinessNeed(null);
		p.setCountry(null);
		p.setInviteCode(null);
		p.setCalendarToken(null);
		p.setAccount(null);
		p.setCompanyAdmin(false);
		p.setApproval(ApprovalStatus.REJECTED); // hidden from everyone
		p.setRejectionReason(null);
		p.getInterests().clear();
		p.setFeaturedOrder(null);
		Daos.participants.update(p);
		Daos.participants.saveInterests(p);
		com.leadspotting.expoconnect.dao.Stores.deleteGoogleToken(p.getId()); // calendar access ends too
	}

	private static List<Participant> profilesOf(SignedInUser user) {
		if (user.accountId() != null) {
			return Daos.participants.byAccount(user.accountId());
		}
		return user.participantId() == null ? List.of() : Daos.participants.get(user.participantId()).stream().toList();
	}

	private static String str(Instant i) {
		return i == null ? null : i.toString();
	}
}
