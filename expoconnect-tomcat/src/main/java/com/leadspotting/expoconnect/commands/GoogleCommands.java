package com.leadspotting.expoconnect.commands;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.auth.TwoFactorService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.dao.Stores;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.integration.GoogleCalendarService;
import com.leadspotting.expoconnect.integration.GoogleOAuth;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.Messages;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.Config;
import com.leadspotting.expoconnect.web.Json;
import com.leadspotting.expoconnect.web.Links;
import com.leadspotting.expoconnect.web.Redirect;

import jakarta.servlet.http.Cookie;

/**
 * Google: "Sign in with Google" and the optional Google Calendar connection (OAuth 2.0 authorization code flow, no
 * Spring Security, no sign-in cookie).
 * <ol>
 * <li>The page sends the browser (a navigation, GET) to {@code ExpoConnect.jsp?Command=SignInWithGoogle&return=index.html}
 * or {@code ?Command=ConnectGoogleCalendar&Token=…&return=profile.html}. The command keeps what to do afterwards under
 * a random state in oauth_state (10 minutes), puts the same state in a short cookie for this browser, and sends the
 * browser to Google.</li>
 * <li>Google sends it back to {@code google-callback.jsp} (next to ExpoConnect.jsp; the redirect URI to register in the
 * Google Cloud console, or google.redirect-uri). {@link #callback} checks the state against the cookie (so nobody can
 * hand someone else the end of their Google round trip), swaps the code for tokens, signs in (or links the calendar)
 * and sends the browser back to the page under expo.base-url, with the outcome after the "#":
 * <ul>
 * <li>signed in: {@code #token=…&next=home.html} (the page keeps the token and opens next);</li>
 * <li>two-step sign-in on: {@code #token=…&twoFactor=1} (a pending token: VerifyTwoFactor code with it);</li>
 * <li>calendar connected: {@code #google=connected};</li>
 * <li>failed: {@code #error=<code>&message=<text>} (sign-in) or {@code #google=error&error=<code>&message=<text>}
 * (calendar). The code "google" means the round trip itself failed (cancelled, expired, Google unreachable).</li>
 * </ul></li>
 * </ol>
 */
public final class GoogleCommands {

	private static final Logger log = Logger.getLogger(GoogleCommands.class.getName());
	private static final SecureRandom RANDOM = new SecureRandom();
	/** A page of the site, optionally with a query: "index.html", "invite.html?code=…", "index.html?event=expo-2026". */
	private static final Pattern PAGE = Pattern.compile("[A-Za-z0-9_-]+\\.html(\\?[A-Za-z0-9_.~%&=+-]*)?");
	private static final String COOKIE = "expo_google_state";
	private static final String SIGN_IN = "signIn";
	private static final String CALENDAR = "calendar";

	private GoogleCommands() {
	}

	/** What to do when Google sends the browser back (kept in oauth_state as JSON). */
	public record Flow(String purpose, String page, Long participantId, String invite, Boolean news, String lang, String verifier) {

		Flow(String purpose, String page, Long participantId, String invite, Boolean news, String lang) {
			this(purpose, page, participantId, invite, news, lang, null);
		}

		Flow withVerifier(String v) {
			return new Flow(purpose, page, participantId, invite, news, lang, v);
		}
	}

	// ---------------------------------------------------------------- status

	/** GetGoogleStatus: is Google Calendar set up on this server, am I connected, and the address that connects (add Token and return). */
	public static Object status(Call c) {
		Participant me = c.me();
		boolean enabled = GoogleCalendarService.isEnabled();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("enabled", enabled);
		out.put("connected", GoogleCalendarService.isConnected(me.getId()));
		out.put("email", GoogleCalendarService.email(me.getId()));
		out.put("connectUrl", enabled ? Links.command("ConnectGoogleCalendar") : null);
		return out;
	}

	/** DisconnectGoogleCalendar: forget my Google tokens. Answers the status. */
	public static Object disconnect(Call c) {
		Participant me = c.me();
		if (!GoogleCalendarService.isEnabled()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "googleNotConfigured");
		}
		GoogleCalendarService.unlink(me.getId());
		return status(c);
	}

	// ---------------------------------------------------------------- off to Google

	/** The address that starts Google sign-in from the sign-in page (index.html, or index.html?event=slug). */
	static String signInUrl(String eventSlug) {
		String page = eventSlug != null && eventSlug.matches("[A-Za-z0-9-]+") ? "index.html?event=" + eventSlug : "index.html";
		return Links.command("SignInWithGoogle", "return", page);
	}

	/**
	 * SignInWithGoogle [return, invite, news] (GET, a browser navigation): off to Google's sign-in. {@code return}: the page
	 * to come back to (default index.html); {@code invite}: an invite code to claim with the Google account (invite.html's
	 * "Continue with Google"), {@code news}: its "news emails" choice.
	 */
	public static Object signIn(Call c) {
		String page = page(c.str("return"), "index.html");
		try {
			if (!GoogleOAuth.enabled()) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "googleNotConfigured");
			}
			String invite = blankToNull(c.str("invite"));
			if (invite != null) {
				AccountService.invite(invite); // 404 for an unknown or used invite
			}
			return start(c, new Flow(SIGN_IN, page, null, invite, c.flag("news"), c.lang()), GoogleOAuth.SIGN_IN_SCOPES, false);
		} catch (ApiException e) {
			if (!c.isGet()) {
				throw e;
			}
			return Redirect.to(back(page, "error=" + enc(e.getCode()) + "&message=" + enc(Messages.get(c.lang(), e.getCode(), e.getParams()))));
		}
	}

	/**
	 * ConnectGoogleCalendar Token, [return] (GET, a browser navigation): off to Google's consent page for calendar access
	 * (busy times, writing confirmed meetings). {@code return}: the page to come back to (default profile.html).
	 */
	public static Object connect(Call c) {
		String page = page(c.str("return"), "profile.html");
		try {
			Participant me = c.me();
			if (me.getApproval() == ApprovalStatus.REJECTED) {
				throw new ApiException(HttpStatus.FORBIDDEN, "registrationRejected");
			}
			if (!GoogleCalendarService.isEnabled()) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "googleNotConfigured");
			}
			return start(c, new Flow(CALENDAR, page, me.getId(), null, null, c.lang()), GoogleOAuth.CALENDAR_SCOPES, true);
		} catch (ApiException e) {
			if (!c.isGet()) {
				throw e;
			}
			return Redirect.to(back(page, "google=error&error=" + enc(e.getCode()) + "&message=" + enc(Messages.get(c.lang(), e.getCode(), e.getParams()))));
		}
	}

	private static Redirect start(Call c, Flow flow, String scopes, boolean offline) {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		byte[] v = new byte[32];
		RANDOM.nextBytes(v);
		String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(v); // PKCE: kept here, never in the browser
		Stores.saveOAuthState(state, Json.write(flow.withVerifier(verifier)));
		c.response().addCookie(cookie(c, state, 600));
		return Redirect.to(GoogleOAuth.authorizationUrl(redirectUri(), scopes, state, verifier, offline));
	}

	// ---------------------------------------------------------------- back from Google (google-callback.jsp)

	/**
	 * GoogleCallback state, code | error (google-callback.jsp, no transaction: the calls to Google can take a while).
	 * Always answers with a redirect back to a page; see the class comment for what comes after the "#".
	 */
	public static Object callback(Call c) {
		try {
			return finish(c);
		} catch (RuntimeException e) {
			log.log(java.util.logging.Level.SEVERE, "Google callback failed", e);
			return Redirect.to(back("index.html", "error=google"));
		}
	}

	private static Redirect finish(Call c) {
		String state = c.str("state");
		String cookie = c.cookie(COOKIE);
		c.response().addCookie(cookie(c, "", 0));
		Optional<Flow> found = state == null || state.isBlank() || state.length() > 64 ? Optional.empty()
				: Db.tx(() -> Stores.takeOAuthState(state)).flatMap(GoogleCommands::flow);
		if (found.isEmpty() || !state.equals(cookie)) {
			// unknown or expired state, or started in another browser: nothing is done
			String page = found.map(Flow::page).orElse("index.html");
			return Redirect.to(found.isPresent() && CALENDAR.equals(found.get().purpose()) ? back(page, "google=error&error=google")
					: back(page, "error=google"));
		}
		Flow flow = found.get();
		boolean calendar = CALENDAR.equals(flow.purpose());
		String code = c.str("code");
		GoogleOAuth.Tokens tokens = null;
		if (c.str("error") == null && code != null && !code.isBlank()) {
			try {
				tokens = GoogleOAuth.exchange(code, redirectUri(), flow.verifier());
			} catch (IOException | RuntimeException e) {
				log.warning("Google code exchange failed: " + e.getMessage());
			}
		}
		if (tokens == null || tokens.accessToken() == null) {
			return Redirect.to(failed(flow, "google"));
		}
		return Redirect.to(calendar ? linkCalendar(flow, tokens) : signIn(flow, tokens));
	}

	/** End of "Connect Google Calendar": keep the tokens for the participant who started it. */
	private static String linkCalendar(Flow flow, GoogleOAuth.Tokens tokens) {
		String email = null;
		try {
			email = GoogleOAuth.user(tokens.accessToken()).email();
		} catch (IOException | RuntimeException e) {
			log.info("Google user info failed: " + e.getMessage()); // the connection works without the email
		}
		String googleEmail = email;
		try {
			Db.tx(() -> {
				Participant p = Daos.participants.get(flow.participantId()).orElseThrow(() -> ApiException.notFound("Participant"));
				if (p.getApproval() == ApprovalStatus.REJECTED) {
					throw new ApiException(HttpStatus.FORBIDDEN, "registrationRejected");
				}
				GoogleCalendarService.link(p.getId(), googleEmail, tokens);
			});
		} catch (ApiException e) {
			return failed(flow, e);
		}
		return back(flow.page(), "google=connected");
	}

	/** End of "Sign in with Google": find or create the account, claim the invite, start the sign-in. */
	private static String signIn(Flow flow, GoogleOAuth.Tokens tokens) {
		GoogleOAuth.User u;
		try {
			u = GoogleOAuth.user(tokens.accessToken());
		} catch (IOException | RuntimeException e) {
			log.warning("Google user info failed: " + e.getMessage());
			return failed(flow, "google");
		}
		try {
			return Db.tx(() -> {
				SignedInUser user = AccountService.signInWithGoogle(u.subject(), u.email(), u.emailVerified(), u.name(), u.picture());
				if (flow.invite() != null) {
					user = AccountService.acceptInvite(flow.invite(), user, null, flow.lang());
					if (Boolean.TRUE.equals(flow.news())) {
						AccountService.setNewsEmails(user.accountId(), true);
					}
				}
				if (TwoFactorService.isEnabled(user.accountId())) {
					// the authenticator-app code is still needed: the page asks for it (VerifyTwoFactor with this token)
					return back(flow.page(), "token=" + enc(Sessions.create(user, true)) + "&twoFactor=1");
				}
				AuditService.log(user, null, "auth.signIn", "account", user.accountId(), user.email(), "google");
				return back(flow.page(), "token=" + enc(Sessions.create(user, false)) + "&next=" + enc(AccountService.landingPage(user)));
			});
		} catch (ApiException e) {
			return failed(flow, e);
		}
	}

	private static String failed(Flow flow, ApiException e) {
		String message = "&message=" + enc(Messages.get(flow.lang(), e.getCode(), e.getParams()));
		return CALENDAR.equals(flow.purpose()) ? back(flow.page(), "google=error&error=" + enc(e.getCode()) + message)
				: back(flow.page(), "error=" + enc(e.getCode()) + message);
	}

	private static String failed(Flow flow, String code) {
		return failed(flow, new ApiException(HttpStatus.BAD_REQUEST, code));
	}

	// ---------------------------------------------------------------- helpers

	/** The redirect URI registered with Google: google.redirect-uri, else google-callback.jsp next to ExpoConnect.jsp. */
	static String redirectUri() {
		String configured = Config.get("google.redirect-uri", null);
		if (configured != null) {
			return configured;
		}
		String api = Links.api();
		int slash = api.lastIndexOf('/');
		return (slash < 0 ? "" : api.substring(0, slash + 1)) + "google-callback.jsp";
	}

	/** A page of the site (never another site: the answer carries a sign-in token). */
	static String page(String requested, String fallback) {
		String p = requested == null ? null : requested.trim();
		return p != null && PAGE.matcher(p).matches() ? p : fallback;
	}

	/** The page under expo.base-url, with the outcome after the "#" (never sent to any server, nor in a Referer). */
	private static String back(String page, String hash) {
		return EmailService.link("/" + page) + "#" + hash;
	}

	private static Optional<Flow> flow(String json) {
		try {
			return Optional.of(Json.read(json, Flow.class));
		} catch (IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	/** Ties the Google round trip to this browser: only the browser that started it can finish it. */
	private static Cookie cookie(Call c, String value, int maxAge) {
		Cookie k = new Cookie(COOKIE, value);
		String path = c.request().getContextPath();
		k.setPath(path == null || path.isEmpty() ? "/" : path + "/");
		k.setHttpOnly(true);
		k.setSecure(c.request().isSecure());
		k.setMaxAge(maxAge);
		k.setAttribute("SameSite", "Lax"); // sent along when Google sends the browser back (a top-level navigation)
		return k;
	}

	private static String enc(String s) {
		return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
}
