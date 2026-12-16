package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.web.Call;

/**
 * Writes the audit trail (spec 17.1, table audit_entry): organizer, coordinator, company-admin and super-admin
 * actions, exports of personal data, and security changes. Entries are written in the same transaction as the
 * action, so a failed action leaves no entry.
 */
public final class AuditService {

	private AuditService() {
	}

	/** An action by someone in an event (their event profile). */
	public static void log(Participant actor, String action, String targetType, Long targetId, String targetName, String details) {
		insert(actor == null ? null : actor.getEvent().getId(), actor == null || actor.getAccount() == null ? null : actor.getAccount().getId(),
				actor == null ? null : actor.getId(), actor == null ? "System" : actor.getFullName(), action, targetType, targetId, targetName, details);
	}

	/** An action in an event by a signed-in account (e.g. a super-admin), or account-level when eventId is null. */
	public static void log(SignedInUser user, Long eventId, String action, String targetType, Long targetId, String targetName, String details) {
		insert(eventId, user == null ? null : user.accountId(), user == null ? null : user.participantId(), user == null ? "System" : user.email(),
				action, targetType, targetId, targetName, details);
	}

	private static void insert(Long eventId, Long accountId, Long participantId, String actorName, String action, String targetType, Long targetId,
			String targetName, String details) {
		Db.insert("insert into expo_ACTIVITY_audit_entry (`at`, event_id, actor_account_id, actor_participant_id, actor_name, action, target_type, target_id,"
				+ " target_name, details, ip) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", App.now(), eventId, accountId, participantId,
				cut(actorName, 255), action, targetType, targetId, cut(targetName, 255), cut(details, 2000),
				Call.current().map(c -> cut(c.ip(), 64)).orElse(null));
	}

	private static String cut(String s, int max) {
		return s == null ? null : s.length() > max ? s.substring(0, max - 1) + "…" : s;
	}
}
