package com.leadspotting.expoconnect.commands;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.EmailMessage;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.NotificationService;
import com.leadspotting.expoconnect.web.Call;

/** The personal home page (next meetings, requests waiting for me, quick stats), notifications (the bell) and the email outbox. */
public final class HomeCommands {

	private HomeCommands() {
	}

	/** GetDashboard: spec 14.2 #1. */
	public static Object dashboard(Call c) {
		Participant me = c.me();
		Instant now = App.now();
		LocalDate today = EventTime.localDate(me.getEvent(), now);
		List<Meeting> mine = Daos.meetings.forParticipant(me.getId());
		List<Meeting> upcoming = mine.stream().filter(MeetingCommands.tabs(now).get("upcoming")).filter(m -> m.attends(me))
				.sorted(Comparator.comparing(Meeting::getStartAt)).toList();
		// requests waiting for my answer, and invitations to join someone else's meeting
		List<Meeting> awaitingMe = mine.stream().filter(m -> m.involves(me) ? m.awaiting() != null && m.awaiting().getId().equals(me.getId())
				: m.guest(me).map(g -> !g.isAccepted()).orElse(false) && !m.getStatus().isFinal() && m.getStartAt().isAfter(now))
				.sorted(Comparator.comparing(Meeting::getStartAt)).toList();
		long sentPending = mine.stream().filter(m -> m.involves(me) && m.awaiting() != null && !m.awaiting().getId().equals(me.getId())).count();
		long todayCount = upcoming.stream().filter(m -> EventTime.localDate(me.getEvent(), m.getStartAt()).equals(today)).count();
		long held = mine.stream().filter(m -> m.getStatus() == MeetingStatus.COMPLETED || m.getStatus() == MeetingStatus.CHECKED_IN).count();
		Map<String, Object> stats = new LinkedHashMap<>();
		stats.put("upcoming", upcoming.size());
		stats.put("today", todayCount);
		stats.put("awaitingMe", awaitingMe.size());
		stats.put("sentPending", sentPending);
		stats.put("held", held);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("stats", stats);
		out.put("next", upcoming.stream().limit(5).map(m -> ViewMapper.meeting(m, me, c.lang())).toList());
		out.put("awaitingMe", awaitingMe.stream().limit(5).map(m -> ViewMapper.meeting(m, me, c.lang())).toList());
		return out;
	}

	// ---------------------------------------------------------------- notifications

	/** GetNotifications [limit]: unread count and the newest notifications. */
	public static Object notifications(Call c) {
		Participant me = c.me();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("unread", Daos.notifications.countUnread(me.getId()));
		out.put("items", Daos.notifications.byRecipient(me.getId(), Math.max(1, Math.min(c.integer("limit", 20), 100))).stream()
				.map(n -> notification(n, c.lang())).toList());
		return out;
	}

	/** MarkAllNotificationsRead. */
	public static Object readAll(Call c) {
		Daos.notifications.markAllRead(c.me().getId(), App.now());
		return Map.of("unread", 0);
	}

	/** MarkNotificationRead id. */
	public static Object read(Call c) {
		Participant me = c.me();
		Notification n = Daos.notifications.get(c.id("id")).filter(x -> x.getRecipient().getId().equals(me.getId()))
				.orElseThrow(() -> ApiException.notFound("Notification"));
		if (n.getReadAt() == null) {
			n.setReadAt(App.now());
			Daos.notifications.update(n);
		}
		return Map.of("unread", Daos.notifications.countUnread(me.getId()));
	}

	/**
	 * GetOutbox [limit] (super-admins): emails of their events. Account emails (verification, password reset) contain
	 * one-time links, so they are only listed while demo mode is on (no real SMTP to deliver them).
	 */
	public static Object outbox(Call c) {
		SignedInUser admin = c.requireSuperAdmin();
		Set<Long> mine = Daos.events.byOwner(admin.accountId()).stream().map(Event::getId).collect(Collectors.toSet());
		boolean demo = AccountService.demoLoginEnabled();
		List<Map<String, Object>> items = Daos.emails.latest(Math.max(1, Math.min(c.integer("limit", 100), 500))).stream()
				.filter(m -> m.getEventId() == null ? demo : mine.contains(m.getEventId())).map(HomeCommands::mail).toList();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("smtp", EmailService.smtpConfigured());
		out.put("items", items);
		return out;
	}

	private static Map<String, Object> notification(Notification n, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", n.getId());
		m.put("type", n.getType());
		m.put("text", NotificationService.text(n, lang));
		m.put("meetingId", n.getMeeting() == null ? null : n.getMeeting().getId());
		m.put("at", ViewMapper.local(n.getRecipient().getEvent(), n.getCreatedAt()));
		m.put("read", n.getReadAt() != null);
		return m;
	}

	private static Map<String, Object> mail(EmailMessage e) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", e.getId());
		m.put("to", e.getToAddress());
		m.put("subject", e.getSubject());
		m.put("body", e.getBody());
		m.put("status", e.getStatus() == null ? null : e.getStatus().name());
		m.put("note", e.getNote());
		m.put("createdAt", e.getCreatedAt().toString());
		return m;
	}
}
