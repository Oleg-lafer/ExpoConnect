package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;


import com.leadspotting.expoconnect.model.ChatMessage;
import com.leadspotting.expoconnect.model.Conversation;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;

/**
 * Messages between participants (spec 10.3). The organizer chooses who may write to whom:
 * <ul>
 * <li>{@code CONNECTED} (default): only people with a business relationship — a meeting or request between them
 * (not declined), colleagues, or an earlier message from the other person;</li>
 * <li>{@code EVERYONE}: anyone approved in the event;</li>
 * <li>{@code OFF}: participants can only write to and answer the event team.</li>
 * </ul>
 * Event staff can always write to participants. Blocking, abuse reports and spam limits apply to everyone.
 */
public final class ChatService {

	private ChatService() {
	}


	public static final String CONNECTED = "CONNECTED";
	public static final String EVERYONE = "EVERYONE";
	public static final String OFF = "OFF";
	public static final Set<String> MODES = Set.of(CONNECTED, EVERYONE, OFF);
	/** Spam limits: messages per 10 minutes, new conversations per day. */
	static final int MAX_MESSAGES_10_MIN = 40;
	static final int MAX_NEW_CONVERSATIONS_DAY = 20;
	private static final Set<MeetingStatus> RELATIONSHIP = EnumSet.of(MeetingStatus.PENDING, MeetingStatus.RESCHEDULE_PROPOSED,
			MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED, MeetingStatus.NO_SHOW);


	/** Why someone can't write (null = they can). */
	public record Permission(boolean allowed, String code) {
	}

	public static String mode(Event e) {
		return e.getChatMode() == null || !MODES.contains(e.getChatMode()) ? CONNECTED : e.getChatMode();
	}

	public static Participant other(Participant me, Long otherId) {
		Participant other = Daos.participants.get(otherId == null ? -1L : otherId).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!other.getEvent().getId().equals(me.getEvent().getId()) || other.getId().equals(me.getId())
				|| (!other.isApproved() && !me.getType().isStaff())) {
			throw ApiException.notFound("Participant");
		}
		return other;
	}

	public static Optional<Conversation> conversation(Participant me, Participant other) {
		long a = Math.min(me.getId(), other.getId());
		long b = Math.max(me.getId(), other.getId());
		return Daos.conversations.pair(a, b);
	}

	/** May {@code me} send a message to {@code other} right now? */
	public static Permission permission(Participant me, Participant other) {
		if (!me.isApproved()) {
			return new Permission(false, "notApproved");
		}
		Optional<Conversation> c = conversation(me, other);
		if (c.isPresent() && c.get().blockedBy(other)) {
			return new Permission(false, "chatBlockedYou");
		}
		if (c.isPresent() && c.get().blockedBy(me)) {
			return new Permission(false, "chatYouBlocked");
		}
		if (me.getType().isStaff() || other.getType().isStaff()) {
			return new Permission(true, null);
		}
		String mode = mode(me.getEvent());
		if (OFF.equals(mode)) {
			return new Permission(false, "chatOff");
		}
		if (EVERYONE.equals(mode) || me.isColleagueOf(other)) {
			return new Permission(true, null);
		}
		// CONNECTED: a meeting or request between them, or they wrote to me first
		boolean related = Daos.meetings.forParticipant(me.getId()).stream()
				.anyMatch(m -> RELATIONSHIP.contains(m.getStatus()) && m.attends(me) && (m.attends(other) || m.guest(other).isPresent()));
		boolean theyWrote = c.isPresent() && c.get().getLastMessageAt() != null && other.getId().equals(c.get().getStartedById());
		return related || theyWrote ? new Permission(true, null) : new Permission(false, "chatNotConnected");
	}
	public static ChatMessage send(Participant me, Long otherId, String text) {
		Participant other = other(me, otherId);
		String body = text == null ? "" : text.strip();
		if (body.isEmpty() || body.length() > 2000) {
			throw ApiException.badRequest("validation");
		}
		Permission p = permission(me, other);
		if (!p.allowed()) {
			throw new ApiException(HttpStatus.FORBIDDEN, p.code());
		}
		Instant now = App.now();
		if (!me.getType().isStaff() && Daos.chatMessages.countBySenderSince(me.getId(), now.minus(Duration.ofMinutes(10))) >= MAX_MESSAGES_10_MIN) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "chatTooFast");
		}
		Conversation c = conversation(me, other).orElse(null);
		if (c == null) {
			if (!me.getType().isStaff()
					&& Daos.conversations.countStartedSince(me.getId(), now.minus(Duration.ofDays(1))) >= MAX_NEW_CONVERSATIONS_DAY) {
				throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "chatTooManyNew");
			}
			c = Daos.conversations.save(new Conversation(me.getEvent(), me, other, now));
		}
		if (c.getStartedById() == null) {
			c.setStartedById(me.getId());
		}
		ChatMessage m = Daos.chatMessages.save(new ChatMessage(c, me, body, now));
		c.setLastMessageAt(now);
		c.setLastSenderId(me.getId());
		c.setLastPreview(body.length() > 150 ? body.substring(0, 149) + "…" : body);
		c.markRead(me, now);
		Daos.conversations.update(c);
		NotificationService.newMessage(other, me, c.getLastPreview());
		return m;
	}

	/** The latest messages of a conversation (oldest first), and the conversation is marked read for me. */
	public static List<ChatMessage> thread(Participant me, Participant other) {
		Optional<Conversation> c = conversation(me, other);
		if (c.isEmpty()) {
			return List.of();
		}
		c.get().markRead(me, App.now());
		Daos.conversations.update(c.get());
		List<ChatMessage> latest = new java.util.ArrayList<>(Daos.chatMessages.byConversation(c.get().getId(), 200));
		java.util.Collections.reverse(latest);
		return latest;
	}
	public static List<Conversation> mine(Participant me) {
		return Daos.conversations.mine(me.getId()).stream().filter(c -> c.getLastMessageAt() != null).toList();
	}
	public static long unread(Participant me) {
		return Daos.conversations.mine(me.getId()).stream().filter(c -> c.isUnreadFor(me)).count();
	}
	public static void block(Participant me, Long otherId, boolean blocked) {
		Participant other = other(me, otherId);
		Conversation c = conversation(me, other).orElseGet(() -> Daos.conversations.save(new Conversation(me.getEvent(), me, other, App.now())));
		c.setBlockedBy(me, blocked);
		Daos.conversations.update(c);
	}
	public static ChatMessage report(Participant me, Long messageId, String reason) {
		ChatMessage m = Daos.chatMessages.get(messageId).filter(x -> x.getConversation().has(me)).orElseThrow(() -> ApiException.notFound("Message"));
		if (m.getSender().getId().equals(me.getId())) {
			throw ApiException.badRequest("validation");
		}
		m.report(me, reason == null || reason.isBlank() ? null : reason.strip().substring(0, Math.min(500, reason.strip().length())), App.now());
		Daos.chatMessages.update(m);
		NotificationService.chatReported(m);
		return m;
	}

	// ---------------------------------------------------------------- staff: reports
	public static List<ChatMessage> reports(Participant staff) {
		return Daos.chatMessages.reported(staff.getEvent().getId());
	}

	/** Staff review a reported message: "dismiss" (nothing wrong) or "hide" (shown as removed). */
	public static ChatMessage review(Participant staff, Long messageId, String action) {
		ChatMessage m = Daos.chatMessages.get(messageId).filter(x -> x.getConversation().getEvent().getId().equals(staff.getEvent().getId())
				&& x.getReportedAt() != null).orElseThrow(() -> ApiException.notFound("Message"));
		if (!"dismiss".equals(action) && !"hide".equals(action)) {
			throw ApiException.badRequest("validation");
		}
		m.setReviewed(true);
		m.setHidden("hide".equals(action));
		Daos.chatMessages.update(m);
		AuditService.log(staff, "hide".equals(action) ? "chat.hide" : "chat.dismiss", "message", m.getId(), m.getSender().getFullName(),
				m.getReportReason());
		return m;
	}

	/** Message retention: chats are deleted 90 days after the event ends (spec 10.3). Runs daily. */
	public static void purgeOld() {
		Db.tx(() -> {
			Instant now = App.now();
			for (Conversation c : Daos.conversations.all()) {
				Event e = c.getEvent();
				if (EventTime.dayEnd(e, e.getEndDate()).plus(Duration.ofDays(90)).isBefore(now)) {
					Daos.conversations.delete(c); // with its messages
				}
			}
		});
	}
}
