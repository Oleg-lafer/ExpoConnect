package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.text.Normalizer;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;


import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.EventStatus;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.model.UserAccount;

/**
 * Event setup (spec 4, 9, 13): settings, sectors, tables, people and companies of one event, the CSV import of
 * participants with invite links, and creating new events (super-admins).
 */
public final class EventSetupService {

	private EventSetupService() {
	}


	private static final String[][] DEFAULT_SECTORS = { { "MED", "Medical Devices", "ציוד רפואי", "#1B6EC2" },
			{ "PKG", "Packaging", "אריזות", "#0F9D7A" }, { "AGR", "AgriTech", "חקלאות מתקדמת", "#5E8C14" },
			{ "CYB", "Cybersecurity", "סייבר", "#6C4AB6" }, { "FNB", "Food & Beverage", "מזון ומשקאות", "#E07A1F" },
			{ "ENG", "Clean Energy", "אנרגיה נקייה", "#B45309" }, { "LOG", "Logistics", "לוגיסטיקה", "#2F7DF6" },
			{ "AUT", "Industrial Automation", "אוטומציה תעשייתית", "#D14D72" } };
	private static final Set<Integer> SLOT_SIZES = Set.of(15, 20, 30, 60);


	// ---------------------------------------------------------------- settings

	public record Settings(String name, String nameHe, String description, String descriptionHe, String venue, String venueHe, String city,
			String cityHe, String country, String startDate, String endDate, String timezone, String dayStart, String dayEnd, Integer slotMinutes,
			Integer defaultDurationMinutes, Integer bufferMinutes, Integer maxMeetingsPerDay, Integer requestTtlHours, Boolean requireApproval,
			String status, String slug, Boolean pendingHoldsTime, String brandColor, String chatMode, String registrationOpens,
			String registrationCloses) {
	}
	public static Event updateSettings(Event e, Settings s) {
		if (s.name() != null) {
			e.setName(AccountService.required(s.name(), 120));
		}
		if (s.nameHe() != null) {
			e.setNameHe(AccountService.optional(s.nameHe(), 120));
		}
		if (s.description() != null) {
			e.setDescription(AccountService.optional(s.description(), 2000));
		}
		if (s.descriptionHe() != null) {
			e.setDescriptionHe(AccountService.optional(s.descriptionHe(), 2000));
		}
		if (s.venue() != null) {
			e.setVenue(AccountService.optional(s.venue(), 120));
		}
		if (s.venueHe() != null) {
			e.setVenueHe(AccountService.optional(s.venueHe(), 120));
		}
		if (s.city() != null) {
			e.setCity(AccountService.optional(s.city(), 80));
		}
		if (s.cityHe() != null) {
			e.setCityHe(AccountService.optional(s.cityHe(), 80));
		}
		if (s.country() != null) {
			e.setCountry(AccountService.optional(s.country(), 80));
		}
		LocalDate start = s.startDate() == null ? e.getStartDate() : date(s.startDate());
		LocalDate end = s.endDate() == null ? e.getEndDate() : date(s.endDate());
		if (end.isBefore(start) || end.isAfter(start.plusDays(30))) {
			throw ApiException.badRequest("invalidDates");
		}
		e.setStartDate(start);
		e.setEndDate(end);
		if (s.timezone() != null) {
			try {
				ZoneId.of(s.timezone().trim());
			} catch (DateTimeException ex) {
				throw ApiException.badRequest("validation");
			}
			e.setTimezone(s.timezone().trim());
		}
		LocalTime from = s.dayStart() == null ? e.getDayStart() : time(s.dayStart());
		LocalTime to = s.dayEnd() == null ? e.getDayEnd() : time(s.dayEnd());
		if (!to.isAfter(from)) {
			throw ApiException.badRequest("invalidDates");
		}
		e.setDayStart(from);
		e.setDayEnd(to);
		if (s.slotMinutes() != null) {
			if (!SLOT_SIZES.contains(s.slotMinutes())) {
				throw ApiException.badRequest("validation");
			}
			e.setSlotMinutes(s.slotMinutes());
		}
		if (s.defaultDurationMinutes() != null) {
			if (!SchedulingService.DURATIONS.contains(s.defaultDurationMinutes())) {
				throw ApiException.badRequest("invalidDuration");
			}
			e.setDefaultDurationMinutes(s.defaultDurationMinutes());
		}
		if (s.bufferMinutes() != null) {
			e.setBufferMinutes(range(s.bufferMinutes(), 0, 60));
		}
		if (s.maxMeetingsPerDay() != null) {
			e.setMaxMeetingsPerDay(range(s.maxMeetingsPerDay(), 1, 50));
		}
		if (s.requestTtlHours() != null) {
			e.setRequestTtlHours(range(s.requestTtlHours(), 1, 720));
		}
		if (s.requireApproval() != null) {
			e.setRequireApproval(s.requireApproval());
		}
		// self-registration window: "" clears a date (no limit)
		LocalDate opens = s.registrationOpens() == null ? e.getRegistrationOpens() : s.registrationOpens().isBlank() ? null : date(s.registrationOpens());
		LocalDate closes = s.registrationCloses() == null ? e.getRegistrationCloses() : s.registrationCloses().isBlank() ? null : date(s.registrationCloses());
		if (opens != null && closes != null && closes.isBefore(opens)) {
			throw ApiException.badRequest("invalidRegistrationDates");
		}
		e.setRegistrationOpens(opens);
		e.setRegistrationCloses(closes);
		if (s.pendingHoldsTime() != null) {
			e.setPendingHoldsTime(s.pendingHoldsTime());
		}
		if (s.brandColor() != null) {
			String c = s.brandColor().trim();
			if (!c.isEmpty() && !c.matches("#[0-9A-Fa-f]{6}")) {
				throw ApiException.badRequest("invalidColor");
			}
			e.setBrandColor(c.isEmpty() ? null : c.toUpperCase(Locale.ROOT));
		}
		if (s.chatMode() != null && !s.chatMode().isBlank()) {
			String mode = s.chatMode().trim().toUpperCase(Locale.ROOT);
			if (!ChatService.MODES.contains(mode)) {
				throw ApiException.badRequest("validation");
			}
			e.setChatMode(mode);
		}
		if (s.status() != null && !s.status().isBlank()) {
			try {
				e.setStatus(EventStatus.valueOf(s.status().trim().toUpperCase(Locale.ROOT)));
			} catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("validation");
			}
		}
		Daos.events.update(e); // before checking the new link name
		if (s.slug() != null && !s.slug().isBlank() && !s.slug().equals(e.getSlug())) {
			String slug = s.slug().trim().toLowerCase(Locale.ROOT);
			if (!slug.matches("[a-z0-9][a-z0-9-]{2,59}")) {
				throw ApiException.badRequest("validation");
			}
			if (Daos.events.findBySlug(slug).isPresent()) {
				throw new ApiException(HttpStatus.CONFLICT, "slugTaken");
			}
			e.setSlug(slug);
			Daos.events.update(e);
		}
		return e;
	}

	// ---------------------------------------------------------------- sectors

	public record CategoryInput(String nameEn, String nameHe, String color) {
	}
	public static Category addCategory(Event e, CategoryInput in) {
		String en = AccountService.required(in.nameEn(), 60);
		String code = en.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
		code = (code.length() >= 3 ? code.substring(0, 3) : code + "XXX".substring(code.length())) + (App.clock().millis() % 1000);
		return Daos.categories.save(new Category(e, code, en, firstNonBlank(in.nameHe(), en), color(in.color())));
	}
	public static Category updateCategory(Event e, Long id, CategoryInput in) {
		Category c = category(e, id);
		if (in.nameEn() != null) {
			c.setNameEn(AccountService.required(in.nameEn(), 60));
		}
		if (in.nameHe() != null) {
			c.setNameHe(firstNonBlank(in.nameHe(), c.getNameEn()));
		}
		if (in.color() != null) {
			c.setColor(color(in.color()));
		}
		return Daos.categories.update(c);
	}

	/** Removes the sector and takes it off every person's interests and every company in the event. */
	public static void deleteCategory(Event e, Long id) {
		Category c = category(e, id);
		for (Participant p : Daos.participants.byEvent(e.getId())) {
			p.getInterests().removeIf(x -> x.getId().equals(id));
			p.getOrganization().getCategories().removeIf(x -> x.getId().equals(id));
		}
				Daos.categories.delete(c);
	}

	private static Category category(Event e, Long id) {
		Category c = Daos.categories.get(id).orElseThrow(() -> ApiException.notFound("Sector"));
		if (!c.getEvent().getId().equals(e.getId())) {
			throw ApiException.notFound("Sector");
		}
		return c;
	}

	// ---------------------------------------------------------------- tables

	public record TableInput(String code, String zone, Integer capacity, String type) {
	}
	public static MeetingResource addTable(Event e, TableInput in) {
		String code = AccountService.required(in.code(), 20);
		if (Daos.resources.byEvent(e.getId()).stream().anyMatch(r -> r.getCode().equalsIgnoreCase(code))) {
			throw new ApiException(HttpStatus.CONFLICT, "tableCodeTaken", Map.of("code", code));
		}
		MeetingResource r = new MeetingResource(e, code, firstNonBlank(in.zone(), "B2B Lounge"), in.capacity() == null ? 4 : range(in.capacity(), 2, 30),
				resourceType(in.type()));
		r.setCheckinCode(newCheckinCode());
		return Daos.resources.save(r);
	}
	public static MeetingResource updateTable(Event e, Long id, TableInput in) {
		MeetingResource r = table(e, id);
		if (in.code() != null) {
			String code = AccountService.required(in.code(), 20);
			if (Daos.resources.byEvent(e.getId()).stream().anyMatch(x -> !x.getId().equals(id) && x.getCode().equalsIgnoreCase(code))) {
				throw new ApiException(HttpStatus.CONFLICT, "tableCodeTaken", Map.of("code", code));
			}
			r.setCode(code);
		}
		if (in.zone() != null) {
			r.setZone(firstNonBlank(in.zone(), r.getZone()));
		}
		if (in.capacity() != null) {
			r.setCapacity(range(in.capacity(), 2, 30));
		}
		if (in.type() != null) {
			r.setType(resourceType(in.type()));
		}
		return Daos.resources.update(r);
	}
	public static void deleteTable(Event e, Long id) {
		MeetingResource r = table(e, id);
		if (!Daos.meetings.forResource(r.getId(), java.util.EnumSet.allOf(com.leadspotting.expoconnect.model.MeetingStatus.class),
				java.time.Instant.EPOCH, java.time.Instant.parse("9999-01-01T00:00:00Z")).isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "inUse");
		}
		Daos.resources.delete(r);
	}

	private static MeetingResource table(Event e, Long id) {
		MeetingResource r = Daos.resources.get(id).orElseThrow(() -> ApiException.notFound("Table"));
		if (!r.getEvent().getId().equals(e.getId())) {
			throw ApiException.notFound("Table");
		}
		return r;
	}

	// ---------------------------------------------------------------- people

	/** An organizer adds someone (or edits them): any type, including organizer and meeting coordinator. */
	public record PersonInput(String fullName, String email, String type, String title, String company, String country, String linkedinUsername,
			String booth, String businessNeed, String languages, List<Long> interestIds, String approval, Boolean sendInvite, Boolean companyAdmin,
			Long packageId) {

		public PersonInput(String fullName, String email, String type, String title, String company, String country, String linkedinUsername,
				String booth, String businessNeed, String languages, List<Long> interestIds, String approval, Boolean sendInvite) {
			this(fullName, email, type, title, company, country, linkedinUsername, booth, businessNeed, languages, interestIds, approval, sendInvite,
					null, null);
		}
	}

	// ---------------------------------------------------------------- participation packages (spec 4.1)

	public record PackageInput(String name, String nameHe, Integer maxRequests, Integer maxMeetingsPerDay, Boolean sponsored, String priceLabel,
			String color) {
	}

	public static List<com.leadspotting.expoconnect.model.ParticipationPackage> packages(Event e) {
		return Daos.packages.byEvent(e.getId());
	}
	public static com.leadspotting.expoconnect.model.ParticipationPackage savePackage(Event e, Long id, PackageInput in) {
		var p = id == null ? new com.leadspotting.expoconnect.model.ParticipationPackage(e, null, null, null, null, false, null, null) : pkg(e, id);
		p.setName(AccountService.required(in.name(), 60));
		p.setNameHe(AccountService.optional(in.nameHe(), 60));
		p.setMaxRequests(in.maxRequests() == null || in.maxRequests() <= 0 ? null : range(in.maxRequests(), 1, 1000));
		p.setMaxMeetingsPerDay(in.maxMeetingsPerDay() == null || in.maxMeetingsPerDay() <= 0 ? null : range(in.maxMeetingsPerDay(), 1, 50));
		p.setSponsored(Boolean.TRUE.equals(in.sponsored()));
		p.setPriceLabel(AccountService.optional(in.priceLabel(), 40));
		p.setColor(color(in.color()));
		return Daos.packages.save(p);
	}

	/** Deletes a package; its people go back to the event's defaults. */
	public static void deletePackage(Event e, Long id) {
		var p = pkg(e, id);
		for (Participant x : Daos.participants.byEvent(e.getId())) {
			if (x.getParticipationPackage() != null && x.getParticipationPackage().getId().equals(id)) {
				x.setParticipationPackage(null);
				Daos.participants.update(x);
			}
		}
		Daos.packages.delete(p);
	}

	private static com.leadspotting.expoconnect.model.ParticipationPackage pkg(Event e, Long id) {
		return Daos.packages.get(id).filter(p -> p.getEvent().getId().equals(e.getId())).orElseThrow(() -> ApiException.notFound("Package"));
	}

	private static void applyPackage(Participant p, Long packageId) {
		if (packageId == null) {
			return;
		}
		var next = packageId == 0 ? null : pkg(p.getEvent(), packageId);
		Long current = p.getParticipationPackage() == null ? null : p.getParticipationPackage().getId();
		if (!java.util.Objects.equals(current, next == null ? null : next.getId())) {
			p.setParticipationPackage(next);
			p.setPackageBoughtAt(null); // given by the organizer, not bought
		}
	}
	public record AddedMember(long accountId, long participantId) {
	}

	public enum MemberSkipReason { ALREADY_IN_EVENT, UNAVAILABLE }

	public record SkippedMember(long accountId, MemberSkipReason reason) {
	}

	public record MemberAddition(List<AddedMember> added, List<SkippedMember> skipped) {
	}

	/** Adds approved visitor profiles for existing accounts. The API wraps the batch in one transaction. */
	public static MemberAddition addMembers(Participant organizer, List<Long> accountIds, String lang) {
		List<UserAccount> accounts = new ArrayList<>();
		List<SkippedMember> skipped = new ArrayList<>();
		// Match the account-before-event lock order used by registration, and sort locks for overlapping batches.
		for (Long accountId : accountIds.stream().distinct().sorted().toList()) {
			Daos.accounts.lock(accountId).ifPresentOrElse(accounts::add,
					() -> skipped.add(new SkippedMember(accountId, MemberSkipReason.UNAVAILABLE)));
		}
		Event event = organizer.getEvent();
		Daos.events.lock(event.getId());
		List<AddedMember> added = new ArrayList<>();
		for (UserAccount account : accounts) {
			if (!Daos.participants.eventAccountCandidates(event.getId(), account.getId(), account.getEmail()).isEmpty()) {
				skipped.add(new SkippedMember(account.getId(), MemberSkipReason.ALREADY_IN_EVENT));
				continue;
			}
			Participant p = createMemberProfile(event, account, lang);
			AuditService.log(organizer, "person.add", "participant", p.getId(), p.getFullName(), "accountId=" + account.getId());
			added.add(new AddedMember(account.getId(), p.getId()));
		}
		return new MemberAddition(added, skipped);
	}

	private static Participant createMemberProfile(Event event, UserAccount account, String lang) {
		Participant previous = Daos.participants.latestApprovedAttendee(account.getId()).orElse(null);
		Participant p = new Participant();
		p.setEvent(event);
		p.setAccount(account);
		p.setEmail(account.getEmail());
		String name = account.getDisplayName();
		p.setFullName(name == null || name.isBlank() ? account.getEmail() : name.trim());
		p.setType(ParticipantType.VISITOR);
		p.setApproval(ApprovalStatus.APPROVED);
		p.setRegisteredAt(App.now());
		p.setLocale(lang);
		p.setColor(color(null));
		p.setLanguages("English");
		if (previous != null) {
			p.setTitle(previous.getTitle());
			p.setCountry(previous.getCountry());
			p.setLinkedinUsername(previous.getLinkedinUsername());
			if (previous.getLanguages() != null && !previous.getLanguages().isBlank()) {
				p.setLanguages(previous.getLanguages());
			}
			p.setOrganization(previous.getOrganization());
		}
		if (p.getOrganization() == null || p.getOrganization().getName() == null || p.getOrganization().getName().isBlank()) {
			// Profiles need a company row. Keep unnamed companies separate so unrelated attendees have separate teams.
			Organization company = new Organization();
			company.setName("");
			company.setType(AccountService.orgType(p.getType()));
			company.setColor(color(null));
			p.setOrganization(Daos.organizations.insert(company));
		}
		return Daos.participants.insert(p);
	}

	public static Participant addPerson(Participant organizer, PersonInput in, String lang) {
		Event e = organizer.getEvent();
		Daos.events.lock(e.getId());
		String mail = in.email() == null || in.email().isBlank() ? null : AccountService.validEmail(in.email());
		if (mail != null && !Daos.participants.byEventAndEmailIgnoreCase(e.getId(), mail).isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "emailInEvent", Map.of("email", mail));
		}
		Participant p = new Participant();
		p.setEvent(e);
		p.setOrganization(organizationNamed(AccountService.required(in.company(), 120), in.country(), in.type()));
		p.setFullName(AccountService.required(in.fullName(), 120));
		p.setEmail(mail);
		p.setType(in.type() == null || in.type().isBlank() ? ParticipantType.VISITOR : ProfileService.parseAnyType(in.type()));
		p.setTitle(AccountService.optional(in.title(), 120));
		p.setCountry(AccountService.optional(in.country(), 80) != null ? AccountService.optional(in.country(), 80) : p.getOrganization().getCountry());
		p.setLinkedinUsername(LinkedIn.normalizeUsername(in.linkedinUsername()));
		p.setBusinessNeed(AccountService.optional(in.businessNeed(), 1000));
		p.setLanguages(in.languages() == null || in.languages().isBlank() ? "English" : AccountService.optional(in.languages(), 200));
		p.getInterests().addAll(AccountService.pick(Daos.categories.byEvent(e.getId()), in.interestIds()));
		p.setColor(color(null));
		p.setApproval(ApprovalStatus.APPROVED);
		p.setRegisteredAt(App.now());
		p.setInviteCode(AccountService.newInviteCode());
		p.setLocale(lang);
		if (in.booth() != null && !in.booth().isBlank()) {
			p.getOrganization().setBooth(AccountService.optional(in.booth(), 20));
			Daos.organizations.update(p.getOrganization());
		}
		// the first person of a company in the event manages its team (spec 5.4)
		boolean firstOfCompany = Daos.participants.byEventAndOrganization(e.getId(), p.getOrganization().getId()).isEmpty();
		p.setCompanyAdmin(in.companyAdmin() != null ? in.companyAdmin() : firstOfCompany && p.getType().canMeet());
		applyPackage(p, in.packageId());
		Daos.participants.save(p);
		if (Boolean.TRUE.equals(in.sendInvite())) {
			sendInvite(p, organizer, lang);
		}
		return p;
	}
	public static Participant updatePerson(Participant organizer, Long id, PersonInput in) {
		Daos.events.lock(organizer.getEvent().getId());
		Participant p = person(organizer, id);
		ProfileService.updatePerson(p, new ProfileService.PersonUpdate(in.fullName(), in.title(), in.type(), in.email(), in.country(), in.languages(),
				in.businessNeed(), in.linkedinUsername(), in.interestIds()), true);
		if (in.company() != null && !in.company().isBlank() && !in.company().trim().equalsIgnoreCase(p.getOrganization().getName())) {
			p.setOrganization(organizationNamed(in.company().trim(), p.getCountry(), p.getType().name()));
		}
		if (in.booth() != null) {
			p.getOrganization().setBooth(AccountService.optional(in.booth(), 20));
			Daos.organizations.update(p.getOrganization());
		}
		if (in.companyAdmin() != null) {
			p.setCompanyAdmin(in.companyAdmin());
		}
		Daos.participants.update(p);
		applyPackage(p, in.packageId());
		if (in.approval() != null && !in.approval().isBlank()) {
			try {
				p.setApproval(ApprovalStatus.valueOf(in.approval().trim().toUpperCase(Locale.ROOT)));
			} catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("validation");
			}
		}
		if (p.getId().equals(organizer.getId()) && (!p.getType().isStaff() || !p.isApproved())) {
			throw ApiException.badRequest("cantDemoteYourself");
		}
		return Daos.participants.update(p);
	}
	public static void deletePerson(Participant organizer, Long id) {
		Participant p = person(organizer, id);
		if (p.getId().equals(organizer.getId())) {
			throw ApiException.badRequest("cantDemoteYourself");
		}
		if (Daos.meetings.countForParticipant(p.getId()) > 0) {
			throw new ApiException(HttpStatus.CONFLICT, "hasMeetings", Map.of("name", p.getFullName()));
		}
		removeParticipant(p);
	}

	/** Deletes someone without meetings and everything that points at them (notifications, marks, searches, views…). */
	public static void removeParticipant(Participant p) {
		Daos.notifications.byRecipient(p.getId(), Integer.MAX_VALUE).forEach(Daos.notifications::delete);
		Daos.blocks.deleteAll(Daos.blocks.byParticipant(p.getId()));
		Daos.rules.deleteAll(Daos.rules.byParticipant(p.getId()));
		Daos.marks.deleteAll(Daos.marks.byOwner(p.getId()));
		Daos.marks.deleteAll(Daos.marks.byTarget(p.getId()));
		Daos.savedSearches.deleteAll(Daos.savedSearches.byOwner(p.getId()));
		Daos.profileViews.deleteAll(Daos.profileViews.byViewerOrViewed(p.getId(), p.getId()));
		for (com.leadspotting.expoconnect.model.MeetingNote n : Daos.notes.mine(p.getId())) {
			if (n.getOwner().getId().equals(p.getId())) {
				Daos.notes.delete(n);
			} else {
				n.setAssignee(n.getOwner());
				Daos.notes.update(n);
			}
		}
		Daos.participants.delete(p);
	}

	/** A fresh invite link (the old one stops working); optionally emailed. */
	public static Participant invite(Participant organizer, Long id, boolean send, String lang) {
		Daos.events.lock(organizer.getEvent().getId());
		Participant p = person(organizer, id);
		if (p.getAccount() != null) {
			throw new ApiException(HttpStatus.CONFLICT, "alreadyClaimed", Map.of("name", p.getFullName()));
		}
		p.setInviteCode(AccountService.newInviteCode());
		Daos.participants.update(p);
		if (send) {
			if (p.getEmail() == null) {
				throw ApiException.badRequest("invalidEmail");
			}
			sendInvite(p, organizer, lang);
		}
		return p;
	}

	public static String inviteLink(Participant p) {
		return p.getInviteCode() == null ? null : EmailService.link("/invite.html?code=" + p.getInviteCode());
	}

	private static void sendInvite(Participant p, Participant organizer, String lang) {
		if (p.getEmail() == null) {
			return;
		}
		Event e = p.getEvent();
		String eventName = "he".equals(lang) && e.getNameHe() != null ? e.getNameHe() : e.getName();
		EmailService.queue(p.getEmail(), Messages.get(lang, "mail.invite.subject", Map.of("event", eventName)),
				Messages.get(lang, "mail.invite.body", Map.of("name", p.getFullName(), "event", eventName, "link", inviteLink(p),
						"inviter", organizer.getFullName())), e.getId());
	}

	private static Participant person(Participant organizer, Long id) {
		Participant p = Daos.participants.get(id).orElseThrow(() -> ApiException.notFound("Participant"));
		if (!p.getEvent().getId().equals(organizer.getEvent().getId())) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}

	// ---------------------------------------------------------------- CSV import

	public record ImportResult(int created, int updated, int skipped, List<Map<String, Object>> errors) {
	}

	/**
	 * Columns (header row, any order, English or Hebrew): name, email, company, type, title, country, linkedin, booth,
	 * sectors (separated by ;). Rows whose email is already in the event update that person; new rows get an invite link.
	 */
	public static ImportResult importCsv(Participant organizer, String text, boolean sendInvites, String lang) {
		List<List<String>> rows = parseCsv(text == null ? "" : text);
		if (rows.isEmpty()) {
			throw ApiException.badRequest("validation");
		}
		Map<String, Integer> col = new LinkedHashMap<>();
		List<String> header = rows.get(0);
		for (int i = 0; i < header.size(); i++) {
			String key = column(header.get(i));
			if (key != null && !col.containsKey(key)) {
				col.put(key, i);
			}
		}
		if (!col.containsKey("name") || !col.containsKey("company")) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "importHeader");
		}
		List<Category> sectors = Daos.categories.byEvent(organizer.getEvent().getId());
		int created = 0, updated = 0, skipped = 0;
		List<Map<String, Object>> errors = new ArrayList<>();
		for (int r = 1; r < rows.size(); r++) {
			List<String> row = rows.get(r);
			if (row.stream().allMatch(String::isBlank)) {
				continue;
			}
			int line = r;
			try {
				String outcome = Db.attempt(() -> { // a failed row is undone completely; the other rows are kept
				String mail = get(row, col, "email");
				List<Long> interestIds = new ArrayList<>();
				String sectorText = get(row, col, "sectors");
				if (sectorText != null) {
					for (String s : sectorText.split("[;|/]")) {
						String name = s.trim();
						sectors.stream().filter(c -> c.getNameEn().equalsIgnoreCase(name) || c.getNameHe().equals(name)).findFirst()
								.ifPresent(c -> interestIds.add(c.getId()));
					}
				}
				String type = importType(get(row, col, "type"));
				String packageName = get(row, col, "package");
				Long packageId = packageName == null ? null : Daos.packages.byEvent(organizer.getEvent().getId()).stream()
						.filter(x -> x.getName().equalsIgnoreCase(packageName.trim()) || packageName.trim().equals(x.getNameHe())).map(x -> x.getId())
						.findFirst().orElseThrow(() -> ApiException.badRequest("validation"));
				PersonInput in = new PersonInput(get(row, col, "name"), mail, type, get(row, col, "title"), get(row, col, "company"),
						get(row, col, "country"), get(row, col, "linkedin"), get(row, col, "booth"), null, null,
						interestIds.isEmpty() ? null : interestIds, null, sendInvites, null, packageId);
				List<Participant> existing = mail == null ? List.of()
						: Daos.participants.byEventAndEmailIgnoreCase(organizer.getEvent().getId(), mail.trim());
				if (!existing.isEmpty()) {
					Participant p = existing.get(0);
					if (p.isDemo()) {
						return "skipped";
					}
					updatePerson(organizer, p.getId(), new PersonInput(in.fullName(), null, in.type(), in.title(), in.company(), in.country(),
							in.linkedinUsername(), in.booth(), null, null, in.interestIds(), null, null, null, in.packageId()));
					return "updated";
				}
				addPerson(organizer, in, lang);
				return "created";
				});
				switch (outcome) {
					case "created" -> created++;
					case "updated" -> updated++;
					default -> skipped++;
				}
			} catch (ApiException ex) {
				Map<String, Object> err = new LinkedHashMap<>();
				err.put("line", line + 1);
				err.put("message", Messages.get(lang, ex.getCode(), ex.getParams()));
				errors.add(err);
			}
		}
		return new ImportResult(created, updated, skipped, errors);
	}

	private static String column(String header) {
		String h = header.trim().toLowerCase(Locale.ROOT).replace("_", " ");
		return switch (h) {
			case "name", "full name", "fullname", "שם", "שם מלא" -> "name";
			case "email", "e-mail", "mail", "אימייל", "מייל", "דוא\"ל", "דואל" -> "email";
			case "company", "organization", "organisation", "חברה", "ארגון" -> "company";
			case "type", "role", "participant type", "סוג", "סוג משתתף" -> "type";
			case "title", "job title", "position", "תפקיד" -> "title";
			case "country", "מדינה" -> "country";
			case "linkedin", "linkedin url", "linkedin username", "לינקדאין" -> "linkedin";
			case "booth", "stand", "ביתן" -> "booth";
			case "sectors", "interests", "categories", "תחומים", "תחומי עניין" -> "sectors";
			case "package", "ticket", "ticket type", "חבילה", "כרטיס" -> "package";
			default -> null;
		};
	}

	private static String importType(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String t = raw.trim().toLowerCase(Locale.ROOT);
		return switch (t) {
			case "exhibitor", "מציג" -> "EXHIBITOR";
			case "buyer", "hosted buyer", "קניין" -> "BUYER";
			case "visitor", "professional visitor", "מבקר", "מבקר מקצועי" -> "VISITOR";
			case "investor", "משקיע" -> "INVESTOR";
			case "organizer", "מארגן" -> "ORGANIZER";
			case "coordinator", "meeting coordinator", "רכז", "רכז פגישות" -> "COORDINATOR";
			default -> throw ApiException.badRequest("validation");
		};
	}

	private static String get(List<String> row, Map<String, Integer> col, String key) {
		Integer i = col.get(key);
		if (i == null || i >= row.size()) {
			return null;
		}
		String v = row.get(i).trim();
		return v.isEmpty() ? null : v;
	}

	/** RFC-4180-ish: quoted fields, "" escapes, delimiter , ; or tab (detected from the header line). */
	static List<List<String>> parseCsv(String text) {
		String t = text.startsWith("﻿") ? text.substring(1) : text;
		String firstLine = t.lines().findFirst().orElse("");
		char delim = firstLine.contains("\t") ? '\t' : count(firstLine, ';') > count(firstLine, ',') ? ';' : ',';
		List<List<String>> rows = new ArrayList<>();
		List<String> row = new ArrayList<>();
		StringBuilder cell = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < t.length(); i++) {
			char c = t.charAt(i);
			if (quoted) {
				if (c == '"') {
					if (i + 1 < t.length() && t.charAt(i + 1) == '"') {
						cell.append('"');
						i++;
					} else {
						quoted = false;
					}
				} else {
					cell.append(c);
				}
			} else if (c == '"') {
				quoted = true;
			} else if (c == delim) {
				row.add(cell.toString());
				cell.setLength(0);
			} else if (c == '\n' || c == '\r') {
				if (c == '\r' && i + 1 < t.length() && t.charAt(i + 1) == '\n') {
					i++;
				}
				row.add(cell.toString());
				cell.setLength(0);
				rows.add(row);
				row = new ArrayList<>();
			} else {
				cell.append(c);
			}
		}
		if (cell.length() > 0 || !row.isEmpty()) {
			row.add(cell.toString());
			rows.add(row);
		}
		return rows;
	}

	private static int count(String s, char c) {
		return (int) s.chars().filter(x -> x == c).count();
	}

	// ---------------------------------------------------------------- companies

	/** Companies with people in this event. */
	public static List<Organization> companies(Event e) {
		Map<Long, Organization> out = new LinkedHashMap<>();
		Daos.participants.byEvent(e.getId()).stream().map(Participant::getOrganization)
				.sorted(java.util.Comparator.comparing(o -> o.getName().toLowerCase(Locale.ROOT))).forEach(o -> out.putIfAbsent(o.getId(), o));
		return new ArrayList<>(out.values());
	}
	public static Organization company(Event e, Long id) {
		Organization o = Daos.organizations.get(id).orElseThrow(() -> ApiException.notFound("Company"));
		boolean inEvent = Daos.participants.byOrganization(id).stream().anyMatch(p -> p.getEvent().getId().equals(e.getId()));
		if (!inEvent) {
			throw ApiException.notFound("Company");
		}
		return o;
	}

	private static Organization organizationNamed(String name, String country, String type) {
		Organization o = Daos.organizations.byNameIgnoreCase(name).stream().findFirst().orElse(null);
		if (o != null) {
			return o;
		}
		o = new Organization();
		o.setName(name);
		o.setCountry(AccountService.optional(country, 80));
		ParticipantType t = type == null || type.isBlank() ? ParticipantType.VISITOR : ProfileService.parseAnyType(type);
		o.setType(AccountService.orgType(t));
		o.setColor(color(null));
		return Daos.organizations.save(o);
	}

	// ---------------------------------------------------------------- new events (super-admins)

	public record NewEvent(String name, String nameHe, String startDate, String endDate, String venue, String city, String country, String timezone) {
	}

	/** A new event in DRAFT with the standard sectors and 10 tables; the creator gets an organizer seat in it. */
	public static Event createEvent(UserAccount owner, NewEvent in) {
		LocalDate start = date(AccountService.required(in.startDate(), 10));
		LocalDate end = in.endDate() == null || in.endDate().isBlank() ? start : date(in.endDate());
		if (end.isBefore(start) || end.isAfter(start.plusDays(30))) {
			throw ApiException.badRequest("invalidDates");
		}
		Event e = new Event();
		e.setName(AccountService.required(in.name(), 120));
		e.setNameHe(AccountService.optional(in.nameHe(), 120));
		e.setVenue(AccountService.optional(in.venue(), 120));
		e.setCity(AccountService.optional(in.city(), 80));
		e.setCountry(AccountService.optional(in.country(), 80));
		String tz = in.timezone() == null || in.timezone().isBlank() ? "Asia/Jerusalem" : in.timezone().trim();
		try {
			ZoneId.of(tz);
		} catch (DateTimeException ex) {
			throw ApiException.badRequest("validation");
		}
		e.setTimezone(tz);
		e.setStartDate(start);
		e.setEndDate(end);
		e.setDayStart(LocalTime.of(9, 0));
		e.setDayEnd(LocalTime.of(18, 0));
		e.setStatus(EventStatus.DRAFT);
		e.setRequireApproval(true);
		Daos.accounts.lock(owner.getId()).orElseThrow(() -> ApiException.notFound("Account"));
		e.setOwner(owner);
		e.setSlug(uniqueSlug(e.getName()));
		Daos.events.save(e);
		for (String[] s : DEFAULT_SECTORS) {
			Daos.categories.save(new Category(e, s[0], s[1], s[2], s[3]));
		}
		for (int i = 1; i <= 10; i++) {
			MeetingResource r = new MeetingResource(e, String.format("T%02d", i), "B2B Lounge", 4, ResourceType.TABLE);
			r.setCheckinCode(newCheckinCode());
			Daos.resources.save(r);
		}
		seatFor(e, owner);
		return e;
	}

	/** The owner's organizer profile in the event (created when missing): how a super-admin "enters" an event. */
	public static Participant seatFor(Event e, UserAccount owner) {
		Daos.accounts.lock(owner.getId()).orElseThrow(() -> ApiException.notFound("Account"));
		Daos.events.lock(e.getId());
		Participant existing = Daos.participants.firstByEventAndAccount(e.getId(), owner.getId()).orElse(null);
		if (existing != null) {
			if (!existing.getType().isStaff() || !existing.isApproved()) {
				existing.setType(ParticipantType.ORGANIZER);
				existing.setApproval(ApprovalStatus.APPROVED);
				Daos.participants.update(existing);
			}
			return existing;
		}
		return newOrganizerSeat(e, owner);
	}

	public record OrganizerAssignment(Participant participant, boolean changed) {
	}

	/** Reuse the account's profile or its pending invitation inside the same event. The caller locks the account first. */
	public static OrganizerAssignment assignOrganizer(Event event, UserAccount account) {
		Daos.events.lock(event.getId());
		List<Participant> candidates = Daos.participants.eventAccountCandidates(event.getId(), account.getId(), account.getEmail());
		if (candidates.isEmpty()) {
			return new OrganizerAssignment(newOrganizerSeat(event, account), true);
		}
		Participant participant = candidates.get(0);
		UserAccount linked = participant.getAccount();
		if (candidates.size() > 1 || (linked == null ? participant.isDemo() : !linked.getId().equals(account.getId()))) {
			throw new ApiException(HttpStatus.CONFLICT, "organizerAssignmentConflict");
		}
		if (linked != null && participant.getType() == ParticipantType.ORGANIZER && participant.isApproved()
				&& participant.getInviteCode() == null) {
			return new OrganizerAssignment(participant, false);
		}
		participant.setAccount(account);
		participant.setType(ParticipantType.ORGANIZER);
		participant.setApproval(ApprovalStatus.APPROVED);
		participant.setRejectionReason(null);
		participant.setInviteCode(null);
		if (participant.getRegisteredAt() == null) {
			participant.setRegisteredAt(App.now());
		}
		return new OrganizerAssignment(Daos.participants.update(participant), true);
	}

	private static Participant newOrganizerSeat(Event e, UserAccount account) {
		Organization team = Daos.participants.byAccount(account.getId()).stream().map(Participant::getOrganization).findFirst()
				.orElseGet(() -> organizationNamed("LeadSpotting", "Israel", "ORGANIZER"));
		Participant p = new Participant();
		p.setEvent(e);
		p.setOrganization(team);
		p.setAccount(account);
		p.setFullName(account.getDisplayName() == null ? account.getEmail() : account.getDisplayName());
		p.setTitle("Event admin");
		p.setEmail(account.getEmail());
		p.setType(ParticipantType.ORGANIZER);
		p.setLanguages("English");
		p.setColor("#0B1D3A");
		p.setApproval(ApprovalStatus.APPROVED);
		p.setRegisteredAt(App.now());
		return Daos.participants.save(p);
	}

	private static String uniqueSlug(String name) {
		String base = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
				.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		if (base.length() < 3) {
			base = "event";
		}
		if (base.length() > 50) {
			base = base.substring(0, 50).replaceAll("-+$", "");
		}
		String slug = base;
		for (int i = 2; Daos.events.findBySlug(slug).isPresent(); i++) {
			slug = base + "-" + i;
		}
		return slug;
	}

	// ---------------------------------------------------------------- helpers

	private static LocalDate date(String s) {
		try {
			return LocalDate.parse(s.trim());
		} catch (DateTimeException | NullPointerException ex) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}

	private static LocalTime time(String s) {
		try {
			return LocalTime.parse(s.trim());
		} catch (DateTimeException | NullPointerException ex) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}

	private static int range(int v, int min, int max) {
		if (v < min || v > max) {
			throw ApiException.badRequest("validation");
		}
		return v;
	}

	private static ResourceType resourceType(String t) {
		if (t == null || t.isBlank()) {
			return ResourceType.TABLE;
		}
		try {
			return ResourceType.valueOf(t.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("validation");
		}
	}

	private static final String[] PALETTE = { "#1B6EC2", "#0F9D7A", "#6C4AB6", "#E07A1F", "#D14D72", "#2F7DF6", "#0E7490", "#B7791F", "#5E8C14",
			"#9D174D" };
	private static final java.util.concurrent.atomic.AtomicInteger PALETTE_INDEX = new java.util.concurrent.atomic.AtomicInteger();

	/** The requested #RRGGBB color, or the next one of the palette. */
	public static String color(String requested) {
		if (requested != null && requested.matches("#[0-9A-Fa-f]{6}")) {
			return requested.toUpperCase(Locale.ROOT);
		}
		return PALETTE[Math.floorMod(PALETTE_INDEX.getAndIncrement(), PALETTE.length)];
	}

	/** A new secret for a table's QR code. */
	public static String newCheckinCode() {
		return AccountService.newInviteCode();
	}

	private static String firstNonBlank(String a, String b) {
		return a != null && !a.isBlank() ? a.trim() : b;
	}

	/** Organization type for a participant type name (used when a new company is created on the fly). */
	static OrgType orgTypeFor(String type) {
		return AccountService.orgType(type == null ? ParticipantType.VISITOR : ProfileService.parseAnyType(type));
	}
}
