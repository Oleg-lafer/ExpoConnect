package com.leadspotting.expoconnect.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Stores;
import com.leadspotting.expoconnect.dao.Stores.GoogleToken;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.Interval;
import com.leadspotting.expoconnect.web.Json;

import tools.jackson.databind.JsonNode;

/**
 * Optional Google Calendar sync: reads busy times (free/busy API) so they block meeting slots, and writes confirmed
 * meetings into the participant's primary calendar. Everything is a no-op when Google is not configured or the
 * participant is not connected. Tokens are kept in google_token (encrypted); an expired access token is renewed with
 * the refresh token. Pushed events are remembered in google_link ("e:{meeting}:{participant}").
 */
public final class GoogleCalendarService {

	private static final Logger log = Logger.getLogger(GoogleCalendarService.class.getName());
	private static final String API = "https://www.googleapis.com/calendar/v3";
	private static final long BUSY_CACHE_SECONDS = 60;

	private record CachedBusy(Instant loadedAt, List<Interval> busy) {
	}

	private static final Map<String, CachedBusy> busyCache = new ConcurrentHashMap<>();

	private GoogleCalendarService() {
	}

	public static boolean isEnabled() {
		return GoogleOAuth.enabled();
	}

	public static boolean isConnected(Long participantId) {
		return isEnabled() && participantId != null && Stores.googleToken(participantId).isPresent();
	}

	public static String email(Long participantId) {
		return participantId == null ? null : Stores.googleToken(participantId).map(GoogleToken::email).orElse(null);
	}

	/** "Connect Google Calendar" succeeded: keep the tokens for this participant. */
	public static void link(Long participantId, String email, GoogleOAuth.Tokens tokens) {
		Stores.saveGoogleToken(new GoogleToken(participantId, email, tokens.accessToken(), tokens.refreshToken(),
				App.now().plusSeconds(tokens.expiresInSeconds()), tokens.scope()));
		busyCache.keySet().removeIf(k -> k.startsWith(participantId + ":"));
	}

	public static void unlink(Long participantId) {
		Stores.deleteGoogleToken(participantId);
		busyCache.keySet().removeIf(k -> k.startsWith(participantId + ":"));
	}

	/** Busy intervals from the participant's Google calendars, cached for a minute. */
	public static List<Interval> busy(Long participantId, Instant from, Instant to) {
		if (!isEnabled()) {
			return List.of();
		}
		String key = participantId + ":" + from + ":" + to;
		CachedBusy cached = busyCache.get(key);
		if (cached != null && cached.loadedAt().plusSeconds(BUSY_CACHE_SECONDS).isAfter(Instant.now())) {
			return cached.busy();
		}
		String token = accessToken(participantId);
		if (token == null) {
			return List.of();
		}
		List<Interval> result = new ArrayList<>();
		try {
			Map<String, Object> body = Map.of("timeMin", from.toString(), "timeMax", to.toString(), "items", List.of(Map.of("id", "primary")));
			JsonNode response = call("POST", "/freeBusy", token, body);
			for (JsonNode b : response.path("calendars").path("primary").path("busy")) {
				result.add(new Interval(Instant.parse(b.path("start").asString()), Instant.parse(b.path("end").asString()), "googleBusy"));
			}
		} catch (IOException | RuntimeException e) {
			log.warning("Google free/busy failed for participant " + participantId + ": " + e.getMessage());
		}
		busyCache.put(key, new CachedBusy(Instant.now(), result));
		return result;
	}

	/** Creates or updates the meeting in both participants' Google calendars (if connected). */
	public static void push(Meeting m) {
		if (!isEnabled()) {
			return;
		}
		for (Participant p : List.of(m.getRequester(), m.getRecipient())) {
			String token = accessToken(p.getId());
			if (token == null) {
				continue;
			}
			Participant other = m.counterpartOf(p);
			Map<String, Object> event = new LinkedHashMap<>();
			event.put("summary", "Meeting: " + other.getFullName() + " (" + other.getOrganization().getName() + ")");
			event.put("description", (m.getSubject() == null ? "" : m.getSubject() + "\n\n") + "Booked via ExpoConnect B2B — " + m.getEvent().getName());
			event.put("location", locationText(m));
			event.put("start", Map.of("dateTime", m.getStartAt().toString(), "timeZone", m.getEvent().getTimezone()));
			event.put("end", Map.of("dateTime", m.getEndAt().toString(), "timeZone", m.getEvent().getTimezone()));
			String key = "e:" + m.getId() + ":" + p.getId();
			try {
				String existing = Db.tx(() -> Stores.googleLink(key).map(Stores.GoogleLink::googleEventId).orElse(null));
				if (existing != null) {
					call("PATCH", "/calendars/primary/events/" + existing, token, event);
				} else {
					JsonNode created = call("POST", "/calendars/primary/events", token, event);
					String id = created.path("id").asString(null);
					if (id != null) {
						Db.tx(() -> Stores.saveGoogleLink(new Stores.GoogleLink(key, "EVENT", null, null, id)));
					}
				}
				busyCache.keySet().removeIf(k -> k.startsWith(p.getId() + ":"));
			} catch (IOException | RuntimeException e) {
				log.warning("Google push failed for meeting " + m.getId() + ": " + e.getMessage());
			}
		}
	}

	public static void remove(Meeting m) {
		if (!isEnabled()) {
			return;
		}
		for (Participant p : List.of(m.getRequester(), m.getRecipient())) {
			String key = "e:" + m.getId() + ":" + p.getId();
			String eventId = Db.tx(() -> {
				String id = Stores.googleLink(key).map(Stores.GoogleLink::googleEventId).orElse(null);
				Stores.deleteGoogleLink(key);
				return id;
			});
			String token = eventId == null ? null : accessToken(p.getId());
			if (token == null) {
				continue;
			}
			try {
				call("DELETE", "/calendars/primary/events/" + eventId, token, null);
			} catch (IOException | RuntimeException e) {
				log.warning("Google delete failed for meeting " + m.getId() + ": " + e.getMessage());
			}
		}
	}

	private static JsonNode call(String method, String path, String token, Object body) throws IOException {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path)).header("Authorization", "Bearer " + token);
		if (body == null) {
			b.method(method, HttpRequest.BodyPublishers.noBody());
		} else {
			b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
		}
		return GoogleOAuth.send(b);
	}

	/** A valid access token for the participant (renewed when it is about to expire), or null when not connected. */
	private static String accessToken(Long participantId) {
		if (participantId == null) {
			return null;
		}
		GoogleToken t = Db.tx(() -> Stores.googleToken(participantId).orElse(null));
		if (t == null) {
			return null;
		}
		if (t.expiresAt() != null && t.expiresAt().isAfter(Instant.now().plusSeconds(60))) {
			return t.accessToken();
		}
		if (t.refreshToken() == null) {
			return null;
		}
		try {
			GoogleOAuth.Tokens fresh = GoogleOAuth.refresh(t.refreshToken());
			GoogleToken renewed = new GoogleToken(participantId, t.email(), fresh.accessToken(),
					fresh.refreshToken() != null ? fresh.refreshToken() : t.refreshToken(), App.now().plusSeconds(fresh.expiresInSeconds()), t.scopes());
			Db.tx(() -> Stores.saveGoogleToken(renewed));
			return fresh.accessToken();
		} catch (IOException e) {
			log.warning("Google token refresh failed for participant " + participantId + ": " + e.getMessage());
			return null;
		}
	}

	private static String locationText(Meeting m) {
		if (m.getResource() != null) {
			return "Table " + m.getResource().getCode() + " · " + m.getResource().getZone() + " · " + m.getEvent().getVenue();
		}
		if (m.getLocationLabel() != null) {
			return "Booth " + m.getLocationLabel() + " · " + m.getEvent().getVenue();
		}
		return "Online";
	}
}
