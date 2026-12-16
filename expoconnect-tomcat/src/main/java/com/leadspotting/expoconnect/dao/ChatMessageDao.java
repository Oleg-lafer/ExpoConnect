package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.ChatMessage;
import com.leadspotting.expoconnect.model.Conversation;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.security.Crypto;

/** Table chat_message. The text is stored encrypted. */
public class ChatMessageDao extends Dao<ChatMessage> {

	ChatMessageDao() {
		super(ChatMessage.class, "expo_COMMUNICATION_chat_message");
	}

	@Override
	protected String[] columns() {
		return new String[] { "conversation_id", "sender_id", "body", "sent_at", "hidden", "reviewed", "reported_at", "reported_by_id",
				"report_reason" };
	}

	@Override
	protected Object[] values(ChatMessage m) {
		return new Object[] { id(m.getConversation()), id(m.getSender()), m.getBody(), m.getSentAt(), m.isHidden(), m.isReviewed(), m.getReportedAt(),
				id(m.getReportedBy()), m.getReportReason() };
	}

	@Override
	protected Set<String> encrypted() {
		return Set.of("body");
	}

	@Override
	protected ChatMessage read(Rows r, Map<String, Long> refs) throws SQLException {
		ChatMessage m = new ChatMessage();
		refs.put("conversation_id", r.lng("conversation_id"));
		refs.put("sender_id", r.lng("sender_id"));
		refs.put("reported_by_id", r.lng("reported_by_id"));
		m.setBody(Crypto.decrypt(r.str("body")));
		m.setSentAt(r.instant("sent_at"));
		m.setHidden(r.flag("hidden"));
		m.setReviewed(r.flag("reviewed"));
		m.setReportedAt(r.instant("reported_at"));
		m.setReportReason(r.str("report_reason"));
		return m;
	}

	@Override
	protected void link(List<Fresh<ChatMessage>> fresh) {
		Map<Long, Conversation> cs = Daos.conversations.byIds(refIds(fresh, "conversation_id"));
		Set<Long> people = new HashSet<>(refIds(fresh, "sender_id"));
		people.addAll(refIds(fresh, "reported_by_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<ChatMessage> f : fresh) {
			f.object().setConversation(cs.get(f.ref("conversation_id")));
			f.object().setSender(ps.get(f.ref("sender_id")));
			f.object().setReportedBy(ps.get(f.ref("reported_by_id")));
		}
	}

	/** The newest messages of a conversation. */
	public List<ChatMessage> byConversation(Long conversationId, int limit) {
		return select("where conversation_id = ? order by sent_at desc, id desc limit ?", conversationId, limit);
	}

	public long countBySenderSince(Long senderId, Instant after) {
		return Db.number("select count(*) from expo_COMMUNICATION_chat_message where sender_id = ? and sent_at > ?", senderId, after);
	}

	/** Messages reported in an event, newest report first. */
	public List<ChatMessage> reported(Long eventId) {
		return query("select m.* from expo_COMMUNICATION_chat_message m join expo_COMMUNICATION_conversation c on c.id = m.conversation_id where c.event_id = ? and m.reported_at is not null"
				+ " order by m.reported_at desc, m.id desc", eventId);
	}

	/** Every message a person sent or received (privacy export). */
	public List<ChatMessage> involving(Long participantId) {
		return query("select m.* from expo_COMMUNICATION_chat_message m join expo_COMMUNICATION_conversation c on c.id = m.conversation_id where m.sender_id = ? or c.a_id = ? or c.b_id = ?"
				+ " order by m.sent_at, m.id", participantId, participantId, participantId);
	}

	/** Deletes messages sent before this time (the nightly purge). */
	public int deleteSentBefore(Instant before) {
		return Db.update("delete from expo_COMMUNICATION_chat_message where sent_at < ?", before);
	}
}
