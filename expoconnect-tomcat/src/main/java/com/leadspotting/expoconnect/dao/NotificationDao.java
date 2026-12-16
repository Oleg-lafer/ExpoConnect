package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.Notification;
import com.leadspotting.expoconnect.model.Participant;

/** Table notification: the in-app notifications (the bell). */
public class NotificationDao extends Dao<Notification> {

	NotificationDao() {
		super(Notification.class, "expo_COMMUNICATION_notification");
	}

	@Override
	protected String[] columns() {
		return new String[] { "recipient_id", "meeting_id", "type", "actor_name", "detail", "created_at", "read_at" };
	}

	@Override
	protected Object[] values(Notification n) {
		return new Object[] { id(n.getRecipient()), id(n.getMeeting()), n.getType(), n.getActorName(), n.getDetail(), n.getCreatedAt(), n.getReadAt() };
	}

	@Override
	protected Notification read(Rows r, Map<String, Long> refs) throws SQLException {
		Notification n = new Notification();
		refs.put("recipient_id", r.lng("recipient_id"));
		refs.put("meeting_id", r.lng("meeting_id"));
		n.setType(r.str("type"));
		n.setActorName(r.str("actor_name"));
		n.setDetail(r.str("detail"));
		n.setCreatedAt(r.instant("created_at"));
		n.setReadAt(r.instant("read_at"));
		return n;
	}

	@Override
	protected void link(List<Fresh<Notification>> fresh) {
		Map<Long, Participant> ps = Daos.participants.byIds(refIds(fresh, "recipient_id"));
		Map<Long, Meeting> ms = Daos.meetings.byIds(refIds(fresh, "meeting_id"));
		for (Fresh<Notification> f : fresh) {
			f.object().setRecipient(ps.get(f.ref("recipient_id")));
			f.object().setMeeting(ms.get(f.ref("meeting_id")));
		}
	}

	/** The newest notifications of a person. */
	public List<Notification> byRecipient(Long participantId, int limit) {
		return select("where recipient_id = ? order by created_at desc, id desc limit ?", participantId, limit);
	}

	public long countUnread(Long participantId) {
		return Db.number("select count(*) from expo_COMMUNICATION_notification where recipient_id = ? and read_at is null", participantId);
	}

	public int markAllRead(Long participantId, Instant now) {
		return Db.update("update expo_COMMUNICATION_notification set read_at = ? where recipient_id = ? and read_at is null", now, participantId);
	}

	public int deleteByMeeting(Long meetingId) {
		return Db.update("delete from expo_COMMUNICATION_notification where meeting_id = ?", meetingId);
	}
}
