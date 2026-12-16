package com.leadspotting.expoconnect.web;

import java.util.Optional;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.Messages;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * One call of a command: its fields, who is calling, and their language. Fields come from the form (POST) or the
 * query string (GET); structured input is one JSON field, "Data".
 */
public final class Call {

	private static final ThreadLocal<Call> CURRENT = new ThreadLocal<>();

	private final HttpServletRequest request;
	private final HttpServletResponse response;
	private final String command;
	private final String lang;
	private final String token;
	private Optional<Sessions.Session> session;
	private Participant me;

	Call(HttpServletRequest request, HttpServletResponse response, String command) {
		this.request = request;
		this.response = response;
		this.command = command;
		String l = Params.get(request,"Lang");
		this.lang = Messages.lang(l != null ? l : request.getHeader("X-Lang"));
		this.token = Params.get(request,"Token");
	}

	/** The call being handled on this thread (for code deep inside services: the caller's IP, the API address). */
	public static Optional<Call> current() {
		return Optional.ofNullable(CURRENT.get());
	}

	static void begin(Call c) {
		CURRENT.set(c);
	}

	static void end() {
		CURRENT.remove();
	}

	public HttpServletRequest request() {
		return request;
	}

	public HttpServletResponse response() {
		return response;
	}

	public String command() {
		return command;
	}

	/** "en" or "he". */
	public String lang() {
		return lang;
	}

	/** The sign-in token the browser sent (null when signed out). */
	public String token() {
		return token;
	}

	/** Called with GET: a browser navigation (a link, an image, a redirect back from Google), not the page's script. */
	public boolean isGet() {
		return "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
	}

	/** A cookie the browser sent (null when missing). Sign-in doesn't use cookies; the Google round trip does. */
	public String cookie(String name) {
		jakarta.servlet.http.Cookie[] all = request.getCookies();
		if (all != null) {
			for (jakarta.servlet.http.Cookie k : all) {
				if (name.equals(k.getName())) {
					return k.getValue();
				}
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ fields

	/** A field as sent (null when missing). */
	public String str(String name) {
		return Params.get(request,name);
	}

	public String str(String name, String def) {
		String v = Params.get(request,name);
		return v == null || v.isBlank() ? def : v;
	}

	/** A number field; null when missing or empty, 400 "validation" when it isn't a number. */
	public Long lng(String name) {
		String v = Params.get(request,name);
		if (v == null || v.isBlank()) {
			return null;
		}
		try {
			return Long.valueOf(v.trim());
		} catch (NumberFormatException e) {
			throw ApiException.badRequest("validation");
		}
	}

	/** A required id field (400 "validation" when missing). */
	public Long id(String name) {
		Long v = lng(name);
		if (v == null) {
			throw ApiException.badRequest("validation");
		}
		return v;
	}

	public int integer(String name, int def) {
		Long v = lng(name);
		return v == null ? def : (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, v));
	}

	public Integer integer(String name) {
		Long v = lng(name);
		return v == null ? null : v.intValue();
	}

	/** true for "true" / "1" / "on". */
	public boolean flag(String name) {
		String v = Params.get(request,name);
		return v != null && (v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("on"));
	}

	/** The "Data" field (JSON) read into a record; a missing field reads as an empty object (all fields null). */
	public <T> T data(Class<T> type) {
		String json = Params.get(request,"Data");
		try {
			return Json.read(json == null || json.isBlank() ? "{}" : json, type);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("validation");
		}
	}

	public JsonNode data() {
		String json = Params.get(request,"Data");
		try {
			return Json.tree(json == null || json.isBlank() ? "{}" : json);
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("validation");
		}
	}

	/** The caller's IP address (behind a proxy: the first X-Forwarded-For address). */
	public String ip() {
		String fwd = request.getHeader("X-Forwarded-For");
		if (fwd != null && !fwd.isBlank()) {
			return fwd.split(",")[0].trim();
		}
		return request.getRemoteAddr();
	}

	// ------------------------------------------------------------------ who is calling

	/** The sign-in behind the token, including one still waiting for its two-step code. */
	public Optional<Sessions.Session> session() {
		if (session == null) {
			session = Sessions.find(token);
		}
		return session;
	}

	/** Who is signed in (a sign-in still waiting for its two-step code doesn't count). */
	public Optional<SignedInUser> user() {
		return session().filter(s -> !s.pending2fa()).map(Sessions.Session::user);
	}

	public SignedInUser requireUser() {
		return user().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
	}

	public SignedInUser requireSuperAdmin() {
		SignedInUser u = requireUser();
		if (!u.superAdmin() || u.accountId() == null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "superAdminOnly");
		}
		requireTwoFactor(u);
		return u;
	}

	/** The signed-in person's event profile. 401 when signed out, 403 while they haven't joined an event yet. */
	public Participant me() {
		if (me == null) {
			SignedInUser u = requireUser();
			if (u.participantId() == null) {
				throw new ApiException(HttpStatus.FORBIDDEN, "registrationRequired");
			}
			me = Daos.participants.get(u.participantId()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		}
		return me;
	}

	/** Event staff (organizer or meeting coordinator) of the current event. */
	public Participant staff() {
		Participant p = me();
		if (!p.getType().isStaff() || !p.isApproved()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "organizerOnly");
		}
		requireTwoFactor(requireUser());
		return p;
	}

	/** An organizer of the current event: event setup, people, approvals (coordinators can't). */
	public Participant organizer() {
		Participant p = staff();
		if (p.getType() != ParticipantType.ORGANIZER) {
			throw new ApiException(HttpStatus.FORBIDDEN, "organizerOnly");
		}
		return p;
	}

	/**
	 * With EXPO_REQUIRE_2FA_FOR_ADMINS on, organizers, coordinators and super-admins must switch on two-factor sign-in
	 * before they can use admin functions (demo sign-ins excepted).
	 */
	private static void requireTwoFactor(SignedInUser u) {
		if (Config.flag("expo.require-2fa-for-admins", false) && !"demo".equals(u.method()) && u.accountId() != null) {
			UserAccount a = Daos.accounts.find(u.accountId());
			if (a == null || !a.isTotpEnabled()) {
				throw new ApiException(HttpStatus.FORBIDDEN, "twoFactorRequired");
			}
		}
	}
}
