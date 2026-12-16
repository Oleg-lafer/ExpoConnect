package com.leadspotting.expoconnect.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.ChatMessage;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;

/**
 * Notifications (spec 10): every meeting change creates an in-app notification for the people affected and queues an
 * email (see {@link EmailService}). A job sends reminders 24 hours and 30 minutes before confirmed meetings and warns
 * when a request is about to expire. Texts are in the recipient's language.
 */
public final class NotificationService {

	public static final Duration EXPIRY_WARNING = Duration.ofHours(2);

	private NotificationService() {
	}

	// ---------------------------------------------------------------- meeting changes

	public static void requestReceived(Meeting m) {
		if (m.isViaCompany()) {
			send(m.getRecipient(), "COMPANY_REQUEST", m, m.getRequester().getFullName(), m.getRecipient().getOrganization().getName());
		} else {
			send(m.getRecipient(), "REQUEST_RECEIVED", m, m.getRequester().getFullName(), null);
		}
	}

	// ---------------------------------------------------------------- group meetings

	public static void guestInvited(Meeting m, Participant guest, Participant by) {
		send(guest, "GUEST_INVITED", m, by.getFullName(), m.otherSideName(guest));
	}

	public static void guestAccepted(Meeting m, Participant guest) {
		for (Participant p : List.of(m.getRequester(), m.getRecipient())) {
			send(p, "GUEST_ACCEPTED", m, guest.getFullName(), null);
		}
	}

	/** A guest said no or left: the person who invited them is told. */
	public static void guestDeclined(Meeting m, Participant guest, Participant invitedBy, String reason) {
		send(invitedBy == null ? m.getRequester() : invitedBy, "GUEST_DECLINED", m, guest.getFullName(), reason == null || reason.isBlank() ? null : reason);
	}

	public static void guestRemoved(Meeting m, Participant guest, Participant by) {
		send(guest, "GUEST_REMOVED", m, by.getFullName(), null);
	}

	public static void guestTimeChanged(Meeting m, Participant guest, Participant by) {
		send(guest, "GUEST_TIME_CHANGED", m, by.getFullName(), null);
	}

	/** Everyone who still has the meeting in their calendar: both sides and the guests (invited or accepted). */
	private static List<Participant> everyone(Meeting m) {
		List<Participant> out = new ArrayList<>(List.of(m.getRequester(), m.getRecipient()));
		m.getGuests().forEach(g -> out.add(g.getParticipant()));
		return out;
	}

	private static List<Participant> attendees(Meeting m) {
		List<Participant> out = new ArrayList<>(List.of(m.getRequester(), m.getRecipient()));
		m.getGuests().stream().filter(MeetingGuest::isAccepted).forEach(g -> out.add(g.getParticipant()));
		return out;
	}

	public static void accepted(Meeting m, Participant by, boolean proposal) {
		send(m.counterpartOf(by), proposal ? "PROPOSAL_ACCEPTED" : "ACCEPTED", m, by.getFullName(), null);
	}

	public static void declined(Meeting m, Participant by, boolean keptOriginal) {
		send(m.counterpartOf(by), keptOriginal ? "PROPOSAL_DECLINED" : "DECLINED", m, by.getFullName(), m.getCancelReason());
	}

	public static void proposed(Meeting m, Participant by) {
		send(m.counterpartOf(by), "PROPOSAL", m, by.getFullName(), when(m, m.getProposedStartAt(), m.counterpartOf(by).getLocale()));
	}

	public static void moved(Meeting m, Participant by) {
		send(m.counterpartOf(by), "REQUEST_MOVED", m, by.getFullName(), null);
	}

	/** Cancelled by one side (the other is told) or by staff (both are told). */
	public static void cancelled(Meeting m, Participant by) {
		for (Participant p : everyone(m)) {
			if (!p.getId().equals(by.getId())) {
				send(p, "CANCELLED", m, by.getFullName(), m.getCancelReason());
			}
		}
	}

	/** The table changed (staff, a bigger table for guests, or a waiting meeting got one: {@code by} null). */
	public static void locationChanged(Meeting m, Participant by) {
		String code = m.getResource() != null ? m.getResource().getCode() : m.getLocationLabel();
		for (Participant p : attendees(m)) {
			send(p, by == null ? "TABLE_ASSIGNED" : "LOCATION_CHANGED", m, by == null ? null : by.getFullName(), code);
		}
	}

	/** Staff booked a meeting for two people (confirmed right away, or sent as a request from the first). */
	public static void bookedOnBehalf(Meeting m, Participant staff, boolean confirmed) {
		if (confirmed) {
			send(m.getRequester(), "BOOKED_FOR_YOU", m, m.getRecipient().getFullName(), staff.getFullName());
			send(m.getRecipient(), "BOOKED_FOR_YOU", m, m.getRequester().getFullName(), staff.getFullName());
		} else {
			send(m.getRequester(), "REQUEST_SENT_FOR_YOU", m, m.getRecipient().getFullName(), staff.getFullName());
			requestReceived(m);
		}
	}

	public static void expired(Meeting m) {
		send(m.getRequester(), "EXPIRED", m, m.getRecipient().getFullName(), null);
	}

	// ---------------------------------------------------------------- registrations

	/** A self-registration waits for approval: tell the event's organizers. */
	public static void registrationReceived(Participant p) {
		for (Participant organizer : Daos.participants.byEventAndType(p.getEvent().getId(), ParticipantType.ORGANIZER)) {
			if (organizer.isApproved() && !organizer.getId().equals(p.getId())) {
				send(organizer, "NEW_REGISTRATION", null, p.getFullName(), p.getOrganization().getName());
			}
		}
	}

	public static void registrationDecided(Participant p, Participant organizer) {
		boolean approved = p.getApproval() == ApprovalStatus.APPROVED;
		send(p, approved ? "REGISTRATION_APPROVED" : "REGISTRATION_REJECTED", null, p.getEvent().getName(), approved ? null : p.getRejectionReason());
	}

	// ---------------------------------------------------------------- reminders

	/** Every minute: reminders 24 h and 30 min before confirmed meetings; "expires soon" for open requests. */
	public static void reminders() {
		Db.tx(() -> {
			Instant now = App.now();
			EnumSet<MeetingStatus> agreed = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN);
			for (Meeting m : Daos.meetings.startingBetween(agreed, now, now.plus(Duration.ofMinutes(30)))) {
				if (!m.isReminded30m()) {
					m.setReminded30m(true);
					m.setReminded24h(true);
					Daos.meetings.update(m);
					attendees(m).forEach(p -> send(p, "REMINDER_30M", m, m.otherSideName(p), null));
				}
			}
			for (Meeting m : Daos.meetings.startingBetween(EnumSet.of(MeetingStatus.CONFIRMED), now.plus(Duration.ofMinutes(30)),
					now.plus(Duration.ofHours(24)))) {
				if (!m.isReminded24h()) {
					m.setReminded24h(true);
					Daos.meetings.update(m);
					attendees(m).forEach(p -> send(p, "REMINDER_24H", m, m.otherSideName(p), null));
				}
			}
			// "How was it?" once a meeting is over (spec 10.2): rate it and note the lead
			for (Meeting m : Daos.meetings.endingBetween(EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED),
					now.minus(Duration.ofHours(6)), now)) {
				if (!m.isFeedbackAsked()) {
					m.setFeedbackAsked(true);
					Daos.meetings.update(m);
					attendees(m).forEach(p -> send(p, "RATE_MEETING", m, m.otherSideName(p), null));
				}
			}
			// follow-ups that are due (spec 12.1), to whoever the lead is assigned to
			for (MeetingNote n : Daos.notes.followUpsDue(LocalDate.now(App.clock()).plusDays(1))) {
				Meeting m = n.getMeeting();
				if (!n.getLeadStatus().isOpen() || n.getFollowUpDate().isAfter(EventTime.localDate(m.getEvent(), now))) {
					continue;
				}
				n.setFollowUpReminded(true);
				Daos.notes.update(n);
				send(n.getAssignee(), "FOLLOW_UP_DUE", m, m.otherSideName(n.getOwner()), n.getFollowUp());
			}
			for (Meeting m : Daos.meetings.expiringBetween(MeetingStatus.OPEN, now, now.plus(EXPIRY_WARNING))) {
				Participant awaiting = m.awaiting();
				if (!m.isExpiryWarned() && awaiting != null) {
					m.setExpiryWarned(true);
					Daos.meetings.update(m);
					send(awaiting, "EXPIRING", m, m.counterpartOf(awaiting).getFullName(), when(m, m.getExpiresAt(), awaiting.getLocale()));
				}
			}
		});
	}

	// ---------------------------------------------------------------- texts

	/** The notification line in the reader's language, e.g. "Rana Haddad accepted your meeting on Wed 18 Nov 10:30". */
	public static String text(Notification n, String lang) {
		return Messages.get(lang, "notif." + n.getType(), params(n.getMeeting(), n.getActorName(), n.getDetail(), lang));
	}

	// ---------------------------------------------------------------- preferences (spec 10.2: by the user's consent)

	/** Every notification type belongs to one category people can switch off for email and for push. */
	public static final List<String> CATEGORIES = List.of("requests", "answers", "changes", "reminders", "messages", "registrations", "summary");

	public static String categoryOf(String type) {
		return switch (type) {
			case "REQUEST_RECEIVED", "COMPANY_REQUEST", "GUEST_INVITED", "EXPIRING", "REQUEST_SENT_FOR_YOU" -> "requests";
			case "ACCEPTED", "DECLINED", "PROPOSAL", "PROPOSAL_ACCEPTED", "PROPOSAL_DECLINED", "GUEST_ACCEPTED", "GUEST_DECLINED" -> "answers";
			case "REMINDER_24H", "REMINDER_30M", "RATE_MEETING", "FOLLOW_UP_DUE" -> "reminders";
			case "NEW_MESSAGE", "CHAT_REPORT" -> "messages";
			case "NEW_REGISTRATION", "REGISTRATION_APPROVED", "REGISTRATION_REJECTED" -> "registrations";
			case "DAILY_SUMMARY" -> "summary";
			default -> "changes";
		};
	}

	/** Categories switched off for email; by default chat messages are not emailed (they'd be too many). */
	public static Set<String> mutedEmail(Participant p) {
		return p.getMutedEmail() == null ? Set.of("messages") : split(p.getMutedEmail());
	}

	public static Set<String> mutedPush(Participant p) {
		return p.getMutedPush() == null ? Set.of() : split(p.getMutedPush());
	}

	private static Set<String> split(String s) {
		Set<String> out = new LinkedHashSet<>();
		for (String x : s.split(",")) {
			if (!x.isBlank()) {
				out.add(x.trim());
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- chat

	/**
	 * A new chat message: one in-app notification per sender at a time — no new one while the previous one from the
	 * same person is still unread and recent.
	 */
	public static void newMessage(Participant to, Participant from, String preview) {
		Instant since = App.now().minus(Duration.ofMinutes(15));
		boolean pending = Daos.notifications.byRecipient(to.getId(), 30).stream()
				.anyMatch(n -> "NEW_MESSAGE".equals(n.getType()) && from.getFullName().equals(n.getActorName()) && n.getReadAt() == null
						&& n.getCreatedAt().isAfter(since));
		if (!pending) {
			send(to, "NEW_MESSAGE", null, from.getFullName(), preview);
		}
	}

	/** A participant reported a chat message: the event's staff are told (they review it on Operations). */
	public static void chatReported(ChatMessage m) {
		Long eventId = m.getConversation().getEvent().getId();
		for (ParticipantType t : List.of(ParticipantType.ORGANIZER, ParticipantType.COORDINATOR)) {
			for (Participant staff : Daos.participants.byEventAndType(eventId, t)) {
				if (staff.isApproved()) {
					send(staff, "CHAT_REPORT", null, m.getReportedBy().getFullName(), m.getSender().getFullName());
				}
			}
		}
	}

	// ---------------------------------------------------------------- "your day" summary (spec 10.2 "daily summary")

	/**
	 * Every morning of an event day (from 07:30 event time), each participant gets one summary: today's meetings
	 * and where, requests waiting for them, and follow-ups due. Nothing is sent when there's nothing to say.
	 */
	public static void dailySummaries() {
		Db.tx(() -> {
			Instant now = App.now();
			Map<Long, List<Participant>> byEvent = new HashMap<>();
			for (Participant p : Daos.participants.all()) {
				if (p.isApproved() && !p.getType().isStaff() && !mutedEmail(p).contains("summary")) {
					byEvent.computeIfAbsent(p.getEvent().getId(), k -> new ArrayList<>()).add(p);
				}
			}
			for (List<Participant> people : byEvent.values()) {
				Event e = people.get(0).getEvent();
				ZonedDateTime local = EventTime.local(e, now);
				LocalDate today = local.toLocalDate();
				if (!e.isEventDay(today) || local.toLocalTime().isBefore(LocalTime.of(7, 30)) || local.getHour() >= 12) {
					continue;
				}
				for (Participant p : people) {
					if (today.equals(p.getLastSummaryDate())) {
						continue;
					}
					p.setLastSummaryDate(today);
					Daos.participants.update(p);
					summary(p, today);
				}
			}
		});
	}

	/** Builds and sends one person's summary for a day; returns its text (null when there was nothing to say). */
	public static String summary(Participant p, LocalDate day) {
		Event e = p.getEvent();
		String lang = p.getLocale();
		List<Meeting> todays = Daos.meetings.forParticipantBetween(p.getId(), EventTime.midnight(e, day), EventTime.midnight(e, day.plusDays(1)))
				.stream().filter(m -> m.occupiesSlot() && m.attends(p)).toList();
		long waiting = Daos.meetings.forParticipant(p.getId()).stream().filter(m -> {
			Participant a = m.awaiting();
			return (a != null && a.getId().equals(p.getId())) || m.guest(p).map(g -> !g.isAccepted() && !m.getStatus().isFinal()).orElse(false);
		}).count();
		long due = Daos.notes.mine(p.getId()).stream().filter(n -> LeadService.isDue(n, day)).count();
		if (todays.isEmpty() && waiting == 0 && due == 0) {
			return null;
		}
		StringBuilder body = new StringBuilder();
		body.append(Messages.get(lang, "mail.hello", Map.of("name", p.getFullName()))).append("\n\n");
		body.append(Messages.get(lang, "summary.meetings", Map.of("n", todays.size()))).append("\n");
		for (Meeting m : todays) {
			String where = m.getResource() != null ? Messages.get(lang, "location.table", Map.of("code", m.getResource().getCode()))
					: m.getLocationLabel() != null ? Messages.get(lang, "location.booth", Map.of("code", m.getLocationLabel())) : "";
			body.append("  • ").append(EventTime.hhmm(e, m.getStartAt())).append("–").append(EventTime.hhmm(e, m.getEndAt())).append("  ")
					.append(m.otherSideName(p)).append(where.isEmpty() ? "" : "  (" + where + ")").append("\n");
		}
		if (waiting > 0) {
			body.append("\n").append(Messages.get(lang, "summary.waiting", Map.of("n", waiting))).append("\n");
		}
		if (due > 0) {
			body.append(Messages.get(lang, "summary.followUps", Map.of("n", due))).append("\n");
		}
		body.append("\n").append(Messages.get(lang, "mail.open")).append(": ").append(EmailService.link("/home.html"));
		body.append("\n\n— ").append(e.getName()).append(" · ExpoConnect B2B");
		String line = Messages.get(lang, "notif.DAILY_SUMMARY", Map.of("detail", todays.size(), "name", waiting));
		Daos.notifications.insert(new Notification(p, "DAILY_SUMMARY", null, String.valueOf(waiting), String.valueOf(todays.size()), App.now()));
		if (p.getEmail() != null && !p.getEmail().isBlank()) {
			EmailService.queue(p.getEmail(), Messages.get(lang, "summary.subject", Map.of("event", e.getName())), body.toString(), e.getId());
		}
		PushService.notify(p.getId());
		return line;
	}

	private static void send(Participant to, String type, Meeting m, String actorName, String detail) {
		if (to == null) {
			return;
		}
		// a rejected registration hears nothing more about the event (meetings, reminders, chat), only the decision itself
		if (to.getApproval() == ApprovalStatus.REJECTED && !type.startsWith("REGISTRATION_")) {
			return;
		}
		Notification n = Daos.notifications.insert(new Notification(to, type, m, actorName, detail, App.now()));
		String category = categoryOf(type);
		if (!mutedPush(to).contains(category)) {
			PushService.notify(to.getId());
		}
		if (to.getEmail() == null || to.getEmail().isBlank() || mutedEmail(to).contains(category)) {
			return;
		}
		String lang = to.getLocale();
		String line = text(n, lang);
		StringBuilder body = new StringBuilder();
		body.append(Messages.get(lang, "mail.hello", Map.of("name", to.getFullName()))).append("\n\n").append(line).append("\n");
		if (m != null) {
			Instant start = m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && m.getProposedStartAt() != null ? m.getProposedStartAt() : m.getStartAt();
			body.append("\n").append(Messages.get(lang, "mail.when")).append(": ").append(when(m, start, lang));
			String where = m.getResource() != null ? Messages.get(lang, "location.table", Map.of("code", m.getResource().getCode())) + " · " + m.getResource().getZone()
					: m.getLocationLabel() != null ? Messages.get(lang, "location.booth", Map.of("code", m.getLocationLabel())) : null;
			if (where != null) {
				body.append("\n").append(Messages.get(lang, "mail.where")).append(": ").append(where);
			}
			if (m.getSubject() != null) {
				body.append("\n").append(Messages.get(lang, "mail.subject")).append(": ").append(m.getSubject());
			}
		}
		String path = "RATE_MEETING".equals(type) || "FOLLOW_UP_DUE".equals(type) ? "/leads.html"
				: m != null ? "/meetings.html" : type.startsWith("NEW_REGISTRATION") ? "/admin.html" : "/home.html";
		body.append("\n\n").append(Messages.get(lang, "mail.open")).append(": ").append(EmailService.link(path));
		body.append("\n\n— ").append(to.getEvent().getName()).append(" · ExpoConnect B2B");
		EmailService.queue(to.getEmail(), line, body.toString(), to.getEvent().getId());
	}

	private static Map<String, Object> params(Meeting m, String actorName, String detail, String lang) {
		Map<String, Object> p = new HashMap<>();
		p.put("name", actorName == null ? "" : actorName);
		p.put("detail", detail == null ? "" : detail);
		p.put("when", m == null ? "" : when(m, m.getStartAt(), lang));
		p.put("reasonSuffix", detail == null || detail.isBlank() ? "" : " (" + detail + ")");
		return p;
	}

	static String when(Meeting m, Instant at, String lang) {
		if (at == null) {
			return "";
		}
		Locale locale = "he".equals(lang) ? Locale.forLanguageTag("he-IL") : Locale.UK;
		return EventTime.local(m.getEvent(), at).format(DateTimeFormatter.ofPattern("EEE d MMM HH:mm", locale));
	}
}
