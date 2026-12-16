package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.MatchIndex;

/**
 * Table participant (people in events), with their sectors of interest in participant_interest. Updates write only
 * the columns that changed, so an arrival marked at the desk and a profile edit at the same time don't undo each other.
 */
public class ParticipantDao extends Dao<Participant> {

	ParticipantDao() {
		super(Participant.class, "expo_DIRECTORY_participant");
	}

	@Override
	protected String[] columns() {
		return new String[] { "event_id", "organization_id", "account_id", "participation_package_id", "full_name", "title", "email", "type",
				"country", "languages", "business_need", "linkedin_username", "color", "featured_order", "demo", "seed_key", "approval",
				"rejection_reason", "registered_at", "invite_code", "locale", "company_admin", "muted_email", "muted_push", "last_summary_date",
				"calendar_token", "package_bought_at", "arrived_at", "arrival_marked_by" };
	}

	@Override
	protected Object[] values(Participant p) {
		return new Object[] { id(p.getEvent()), id(p.getOrganization()), id(p.getAccount()), id(p.getParticipationPackage()), p.getFullName(),
				p.getTitle(), p.getEmail(), p.getType(), p.getCountry(), p.getLanguages(), p.getBusinessNeed(), p.getLinkedinUsername(), p.getColor(),
				p.getFeaturedOrder(), p.isDemo(), p.getSeedKey(), p.getApproval(), p.getRejectionReason(), p.getRegisteredAt(), p.getInviteCode(),
				p.getLocaleValue(), p.getCompanyAdminValue(), p.getMutedEmail(), p.getMutedPush(), p.getLastSummaryDate(), p.getCalendarToken(),
				p.getPackageBoughtAt(), p.getArrivedAt(), p.getArrivalMarkedBy() };
	}

	@Override
	protected Participant read(Rows r, Map<String, Long> refs) throws SQLException {
		Participant p = new Participant();
		refs.put("event_id", r.lng("event_id"));
		refs.put("organization_id", r.lng("organization_id"));
		refs.put("account_id", r.lng("account_id"));
		refs.put("participation_package_id", r.lng("participation_package_id"));
		p.setFullName(r.str("full_name"));
		p.setTitle(r.str("title"));
		p.setEmail(r.str("email"));
		p.setType(r.enumOf(ParticipantType.class, "type"));
		p.setCountry(r.str("country"));
		p.setLanguages(r.str("languages"));
		p.setBusinessNeed(r.str("business_need"));
		p.setLinkedinUsername(r.str("linkedin_username"));
		p.setColor(r.str("color"));
		p.setFeaturedOrder(r.integer("featured_order"));
		p.setDemo(r.flag("demo"));
		p.setSeedKey(r.str("seed_key"));
		p.setApproval(r.enumOf(ApprovalStatus.class, "approval"));
		p.setRejectionReason(r.str("rejection_reason"));
		p.setRegisteredAt(r.instant("registered_at"));
		p.setInviteCode(r.str("invite_code"));
		p.setLocale(r.str("locale"));
		p.setCompanyAdmin(r.bool("company_admin"));
		p.setMutedEmail(r.str("muted_email"));
		p.setMutedPush(r.str("muted_push"));
		p.setLastSummaryDate(r.date("last_summary_date"));
		p.setCalendarToken(r.str("calendar_token"));
		p.setPackageBoughtAt(r.instant("package_bought_at"));
		p.setArrivedAt(r.instant("arrived_at"));
		p.setArrivalMarkedBy(r.str("arrival_marked_by"));
		return p;
	}

	/** Events, companies, accounts, packages and interests of all these people, one query each. */
	@Override
	protected void link(List<Fresh<Participant>> fresh) {
		Map<Long, Event> events = Daos.events.byIds(refIds(fresh, "event_id"));
		Map<Long, Organization> orgs = Daos.organizations.byIds(refIds(fresh, "organization_id"));
		Map<Long, UserAccount> accounts = Daos.accounts.byIds(refIds(fresh, "account_id"));
		Map<Long, ParticipationPackage> packages = Daos.packages.byIds(refIds(fresh, "participation_package_id"));
		Map<Long, List<Long>> interestIds = new HashMap<>();
		List<Long> allCats = new ArrayList<>();
		Db.list("select participant_id, interests_id from expo_DISCOVERY_participant_interest where participant_id in (?) order by interests_id", r -> {
			interestIds.computeIfAbsent(r.lng("participant_id"), k -> new ArrayList<>()).add(r.lng("interests_id"));
			allCats.add(r.lng("interests_id"));
			return null;
		}, ids(fresh));
		Map<Long, Category> cats = Daos.categories.byIds(allCats);
		for (Fresh<Participant> f : fresh) {
			Participant p = f.object();
			p.setEvent(events.get(f.ref("event_id")));
			p.setOrganization(orgs.get(f.ref("organization_id")));
			p.setAccount(accounts.get(f.ref("account_id")));
			p.setParticipationPackage(packages.get(f.ref("participation_package_id")));
			for (Long id : interestIds.getOrDefault(p.getId(), List.of())) {
				Category c = cats.get(id);
				if (c != null) {
					p.getInterests().add(c);
				}
			}
		}
	}

	// ------------------------------------------------------------------ queries

	public List<Participant> byEvent(Long eventId) {
		return select("where event_id = ? order by full_name, id", eventId);
	}

	/** Demo picker: people featured first on the sign-in screen. */
	public List<Participant> featured() {
		return select("where featured_order is not null order by featured_order, id");
	}

	public List<Participant> byOrganization(Long organizationId) {
		return select("where organization_id = ? order by id", organizationId);
	}

	public List<Participant> byEmailIgnoreCase(String email) {
		return select("where lower(email) = lower(?) order by id", email);
	}

	public boolean hasUnlinkedProfile(String email) {
		return Db.first("select id from expo_DIRECTORY_participant where lower(email) = lower(?) and account_id is null and not demo limit 1",
				r -> r.lng(1), email).isPresent();
	}

	public List<Long> eventsWithUnlinkedProfiles(String email) {
		return Db.list("select distinct event_id from expo_DIRECTORY_participant "
				+ "where lower(email) = lower(?) and account_id is null and not demo and event_id is not null order by event_id",
				r -> r.lng(1), email);
	}

	public Optional<Participant> firstUnlinkedProfile(Long eventId, String email) {
		return selectFirst("where event_id = ? and lower(email) = lower(?) and account_id is null and not demo order by id limit 1", eventId, email);
	}

	public List<Participant> byEventAndEmailIgnoreCase(Long eventId, String email) {
		return select("where event_id = ? and lower(email) = lower(?) order by id", eventId, email);
	}

	public List<Participant> eventAccountCandidates(Long eventId, Long accountId, String email) {
		return select("where event_id = ? and (account_id = ? or lower(email) = lower(?)) order by id", eventId, accountId, email);
	}

	public Optional<Participant> latestApprovedAttendee(Long accountId) {
		return selectFirst("""
				where account_id = ? and approval = 'APPROVED' and not demo
				and type in ('EXHIBITOR', 'BUYER', 'VISITOR', 'INVESTOR') order by id desc limit 1
				""", accountId);
	}

	/** The event profiles of an account, newest first. */
	public List<Participant> byAccount(Long accountId) {
		return select("where account_id = ? order by id desc", accountId);
	}

	public Optional<Participant> firstByEventAndAccount(Long eventId, Long accountId) {
		return selectFirst("where event_id = ? and account_id = ? order by id limit 1", eventId, accountId);
	}

	public Optional<Participant> byInviteCode(String inviteCode) {
		return selectFirst("where invite_code = ?", inviteCode);
	}

	public Optional<Long> eventIdByInviteCode(String inviteCode) {
		return Db.first("select event_id from expo_DIRECTORY_participant where invite_code = ?", r -> r.lng(1), inviteCode);
	}

	public Optional<Participant> byCalendarToken(String token) {
		return selectFirst("where calendar_token = ?", token);
	}

	public List<Participant> byEventAndType(Long eventId, ParticipantType type) {
		return select("where event_id = ? and type = ? order by id", eventId, type);
	}

	public List<Participant> byEventAndOrganization(Long eventId, Long organizationId) {
		return select("where event_id = ? and organization_id = ? order by full_name, id", eventId, organizationId);
	}

	public List<Participant> byEventAndApproval(Long eventId, ApprovalStatus approval) {
		return select("where event_id = ? and approval = ? order by registered_at desc, id desc", eventId, approval);
	}

	public long countByEvent(Long eventId) {
		return Db.number("select count(*) from expo_DIRECTORY_participant where event_id = ?", eventId);
	}

	public long countByEventAndApproval(Long eventId, ApprovalStatus approval) {
		return Db.number("select count(*) from expo_DIRECTORY_participant where event_id = ? and approval = ?", eventId, approval);
	}

	/** Just the approval status (checked on every API call, so it doesn't load the whole profile). */
	public Optional<ApprovalStatus> approvalOf(Long id) {
		return Db.first("select approval from expo_DIRECTORY_participant where id = ?", r -> r.enumOf(ApprovalStatus.class, "approval"), id);
	}

	/** Approved attendees (not event staff), counted in the database (reports). */
	public long countAttendees(Long eventId) {
		return Db.number("select count(*) from expo_DIRECTORY_participant where event_id = ? and approval = 'APPROVED' and type not in ('ORGANIZER', 'COORDINATOR')",
				eventId);
	}

	public long countAttendeeCompanies(Long eventId) {
		return Db.number("select count(distinct organization_id) from expo_DIRECTORY_participant where event_id = ? and approval = 'APPROVED'"
				+ " and type not in ('ORGANIZER', 'COORDINATOR')", eventId);
	}

	/** A page of people and how many match in all: the organizer's people list. */
	public record PageOf(List<Participant> items, long total) {
	}

	/**
	 * The organizer's people list, one page at a time: name / company / email contains {@code like} (lower case, a LIKE
	 * pattern with ! as escape), and optionally one type and one approval status (null = any).
	 */
	public PageOf search(Long eventId, String like, ParticipantType type, ApprovalStatus approval, int page, int size) {
		String where = " from expo_DIRECTORY_participant p join expo_DIRECTORY_organization o on o.id = p.organization_id where p.event_id = ?"
				+ " and (lower(p.full_name) like ? escape '!' or lower(o.name) like ? escape '!' or lower(coalesce(p.email, '')) like ? escape '!')"
				+ " and (cast(? as char) is null or p.type = ?) and (cast(? as char) is null or p.approval = ?)";
		Object[] params = { eventId, like, like, like, type, type, approval, approval };
		long total = Db.number("select count(*)" + where, params);
		List<Participant> items = query("select p.*" + where + " order by p.full_name, p.id limit ? offset ?", plus(params, size, page * size));
		return new PageOf(items, total);
	}

	/**
	 * Who is expected at the door: approved attendees (not event staff), filtered like {@link #search}; state ALL, ARRIVED
	 * or NOT_ARRIVED. Arrived people are listed latest first, the others by name.
	 */
	public PageOf arrivals(Long eventId, String like, ParticipantType type, String state, int page, int size) {
		String where = " from expo_DIRECTORY_participant p join expo_DIRECTORY_organization o on o.id = p.organization_id where p.event_id = ?"
				+ " and p.approval = 'APPROVED' and p.type not in ('ORGANIZER', 'COORDINATOR')"
				+ " and (lower(p.full_name) like ? escape '!' or lower(o.name) like ? escape '!' or lower(coalesce(p.email, '')) like ? escape '!')"
				+ " and (cast(? as char) is null or p.type = ?)"
				+ " and (? = 'ALL' or (? = 'ARRIVED' and p.arrived_at is not null) or (? = 'NOT_ARRIVED' and p.arrived_at is null))";
		Object[] params = { eventId, like, like, like, type, type, state, state, state };
		long total = Db.number("select count(*)" + where, params);
		String order = "ARRIVED".equals(state) ? " order by p.arrived_at desc, p.id desc" : " order by p.full_name, p.id";
		List<Participant> items = query("select p.*" + where + order + " limit ? offset ?", plus(params, size, page * size));
		return new PageOf(items, total);
	}

	/** Per type: expected (approved attendees), arrived, and arrived since {@code since} (today): {type, expected, arrived, today}. */
	public List<Object[]> arrivalCounts(Long eventId, java.time.Instant since) {
		return Db.list("select type, count(*) as expected, count(arrived_at) as arrived,"
				+ " sum(case when arrived_at >= ? then 1 else 0 end) as today from expo_DIRECTORY_participant where event_id = ? and approval = 'APPROVED'"
				+ " and type not in ('ORGANIZER', 'COORDINATOR') group by type", r -> new Object[] { r.enumOf(ParticipantType.class, "type"),
						r.lng("expected"), r.lng("arrived"), r.lng("today") }, since, eventId);
	}

	private static Object[] plus(Object[] params, Object... more) {
		Object[] all = java.util.Arrays.copyOf(params, params.length + more.length);
		System.arraycopy(more, 0, all, params.length, more.length);
		return all;
	}

	/** One person, row-locked until the transaction ends (two desks marking the same person at once). */
	public Participant lock(Long id) {
		Db.list("select id from expo_DIRECTORY_participant where id = ? for update", r -> r.lng(1), id);
		return find(id);
	}

	// ------------------------------------------------------------------ writing

	/** Inserts the person and their interests. */
	@Override
	public Participant insert(Participant p) {
		super.insert(p);
		saveInterests(p);
		return p;
	}

	@Override
	public Participant update(Participant p) {
		super.update(p);
		MatchIndex.participantChanged(p.getId());
		return p;
	}

	/** Replaces the person's interests with {@code p.getInterests()}. */
	public void saveInterests(Participant p) {
		Db.update("delete from expo_DISCOVERY_participant_interest where participant_id = ?", p.getId());
		for (Category c : p.getInterests()) {
			Db.update("insert into expo_DISCOVERY_participant_interest (participant_id, interests_id) values (?, ?)", p.getId(), c.getId());
		}
		MatchIndex.participantChanged(p.getId());
	}

	@Override
	public void delete(Participant p) {
		Db.update("delete from expo_DISCOVERY_participant_interest where participant_id = ?", p.getId());
		super.delete(p);
		MatchIndex.participantChanged(p.getId());
	}
}
