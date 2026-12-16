package com.leadspotting.expoconnect.commands;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.auth.TwoFactorService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.integration.GoogleOAuth;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.Redirect;

/**
 * Signing in and out: what the sign-in page offers, the demo picker, email + password (+ the two-step code), sign-up,
 * joining an event, invites, password reset, email verification, switching events. Google sign-in is in
 * {@link GoogleCommands}. A successful sign-in answers {"token": …, "next": the page to open}; the page keeps the token
 * and sends it with every call.
 */
public final class AuthCommands {

	private AuthCommands() {
	}

	/** GetAuthOptions [event]: what the sign-in page can offer, plus the event it is for (?event=slug from a sign-up link). */
	public static Object options(Call c) {
		String slug = c.str("event");
		Event e;
		try {
			e = AccountService.event(slug);
		} catch (ApiException ex) {
			e = null;
		}
		Map<String, Object> out = new LinkedHashMap<>();
		boolean google = GoogleOAuth.enabled();
		out.put("google", google);
		// a browser navigation (GET) to the API: it sends the browser to Google, and Google back to the sign-in page
		out.put("googleUrl", google ? GoogleCommands.signInUrl(e == null || slug == null || slug.isBlank() ? null : e.getSlug()) : null);
		out.put("password", true);
		out.put("demo", AccountService.demoLoginEnabled() && (slug == null || slug.isBlank()));
		out.put("signedIn", c.user().isPresent());
		out.put("event", e == null ? null : ViewMapper.event(e, Daos.categories.byEvent(e.getId()), c.lang()));
		out.put("registrationOpen", e != null && e.isRegistrationOpen());
		return out;
	}

	/** GetDemoUsers: the fictional demo people for the demo picker; empty when demo login is switched off. */
	public static Object demoUsers(Call c) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("enabled", AccountService.demoLoginEnabled());
		if (!AccountService.demoLoginEnabled()) {
			out.put("featured", List.of());
			out.put("others", List.of());
			return out;
		}
		List<Participant> featured = Daos.participants.featured().stream().filter(Participant::isDemo).toList();
		Long eventId = featured.isEmpty() ? null : featured.get(0).getEvent().getId();
		List<Participant> all = eventId == null ? List.of() : Daos.participants.byEvent(eventId);
		out.put("featured", featured.stream().map(p -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("person", ViewMapper.person(p, c.lang()));
			m.put("superAdmin", p.getAccount() != null && p.getAccount().isSuperAdmin());
			return m;
		}).toList());
		out.put("others", all.stream().filter(p -> p.isDemo() && p.getFeaturedOrder() == null).map(ViewMapper::brief).toList());
		return out;
	}

	/** DemoSignIn participantId: enter as a fictional demo person. */
	public static Object demoSignIn(Call c) {
		return signedIn(c, AccountService.demo(c.id("participantId")));
	}

	/** SignIn email, password. Answers {token, next}, or {token, twoFactor: true} when a code from an authenticator app is needed too. */
	public static Object signIn(Call c) {
		SignedInUser user = AccountService.signIn(c.str("email"), c.str("password"));
		UserAccount a = AccountService.account(user.accountId());
		if (a != null && a.isTotpEnabled()) {
			Sessions.delete(c.token());
			Map<String, Object> out = new LinkedHashMap<>();
			out.put("twoFactor", true);
			out.put("token", Sessions.create(user, true));
			return out;
		}
		AuditService.log(user, null, "auth.signIn", "account", user.accountId(), user.email(), "password");
		return signedIn(c, user);
	}

	/**
	 * VerifyTwoFactor code: the second step of signing in (password or Google) for accounts with two-step sign-in: the
	 * code from the authenticator app, or a recovery code. Sent with the pending token SignIn gave; answers {token, next}
	 * with a new, full sign-in token. 401 "twoFactorExpired" when the pending sign-in is gone (10 minutes).
	 */
	public static Object verifyTwoFactor(Call c) {
		Sessions.Session pending = c.session().filter(Sessions.Session::pending2fa)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "twoFactorExpired"));
		SignedInUser user = pending.user();
		TwoFactorService.verifySignIn(user.accountId(), c.str("code"));
		AuditService.log(user, null, "auth.signIn", "account", user.accountId(), user.email(), user.method() + " + 2fa");
		return signedIn(c, user);
	}

	/** SignOut: ends this sign-in. */
	public static Object signOut(Call c) {
		Sessions.delete(c.token());
		return null;
	}

	// ---------------------------------------------------------------- sign-up and joining an event

	/** SignUp email, password, fullName, [newsEmails]: an account without an event yet (it joins one with Register). Answers {token, next}. */
	public static Object signUp(Call c) {
		SignedInUser user = AccountService.signUp(c.str("email"), c.str("password"), c.str("fullName"), c.lang());
		AccountService.setNewsEmails(user.accountId(), c.flag("newsEmails"));
		return signedIn(c, user);
	}

	/**
	 * JoinEvent, Data {eventSlug, fullName, email, password, company, linkedinUsername, termsAccepted, newsEmails}: the
	 * short sign-up, a new account and its event profile in one step. Answers {token, next}.
	 */
	public static Object join(Call c) {
		return signedIn(c, AccountService.join(c.data(AccountService.JoinCommand.class), c.lang()));
	}

	/** The registration form. Only fullName, company and linkedinUsername are required. */
	public record RegisterInput(String eventSlug, String fullName, String title, String type, String company, String country, String city,
			String website, String companyDescription, List<Long> companyCategoryIds, List<Long> interestIds, String businessNeed,
			String languages, String targetMarkets, String linkedinUsername, Boolean termsAccepted, Boolean newsEmails) {

		AccountService.RegistrationCommand command() {
			return new AccountService.RegistrationCommand(fullName, title, type, company, country, city, website, companyDescription,
					companyCategoryIds, interestIds, businessNeed, languages, targetMarkets, linkedinUsername);
		}
	}

	/**
	 * Register, Data {eventSlug, fullName, title, type, company, country, city, website, companyDescription,
	 * companyCategoryIds, interestIds, businessNeed, languages, targetMarkets, linkedinUsername, termsAccepted, newsEmails}:
	 * a signed-in account (e.g. after Google sign-in) joins an event; this sign-in now works in it. Answers {next}.
	 */
	public static Object register(Call c) {
		SignedInUser user = c.requireUser();
		RegisterInput body = c.data(RegisterInput.class);
		if (Boolean.TRUE.equals(body.newsEmails())) {
			AccountService.setNewsEmails(user.accountId(), true);
		}
		Event event = AccountService.event(body.eventSlug());
		Participant p = AccountService.register(user, event.getId(), body.command(), c.lang());
		Sessions.setParticipant(c.token(), p.getId());
		return Map.of("next", AccountService.landingPage(user.withParticipant(p.getId())));
	}

	// ---------------------------------------------------------------- invites

	/** GetInvite code: what an invite link is for (public: the link itself is the secret). */
	public static Object invite(Call c) {
		Participant p = AccountService.invite(c.str("code"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("fullName", p.getFullName());
		out.put("company", p.getOrganization().getName());
		out.put("email", p.getEmail());
		out.put("type", p.getType().name());
		out.put("event", ViewMapper.event(p.getEvent(), Daos.categories.byEvent(p.getEvent().getId()), c.lang()));
		out.put("signedInAs", c.user().map(SignedInUser::email).orElse(null));
		return out;
	}

	/**
	 * AcceptInvite code, [password, newsEmails]: claim the invited profile with the current account (Token), or by
	 * choosing a password for the invited email. Answers {token, next}. (With Google: SignInWithGoogle invite=code.)
	 */
	public static Object acceptInvite(Call c) {
		SignedInUser current = c.user().filter(u -> u.accountId() != null).orElse(null);
		SignedInUser user = AccountService.acceptInvite(c.str("code"), current, c.str("password"), c.lang());
		if (c.flag("newsEmails")) {
			AccountService.setNewsEmails(user.accountId(), true);
		}
		return signedIn(c, user);
	}

	// ---------------------------------------------------------------- password reset + email verification

	/** ForgotPassword email: mails a reset link if the email has an account (the answer never tells). */
	public static Object forgotPassword(Call c) {
		AccountService.forgotPassword(c.str("email"), c.lang());
		return null;
	}

	/** ResetPassword token, password: the token from the reset link; signs in everywhere else out. Answers {token, next}. */
	public static Object resetPassword(Call c) {
		return signedIn(c, AccountService.resetPassword(c.str("token"), c.str("password")));
	}

	/**
	 * VerifyEmail token: the token from the verification email (index.html?verify=…). Answers {verified: true}; opened as
	 * a link (GET) it sends the browser on to home.html?verified=1, or index.html?error=linkExpired.
	 */
	public static Object verifyEmail(Call c) {
		try {
			AccountService.verifyEmail(c.str("token"));
		} catch (ApiException e) {
			if (c.isGet()) {
				return Redirect.to(EmailService.link("/index.html?error=" + e.getCode()));
			}
			throw e;
		}
		return c.isGet() ? Redirect.to(EmailService.link("/home.html?verified=1")) : Map.of("verified", true);
	}

	/** SwitchEvent participantId: work in another event the account has joined. */
	public static Object switchEvent(Call c) {
		SignedInUser user = AccountService.switchTo(c.requireUser(), c.id("participantId"));
		Sessions.setParticipant(c.token(), user.participantId());
		return Map.of("next", AccountService.landingPage(user));
	}

	/** Starts a sign-in (any earlier one of this browser ends) and says where to go next. */
	static Map<String, Object> signedIn(Call c, SignedInUser user) {
		Sessions.delete(c.token());
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("token", Sessions.create(user, false));
		out.put("next", AccountService.landingPage(user));
		return out;
	}
}
