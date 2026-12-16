package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.model.ChatMessage;
import com.leadspotting.expoconnect.model.Conversation;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ChatService;
import com.leadspotting.expoconnect.service.Messages;
import com.leadspotting.expoconnect.web.Call;

/** Chat between participants (spec 10.3), and the event team's review of reported messages. */
public final class ChatCommands {

	private ChatCommands() {
	}

	public record SendInput(String body) {
	}

	public record BlockInput(Boolean blocked) {
	}

	public record ReportInput(String reason) {
	}

	public record ReviewInput(String action) {
	}

	/** GetConversations: the chat mode, my unread count and my conversations (newest first). */
	public static Object conversations(Call c) {
		Participant me = c.me();
		List<Conversation> mine = ChatService.mine(me);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("mode", ChatService.mode(me.getEvent()));
		out.put("unread", mine.stream().filter(x -> x.isUnreadFor(me)).count());
		out.put("conversations", mine.stream().map(x -> {
			Map<String, Object> m = new LinkedHashMap<>();
			Participant other = x.other(me);
			m.put("id", x.getId());
			m.put("with", ViewMapper.brief(other));
			m.put("staff", other.getType().isStaff());
			m.put("last", x.getLastPreview());
			m.put("lastFromMe", me.getId().equals(x.getLastSenderId()));
			m.put("lastAt", ViewMapper.local(me.getEvent(), x.getLastMessageAt()));
			m.put("unread", x.isUnreadFor(me));
			m.put("blockedByMe", x.blockedBy(me));
			return m;
		}).toList());
		return out;
	}

	/** GetChatUnread: how many conversations have messages I haven't read. */
	public static Object unread(Call c) {
		return Map.of("unread", ChatService.unread(c.me()));
	}

	/** GetConversation participantId: the conversation with one person (messages oldest first); opening it marks it read. */
	public static Object thread(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		Participant other = ChatService.other(me, c.id("participantId"));
		ChatService.Permission p = ChatService.permission(me, other);
		Optional<Conversation> conv = ChatService.conversation(me, other);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("with", ViewMapper.brief(other));
		out.put("staff", other.getType().isStaff());
		out.put("canSend", p.allowed());
		out.put("reason", p.code() == null ? null : Messages.get(lang, p.code()));
		out.put("blockedByMe", conv.map(x -> x.blockedBy(me)).orElse(false));
		out.put("messages", ChatService.thread(me, other).stream().map(m -> message(m, me)).toList());
		return out;
	}

	/** SendChatMessage participantId, Data {body}. */
	public static Object send(Call c) {
		Participant me = c.me();
		return message(ChatService.send(me, c.id("participantId"), c.data(SendInput.class).body()), me);
	}

	/** BlockChat participantId, Data {blocked} (default true; false unblocks). */
	public static Object block(Call c) {
		Participant me = c.me();
		boolean blocked = !Boolean.FALSE.equals(c.data(BlockInput.class).blocked());
		ChatService.block(me, c.id("participantId"), blocked);
		return Map.of("blocked", blocked);
	}

	/** ReportChatMessage id, [Data {reason}]: report a message I received to the event team. */
	public static Object report(Call c) {
		Participant me = c.me();
		return message(ChatService.report(me, c.id("id"), c.data(ReportInput.class).reason()), me);
	}

	// ---------------------------------------------------------------- staff: reported messages

	/** GetChatReports (event staff): reported messages of the event. */
	public static Object reports(Call c) {
		Participant staff = c.staff();
		return ChatService.reports(staff).stream().map(m -> {
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("id", m.getId());
			r.put("from", ViewMapper.brief(m.getSender()));
			r.put("reportedBy", ViewMapper.brief(m.getReportedBy()));
			r.put("body", m.getBody());
			r.put("reason", m.getReportReason());
			r.put("reportedAt", ViewMapper.local(staff.getEvent(), m.getReportedAt()));
			r.put("reviewed", m.isReviewed());
			r.put("hidden", m.isHidden());
			return r;
		}).toList();
	}

	/** ReviewChatReport id, Data {action: dismiss | hide} (event staff). */
	public static Object review(Call c) {
		ChatMessage m = ChatService.review(c.staff(), c.id("id"), c.data(ReviewInput.class).action());
		return Map.of("id", m.getId(), "hidden", m.isHidden(), "reviewed", m.isReviewed());
	}

	private static Map<String, Object> message(ChatMessage m, Participant me) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("id", m.getId());
		out.put("mine", m.getSender().getId().equals(me.getId()));
		out.put("body", m.isHidden() ? null : m.getBody());
		out.put("hidden", m.isHidden());
		out.put("at", ViewMapper.local(me.getEvent(), m.getSentAt()));
		out.put("reportedByMe", m.getReportedBy() != null && m.getReportedBy().getId().equals(me.getId()));
		return out;
	}
}
