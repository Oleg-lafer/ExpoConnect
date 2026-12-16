package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ResourceType;

/**
 * Load test (spec 18: "thousands of participants, hundreds of meetings at the same time"). Not part of the normal
 * build; run it with:
 *
 * <pre>  mvnw test -Dtest=LoadTest -DexcludedGroups=none  (-Dexpo.load.people=3000 to change the size)</pre>
 *
 * Builds one big event, then many signed-in people use Discover, Home, Calendar and the organizer's lists at the same
 * time through ExpoConnect.jsp, and a burst of meeting requests competes for the same slots. Prints p50 / p95 / max per
 * page and checks that nobody ends up double-booked and that no request failed with a server error.
 */
@Tag("perf")
class LoadTest {

	private static final int PEOPLE = Integer.getInteger("expo.load.people", 2000);
	private static final int USERS = 40;
	private static final int THREADS = 16;

	private record World(Event event, List<Participant> buyers, List<Participant> exhibitors, Participant organizer, LocalDate day) {
	}

	private static final String[] NEEDS = { "Looking for organic olive oil suppliers for our supermarket chain",
			"We need cold-chain freight partners for Europe", "Seeking distributors and importers in Israel",
			"Searching for industrial robots and machine vision for our factory", "Looking for solar battery storage projects",
			"Hospital diagnostics and patient monitoring devices", "Cyber security for OT networks", "Sustainable compostable packaging",
			"Investors for our Series A in agritech", "SaaS analytics platform for retailers" };

	private static World build() {
		TestServer.start();
		return Db.tx(() -> {
			Random rnd = new Random(42);
			LocalDate day = LocalDate.now(ZoneId.of("Asia/Jerusalem")).plusDays(1);
			Event e = new Event();
			e.setName("Load Expo");
			e.setNameHe("Load Expo");
			e.setVenue("Hall");
			e.setVenueHe("Hall");
			e.setCity("Tel Aviv");
			e.setCityHe("Tel Aviv");
			e.setCountry("Israel");
			e.setStartDate(day);
			e.setEndDate(day.plusDays(1));
			e.setTimezone("Asia/Jerusalem");
			e.setDayStart(LocalTime.of(9, 0));
			e.setDayEnd(LocalTime.of(18, 0));
			e.setBufferMinutes(0);
			e.setMaxMeetingsPerDay(16);
			e.setSlug("load-expo-" + System.nanoTime());
			Daos.events.insert(e);
			List<Category> cats = new ArrayList<>();
			String[] names = { "Food", "Logistics", "Retail", "Automation", "Energy", "Medical", "Security", "Packaging", "Investment", "Software",
					"Agriculture", "Distribution" };
			for (int i = 0; i < names.length; i++) {
				cats.add(Daos.categories.insert(new Category(e, "C" + i, names[i], names[i], "#1B6EC2")));
			}
			for (int i = 1; i <= 80; i++) {
				Daos.resources.insert(new MeetingResource(e, "T" + i, "Hall A", 4, ResourceType.TABLE));
			}
			String[] countries = { "Israel", "Germany", "France", "Italy", "Spain", "USA", "India", "Netherlands" };
			List<Participant> buyers = new ArrayList<>();
			List<Participant> exhibitors = new ArrayList<>();
			int orgCount = Math.max(1, PEOPLE / 5);
			List<Organization> orgs = new ArrayList<>();
			for (int i = 0; i < orgCount; i++) {
				Organization o = new Organization();
				o.setName("Company " + i);
				o.setCountry(countries[i % countries.length]);
				o.setType(i % 3 == 0 ? OrgType.MANUFACTURER : i % 3 == 1 ? OrgType.RETAILER : OrgType.DISTRIBUTOR);
				o.setEmployeeRange("11-50");
				o.setTargetMarkets(countries[(i + 1) % countries.length]);
				o.setDescription(NEEDS[i % NEEDS.length].replace("Looking for", "We make").replace("We need", "We offer"));
				o.getCategories().add(cats.get(i % cats.size()));
				orgs.add(Daos.organizations.insert(o));
			}
			for (int i = 0; i < PEOPLE; i++) {
				Organization o = orgs.get(i % orgs.size());
				Participant p = new Participant();
				p.setEvent(e);
				p.setOrganization(o);
				p.setFullName("Person " + i);
				p.setTitle("Manager");
				boolean exhibitor = i % 2 == 0;
				p.setType(exhibitor ? ParticipantType.EXHIBITOR : ParticipantType.BUYER);
				p.setCountry(o.getCountry());
				p.setLanguages("English");
				p.setBusinessNeed(NEEDS[rnd.nextInt(NEEDS.length)]);
				p.setEmail("person" + i + "@load.test");
				p.setDemo(true);
				p.getInterests().add(cats.get(rnd.nextInt(cats.size())));
				(exhibitor ? exhibitors : buyers).add(Daos.participants.insert(p));
			}
			Organization team = new Organization();
			team.setName("Load Organizers");
			team.setCountry("Israel");
			team.setType(OrgType.ORGANIZER);
			team.getCategories().add(cats.get(0));
			Daos.organizations.insert(team);
			Participant org = new Participant();
			org.setEvent(e);
			org.setOrganization(team);
			org.setFullName("Load Organizer");
			org.setType(ParticipantType.ORGANIZER);
			org.setLanguages("English");
			org.setDemo(true);
			org.getInterests().add(cats.get(0));
			return new World(e, buyers, exhibitors, Daos.participants.insert(org), day);
		});
	}

	private record Timing(String page, List<Long> ms, int errors) {
		long pct(double q) {
			List<Long> sorted = new ArrayList<>(ms);
			Collections.sort(sorted);
			return sorted.isEmpty() ? 0 : sorted.get(Math.min(sorted.size() - 1, (int) Math.ceil(q * sorted.size()) - 1));
		}
	}

	/** Runs {@code count} calls on {@code THREADS} threads; counts 5xx answers as errors. */
	private static Timing run(String page, int count, Function<Integer, ApiClient.Answer> call) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		List<Long> times = Collections.synchronizedList(new ArrayList<>());
		AtomicInteger errors = new AtomicInteger();
		List<Future<?>> futures = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			int n = i;
			futures.add(pool.submit(() -> {
				long t0 = System.nanoTime();
				try {
					if (call.apply(n).status() >= 500) {
						errors.incrementAndGet();
					}
				} catch (RuntimeException ex) {
					errors.incrementAndGet();
				}
				times.add((System.nanoTime() - t0) / 1_000_000);
				return null;
			}));
		}
		for (Future<?> f : futures) {
			f.get();
		}
		pool.shutdown();
		return new Timing(page, times, errors.get());
	}

	@Test
	void manyPeopleAtOnce() throws Exception {
		long t0 = System.currentTimeMillis();
		World w = build();
		long built = System.currentTimeMillis() - t0;
		List<ApiClient> users = new ArrayList<>();
		for (int i = 0; i < USERS; i++) {
			users.add(TestFixture.client(i % 2 == 0 ? w.buyers().get(i) : w.exhibitors().get(i)));
		}
		ApiClient organizer = TestFixture.client(w.organizer());
		Long eventId = w.event().getId();
		String day = w.day().toString();

		List<Timing> results = new ArrayList<>();
		// warm-up (JIT, caches), not measured
		run("warm-up", 20, i -> users.get(i % USERS).post("GetParticipants", "eventId", eventId, "page", 0, "size", 48));

		results.add(run("Discover (best matches, 48)", 120, i -> users.get(i % USERS).post("GetParticipants", "eventId", eventId, "page", 0, "size", 48)));
		results.add(run("Discover search \"olive\"", 80,
				i -> users.get(i % USERS).post("GetParticipants", "eventId", eventId, "q", "olive", "page", 0, "size", 48)));
		results.add(run("Home dashboard", 120, i -> users.get(i % USERS).post("GetDashboard")));
		results.add(run("Calendar (week)", 120, i -> users.get(i % USERS).post("GetCalendar", "from", day, "to", w.day().plusDays(1).toString())));
		results.add(run("Unread messages", 200, i -> users.get(i % USERS).post("GetChatUnread")));
		results.add(run("Organizer: people (page)", 40, i -> organizer.post("GetPeople", "page", i % 10, "size", 50)));
		results.add(run("Organizer: report", 20, i -> organizer.post("GetAdminDashboard", "day", day)));

		// a burst of meeting requests: 40 people each ask 5 exhibitors for the same few slots
		String[] slots = { "10:00", "10:30", "11:00", "11:30", "12:00" };
		results.add(run("Meeting requests (burst)", USERS * 5, i -> {
			Participant to = w.exhibitors().get(100 + (i % 20));
			return users.get(i % USERS).post("RequestMeeting", "Data",
					Map.of("recipientId", to.getId(), "date", day, "time", slots[i % slots.length], "durationMinutes", 30, "locationPreference", "TABLE"));
		}));

		// exhibitors accept everything that's waiting for them, all at once
		List<Meeting> pending = Db.tx(() -> Daos.meetings.byEvent(eventId).stream().filter(m -> m.getStatus() == MeetingStatus.PENDING).toList());
		Map<Long, ApiClient> exhibitorClients = new ConcurrentHashMap<>();
		for (Meeting m : pending) {
			exhibitorClients.computeIfAbsent(m.getRecipient().getId(), k -> TestFixture.client(m.getRecipient()));
		}
		results.add(run("Accept (concurrent)", pending.size(), i -> {
			Meeting m = pending.get(i);
			return exhibitorClients.get(m.getRecipient().getId()).post("AcceptMeetingRequest", "id", m.getId(), "Data", Map.of());
		}));

		// ---------------------------------------------------------------- report
		System.out.println();
		System.out.printf("Load test: %d people, %d signed-in users, %d threads (built in %d ms)%n", PEOPLE, USERS, THREADS, built);
		System.out.printf("%-30s %7s %7s %7s %7s %7s%n", "page", "count", "p50", "p95", "max", "5xx");
		for (Timing r : results) {
			System.out.printf("%-30s %7d %7d %7d %7d %7d%n", r.page(), r.ms().size(), r.pct(0.5), r.pct(0.95), r.pct(1.0), r.errors());
		}

		// ---------------------------------------------------------------- correctness under load
		for (Timing r : results) {
			assertThat(r.errors()).as(r.page() + " server errors").isZero();
		}
		List<Meeting> confirmed = Db.tx(() -> Daos.meetings.byEvent(eventId).stream().filter(m -> m.getStatus() == MeetingStatus.CONFIRMED).toList());
		assertThat(confirmed).isNotEmpty();
		// nobody is in two confirmed meetings at once, and no table is used twice at once
		for (Meeting a : confirmed) {
			for (Meeting b : confirmed) {
				if (a.getId() < b.getId() && a.getStartAt().isBefore(b.getEndAt()) && b.getStartAt().isBefore(a.getEndAt())) {
					assertThat(List.of(a.getRequester().getId(), a.getRecipient().getId())).as("double-booked: meetings %d and %d", a.getId(), b.getId())
							.doesNotContainAnyElementsOf(List.of(b.getRequester().getId(), b.getRecipient().getId()));
					if (a.getResource() != null && b.getResource() != null) {
						assertThat(a.getResource().getId()).as("table used twice: %d and %d", a.getId(), b.getId()).isNotEqualTo(b.getResource().getId());
					}
				}
			}
		}
		// generous ceilings: a page that gets slower than this under load is a hot spot to look at
		for (Timing r : results) {
			assertThat(r.pct(0.95)).as(r.page() + " p95 ms").isLessThan(5_000);
		}
	}
}
