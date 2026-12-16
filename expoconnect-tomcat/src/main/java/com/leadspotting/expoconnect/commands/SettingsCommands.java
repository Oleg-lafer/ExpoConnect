package com.leadspotting.expoconnect.commands;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.auth.TwoFactorService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.PushSubscription;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.IcsService;
import com.leadspotting.expoconnect.service.NotificationService;
import com.leadspotting.expoconnect.service.PrivacyService;
import com.leadspotting.expoconnect.service.PushService;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.FileResult;
import com.leadspotting.expoconnect.web.Json;
import com.leadspotting.expoconnect.web.Links;

/**
 * "Account & settings": notification choices (email / push per category, daily summary), browser push, the personal
 * calendar feed (Outlook / Apple / Google), two-step sign-in, password, recent sign-ins, and the privacy tools.
 */
public final class SettingsCommands {

	private SettingsCommands() {
	}

	public record NotificationPrefs(List<String> mutedEmail, List<String> mutedPush) {
	}

	public record PushInput(String endpoint, Map<String, String> keys) {
	}

	public record ConsentInput(Boolean terms, Boolean newsEmails) {
	}

	/**
	 * GetSettings: the account (sign-in method, two-step sign-in, news emails), the last sign-ins, and, for someone in an
	 * event (not rejected), notification choices and the calendar feed.
	 */
	public static Object settings(Call c) {
		SignedInUser user = c.requireUser();
		Map<String, Object> out = new LinkedHashMap<>();
		UserAccount a = AccountService.account(user.accountId());
		Map<String, Object> account = new LinkedHashMap<>();
		account.put("email", user.email());
		account.put("method", user.method());
		account.put("hasAccount", a != null);
		account.put("hasPassword", a != null && a.getPasswordHash() != null);
		account.put("twoFactor", a != null && a.isTotpEnabled());
		account.put("recoveryCodesLeft", a == null ? 0 : TwoFactorService.recoveryCodesLeft(a));
		account.put("termsAcceptedAt", a == null || a.getTermsAcceptedAt() == null ? null : a.getTermsAcceptedAt().toString());
		account.put("newsEmails", a != null && a.isMarketingOptIn());
		account.put("superAdmin", user.superAdmin());
		out.put("account", account);
		out.put("signIns", a == null ? List.of() : Daos.audit.byActorAccount(a.getId()).stream()
				.filter(e -> e.getAction().startsWith("auth.") || e.getAction().startsWith("security.")).limit(12)
				.map(e -> Map.of("at", e.getAt().toString(), "action", e.getAction(), "how", e.getDetails() == null ? "" : e.getDetails(), "ip",
						e.getIp() == null ? "" : e.getIp())).toList());
		Participant me = user.participantId() == null ? null : c.me();
		// rejected registrations get no event notifications and no calendar feed: only account security and privacy
		if (me != null && me.getApproval() != ApprovalStatus.REJECTED) {
			Map<String, Object> n = new LinkedHashMap<>();
			n.put("categories", NotificationService.CATEGORIES);
			n.put("mutedEmail", NotificationService.mutedEmail(me));
			n.put("mutedPush", NotificationService.mutedPush(me));
			n.put("pushKey", PushService.publicKey());
			n.put("pushDevices", Daos.pushSubscriptions.byParticipant(me.getId()).size());
			n.put("hasEmail", me.getEmail() != null);
			out.put("notifications", n);
			out.put("calendarFeed", feed(me));
		}
		return out;
	}

	/** SaveNotificationSettings, Data {mutedEmail: [category…], mutedPush: [category…]}. */
	public static Object savePrefs(Call c) {
		Participant me = c.me();
		NotificationPrefs body = c.data(NotificationPrefs.class);
		me.setMutedEmail(clean(body.mutedEmail()));
		me.setMutedPush(clean(body.mutedPush()));
		Daos.participants.update(me);
		return Map.of("mutedEmail", NotificationService.mutedEmail(me), "mutedPush", NotificationService.mutedPush(me));
	}

	private static String clean(List<String> list) {
		if (list == null) {
			return "";
		}
		return String.join(",", list.stream().filter(NotificationService.CATEGORIES::contains).distinct().toList());
	}

	// ---------------------------------------------------------------- browser push

	/** GetPushKey: the key browsers subscribe with. */
	public static Object pushKey(Call c) {
		return Map.of("key", PushService.publicKey());
	}

	/** SubscribePush, Data {endpoint, keys: {p256dh, auth}}: this browser gets push notifications. */
	public static Object subscribe(Call c) {
		Participant me = c.me();
		PushInput body = c.data(PushInput.class);
		String endpoint = body.endpoint() == null ? "" : body.endpoint().trim();
		if (!endpoint.startsWith("https://") || endpoint.length() > 1000 || body.keys() == null) {
			throw ApiException.badRequest("validation");
		}
		PushSubscription s = Daos.pushSubscriptions.byEndpoint(endpoint).orElse(null);
		if (s == null) {
			String ua = c.request().getHeader("User-Agent");
			Daos.pushSubscriptions.insert(new PushSubscription(me, endpoint, body.keys().get("p256dh"), body.keys().get("auth"),
					ua == null ? null : ua.substring(0, Math.min(200, ua.length())), App.now()));
		} else {
			s.setParticipant(me);
			Daos.pushSubscriptions.update(s);
		}
		return Map.of("devices", Daos.pushSubscriptions.byParticipant(me.getId()).size());
	}

	/** UnsubscribePush, Data {endpoint}: this browser stops getting push notifications. */
	public static Object unsubscribe(Call c) {
		Participant me = c.me();
		PushInput body = c.data(PushInput.class);
		Daos.pushSubscriptions.byEndpoint(body.endpoint() == null ? "" : body.endpoint().trim())
				.filter(s -> s.getParticipant().getId().equals(me.getId())).ifPresent(Daos.pushSubscriptions::delete);
		return Map.of("devices", Daos.pushSubscriptions.byParticipant(me.getId()).size());
	}

	/** TestPush: sends a test push to my browsers (no transaction: it waits for the push services). Answers {sent: [HTTP status…]}. */
	public static Object testPush(Call c) {
		Long me = c.me().getId();
		List<String> endpoints = Db.tx(() -> Daos.pushSubscriptions.byParticipant(me).stream().map(PushSubscription::getEndpoint).toList());
		List<Integer> results = endpoints.stream().map(PushService::send).toList();
		return Map.of("sent", results);
	}

	// ---------------------------------------------------------------- calendar feed (Outlook / Apple / Google, one-way)

	/** RotateCalendarFeed: a new secret link (the old one stops working). */
	public static Object rotateFeed(Call c) {
		Participant me = c.me();
		me.setCalendarToken(EventSetupService.newCheckinCode());
		Daos.participants.update(me);
		return feed(me);
	}

	private static Map<String, Object> feed(Participant me) {
		if (me.getCalendarToken() == null) {
			me.setCalendarToken(EventSetupService.newCheckinCode());
			Daos.participants.update(me);
		}
		String https = Links.command("GetCalendarFeed", "token", me.getCalendarToken());
		String webcal = https.replaceFirst("^https?://", "webcal://");
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("url", https);
		m.put("webcal", webcal);
		m.put("outlook", "https://outlook.live.com/calendar/0/addfromweb?url=" + enc(https) + "&name=" + enc(me.getEvent().getName()));
		m.put("google", "https://calendar.google.com/calendar/r?cid=" + enc(webcal));
		m.put("publicAddress", !https.contains("://localhost") && !https.contains("://127.0.0.1"));
		return m;
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	/** GetCalendarFeed token (public, GET: calendar apps subscribe to it; the secret token is the key): my meetings as iCalendar. */
	public static Object calendarFeed(Call c) {
		String token = c.str("token");
		Optional<Participant> p = token == null || token.isBlank() ? Optional.empty() : Daos.participants.byCalendarToken(token.trim());
		if (p.isEmpty() || p.get().getAccount() == null && !p.get().isDemo() || p.get().getApproval() == ApprovalStatus.REJECTED) {
			throw ApiException.notFound("Calendar");
		}
		String ics = IcsService.feed(p.get(), Daos.meetings.forParticipant(p.get().getId()), App.now());
		return FileResult.inline("text/calendar; charset=UTF-8", ics.getBytes(StandardCharsets.UTF_8), 300);
	}

	// ---------------------------------------------------------------- security

	/** SetUpTwoFactor: a new authenticator secret {secret, uri, qrSvg} (not active until EnableTwoFactor). */
	public static Object setup2fa(Call c) {
		return TwoFactorService.setup(c.requireUser());
	}

	/** EnableTwoFactor code: the first code from the app switches two-step sign-in on. Answers {recoveryCodes} (shown once). */
	public static Object enable2fa(Call c) {
		return Map.of("recoveryCodes", TwoFactorService.enable(c.requireUser(), c.str("code")));
	}

	/** DisableTwoFactor code: an app code or a recovery code switches it off. */
	public static Object disable2fa(Call c) {
		TwoFactorService.disable(c.requireUser(), c.str("code"));
		return Map.of("twoFactor", false);
	}

	/** ChangePassword current, password: change (or, for Google-only accounts, set) the password. */
	public static Object password(Call c) {
		AccountService.changePassword(c.requireUser(), c.str("current"), c.str("password"));
		return Map.of("changed", true);
	}

	// ---------------------------------------------------------------- privacy

	/** ExportMyData: everything stored about me, as a JSON file (my-expoconnect-data.json). */
	public static Object export(Call c) {
		SignedInUser user = c.requireUser();
		Map<String, Object> body = PrivacyService.export(user);
		AuditService.log(user, null, "privacy.export", "account", user.accountId(), user.email(), null);
		return FileResult.download("application/json; charset=UTF-8", "my-expoconnect-data.json", Json.write(body));
	}

	/** DeleteMyAccount confirm: deletes the account (confirm must be "DELETE") and signs out everywhere. */
	public static Object delete(Call c) {
		SignedInUser user = c.requireUser();
		PrivacyService.deleteAccount(user, c.str("confirm"));
		Sessions.delete(c.token());
		return Map.of("deleted", true);
	}

	/** SaveConsent, Data {terms: true, newsEmails}: accept the terms (required) and choose news emails. */
	public static Object consent(Call c) {
		SignedInUser user = c.requireUser();
		ConsentInput body = c.data(ConsentInput.class);
		if (!Boolean.TRUE.equals(body.terms())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "termsRequired");
		}
		AccountService.setNewsEmails(user.accountId(), Boolean.TRUE.equals(body.newsEmails()));
		return Map.of("ok", true);
	}
}
