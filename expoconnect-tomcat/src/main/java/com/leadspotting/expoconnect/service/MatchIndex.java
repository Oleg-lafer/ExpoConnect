package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;


import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;


/**
 * Matching at the scale of a big event (spec 18: 20,000 people, 2,000 at once). What scoring, filters and search need
 * about the people of an event is worked out in advance into a snapshot: sectors and interests as sorted id arrays,
 * markets and languages, the TF-IDF vector of what each company does, everyone's free time, and the search TextMatcher.
 * A Discover page then only does arithmetic over the snapshot and loads the few people it shows.
 * <p>
 * Freshness: when someone's profile, company, package or approval changes, their entries are redone on the next
 * request after the change is committed (so the change shows at once). The whole snapshot is rebuilt in the
 * background at least every minute (free time, word weights), while requests keep using the previous one.
 */
public final class MatchIndex {

	private MatchIndex() {
	}


	private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(MatchIndex.class.getName());
	private static final long MAX_AGE_MS = 60_000;
	private static final long KEEP_CHANGES_MS = 10 * 60_000;

	/** One person, as matching, filtering and search need them. */
	public record Entry(long id, long orgId, String name, String orgName, ParticipantType type, String country, List<String> languages,
			List<String> markets, List<String> products, long[] interestIds, long[] orgCategoryIds, boolean sponsored, String haystack,
			TextMatcher.Vec offer) {

		public boolean hasCategory(long categoryId) {
			return Arrays.binarySearch(orgCategoryIds, categoryId) >= 0 || Arrays.binarySearch(interestIds, categoryId) >= 0;
		}
	}

	/**
	 * Everything about one event at one moment. Entries: approved people who aren't event staff, by name.
	 * appliedUpTo: the last change (sequence number) already included.
	 */
	public record Snapshot(long eventId, long builtAt, long appliedUpTo, List<Entry> entries, Map<Long, Entry> byId, Map<String, Double> idf,
			Map<Long, Double> freeRatios, double freeDefault, Map<Long, Long> companySizes) {

		public MatchingService.Context context() {
			return new MatchingService.Context(List.of(), freeRatios, freeDefault, idf);
		}
	}

	private record Change(long seq, long at, Long participantId, Long organizationId) {
	}

	private static final Map<Long, Snapshot> snapshots = new ConcurrentHashMap<>();
	private static final Map<Long, CompletableFuture<Snapshot>> building = new ConcurrentHashMap<>();
	private static final AtomicLong sequence = new AtomicLong();
	private static final java.util.Queue<Change> changes = new java.util.concurrent.ConcurrentLinkedQueue<>();
	private static final ExecutorService builder = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "match-index");
		t.setDaemon(true);
		return t;
	});
	public static void stop() {
		builder.shutdownNow();
	}

	/**
	 * The current snapshot of an event. The first call builds it (other callers wait for the same build); later calls
	 * get the existing one with any committed profile changes applied, and start a background rebuild when it is old.
	 */
	public static Snapshot snapshot(Event event) {
		long id = event.getId();
		Snapshot s = snapshots.get(id);
		if (s == null) {
			// built right here, on this request's database connection: waiting for another thread to get a connection
			// could hang when every connection is held by requests waiting for that same build
			synchronized (firstBuildLock(id)) {
				s = snapshots.get(id);
				if (s == null) {
					s = Db.tx(() -> build(id));
					snapshots.put(id, s);
				}
			}
		} else if (System.currentTimeMillis() - s.builtAt() > MAX_AGE_MS) {
			startBuild(id);
		}
		if (sequence.get() > s.appliedUpTo()) {
			s = applyChanges(s);
		}
		return s;
	}

	private static final Map<Long, Object> firstBuildLocks = new ConcurrentHashMap<>();

	private static Object firstBuildLock(long eventId) {
		return firstBuildLocks.computeIfAbsent(eventId, k -> new Object());
	}

	/** At startup, before anyone asks: build the snapshots of current events in the background. */
	public static void warmUp() {
		java.time.LocalDate today = java.time.LocalDate.now();
		for (Event e : Daos.events.all()) {
			if (!e.getEndDate().isBefore(today.minusDays(1))) {
				startBuild(e.getId());
			}
		}
	}

	private static CompletableFuture<Snapshot> startBuild(long eventId) {
		CompletableFuture<Snapshot> created = new CompletableFuture<>();
		CompletableFuture<Snapshot> f = building.putIfAbsent(eventId, created);
		if (f != null) {
			return f;
		}
		builder.execute(() -> {
			try {
				// changes committed while this was being built have higher numbers: snapshot() applies them on next use
				Snapshot s = Db.tx(() -> build(eventId));
				snapshots.put(eventId, s);
				created.complete(s);
			} catch (Throwable e) {
				log.warning("Matching snapshot for event " + eventId + " failed: " + e);
				created.completeExceptionally(e);
			} finally {
				building.remove(eventId, created);
			}
		});
		return created;
	}

	/** Redo the entries of the people changed since this snapshot (a few database reads), keeping everything else. */
	private static synchronized Snapshot applyChanges(Snapshot s) {
		Snapshot current = snapshots.get(s.eventId());
		if (current != null && current.appliedUpTo() > s.appliedUpTo()) {
			s = current;
		}
		long upTo = sequence.get();
		if (upTo <= s.appliedUpTo()) {
			return s;
		}
		Set<Long> people = new HashSet<>();
		Set<Long> companies = new HashSet<>();
		for (Change c : changes) {
			if (c.seq() > s.appliedUpTo()) {
				if (c.participantId() != null) {
					people.add(c.participantId());
				}
				if (c.organizationId() != null) {
					companies.add(c.organizationId());
				}
			}
		}
		if (people.size() + companies.size() > Math.max(200, s.entries().size() / 10)) {
			// a big import: build everything again (word weights change too), here, like the first build
			long eventId = s.eventId();
			Snapshot rebuilt = Db.tx(() -> build(eventId));
			snapshots.put(eventId, rebuilt);
			return rebuilt;
		}
		Snapshot base = s;
		Snapshot next = Db.tx(() -> {
			Map<Long, Participant> fresh = new HashMap<>();
			fresh.putAll(Daos.participants.byIds(people));
			for (Long org : companies) {
				Daos.participants.byOrganization(org).forEach(p -> fresh.put(p.getId(), p));
			}
			Map<Long, Entry> byId = new HashMap<>(base.byId());
			boolean touched = false;
			for (Long id : people) {
				if (!fresh.containsKey(id) && byId.remove(id) != null) {
					touched = true; // deleted
				}
			}
			for (Participant p : fresh.values()) {
				if (p.getEvent().getId() != base.eventId()) {
					continue;
				}
				touched = true;
				if (p.isApproved() && !p.getType().isStaff()) {
					byId.put(p.getId(), entry(p, base.idf()));
				} else {
					byId.remove(p.getId()); // no longer approved (e.g. rejected), or became staff: out of matching at once
				}
			}
			if (!touched) {
				return new Snapshot(base.eventId(), base.builtAt(), upTo, base.entries(), base.byId(), base.idf(), base.freeRatios(),
						base.freeDefault(), base.companySizes());
			}
			List<Entry> entries = new ArrayList<>(byId.values());
			entries.sort(BY_NAME);
			return new Snapshot(base.eventId(), base.builtAt(), upTo, List.copyOf(entries), Map.copyOf(byId), base.idf(), base.freeRatios(),
					base.freeDefault(), sizes(entries));
		});
		snapshots.put(next.eventId(), next);
		long cutoff = System.currentTimeMillis() - KEEP_CHANGES_MS;
		changes.removeIf(c -> c.at() < cutoff);
		return next;
	}

	/** Someone's profile, package or approval changed (or they were added / removed): counted once committed. */
	public static void participantChanged(Long participantId) {
		record(participantId, null);
	}

	/** A company changed (name, description, sectors, markets, products): all its people. */
	public static void organizationChanged(Long organizationId) {
		record(null, organizationId);
	}

	/** Something that affects everyone (a sector renamed, a package changed): rebuild soon. */
	public static void eventChanged() {
		snapshots.replaceAll((id, s) -> new Snapshot(s.eventId(), 0, s.appliedUpTo(), s.entries(), s.byId(), s.idf(), s.freeRatios(),
				s.freeDefault(), s.companySizes()));
	}

	private static void record(Long participantId, Long organizationId) {
		Runnable add = () -> changes.add(new Change(sequence.incrementAndGet(), System.currentTimeMillis(), participantId, organizationId));
		Db.afterCommit(add); // counted once the change is committed (right away outside a transaction)
	}

	static Snapshot build(long eventId) {
		long t0 = System.currentTimeMillis();
		long upTo = sequence.get();
		Event event = Daos.events.get(eventId).orElseThrow();
		List<Participant> people = Daos.participants.byEvent(eventId).stream().filter(Participant::isApproved)
				.filter(p -> !p.getType().isStaff()).toList();
		Map<String, Double> idf = TextMatcher.idf(people.stream().map(MatchingService::offerText).toList());
		AvailabilityService.FreeTime free = AvailabilityService.freeRatios(event, Daos.meetings.byEvent(eventId));
		List<Entry> entries = new ArrayList<>(people.size());
		Map<Long, Entry> byId = new HashMap<>();
		for (Participant p : people) {
			Entry e = entry(p, idf);
			entries.add(e);
			byId.put(e.id(), e);
		}
		entries.sort(BY_NAME);
		long ms = System.currentTimeMillis() - t0;
		if (people.size() > 1000 || ms > 1000) {
			log.info("Matching snapshot for event " + eventId + ": " + people.size() + " people in " + ms + " ms");
		}
		return new Snapshot(eventId, System.currentTimeMillis(), upTo, List.copyOf(entries), Map.copyOf(byId), Map.copyOf(idf),
				Map.copyOf(free.ratios()), free.whenFree(), sizes(entries));
	}

	private static final Comparator<Entry> BY_NAME = Comparator.comparing(Entry::name, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparingLong(Entry::id);

	/** People per company who take meetings ("meet the company" needs at least two). */
	private static Map<Long, Long> sizes(List<Entry> entries) {
		return entries.stream().filter(e -> e.type().canMeet()).collect(Collectors.groupingBy(Entry::orgId, Collectors.counting()));
	}

	private static Entry entry(Participant p, Map<String, Double> idf) {
		var o = p.getOrganization();
		boolean sponsored = p.getParticipationPackage() != null && p.getParticipationPackage().isSponsored();
		return new Entry(p.getId(), o.getId(), p.getFullName(), o.getName(), p.getType(), p.getCountry(), List.copyOf(p.languageList()),
				List.copyOf(o.targetMarketList()), List.copyOf(o.productList()), ids(p.getInterests()), ids(o.getCategories()), sponsored,
				haystack(p), TextMatcher.vector(MatchingService.offerText(p), idf));
	}

	static long[] ids(Collection<Category> categories) {
		return categories.stream().mapToLong(Category::getId).sorted().toArray();
	}

	/** What the search box looks in (lower case). */
	public static String haystack(Participant p) {
		StringBuilder sb = new StringBuilder();
		sb.append(p.getFullName()).append(' ').append(p.getTitle()).append(' ').append(p.getOrganization().getName()).append(' ')
				.append(p.getOrganization().getDescription()).append(' ').append(p.getCountry()).append(' ')
				.append(p.getOrganization().getProducts()).append(' ').append(p.getBusinessNeed()).append(' ');
		for (Category c : p.getOrganization().getCategories()) {
			sb.append(c.getNameEn()).append(' ').append(c.getNameHe()).append(' ');
		}
		return sb.toString().toLowerCase(Locale.ROOT);
	}
}
