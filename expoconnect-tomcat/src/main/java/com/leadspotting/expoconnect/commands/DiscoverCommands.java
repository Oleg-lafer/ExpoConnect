package com.leadspotting.expoconnect.commands;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.integration.SalesBrief;
import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.ContactMark;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ProfileView;
import com.leadspotting.expoconnect.model.SavedSearch;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AvailabilityService;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.MatchIndex;
import com.leadspotting.expoconnect.service.MatchingService;
import com.leadspotting.expoconnect.service.MatchingService.Match;
import com.leadspotting.expoconnect.web.Call;

/**
 * Events, participant search with match scores (spec 6), favorites / "not relevant" marks, saved searches, autocomplete,
 * and LinkedIn data from SalesBrief.
 */
public final class DiscoverCommands {

	/** Meetings that make a contact "already connected" for the purpose of recommendations. */
	private static final Set<MeetingStatus> ACTIVE = EnumSet.of(MeetingStatus.PENDING, MeetingStatus.RESCHEDULE_PROPOSED,
			MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN);
	private static final Set<MeetingStatus> AGREED = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN,
			MeetingStatus.COMPLETED, MeetingStatus.NO_SHOW);
	private static final int MAX_SAVED_SEARCHES = 20;

	private DiscoverCommands() {
	}

	/** GetEvents. */
	public static Object events(Call c) {
		return Daos.events.all().stream().map(e -> ViewMapper.event(e, Daos.categories.byEvent(e.getId()), c.lang())).toList();
	}

	/** GetEvent id. */
	public static Object event(Call c) {
		Event e = Daos.events.get(c.id("id")).orElseThrow(() -> ApiException.notFound("Event"));
		return ViewMapper.event(e, Daos.categories.byEvent(e.getId()), c.lang());
	}

	/**
	 * GetParticipants eventId, [q, page, size, type, category, country, language, market, available, favorites, hidden]:
	 * search and filter participants; each result carries the match score for the current user and my mark on them.
	 * Hidden ("not relevant") people are left out unless {@code hidden}; {@code favorites} shows only favorites;
	 * {@code available=YYYY-MM-DD} keeps people with at least one free time shared with me that day.
	 */
	public static Object search(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		requireMyEvent(me, c.id("eventId"));
		String query = c.str("q", "").trim().toLowerCase(Locale.ROOT);
		String type = c.str("type");
		Long category = c.lng("category");
		String country = c.str("country");
		String language = c.str("language");
		String market = c.str("market");
		boolean favorites = c.flag("favorites");
		boolean hidden = c.flag("hidden");
		Map<Long, ContactMark.Kind> myMarks = marksOf(me);
		String available = c.str("available");
		LocalDate freeDay = available == null || available.isBlank() ? null : day(me.getEvent(), available);
		// filter and score over the event's matching snapshot: no database reads per person (spec 18, 20,000 people)
		MatchIndex.Snapshot snap = MatchIndex.snapshot(me.getEvent());
		long myOrg = me.getOrganization().getId();
		List<MatchingService.Ranked> ranked = new ArrayList<>(MatchingService.rank(me, snap, e -> e.id() != me.getId() && e.orgId() != myOrg
				&& (type == null || type.isBlank() || e.type().name().equalsIgnoreCase(type))
				&& (category == null || e.hasCategory(category))
				&& (country == null || country.isBlank() || country.equalsIgnoreCase(e.country()))
				&& (language == null || language.isBlank() || e.languages().stream().anyMatch(l -> l.equalsIgnoreCase(language)))
				&& (market == null || market.isBlank() || e.markets().stream().anyMatch(x -> x.equalsIgnoreCase(market)))
				&& (query.isEmpty() || e.haystack().contains(query))
				&& (!favorites || myMarks.get(e.id()) == ContactMark.Kind.FAVORITE)
				&& (hidden || favorites || myMarks.get(e.id()) != ContactMark.Kind.HIDDEN)));
		if (freeDay != null) {
			Map<Long, Participant> people = load(ranked);
			ranked.removeIf(r -> people.get(r.entry().id()) == null || !hasSharedTime(me, people.get(r.entry().id()), freeDay));
		}
		if (query.isEmpty()) {
			// sponsored listings first when browsing — always labelled, never mixed into search results (spec 6.2)
			ranked.sort(Comparator.comparing((MatchingService.Ranked r) -> !r.entry().sponsored()));
		}
		Map<Long, Meeting> relations = relations(me);
		Function<List<MatchingService.Ranked>, List<?>> shown = items -> results(items, me, snap, lang, relations, myMarks);
		Integer page = c.integer("page");
		return page != null ? Paging.pageAtOnce(ranked, page, c.integer("size", 48), shown) : shown.apply(ranked);
	}

	/** The people shown: loaded from the database in one go, still approved, with the words explaining their score. */
	private static List<Map<String, Object>> results(List<MatchingService.Ranked> items, Participant me, MatchIndex.Snapshot snap, String lang,
			Map<Long, Meeting> relations, Map<Long, ContactMark.Kind> myMarks) {
		Map<Long, Participant> people = load(items);
		MatchingService.Context ctx = snap.context();
		// each person's next "open to meet" window, in one query for the whole page
		Map<Long, AvailabilityBlock> open = new HashMap<>();
		if (!people.isEmpty()) {
			Daos.blocks.openUpcoming(people.keySet(), App.now()).forEach(b -> open.putIfAbsent(b.getParticipant().getId(), b));
		}
		List<Map<String, Object>> out = new ArrayList<>();
		for (MatchingService.Ranked r : items) {
			Participant p = people.get(r.entry().id());
			if (p != null && p.isApproved()) {
				Map<String, Object> row = result(MatchingService.score(me, p, ctx, lang), relations.get(p.getId()), me, lang, myMarks, snap.companySizes());
				AvailabilityBlock b = open.get(p.getId());
				row.put("openToMeet", b == null ? null : ViewMapper.block(b));
				out.add(row);
			}
		}
		return out;
	}

	private static Map<Long, Participant> load(List<MatchingService.Ranked> items) {
		return Daos.participants.byIds(items.stream().map(r -> r.entry().id()).toList());
	}

	private static void requireMyEvent(Participant me, Long eventId) {
		if (!me.getEvent().getId().equals(eventId)) {
			throw ApiException.notFound("Event");
		}
	}

	/** GetMatches eventId, [limit]: top recommendations, excluding people I already meet or marked "not relevant". */
	public static Object matches(Call c) {
		Participant me = c.me();
		requireMyEvent(me, c.id("eventId"));
		int limit = c.integer("limit", 6);
		Map<Long, Meeting> relations = relations(me);
		Map<Long, ContactMark.Kind> myMarks = marksOf(me);
		MatchIndex.Snapshot snap = MatchIndex.snapshot(me.getEvent());
		long myOrg = me.getOrganization().getId();
		List<MatchingService.Ranked> ranked = MatchingService.rank(me, snap, e -> {
			Meeting r = relations.get(e.id());
			return e.id() != me.getId() && e.orgId() != myOrg && myMarks.get(e.id()) != ContactMark.Kind.HIDDEN
					&& (r == null || !(ACTIVE.contains(r.getStatus()) || r.getStatus() == MeetingStatus.COMPLETED));
		});
		return results(ranked.subList(0, Math.min(ranked.size(), Math.max(1, Math.min(limit, 50)))), me, snap, c.lang(), relations, myMarks);
	}

	/** GetFacets eventId: values for the filter menus (countries, languages and target markets of the people in the event). */
	public static Object facets(Call c) {
		List<MatchIndex.Entry> all = others(c.me(), c.id("eventId"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("countries", all.stream().map(MatchIndex.Entry::country).filter(x -> x != null && !x.isBlank()).collect(Collectors.toCollection(TreeSet::new)));
		out.put("languages", all.stream().flatMap(e -> e.languages().stream()).collect(Collectors.toCollection(TreeSet::new)));
		out.put("markets", all.stream().flatMap(e -> e.markets().stream()).collect(Collectors.toCollection(TreeSet::new)));
		return out;
	}

	/** Everyone in my event I may meet (approved, not staff, not my company), from the matching snapshot. */
	private static List<MatchIndex.Entry> others(Participant me, Long eventId) {
		requireMyEvent(me, eventId);
		long myOrg = me.getOrganization().getId();
		return MatchIndex.snapshot(me.getEvent()).entries().stream().filter(e -> e.id() != me.getId() && e.orgId() != myOrg).toList();
	}

	/** GetSuggestions eventId, q: autocomplete for the search box (companies, people, sectors, products, countries). */
	public static Object suggest(Call c) {
		String lang = c.lang();
		Participant me = c.me();
		Long id = c.id("eventId");
		String term = c.str("q", "").trim().toLowerCase(Locale.ROOT);
		if (term.length() < 2) {
			return List.of();
		}
		List<MatchIndex.Entry> all = others(me, id);
		List<Map<String, Object>> out = new ArrayList<>();
		Set<String> seen = new LinkedHashSet<>();
		for (Category cat : Daos.categories.byEvent(id)) {
			if (cat.name(lang).toLowerCase(Locale.ROOT).contains(term) || cat.getNameEn().toLowerCase(Locale.ROOT).contains(term)) {
				add(out, seen, "sector", cat.name(lang), String.valueOf(cat.getId()));
			}
		}
		all.stream().map(MatchIndex.Entry::orgName).filter(n -> n != null && n.toLowerCase(Locale.ROOT).contains(term)).distinct()
				.sorted(Comparator.comparing(n -> rank(n, term))).limit(4).forEach(n -> add(out, seen, "company", n, n));
		all.stream().map(MatchIndex.Entry::name).filter(n -> n != null && n.toLowerCase(Locale.ROOT).contains(term))
				.sorted(Comparator.comparing(n -> rank(n, term))).limit(4).forEach(n -> add(out, seen, "person", n, n));
		all.stream().flatMap(e -> e.products().stream()).filter(x -> x.toLowerCase(Locale.ROOT).contains(term)).distinct()
				.limit(3).forEach(x -> add(out, seen, "product", x, x));
		all.stream().map(MatchIndex.Entry::country).filter(x -> x != null && x.toLowerCase(Locale.ROOT).startsWith(term)).distinct().limit(2)
				.forEach(x -> add(out, seen, "country", x, x));
		return out.size() > 10 ? out.subList(0, 10) : out;
	}

	private static int rank(String text, String term) {
		String t = text.toLowerCase(Locale.ROOT);
		return t.startsWith(term) ? 0 : t.contains(" " + term) ? 1 : 2;
	}

	private static void add(List<Map<String, Object>> out, Set<String> seen, String kind, String label, String value) {
		if (seen.add(kind + ":" + label)) {
			out.add(Map.of("kind", kind, "label", label, "value", value));
		}
	}

	// ------------------------------------------------------------------ favorites and "not relevant"

	public record MarkInput(String kind) {
	}

	/** SetMark participantId, Data {kind: FAVORITE | HIDDEN}. */
	public static Object mark(Call c) {
		Participant me = c.me();
		Participant target = visible(me, c.id("participantId"));
		ContactMark.Kind kind;
		try {
			String k = c.data(MarkInput.class).kind();
			kind = ContactMark.Kind.valueOf(k == null ? "" : k.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw ApiException.badRequest("validation");
		}
		ContactMark m = Daos.marks.byOwnerAndTarget(me.getId(), target.getId()).orElseGet(() -> new ContactMark(me, target, kind, App.now()));
		m.setKind(kind);
		m.setCreatedAt(App.now());
		Daos.marks.save(m);
		return Map.of("participantId", target.getId(), "mark", kind.name());
	}

	/** RemoveMark participantId. */
	public static Object unmark(Call c) {
		Participant me = c.me();
		Long participantId = c.id("participantId");
		visible(me, participantId); // only people of my own event, like setting a mark
		Daos.marks.byOwnerAndTarget(me.getId(), participantId).ifPresent(Daos.marks::delete);
		Map<String, Object> out = new HashMap<>();
		out.put("participantId", participantId);
		out.put("mark", null);
		return out;
	}

	// ------------------------------------------------------------------ saved searches

	public record SavedSearchInput(String name, String query) {
	}

	/** GetSavedSearches. */
	public static Object savedSearches(Call c) {
		return Daos.savedSearches.byOwner(c.me().getId()).stream().map(DiscoverCommands::saved).toList();
	}

	/** SaveSearch, Data {name, query}. */
	public static Object saveSearch(Call c) {
		Participant me = c.me();
		SavedSearchInput body = c.data(SavedSearchInput.class);
		String name = body.name() == null ? "" : body.name().trim();
		String query = body.query() == null ? "" : body.query().trim().replaceFirst("^\\?", "");
		if (name.isEmpty() || name.length() > 60 || query.length() > 1000 || !query.matches("[A-Za-z0-9_.~%&=+\\-]*")) {
			throw ApiException.badRequest("validation");
		}
		if (Daos.savedSearches.countByOwner(me.getId()) >= MAX_SAVED_SEARCHES) {
			throw new ApiException(HttpStatus.CONFLICT, "savedSearchLimit");
		}
		return saved(Daos.savedSearches.insert(new SavedSearch(me, name, query, App.now())));
	}

	/** DeleteSavedSearch id. */
	public static Object deleteSearch(Call c) {
		Participant me = c.me();
		SavedSearch s = Daos.savedSearches.get(c.id("id")).filter(x -> x.getOwner().getId().equals(me.getId()))
				.orElseThrow(() -> ApiException.notFound("Search"));
		Daos.savedSearches.delete(s);
		return null;
	}

	private static Map<String, Object> saved(SavedSearch s) {
		return Map.of("id", s.getId(), "name", s.getName(), "query", s.getQuery());
	}

	// ------------------------------------------------------------------ profiles and LinkedIn

	/** GetParticipant id. */
	public static Object participant(Call c) {
		Participant me = c.me();
		Participant p = visible(me, c.id("id"));
		recordView(me, p);
		return ViewMapper.person(p, c.lang());
	}

	/**
	 * GetSalesBrief participantId: LinkedIn brief from SalesBrief. The email is only included for yourself or for someone
	 * you have an agreed meeting with (spec 5.3: contact details only with permission). Runs without a transaction: the
	 * SalesBrief call can take a while.
	 */
	public static Object salesBrief(Call c) {
		Participant me = c.me();
		Participant p = Db.tx(() -> {
			Participant x = visible(me, c.id("participantId"));
			recordView(me, x);
			return x;
		});
		SalesBriefInfo info = SalesBrief.client().lookup(p);
		boolean emailAllowed = p.getId().equals(me.getId()) || Daos.meetings.forParticipant(me.getId()).stream()
				.anyMatch(m -> m.attends(me) && m.attends(p) && (AGREED.contains(m.getStatus())
						|| (m.getStatus() == MeetingStatus.RESCHEDULE_PROPOSED && m.isPreviouslyConfirmed())));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("participantId", p.getId());
		out.put("emailVisible", emailAllowed);
		out.put("info", emailAllowed ? info : info.withoutEmail());
		return out;
	}

	/** Profile views for exhibitor statistics: other attendees only (not staff, not yourself), once an hour per pair. */
	static void recordView(Participant me, Participant p) {
		if (me.getId().equals(p.getId()) || me.getType().isStaff() || me.isColleagueOf(p)) {
			return;
		}
		Instant now = App.now();
		if (!Daos.profileViews.existsSince(me.getId(), p.getId(), now.minus(Duration.ofHours(1)))) {
			Daos.profileViews.insert(new ProfileView(me, p, now));
		}
	}

	// ------------------------------------------------------------------ helpers

	/** Someone in my event that I may see: approved people, myself, and (for the organizer) everyone. */
	static Participant visible(Participant me, Long id) {
		Participant p = Daos.participants.get(id).orElseThrow(() -> ApiException.notFound("Participant"));
		boolean sameEvent = p.getEvent().getId().equals(me.getEvent().getId());
		boolean allowed = p.isApproved() || p.getId().equals(me.getId()) || me.getType().isStaff();
		if (!sameEvent || !allowed) {
			throw ApiException.notFound("Participant");
		}
		return p;
	}

	private static Map<Long, ContactMark.Kind> marksOf(Participant me) {
		Map<Long, ContactMark.Kind> out = new HashMap<>();
		Daos.marks.byOwner(me.getId()).forEach(m -> out.put(m.getTarget().getId(), m.getKind()));
		return out;
	}

	private static boolean hasSharedTime(Participant me, Participant p, LocalDate day) {
		return AvailabilityService.sharedSlots(me, p, day, me.getEvent().getDefaultDurationMinutes(), null).stream().anyMatch(AvailabilityService.Slot::free);
	}

	private static LocalDate day(Event e, String s) {
		try {
			LocalDate d = LocalDate.parse(s);
			if (!e.isEventDay(d)) {
				throw ApiException.badRequest("notEventDay");
			}
			return d;
		} catch (java.time.format.DateTimeParseException ex) {
			throw ApiException.badRequest("invalidDateTime");
		}
	}

	/** Most relevant meeting between me and each other participant (active first, then latest). Guest-only meetings don't count. */
	private static Map<Long, Meeting> relations(Participant me) {
		Map<Long, Meeting> out = new HashMap<>();
		List<Meeting> mine = new ArrayList<>(Daos.meetings.forParticipant(me.getId()).stream().filter(m -> m.involves(me)).toList());
		mine.sort(Comparator.comparing(Meeting::getStartAt));
		for (Meeting m : mine) {
			Long other = m.counterpartOf(me).getId();
			Meeting current = out.get(other);
			if (current == null || ACTIVE.contains(m.getStatus()) || !ACTIVE.contains(current.getStatus())) {
				out.put(other, m);
			}
		}
		return out;
	}

	private static Map<String, Object> result(Match m, Meeting relation, Participant me, String lang, Map<Long, ContactMark.Kind> myMarks,
			Map<Long, Long> companySize) {
		Map<String, Object> r = new LinkedHashMap<>();
		Participant p = m.participant();
		r.put("participant", ViewMapper.person(p, lang));
		r.put("score", m.score());
		r.put("reason", m.reason());
		r.put("breakdown", m.breakdown());
		ContactMark.Kind mark = myMarks.get(p.getId());
		r.put("mark", mark == null ? null : mark.name());
		r.put("companyMembers", companySize.getOrDefault(p.getOrganization().getId(), 1L));
		r.put("sponsored", p.getParticipationPackage() != null && p.getParticipationPackage().isSponsored());
		if (relation == null) {
			r.put("meeting", null);
		} else {
			Views.MeetingView mv = ViewMapper.meeting(relation, me, lang);
			r.put("meeting", Map.of("id", mv.id(), "status", mv.status(), "date", mv.date(), "start", mv.start(), "awaitingMe", mv.awaitingMe()));
		}
		return r;
	}
}
