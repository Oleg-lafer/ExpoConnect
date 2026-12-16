package com.leadspotting.expoconnect.auth;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.AuthToken;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.LinkedIn;
import com.leadspotting.expoconnect.service.Messages;
import com.leadspotting.expoconnect.service.NotificationService;
import com.leadspotting.expoconnect.service.WebhookService;
import com.leadspotting.expoconnect.web.Config;

/**
 * Accounts and sign-in (email + password, demo picker), the events of an account and switching between them.
 * <p>
 * Settings: expo.demo-login (the "pick a demo person" sign-in), expo.organizer-emails and expo.super-admin-emails
 * (comma-separated emails that become organizers / super-admins).
 */
public final class AccountService {

	private static final Pattern EMAIL = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,190}\\.[^\\s@]{2,}$");
	private static final Set<ParticipantType> SELF_SERVICE_TYPES = Set.of(ParticipantType.EXHIBITOR, ParticipantType.BUYER,
			ParticipantType.VISITOR, ParticipantType.INVESTOR);
	private static final SecureRandom RANDOM = new SecureRandom();
	/** Compared against when the email is unknown, so a wrong email takes as long as a wrong password. */
	private static final String DUMMY_HASH = Passwords.hash("not-a-real-password");

	private AccountService() {
	}

	public static boolean demoLoginEnabled() {
		return Config.flag("expo.demo-login", true);
	}

	public static boolean isOrganizerEmail(String email) {
		return email != null && emailSet(Config.get("expo.organizer-emails", "")).contains(normalizeEmail(email));
	}

	static boolean isSuperAdminEmail(String email) {
		return email != null && emailSet(Config.get("expo.super-admin-emails", "")).contains(normalizeEmail(email));
	}

	// ---------------------------------------------------------------- events people sign up for

	/** The event a sign-up link points to, or the default (first open) event. */
	public static Event event(String slug) {
		if (slug != null && !slug.isBlank()) {
			return Daos.events.findBySlug(slug.trim()).orElseThrow(() -> ApiException.notFound("Event"));
		}
		return Daos.events.all().stream().filter(Event::isRegistrationOpen).findFirst()
				.or(() -> Daos.events.first()).orElseThrow(() -> ApiException.notFound("Event"));
	}

	// ---------------------------------------------------------------- sign-in

	public static SignedInUser signIn(String email, String password) {
		String e = normalizeEmail(email);
		if (e == null || e.isEmpty() || password == null) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "badCredentials");
		}
		LoginThrottle.check(e);
		UserAccount a = Daos.accounts.byEmail(e).orElse(null);
		String hash = a == null || a.getPasswordHash() == null ? DUMMY_HASH : a.getPasswordHash();
		boolean ok = Passwords.matches(password, hash) && a != null && a.getPasswordHash() != null;
		if (!ok) {
			LoginThrottle.failed(e);
			throw new ApiException(HttpStatus.UNAUTHORIZED, "badCredentials");
		}
		LoginThrottle.succeeded(e);
		return sessionUser(a, "password");
	}

	/** A fictional demo person, from the demo picker (when demo login is on). */
	public static SignedInUser demo(Long participantId) {
		if (!demoLoginEnabled() || participantId == null) {
			throw ApiException.notFound("Participant");
		}
		Participant p = Daos.participants.get(participantId).filter(Participant::isDemo).orElseThrow(() -> ApiException.notFound("Participant"));
		UserAccount a = p.getAccount();
		return new SignedInUser(a == null ? null : a.getId(), p.getId(), p.getEmail(), "demo", a != null && a.isSuperAdmin());
	}

	public static UserAccount account(Long id) {
		return id == null ? null : Daos.accounts.find(id);
	}

	/** Where to go after signing in (a page of the site, relative). */
	public static String landingPage(SignedInUser user) {
		Participant p = user.participantId() == null ? null : Daos.participants.find(user.participantId());
		if (p == null) {
			return user.superAdmin() ? "events.html" : "register.html";
		}
		return p.getType().isStaff() && p.isApproved() ? "admin.html" : "home.html";
	}

	// ---------------------------------------------------------------- events of an account

	/** The event profiles of this account (newest first). */
	public static List<Participant> memberships(SignedInUser user) {
		if (user.accountId() == null) {
			return user.participantId() == null ? List.of() : Daos.participants.get(user.participantId()).stream().toList();
		}
		return Daos.participants.byAccount(user.accountId());
	}

	/** Switch to another event profile of the same account. */
	public static SignedInUser switchTo(SignedInUser user, Long participantId) {
		Participant p = Daos.participants.get(participantId).orElseThrow(() -> ApiException.notFound("Participant"));
		boolean mine = user.accountId() != null && p.getAccount() != null && p.getAccount().getId().equals(user.accountId());
		if (!mine) {
			throw ApiException.notFound("Participant");
		}
		UserAccount a = Daos.accounts.find(user.accountId());
		if (a != null) {
			a.setLastParticipantId(p.getId());
			Daos.accounts.update(a);
		}
		return user.withParticipant(p.getId());
	}

	// ---------------------------------------------------------------- sign-up, registration, Google

	private static final String[] COLORS = { "#1B6EC2", "#0F9D7A", "#6C4AB6", "#E07A1F", "#D14D72", "#2F7DF6", "#0E7490", "#B7791F" };
	private static final java.time.Duration RESET_TTL = java.time.Duration.ofHours(2);
	private static final java.time.Duration VERIFY_TTL = java.time.Duration.ofDays(7);

	/** The registration form. Only name, company and LinkedIn are required; the rest can be filled in later. */
	public record RegistrationCommand(String fullName, String title, String type, String company, String country, String city,
			String website, String companyDescription, List<Long> companyCategoryIds, List<Long> interestIds, String businessNeed,
			String languages, String targetMarkets, String linkedinUsername) {

		public static RegistrationCommand minimal(String fullName, String company, String linkedinUsername) {
			return new RegistrationCommand(fullName, null, null, company, null, null, null, null, null, null, null, null, null, linkedinUsername);
		}
	}

	/** The one-question-at-a-time sign-up: a new account and its event profile in one step. */
	public record JoinCommand(String eventSlug, String fullName, String email, String password, String company, String linkedinUsername,
			Boolean termsAccepted, Boolean newsEmails) {
	}

	/** An account without an event profile yet (it joins an event with the registration form). */
	public static SignedInUser signUp(String email, String password, String fullName, String lang) {
		UserAccount a = newPasswordAccount(email, password, fullName, false);
		sendVerification(a, lang);
		return sessionUser(a, "password");
	}

	/** New account + event profile in one step (the short sign-up). */
	public static SignedInUser join(JoinCommand cmd, String lang) {
		Event event = event(cmd.eventSlug());
		UserAccount a = newPasswordAccount(cmd.email(), cmd.password(), cmd.fullName(), false);
		Participant p = createParticipant(a, event, RegistrationCommand.minimal(cmd.fullName(), cmd.company(), cmd.linkedinUsername()), lang);
		a.setMarketingOptIn(Boolean.TRUE.equals(cmd.newsEmails()));
		a.setLastParticipantId(p.getId());
		Daos.accounts.update(a);
		sendVerification(a, lang);
		return new SignedInUser(a.getId(), p.getId(), a.getEmail(), "password", a.isSuperAdmin());
	}

	/**
	 * Google sign-in (OpenID Connect). Finds the account by Google id, else by verified email, else creates one.
	 * Participants pre-registered with the same verified email are linked automatically.
	 */
	public static SignedInUser signInWithGoogle(String subject, String email, boolean emailVerified, String name, String picture) {
		if (subject == null || subject.isBlank()) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "badCredentials");
		}
		String e = normalizeEmail(email);
		UserAccount a = Daos.accounts.byGoogleSubject(subject).orElse(null);
		if (a == null) {
			if (e == null || e.isEmpty() || !emailVerified) {
				throw new ApiException(HttpStatus.FORBIDDEN, "googleEmailUnverified");
			}
			a = Daos.accounts.byEmail(e).orElse(null);
			if (a != null && a.getGoogleSubject() != null) {
				throw new ApiException(HttpStatus.CONFLICT, "accountConflict");
			}
			if (a != null) {
				// The password account's email was never proven (unless verified); Google just proved who owns it.
				// Drop an unverified password so whoever typed this address at sign-up can't keep using the account.
				if (!a.isEmailVerified()) {
					a.setPasswordHash(null);
				}
			} else {
				a = new UserAccount();
				a.setEmail(e);
				a.setCreatedAt(App.now());
			}
			a.setGoogleSubject(subject);
		}
		if (a.getDisplayName() == null) {
			a.setDisplayName(blankToNull(name));
		}
		a.setPictureUrl(blankToNull(picture));
		if (emailVerified) {
			a.setEmailVerified(true);
		}
		Daos.accounts.save(a);
		if (emailVerified) {
			claimPreRegistered(a);
		}
		return sessionUser(a, "google");
	}

	/** The registration form, for a signed-in account joining an event. */
	public static Participant register(SignedInUser user, Long eventId, RegistrationCommand cmd, String lang) {
		UserAccount a = Daos.accounts.lock(user.accountId()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		Event event = eventId == null ? event(null) : Daos.events.get(eventId).orElseThrow(() -> ApiException.notFound("Event"));
		Participant p = createParticipant(a, event, cmd, lang);
		a.setLastParticipantId(p.getId());
		Daos.accounts.update(a);
		return p;
	}

	public static Participant approve(Participant organizer, Long participantId) {
		Participant p = registration(organizer, participantId);
		boolean changed = p.getApproval() != ApprovalStatus.APPROVED;
		p.setApproval(ApprovalStatus.APPROVED);
		p.setRejectionReason(null);
		Daos.participants.update(p);
		if (changed) {
			NotificationService.registrationDecided(p, organizer);
			AuditService.log(organizer, "registration.approve", "participant", p.getId(), p.getFullName(), p.getOrganization().getName());
			WebhookService.participant("participant.approved", p);
		}
		return p;
	}

	public static Participant reject(Participant organizer, Long participantId, String reason) {
		Participant p = registration(organizer, participantId);
		if (p.getApproval() != ApprovalStatus.PENDING) {
			throw new ApiException(HttpStatus.CONFLICT, "invalidTransition", Map.of("status", p.getApproval().name()));
		}
		p.setApproval(ApprovalStatus.REJECTED);
		p.setRejectionReason(optional(reason, 500));
		Daos.participants.update(p);
		NotificationService.registrationDecided(p, organizer);
		AuditService.log(organizer, "registration.reject", "participant", p.getId(), p.getFullName(), p.getRejectionReason());
		return p;
	}

	// ---------------------------------------------------------------- invite links (organizer imports / adds people)

	public static Participant invite(String code) {
		if (code == null || code.isBlank()) {
			throw ApiException.notFound("Invite");
		}
		return Daos.participants.byInviteCode(code.trim()).orElseThrow(() -> ApiException.notFound("Invite"));
	}

	/**
	 * Claim an invited profile: either with the current account (signed in, e.g. with Google) or by setting a
	 * password for the invited email. The link itself is the proof (the organizer sent it to that person).
	 */
	public static SignedInUser acceptInvite(String code, SignedInUser current, String password, String lang) {
		Long eventId = Daos.participants.eventIdByInviteCode(code == null ? null : code.trim())
				.orElseThrow(() -> ApiException.notFound("Invite"));
		Long accountId = current == null ? null : current.accountId();
		UserAccount a = accountId == null ? null
				: Daos.accounts.lock(accountId).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		Daos.events.lock(eventId);
		// The assignment path can consume the invitation while this request waits for the event lock.
		Participant p = invite(code);
		String method;
		if (a != null) {
			method = current.method();
			if (Daos.participants.firstByEventAndAccount(p.getEvent().getId(), a.getId()).filter(x -> !x.getId().equals(p.getId())).isPresent()) {
				throw new ApiException(HttpStatus.CONFLICT, "alreadyRegistered");
			}
		} else {
			if (p.getEmail() == null || p.getEmail().isBlank()) {
				throw ApiException.badRequest("invalidEmail");
			}
			if (Daos.accounts.byEmail(normalizeEmail(p.getEmail())).isPresent()) {
				throw new ApiException(HttpStatus.CONFLICT, "inviteSignInFirst");
			}
			a = newPasswordAccount(p.getEmail(), password, p.getFullName(), true);
			a.setEmailVerified(true);
			method = "password";
		}
		p.setAccount(a);
		p.setInviteCode(null);
		p.setApproval(ApprovalStatus.APPROVED);
		if (p.getRegisteredAt() == null) {
			p.setRegisteredAt(App.now());
		}
		p.setLocale(lang);
		Daos.participants.update(p);
		a.setLastParticipantId(p.getId());
		Daos.accounts.update(a);
		return new SignedInUser(a.getId(), p.getId(), a.getEmail(), method, a.isSuperAdmin());
	}

	// ---------------------------------------------------------------- password reset + email verification

	/** Always "ok" to the caller (doesn't reveal whether the email has an account). */
	public static void forgotPassword(String rawEmail, String lang) {
		String e = normalizeEmail(rawEmail);
		if (e == null || e.isBlank()) {
			return;
		}
		Daos.accounts.byEmail(e).ifPresent(a -> {
			String token = newToken(AuthToken.Purpose.RESET_PASSWORD, a, RESET_TTL);
			EmailService.queue(a.getEmail(), Messages.get(lang, "mail.reset.subject"),
					Messages.get(lang, "mail.reset.body", Map.of("link", EmailService.link("/reset.html?token=" + token))), null);
		});
	}

	public static SignedInUser resetPassword(String token, String password) {
		AuthToken t = useToken(token, AuthToken.Purpose.RESET_PASSWORD);
		UserAccount a = t.getAccount();
		checkPassword(password);
		a.setPasswordHash(Passwords.hash(password));
		a.setEmailVerified(true); // they received the email
		Daos.accounts.update(a);
		LoginThrottle.succeeded(a.getEmail());
		claimPreRegistered(a);
		Sessions.deleteForAccount(a.getId()); // other sign-ins end with the old password
		return sessionUser(a, "password");
	}

	public static void verifyEmail(String token) {
		AuthToken t = useToken(token, AuthToken.Purpose.VERIFY_EMAIL);
		t.getAccount().setEmailVerified(true);
		Daos.accounts.update(t.getAccount());
		claimPreRegistered(t.getAccount());
	}

	/** @param viaInvite the invite link proves the email, so organizer-created profiles may be claimed */
	private static UserAccount newPasswordAccount(String rawEmail, String password, String fullName, boolean viaInvite) {
		String e = validEmail(rawEmail);
		checkPassword(password);
		if (Daos.accounts.byEmail(e).isPresent()) {
			throw new ApiException(HttpStatus.CONFLICT, "emailTaken");
		}
		// A profile the organizer created with this email can only be claimed with proof of the email
		// (the invite link, Google, or the verification email) — otherwise anyone could take it over.
		if (!viaInvite && Daos.participants.hasUnlinkedProfile(e)) {
			throw new ApiException(HttpStatus.CONFLICT, "emailPreRegistered");
		}
		UserAccount a = new UserAccount();
		a.setEmail(e);
		a.setPasswordHash(Passwords.hash(password));
		a.setDisplayName(blankToNull(fullName));
		a.setCreatedAt(App.now());
		a.setLastLoginAt(App.now());
		a.setSuperAdmin(isSuperAdminEmail(e));
		return Daos.accounts.insert(a);
	}

	private static Participant createParticipant(UserAccount a, Event event, RegistrationCommand cmd, String lang) {
		Daos.events.lock(event.getId());
		if (!isOrganizerEmail(a.getEmail()) && !event.isRegistrationOpen()) {
			// before the first sign-up day, after the deadline, or the event isn't taking sign-ups at all
			java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("he".equals(lang) ? "d.M.yyyy" : "d MMM yyyy", Locale.ENGLISH);
			String state = event.registrationState();
			if ("NOT_YET".equals(state)) {
				throw new ApiException(HttpStatus.CONFLICT, "registrationNotYet", Map.of("date", event.getRegistrationOpens().format(f)));
			}
			if (event.getStatus().registrationOpen() && event.getRegistrationCloses() != null) {
				throw new ApiException(HttpStatus.CONFLICT, "registrationEnded", Map.of("date", event.getRegistrationCloses().format(f)));
			}
			throw new ApiException(HttpStatus.CONFLICT, "registrationClosed");
		}
		if (Daos.participants.firstByEventAndAccount(event.getId(), a.getId()).isPresent()) {
			throw new ApiException(HttpStatus.CONFLICT, "alreadyRegistered");
		}
		boolean organizer = isOrganizerEmail(a.getEmail());
		ParticipantType type = organizer ? ParticipantType.ORGANIZER
				: cmd.type() == null || cmd.type().isBlank() ? ParticipantType.VISITOR : parseType(cmd.type());
		String fullName = required(cmd.fullName(), 120);
		String company = required(cmd.company(), 120);
		String linkedin = LinkedIn.normalizeUsername(cmd.linkedinUsername());
		if (linkedin == null && !organizer) {
			throw ApiException.badRequest("linkedinRequired");
		}
		List<Category> eventCategories = Daos.categories.byEvent(event.getId());
		Organization org = Daos.organizations.byNameIgnoreCase(company).stream().findFirst().orElse(null);
		if (org == null) {
			org = new Organization();
			org.setName(company);
			org.setCountry(optional(cmd.country(), 80));
			org.setCity(optional(cmd.city(), 80));
			org.setWebsite(optional(cmd.website(), 200));
			org.setDescription(optional(cmd.companyDescription(), 2000));
			org.setType(orgType(type));
			org.setTargetMarkets(optional(cmd.targetMarkets(), 500));
			org.setColor(COLORS[Math.floorMod(company.toLowerCase(Locale.ROOT).hashCode(), COLORS.length)]);
			org.getCategories().addAll(pick(eventCategories, cmd.companyCategoryIds()));
			Daos.organizations.insert(org);
		}
		// the first person of a company to join the event manages its team (spec 5.4)
		boolean firstOfCompany = Daos.participants.byEventAndOrganization(event.getId(), org.getId()).isEmpty();
		Participant p = new Participant();
		p.setEvent(event);
		p.setOrganization(org);
		p.setAccount(a);
		p.setFullName(fullName);
		p.setTitle(optional(cmd.title(), 120));
		p.setEmail(a.getEmail());
		p.setType(type);
		p.setCountry(optional(cmd.country(), 80) != null ? optional(cmd.country(), 80) : org.getCountry());
		p.setLanguages(cmd.languages() == null || cmd.languages().isBlank() ? "English" : optional(cmd.languages(), 200));
		p.setBusinessNeed(optional(cmd.businessNeed(), 1000));
		p.setLinkedinUsername(linkedin);
		p.setColor(COLORS[Math.floorMod(a.getEmail().hashCode(), COLORS.length)]);
		p.getInterests().addAll(pick(eventCategories, cmd.interestIds()));
		p.setApproval(organizer || !event.isRequireApproval() ? ApprovalStatus.APPROVED : ApprovalStatus.PENDING);
		p.setRegisteredAt(App.now());
		p.setLocale(com.leadspotting.expoconnect.service.Messages.lang(lang));
		p.setCompanyAdmin(type.canMeet() && firstOfCompany);
		Daos.participants.insert(p);
		if (a.getDisplayName() == null) {
			a.setDisplayName(fullName);
			Daos.accounts.update(a);
		}
		WebhookService.participant("participant.registered", p);
		if (p.getApproval() == ApprovalStatus.PENDING) {
			NotificationService.registrationReceived(p);
		}
		return p;
	}

	private static Participant registration(Participant organizer, Long participantId) {
		if (organizer.getType() != ParticipantType.ORGANIZER) {
			throw new ApiException(HttpStatus.FORBIDDEN, "organizerOnly");
		}
		Participant p = Daos.participants.get(participantId).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!p.getEvent().getId().equals(organizer.getEvent().getId())) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}

	private static void sendVerification(UserAccount a, String lang) {
		String token = newToken(AuthToken.Purpose.VERIFY_EMAIL, a, VERIFY_TTL);
		EmailService.queue(a.getEmail(), Messages.get(lang, "mail.verify.subject"),
				Messages.get(lang, "mail.verify.body", Map.of("link", EmailService.link("/index.html?verify=" + token))), null);
	}

	private static String newToken(AuthToken.Purpose purpose, UserAccount a, java.time.Duration ttl) {
		String token = Sessions.newToken();
		Daos.authTokens.insert(new AuthToken(Sessions.hash(token), purpose, a, App.now().plus(ttl)));
		return token;
	}

	private static AuthToken useToken(String token, AuthToken.Purpose purpose) {
		AuthToken t = token == null ? null : Daos.authTokens.byTokenHash(Sessions.hash(token.trim())).orElse(null);
		if (t == null || t.getPurpose() != purpose || t.getUsedAt() != null || t.getExpiresAt().isBefore(App.now())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "linkExpired");
		}
		t.setUsedAt(App.now());
		Daos.authTokens.update(t);
		return t;
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s.trim();
	}
	// ---------------------------------------------------------------- password and news emails

	/** Change (or, for Google-only accounts, set) the password. The current one is needed when there is one. */
	public static void changePassword(SignedInUser user, String current, String next) {
		UserAccount a = Daos.accounts.get(user.accountId() == null ? -1L : user.accountId())
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "notLoggedIn"));
		if (a.getPasswordHash() != null && (current == null || !Passwords.matches(current, a.getPasswordHash()))) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "badCredentials");
		}
		checkPassword(next);
		a.setPasswordHash(Passwords.hash(next));
		Daos.accounts.update(a);
		AuditService.log(user, null, "security.password", "account", a.getId(), a.getEmail(), null);
	}

	/** News e-mails: an optional, separate choice (sign-up doesn't ask anyone to accept terms). */
	public static void setNewsEmails(Long accountId, boolean wanted) {
		Daos.accounts.get(accountId == null ? -1L : accountId).ifPresent(a -> {
			a.setMarketingOptIn(wanted);
			Daos.accounts.update(a);
		});
	}

	// ---------------------------------------------------------------- helpers

	static SignedInUser sessionUser(UserAccount a, String method) {
		a.setLastLoginAt(App.now());
		if (isSuperAdminEmail(a.getEmail())) {
			a.setSuperAdmin(true);
		}
		Daos.accounts.update(a);
		if (a.isEmailVerified()) {
			claimPreRegistered(a); // people an organizer added with this email since the last sign-in
		}
		List<Participant> mine = Daos.participants.byAccount(a.getId());
		Participant current = mine.stream().filter(p -> p.getId().equals(a.getLastParticipantId())).findFirst()
				.orElse(mine.isEmpty() ? null : mine.get(0));
		return new SignedInUser(a.getId(), current == null ? null : current.getId(), a.getEmail(), method, a.isSuperAdmin());
	}

	/** Links unclaimed, organizer-created profiles with this (verified) email to the account. */
	static void claimPreRegistered(UserAccount a) {
		for (Long eventId : Daos.participants.eventsWithUnlinkedProfiles(a.getEmail())) {
			Daos.events.lock(eventId);
			Participant p = Daos.participants.firstUnlinkedProfile(eventId, a.getEmail()).orElse(null);
			if (p != null && Daos.participants.firstByEventAndAccount(eventId, a.getId()).isEmpty()) {
				p.setAccount(a);
				p.setInviteCode(null);
				if (p.getRegisteredAt() == null) {
					p.setRegisteredAt(App.now());
				}
				Daos.participants.update(p);
			}
		}
	}

	/** Random code for invite links. */
	public static String newInviteCode() {
		byte[] bytes = new byte[18];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static void checkPassword(String password) {
		if (password == null || password.length() < 8 || password.length() > 200) {
			throw ApiException.badRequest("weakPassword");
		}
	}

	private static Set<String> emailSet(String csv) {
		return Arrays.stream((csv == null ? "" : csv).split(",")).map(AccountService::normalizeEmail)
				.filter(e -> e != null && !e.isEmpty()).collect(Collectors.toUnmodifiableSet());
	}

	public static String normalizeEmail(String email) {
		return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
	}

	public static String validEmail(String email) {
		String e = normalizeEmail(email);
		if (e == null || e.length() > 254 || !EMAIL.matcher(e).matches()) {
			throw ApiException.badRequest("invalidEmail");
		}
		return e;
	}

	public static ParticipantType parseType(String type) {
		try {
			ParticipantType t = ParticipantType.valueOf(type == null ? "" : type.trim().toUpperCase(Locale.ROOT));
			if (SELF_SERVICE_TYPES.contains(t)) {
				return t;
			}
		} catch (IllegalArgumentException ignored) {
			// fall through
		}
		throw ApiException.badRequest("validation");
	}

	public static OrgType orgType(ParticipantType type) {
		return switch (type) {
			case EXHIBITOR -> OrgType.MANUFACTURER;
			case BUYER -> OrgType.RETAILER;
			case INVESTOR -> OrgType.INVESTOR;
			case ORGANIZER, COORDINATOR -> OrgType.ORGANIZER;
			default -> OrgType.SERVICES;
		};
	}

	public static List<Category> pick(List<Category> eventCategories, List<Long> ids) {
		if (ids == null || ids.isEmpty()) {
			return List.of();
		}
		return eventCategories.stream().filter(c -> ids.contains(c.getId())).toList();
	}

	public static String required(String value, int max) {
		String v = optional(value, max);
		if (v == null) {
			throw ApiException.badRequest("validation");
		}
		return v;
	}

	public static String optional(String value, int max) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String v = value.trim();
		if (v.length() > max) {
			throw ApiException.badRequest("validation");
		}
		return v;
	}
}
