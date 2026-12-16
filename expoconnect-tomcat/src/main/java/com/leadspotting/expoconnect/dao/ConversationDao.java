package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Conversation;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;

/** Table conversation: a chat between two people (a = the lower participant id). */
public class ConversationDao extends Dao<Conversation> {

	ConversationDao() {
		super(Conversation.class, "expo_COMMUNICATION_conversation");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "a_id", "b_id", "started_by_id", "a_read_at", "b_read_at", "a_blocked", "b_blocked", "last_message_at",
				"last_sender_id", "last_preview", "created_at" };
	}

	@Override
	protected Object[] values(Conversation c) {
		return new Object[] { id(c.getEvent()), id(c.getA()), id(c.getB()), c.getStartedById(), c.getAReadAt(), c.getBReadAt(), c.isABlocked(),
				c.isBBlocked(), c.getLastMessageAt(), c.getLastSenderId(), c.getLastPreview(), c.getCreatedAt() };
	}

	@Override
	protected Conversation read(Rows r, Map<String, Long> refs) throws SQLException {
		Conversation c = new Conversation();
		refs.put("event_id", r.lng("event_id"));
		refs.put("a_id", r.lng("a_id"));
		refs.put("b_id", r.lng("b_id"));
		c.setStartedById(r.lng("started_by_id"));
		c.setAReadAt(r.instant("a_read_at"));
		c.setBReadAt(r.instant("b_read_at"));
		c.setABlocked(r.bool("a_blocked"));
		c.setBBlocked(r.bool("b_blocked"));
		c.setLastMessageAt(r.instant("last_message_at"));
		c.setLastSenderId(r.lng("last_sender_id"));
		c.setLastPreview(r.str("last_preview"));
		c.setCreatedAt(r.instant("created_at"));
		return c;
	}

	@Override
	protected void link(List<Fresh<Conversation>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		Set<Long> people = new HashSet<>(refIds(fresh, "a_id"));
		people.addAll(refIds(fresh, "b_id"));
		Map<Long, Participant> ps = Daos.participants.byIds(people);
		for (Fresh<Conversation> f : fresh) {
			f.object().setEvent(events.get(f.ref("event_id")));
			f.object().setA(ps.get(f.ref("a_id")));
			f.object().setB(ps.get(f.ref("b_id")));
		}
	}

	/** My conversations, most recent message first. */
	public List<Conversation> mine(Long participantId) {
		return select("where a_id = ? or b_id = ? order by last_message_at desc, id desc", participantId, participantId);
	}

	public Optional<Conversation> pair(Long a, Long b) {
		return selectFirst("where a_id = ? and b_id = ?", a, b);
	}

	public long countStartedSince(Long participantId, Instant since) {
		return Db.number("select count(*) from expo_COMMUNICATION_conversation where started_by_id = ? and created_at > ?", participantId, since);
	}

	@Override
	public void delete(Conversation c) {
		Db.update("delete from expo_COMMUNICATION_chat_message where conversation_id = ?", c.getId());
		super.delete(c);
	}
}
