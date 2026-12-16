package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.AuditEntry;

/** Table audit_entry: the audit trail (written by AuditService). */
public class AuditDao extends Dao<AuditEntry> {

	AuditDao() {
		super(AuditEntry.class, "expo_ACTIVITY_audit_entry");
	}

	@Override
	protected String[] columns() {
		return new String[] { "`at`", "event_id", "actor_account_id", "actor_participant_id", "actor_name", "action", "target_type", "target_id",
				"target_name", "details", "ip" };
	}

	@Override
	protected Object[] values(AuditEntry a) {
		return new Object[] { a.getAt(), a.getEventId(), a.getActorAccountId(), a.getActorParticipantId(), a.getActorName(), a.getAction(),
				a.getTargetType(), a.getTargetId(), a.getTargetName(), a.getDetails(), a.getIp() };
	}

	@Override
	protected AuditEntry read(Rows r, Map<String, Long> refs) throws SQLException {
		AuditEntry a = new AuditEntry();
		a.setAt(r.instant("at"));
		a.setEventId(r.lng("event_id"));
		a.setActorAccountId(r.lng("actor_account_id"));
		a.setActorParticipantId(r.lng("actor_participant_id"));
		a.setActorName(r.str("actor_name"));
		a.setAction(r.str("action"));
		a.setTargetType(r.str("target_type"));
		a.setTargetId(r.lng("target_id"));
		a.setTargetName(r.str("target_name"));
		a.setDetails(r.str("details"));
		a.setIp(r.str("ip"));
		return a;
	}

	private static final String SEARCH = " from expo_ACTIVITY_audit_entry a where a.event_id = ?"
			+ " and (? = '' or a.action like concat(?, '%'))"
			+ " and (? = '' or lower(coalesce(a.actor_name, '')) like concat('%', ?, '%') or lower(coalesce(a.target_name, '')) like concat('%', ?, '%')"
			+ " or lower(coalesce(a.details, '')) like concat('%', ?, '%'))";

	private static Object[] searchParams(Long eventId, String action, String q) {
		return new Object[] { eventId, action, action, q, q, q, q };
	}

	/** An event's trail, newest first, one page: action prefix and free text (lower case) are optional ("" = any). */
	public List<AuditEntry> search(Long eventId, String action, String q, int page, int size) {
		Object[] p = searchParams(eventId, action, q);
		Object[] all = java.util.Arrays.copyOf(p, p.length + 2);
		all[p.length] = size;
		all[p.length + 1] = page * size;
		return query("select a.*" + SEARCH + " order by a.`at` desc, a.id desc limit ? offset ?", all);
	}

	public long count(Long eventId, String action, String q) {
		return Db.number("select count(*)" + SEARCH, searchParams(eventId, action, q));
	}

	public List<AuditEntry> byActorAccount(Long accountId) {
		return select("where actor_account_id = ? order by `at` desc, id desc", accountId);
	}

	public List<AuditEntry> byEvent(Long eventId) {
		return select("where event_id = ? order by `at` desc, id desc", eventId);
	}
}
