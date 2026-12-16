package com.leadspotting.expoconnect.commands;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.dao.ParticipantDao;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.ArrivalService;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.ChatService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventSetupService.CategoryInput;
import com.leadspotting.expoconnect.service.EventSetupService.PackageInput;
import com.leadspotting.expoconnect.service.EventSetupService.PersonInput;
import com.leadspotting.expoconnect.service.EventSetupService.Settings;
import com.leadspotting.expoconnect.service.EventSetupService.TableInput;
import com.leadspotting.expoconnect.service.EventTime;
import com.leadspotting.expoconnect.service.ProfileService;
import com.leadspotting.expoconnect.web.Call;

/**
 * Event setup for organizers of the current event (super-admins get an organizer seat in events they create):
 * settings and sign-up link, sectors, tables, packages, people (add, edit, invite, import), arrivals, companies.
 */
public final class EventSetupCommands {

	private EventSetupCommands() {
	}

	public record ImportInput(String csv, Boolean sendInvites) {
	}

	public record InviteInput(Boolean send) {
	}

	public record LogoInput(String dataUrl) {
	}

	public record MemberOption(long accountId, String name, String maskedEmail) {
	}

	// ---------------------------------------------------------------- settings

	/** GetEventSettings. */
	public static Object settings(Call c) {
		return settingsView(c.organizer().getEvent());
	}

	/** SaveEventSettings, Data {name, nameHe, …, registrationCloses} (only the fields sent are changed). */
	public static Object saveSettings(Call c) {
		Participant me = c.organizer();
		Settings body = c.data(Settings.class);
		Event e = EventSetupService.updateSettings(me.getEvent(), body);
		AuditService.log(me, "event.settings", "event", e.getId(), e.getName(), changedFields(body));
		return settingsView(e);
	}

	/** Names of the fields that were sent (for the audit trail). */
	static String changedFields(Record r) {
		List<String> names = new ArrayList<>();
		for (var rc : r.getClass().getRecordComponents()) {
			try {
				Object v = rc.getAccessor().invoke(r);
				if (v != null) {
					names.add(rc.getName() + (v instanceof String s && s.length() <= 40 ? "=" + s : v instanceof Number || v instanceof Boolean ? "=" + v : ""));
				}
			} catch (ReflectiveOperationException ex) {
				// skip
			}
		}
		return String.join(", ", names);
	}

	private static Map<String, Object> settingsView(Event e) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", e.getId());
		m.put("name", e.getName());
		m.put("nameHe", e.getNameHe());
		m.put("description", e.getDescription());
		m.put("descriptionHe", e.getDescriptionHe());
		m.put("venue", e.getVenue());
		m.put("venueHe", e.getVenueHe());
		m.put("city", e.getCity());
		m.put("cityHe", e.getCityHe());
		m.put("country", e.getCountry());
		m.put("startDate", e.getStartDate().toString());
		m.put("endDate", e.getEndDate().toString());
		m.put("timezone", e.getTimezone());
		m.put("dayStart", e.getDayStart().format(EventTime.HHMM));
		m.put("dayEnd", e.getDayEnd().format(EventTime.HHMM));
		m.put("slotMinutes", e.getSlotMinutes());
		m.put("defaultDurationMinutes", e.getDefaultDurationMinutes());
		m.put("bufferMinutes", e.getBufferMinutes());
		m.put("maxMeetingsPerDay", e.getMaxMeetingsPerDay());
		m.put("requestTtlHours", e.getRequestTtlHours());
		m.put("requireApproval", e.isRequireApproval());
		m.put("registrationOpens", e.getRegistrationOpens() == null ? null : e.getRegistrationOpens().toString());
		m.put("registrationCloses", e.getRegistrationCloses() == null ? null : e.getRegistrationCloses().toString());
		m.put("registrationState", e.registrationState());
		m.put("pendingHoldsTime", e.isPendingHoldsTime());
		m.put("brandColor", e.getBrandColor());
		m.put("chatMode", ChatService.mode(e));
		m.put("logoUrl", ViewMapper.eventLogoUrl(e));
		m.put("mapUrl", ViewMapper.mapUrl(e));
		m.put("status", e.getStatus().name());
		m.put("slug", e.getSlug());
		m.put("signupLink", EmailService.link("/index.html?event=" + e.getSlug()));
		m.put("owner", e.getOwner() == null ? null : e.getOwner().getDisplayName());
		m.put("participants", Daos.participants.countByEvent(e.getId()));
		m.put("meetings", Daos.meetings.countByEvent(e.getId()));
		return m;
	}

	// ---------------------------------------------------------------- sectors

	/** GetSectors: the event's sectors with how many people chose each. */
	public static Object sectors(Call c) {
		Event e = c.organizer().getEvent();
		List<Participant> people = Daos.participants.byEvent(e.getId());
		return Daos.categories.byEvent(e.getId()).stream().map(cat -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", cat.getId());
			m.put("nameEn", cat.getNameEn());
			m.put("nameHe", cat.getNameHe());
			m.put("color", cat.getColor());
			m.put("people", people.stream().filter(p -> p.getInterests().stream().anyMatch(x -> x.getId().equals(cat.getId()))).count());
			return m;
		}).toList();
	}

	/** AddSector, Data {nameEn, nameHe, color}. */
	public static Object addSector(Call c) {
		Participant me = c.organizer();
		Category cat = EventSetupService.addCategory(me.getEvent(), c.data(CategoryInput.class));
		AuditService.log(me, "sector.add", "sector", cat.getId(), cat.getNameEn(), null);
		return sector(cat);
	}

	/** UpdateSector id, Data {nameEn, nameHe, color}. */
	public static Object updateSector(Call c) {
		Participant me = c.organizer();
		CategoryInput body = c.data(CategoryInput.class);
		Category cat = EventSetupService.updateCategory(me.getEvent(), c.id("id"), body);
		AuditService.log(me, "sector.edit", "sector", cat.getId(), cat.getNameEn(), changedFields(body));
		return sector(cat);
	}

	/** DeleteSector id. */
	public static Object deleteSector(Call c) {
		Participant me = c.organizer();
		Long id = c.id("id");
		EventSetupService.deleteCategory(me.getEvent(), id);
		AuditService.log(me, "sector.delete", "sector", id, null, null);
		return null;
	}

	private static Map<String, Object> sector(Category cat) {
		return Map.of("id", cat.getId(), "nameEn", cat.getNameEn(), "nameHe", cat.getNameHe(), "color", cat.getColor());
	}

	// ---------------------------------------------------------------- tables

	/** GetTables. */
	public static Object tables(Call c) {
		Event e = c.organizer().getEvent();
		return Daos.resources.byEvent(e.getId()).stream().map(EventSetupCommands::table).toList();
	}

	/** AddTable, Data {code, zone, capacity, type}. */
	public static Object addTable(Call c) {
		Participant me = c.organizer();
		MeetingResource r = EventSetupService.addTable(me.getEvent(), c.data(TableInput.class));
		AuditService.log(me, "table.add", "table", r.getId(), r.getCode(), r.getZone());
		return table(r);
	}

	/** UpdateTable id, Data {code, zone, capacity, type}. */
	public static Object updateTable(Call c) {
		Participant me = c.organizer();
		TableInput body = c.data(TableInput.class);
		MeetingResource r = EventSetupService.updateTable(me.getEvent(), c.id("id"), body);
		AuditService.log(me, "table.edit", "table", r.getId(), r.getCode(), changedFields(body));
		return table(r);
	}

	/** DeleteTable id. */
	public static Object deleteTable(Call c) {
		Participant me = c.organizer();
		Long id = c.id("id");
		EventSetupService.deleteTable(me.getEvent(), id);
		AuditService.log(me, "table.delete", "table", id, null, null);
		return null;
	}

	private static Map<String, Object> table(MeetingResource r) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", r.getId());
		m.put("code", r.getCode());
		m.put("zone", r.getZone());
		m.put("capacity", r.getCapacity());
		m.put("type", r.getType().name());
		m.put("mapX", r.getMapX());
		m.put("mapY", r.getMapY());
		return m;
	}

	// ---------------------------------------------------------------- participation packages

	/** GetEventPackages: the event's packages with how many people have each. */
	public static Object packages(Call c) {
		Event e = c.organizer().getEvent();
		List<Participant> people = Daos.participants.byEvent(e.getId());
		return Daos.packages.byEvent(e.getId()).stream().map(p -> {
			Map<String, Object> m = packageView(p);
			m.put("people", people.stream().filter(x -> x.getParticipationPackage() != null && x.getParticipationPackage().getId().equals(p.getId()))
					.count());
			return m;
		}).toList();
	}

	/** AddPackage, Data {name, nameHe, maxRequests, maxMeetingsPerDay, sponsored, priceLabel, color}. */
	public static Object addPackage(Call c) {
		Participant me = c.organizer();
		PackageInput body = c.data(PackageInput.class);
		ParticipationPackage p = EventSetupService.savePackage(me.getEvent(), null, body);
		AuditService.log(me, "package.add", "package", p.getId(), p.getName(), changedFields(body));
		return packageView(p);
	}

	/** UpdatePackage id, Data {name, nameHe, maxRequests, maxMeetingsPerDay, sponsored, priceLabel, color}. */
	public static Object updatePackage(Call c) {
		Participant me = c.organizer();
		PackageInput body = c.data(PackageInput.class);
		ParticipationPackage p = EventSetupService.savePackage(me.getEvent(), c.id("id"), body);
		AuditService.log(me, "package.edit", "package", p.getId(), p.getName(), changedFields(body));
		return packageView(p);
	}

	/** DeletePackage id: its people go back to the event's defaults. */
	public static Object deletePackage(Call c) {
		Participant me = c.organizer();
		Long id = c.id("id");
		EventSetupService.deletePackage(me.getEvent(), id);
		AuditService.log(me, "package.delete", "package", id, null, null);
		return null;
	}

	static Map<String, Object> packageView(ParticipationPackage p) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", p.getId());
		m.put("name", p.getName());
		m.put("nameHe", p.getNameHe());
		m.put("maxRequests", p.getMaxRequests());
		m.put("maxMeetingsPerDay", p.getMaxMeetingsPerDay());
		m.put("sponsored", p.isSponsored());
		m.put("priceLabel", p.getPriceLabel());
		m.put("color", p.getColor());
		return m;
	}

	// ---------------------------------------------------------------- people

	/**
	 * GetPeople [page, size = 50, q, type, approval]: everyone in the event. With {@code page}: one page, filtered by the
	 * database (q = name / company / email) — for events with thousands of people. Organizers and coordinators.
	 */
	public static Object people(Call c) {
		String lang = c.lang();
		Event e = c.staff().getEvent();
		Integer page = c.integer("page");
		int size = c.integer("size", 50);
		if (page == null) {
			return Daos.participants.byEvent(e.getId()).stream().map(p -> person(p, lang)).toList();
		}
		String type = c.str("type", "");
		String approval = c.str("approval", "");
		ParticipantType t = parse(ParticipantType.class, type);
		ApprovalStatus a = parse(ApprovalStatus.class, approval);
		if ((!type.isBlank() && t == null) || (!approval.isBlank() && a == null)) {
			return Paging.page(List.<Participant>of(), page, size, p -> person(p, lang));
		}
		int s = Math.max(1, Math.min(size, Paging.MAX_SIZE));
		int pg = Math.max(0, page);
		ParticipantDao.PageOf found = Daos.participants.search(e.getId(), like(c.str("q", "")), t, a, pg, s);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("items", found.items().stream().map(p -> person(p, lang)).toList());
		out.put("total", found.total());
		out.put("page", pg);
		out.put("size", s);
		out.put("hasMore", (long) (pg + 1) * s < found.total());
		return out;
	}

	/** "%term%" for a LIKE with ! as the escape character. */
	private static String like(String q) {
		return "%" + q.trim().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
	}

	private static <E extends Enum<E>> E parse(Class<E> type, String value) {
		try {
			return value == null || value.isBlank() ? null : Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** SearchEventMembers [q, page, size = 25]: available accounts in the current organizer's event. */
	public static Object searchMembers(Call c) {
		long eventId = c.organizer().getEvent().getId();
		int page = Math.max(0, c.integer("page", 0));
		int size = Math.max(1, Math.min(Paging.MAX_SIZE, c.integer("size", 25)));
		String query = c.str("q", "").trim().toLowerCase(Locale.ROOT);
		var matches = Daos.accounts.availableForEvent(eventId, query, like(query), size + 1, (long) page * size);
		var items = matches.stream().limit(size).map(account -> {
			String name = account.displayName();
			if (name == null || name.isBlank() || name.trim().equalsIgnoreCase(account.email())) {
				name = null;
			}
			String email = account.email();
			int at = email.lastIndexOf('@');
			String masked = "•••";
			if (at > 0) {
				int first = email.offsetByCodePoints(0, 1);
				masked = (first < at ? email.substring(0, first) : "") + masked + email.substring(at);
			}
			return new MemberOption(account.accountId(), name, masked);
		}).toList();
		return Map.of("items", items, "page", page, "size", size, "hasMore", matches.size() > size);
	}

	/** AddEventMembers, Data {accountIds}: add accounts as approved visitors in the current event. */
	public static Object addMembers(Call c) {
		Participant organizer = c.organizer();
		var selection = c.data().path("accountIds");
		if (!selection.isArray() || selection.isEmpty()) {
			throw ApiException.badRequest("validation");
		}
		List<Long> accountIds = new ArrayList<>();
		for (var id : selection) {
			if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
				throw ApiException.badRequest("validation");
			}
			accountIds.add(id.longValue());
		}
		return EventSetupService.addMembers(organizer, accountIds, c.lang());
	}

	/** AddPerson, Data {fullName, email, type, title, company, country, linkedinUsername, booth, businessNeed, languages, interestIds, approval, sendInvite, companyAdmin, packageId}. */
	public static Object addPerson(Call c) {
		String lang = c.lang();
		Participant me = c.organizer();
		Participant p = EventSetupService.addPerson(me, c.data(PersonInput.class), lang);
		AuditService.log(me, "person.add", "participant", p.getId(), p.getFullName(), p.getType() + " · " + p.getOrganization().getName());
		return person(p, lang);
	}

	/** UpdatePerson id, Data {same fields as AddPerson; only the ones sent are changed; packageId 0 = no package}. */
	public static Object updatePerson(Call c) {
		Participant me = c.organizer();
		PersonInput body = c.data(PersonInput.class);
		Participant p = EventSetupService.updatePerson(me, c.id("id"), body);
		AuditService.log(me, "person.edit", "participant", p.getId(), p.getFullName(), changedFields(body));
		return person(p, c.lang());
	}

	/** DeletePerson id (only people without meetings). */
	public static Object deletePerson(Call c) {
		Participant me = c.organizer();
		Long id = c.id("id");
		String name = Daos.participants.get(id).map(Participant::getFullName).orElse(null);
		EventSetupService.deletePerson(me, id);
		AuditService.log(me, "person.delete", "participant", id, name, null);
		return null;
	}

	/** InvitePerson id, Data {send}: a fresh invite link; emailed when {@code send}. */
	public static Object invite(Call c) {
		String lang = c.lang();
		Participant me = c.organizer();
		boolean send = Boolean.TRUE.equals(c.data(InviteInput.class).send());
		Participant p = EventSetupService.invite(me, c.id("id"), send, lang);
		AuditService.log(me, send ? "person.invite.email" : "person.invite.link", "participant", p.getId(), p.getFullName(), null);
		return person(p, lang);
	}

	/** ImportParticipants, Data {csv, sendInvites}: each row is added or updated on its own (a bad row is reported, the others are kept). */
	public static Object importCsv(Call c) {
		Participant me = c.organizer();
		ImportInput body = c.data(ImportInput.class);
		EventSetupService.ImportResult r = EventSetupService.importCsv(me, body.csv(), Boolean.TRUE.equals(body.sendInvites()), c.lang());
		AuditService.log(me, "person.import", "event", me.getEvent().getId(), null,
				"created " + r.created() + ", updated " + r.updated() + ", skipped " + r.skipped() + ", errors " + r.errors().size());
		return r;
	}

	private static Map<String, Object> person(Participant p, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		ParticipationPackage pkg = p.getParticipationPackage();
		m.put("person", ViewMapper.person(p, lang));
		m.put("email", p.getEmail());
		m.put("approval", p.getApproval().name());
		m.put("rejectionReason", p.getRejectionReason());
		m.put("registeredAt", ViewMapper.local(p.getEvent(), p.getRegisteredAt()));
		m.put("claimed", p.getAccount() != null);
		m.put("demo", p.isDemo());
		m.put("inviteLink", p.getAccount() == null ? EventSetupService.inviteLink(p) : null);
		m.put("meetings", Daos.meetings.countForParticipant(p.getId()));
		m.put("packageId", pkg == null ? null : pkg.getId());
		m.put("packageName", pkg == null ? null : pkg.getName());
		m.put("packageBoughtAt", pkg == null || p.getPackageBoughtAt() == null ? null : ViewMapper.local(p.getEvent(), p.getPackageBoughtAt()));
		m.put("packagePrice", pkg == null ? null : pkg.getPriceLabel());
		m.put("arrivedAt", ViewMapper.local(p.getEvent(), p.getArrivedAt()));
		return m;
	}

	// ---------------------------------------------------------------- arrivals

	/**
	 * GetArrivals [page = 0, size = 50, q, type, state = ALL | ARRIVED (latest first) | NOT_ARRIVED]: who is expected at the
	 * door (approved attendees, not staff) and who arrived, one page at a time, with the counts. Organizers and coordinators.
	 */
	public static Object arrivals(Call c) {
		String lang = c.lang();
		Event e = c.staff().getEvent();
		String type = c.str("type", "");
		ParticipantType t = parse(ParticipantType.class, type);
		String st = switch (c.str("state", "ALL").trim().toUpperCase(Locale.ROOT)) {
			case "ARRIVED" -> "ARRIVED";
			case "NOT_ARRIVED" -> "NOT_ARRIVED";
			default -> "ALL";
		};
		int s = Math.max(1, Math.min(c.integer("size", 50), Paging.MAX_SIZE));
		int pg = Math.max(0, c.integer("page", 0));
		ParticipantDao.PageOf found = !type.isBlank() && t == null ? new ParticipantDao.PageOf(List.of(), 0)
				: Daos.participants.arrivals(e.getId(), like(c.str("q", "")), t, st, pg, s);
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("items", found.items().stream().map(p -> arrival(p, lang)).toList());
		out.put("total", found.total());
		out.put("page", pg);
		out.put("size", s);
		out.put("hasMore", (long) (pg + 1) * s < found.total());
		out.put("stats", ArrivalService.stats(e));
		return out;
	}

	/** MarkArrived id: arrived now, marked by me. Already arrived: keeps the first time. */
	public static Object markArrived(Call c) {
		Participant me = c.staff();
		Participant p = ArrivalService.markArrived(me, c.id("id"));
		return Map.of("item", arrival(p, c.lang()), "stats", ArrivalService.stats(me.getEvent()));
	}

	/** UndoArrival id: an arrival marked by mistake. */
	public static Object undoArrival(Call c) {
		Participant me = c.staff();
		Participant p = ArrivalService.undo(me, c.id("id"));
		return Map.of("item", arrival(p, c.lang()), "stats", ArrivalService.stats(me.getEvent()));
	}

	private static Map<String, Object> arrival(Participant p, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("person", ViewMapper.person(p, lang));
		m.put("arrivedAt", ViewMapper.local(p.getEvent(), p.getArrivedAt()));
		m.put("markedBy", p.getArrivalMarkedBy());
		m.put("packageName", p.getParticipationPackage() == null ? null : p.getParticipationPackage().getName());
		return m;
	}

	// ---------------------------------------------------------------- companies

	/** GetEventCompanies: companies with people in the event, their products and members. */
	public static Object companies(Call c) {
		String lang = c.lang();
		Event e = c.organizer().getEvent();
		List<Participant> people = Daos.participants.byEvent(e.getId());
		return EventSetupService.companies(e).stream().map(o -> company(o, people, lang)).toList();
	}

	/** UpdateEventCompany id, Data {name, country, city, website, description, type, employeeRange, booth, categoryIds, targetMarkets, products}. */
	public static Object updateCompany(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		ProfileService.CompanyUpdate body = c.data(ProfileService.CompanyUpdate.class);
		Organization o = ProfileService.updateCompany(EventSetupService.company(e, c.id("id")), e.getId(), body);
		AuditService.log(me, "company.edit", "company", o.getId(), o.getName(), changedFields(body));
		return company(o, Daos.participants.byEvent(e.getId()), c.lang());
	}

	/** UploadEventCompanyLogo id, Data {dataUrl}: PNG, JPEG, WebP or SVG data URL of at most 512 KB. */
	public static Object companyLogo(Call c) {
		Participant me = c.organizer();
		Event e = me.getEvent();
		Organization o = EventSetupService.company(e, c.id("id"));
		long version = ProfileService.setLogo(o, c.data(LogoInput.class).dataUrl());
		AuditService.log(me, "company.logo", "company", o.getId(), o.getName(), null);
		return Map.of("logoUrl", ViewMapper.logoUrl(o.getId(), version));
	}

	private static Map<String, Object> company(Organization o, List<Participant> people, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("company", ViewMapper.org(o, lang));
		m.put("products", o.getProducts());
		m.put("members", people.stream().filter(p -> p.getOrganization().getId().equals(o.getId())).map(Participant::getFullName).toList());
		return m;
	}
}
