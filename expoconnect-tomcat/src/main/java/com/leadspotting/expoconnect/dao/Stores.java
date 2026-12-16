package com.leadspotting.expoconnect.dao;

import java.util.Optional;

import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.security.Crypto;

/** Tables with a key instead of an id, such as app settings and Google links. */
public final class Stores {

	private Stores() {
	}

	// ------------------------------------------------------------------ app_setting (values encrypted)

	public static Optional<String> setting(String key) {
		return Db.first("select setting_value from expo_COMMUNICATION_app_setting where setting_key = ?", r -> Crypto.decrypt(r.str("setting_value")), key);
	}

	public static void saveSetting(String key, String value) {
		String stored = Crypto.encrypt(value);
		if (Db.update("update expo_COMMUNICATION_app_setting set setting_value = ? where setting_key = ?", stored, key) == 0) {
			Db.update("insert into expo_COMMUNICATION_app_setting (setting_key, setting_value) values (?, ?)", key, stored);
		}
	}

	public static void deleteSetting(String key) {
		Db.update("delete from expo_COMMUNICATION_app_setting where setting_key = ?", key);
	}

	// ------------------------------------------------------------------ google_link

	/** A Google Calendar connection (kind CALENDAR) or an event pushed to someone's calendar (kind EVENT). */
	public record GoogleLink(String key, String kind, String principalName, String email, String googleEventId) {
	}

	public static Optional<GoogleLink> googleLink(String key) {
		return Db.first("select * from expo_INTEGRATION_google_link where link_key = ?", r -> new GoogleLink(r.str("link_key"), r.str("kind"),
				r.str("principal_name"), r.str("email"), r.str("google_event_id")), key);
	}

	public static void saveGoogleLink(GoogleLink l) {
		if (Db.update("update expo_INTEGRATION_google_link set kind = ?, principal_name = ?, email = ?, google_event_id = ? where link_key = ?", l.kind(),
				l.principalName(), l.email(), l.googleEventId(), l.key()) == 0) {
			Db.update("insert into expo_INTEGRATION_google_link (link_key, kind, principal_name, email, google_event_id) values (?, ?, ?, ?, ?)", l.key(), l.kind(),
					l.principalName(), l.email(), l.googleEventId());
		}
	}

	public static void deleteGoogleLink(String key) {
		Db.update("delete from expo_INTEGRATION_google_link where link_key = ?", key);
	}

	// ------------------------------------------------------------------ google_token (tokens encrypted)

	/** Someone's Google Calendar connection: the account's email, the tokens and when the access token expires. */
	public record GoogleToken(Long participantId, String email, String accessToken, String refreshToken, java.time.Instant expiresAt, String scopes) {
	}

	public static Optional<GoogleToken> googleToken(Long participantId) {
		return Db.first("select * from expo_INTEGRATION_google_token where participant_id = ?", r -> new GoogleToken(r.lng("participant_id"), r.str("email"),
				Crypto.decrypt(r.str("access_token")), Crypto.decrypt(r.str("refresh_token")), r.instant("expires_at"), r.str("scopes")), participantId);
	}

	public static void saveGoogleToken(GoogleToken t) {
		Object[] v = { t.email(), Crypto.encrypt(t.accessToken()), Crypto.encrypt(t.refreshToken()), t.expiresAt(), t.scopes(), t.participantId() };
		if (Db.update("update expo_INTEGRATION_google_token set email = ?, access_token = ?, refresh_token = ?, expires_at = ?, scopes = ? where participant_id = ?", v) == 0) {
			Db.update("insert into expo_INTEGRATION_google_token (email, access_token, refresh_token, expires_at, scopes, participant_id) values (?, ?, ?, ?, ?, ?)", v);
		}
	}

	public static void deleteGoogleToken(Long participantId) {
		Db.update("delete from expo_INTEGRATION_google_token where participant_id = ?", participantId);
	}

	// ------------------------------------------------------------------ oauth_state

	public static void saveOAuthState(String state, String json) {
		Db.update("delete from expo_INTEGRATION_oauth_state where created_at < ?", com.leadspotting.expoconnect.App.now().minusSeconds(600));
		Db.update("insert into expo_INTEGRATION_oauth_state (state, data, created_at) values (?, ?, ?)", state, json, com.leadspotting.expoconnect.App.now());
	}

	/** The state's data, once (it is deleted); empty when unknown or older than 10 minutes. */
	public static Optional<String> takeOAuthState(String state) {
		Optional<String> data = Db.first("select data from expo_INTEGRATION_oauth_state where state = ? and created_at > ?", r -> r.str("data"), state,
				com.leadspotting.expoconnect.App.now().minusSeconds(600));
		Db.update("delete from expo_INTEGRATION_oauth_state where state = ?", state);
		return data;
	}
}
