package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.EmailMessage;
import com.leadspotting.expoconnect.security.Crypto;

/** Table email_message: the email outbox. The body is stored encrypted. */
public class EmailDao extends Dao<EmailMessage> {

	EmailDao() {
		super(EmailMessage.class, "expo_COMMUNICATION_email_message");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "to_address", "subject", "body", "status", "attempts", "note", "created_at", "sent_at" };
	}

	@Override
	protected Object[] values(EmailMessage m) {
		return new Object[] { m.getEventId(), m.getToAddress(), m.getSubject(), m.getBody(), m.getStatus(), m.getAttempts(), m.getNote(),
				m.getCreatedAt(), m.getSentAt() };
	}

	@Override
	protected Set<String> encrypted() {
		return Set.of("body");
	}

	@Override
	protected EmailMessage read(Rows r, Map<String, Long> refs) throws SQLException {
		EmailMessage m = new EmailMessage();
		m.setEventId(r.lng("event_id"));
		m.setToAddress(r.str("to_address"));
		m.setSubject(r.str("subject"));
		m.setBody(Crypto.decrypt(r.str("body")));
		m.setStatus(r.enumOf(EmailMessage.Status.class, "status"));
		m.setAttempts(r.num("attempts"));
		m.setNote(r.str("note"));
		m.setCreatedAt(r.instant("created_at"));
		m.setSentAt(r.instant("sent_at"));
		return m;
	}

	public List<EmailMessage> byStatus(EmailMessage.Status status, int limit) {
		return select("where status = ? order by id limit ?", status, limit);
	}

	public List<EmailMessage> byEvent(Long eventId, int limit) {
		return select("where event_id = ? order by id desc limit ?", eventId, limit);
	}

	public List<EmailMessage> latest(int limit) {
		return select("order by id desc limit ?", limit);
	}

	public List<EmailMessage> byToAddress(String address, int limit) {
		return select("where to_address = ? order by id desc limit ?", address, limit);
	}

	public long countByStatus(EmailMessage.Status status) {
		return Db.number("select count(*) from expo_COMMUNICATION_email_message where status = ?", status);
	}
}
