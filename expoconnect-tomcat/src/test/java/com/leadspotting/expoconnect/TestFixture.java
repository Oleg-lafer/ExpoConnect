package com.leadspotting.expoconnect;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.auth.SignedInUser;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.service.EventTime;

/**
 * Builds an isolated event (starting tomorrow) with a buyer and two exhibitors, in the shared test database (next to
 * the demo event), and signs people in. Every call is its own committed transaction.
 */
public final class TestFixture {

	private static final AtomicInteger SEQ = new AtomicInteger();

	private TestFixture() {
	}

	public record World(Event event, Category food, Category automation, Participant buyer, Participant foodExhibitor, Participant autoExhibitor,
			LocalDate day) {
	}

	public static World create(int bufferMinutes, int maxPerDay, int tables) {
		TestServer.start();
		return Db.tx(() -> {
			int n = SEQ.incrementAndGet();
			LocalDate tomorrow = LocalDate.now(ZoneId.of("Asia/Jerusalem")).plusDays(1);
			Event e = new Event();
			e.setName("Test Expo " + n);
			e.setNameHe("Test Expo " + n);
			e.setVenue("Hall");
			e.setVenueHe("Hall");
			e.setCity("Tel Aviv");
			e.setCityHe("Tel Aviv");
			e.setCountry("Israel");
			e.setStartDate(tomorrow);
			e.setEndDate(tomorrow.plusDays(1));
			e.setTimezone("Asia/Jerusalem");
			e.setDayStart(LocalTime.of(9, 0));
			e.setDayEnd(LocalTime.of(18, 0));
			e.setBufferMinutes(bufferMinutes);
			e.setMaxMeetingsPerDay(maxPerDay);
			Daos.events.insert(e);
			Category food = Daos.categories.insert(new Category(e, "FNB" + n, "Food", "מזון", "#E07A1F"));
			Category auto = Daos.categories.insert(new Category(e, "AUT" + n, "Automation", "אוטומציה", "#D14D72"));
			for (int i = 1; i <= tables; i++) {
				Daos.resources.insert(new MeetingResource(e, "T" + i, "Hall A", 4, ResourceType.TABLE));
			}
			Participant buyer = person(e, org("Retail " + n, "Germany", OrgType.RETAILER, null, food), "Bea Buyer", ParticipantType.BUYER, "German,English",
					"Looking for organic olive oil suppliers", food);
			Participant foodEx = person(e, org("Olive " + n, "Israel", OrgType.MANUFACTURER, "Germany, Austria", food), "Omer Olive",
					ParticipantType.EXHIBITOR, "Hebrew,English", "Looking for retail chains", food);
			Participant autoEx = person(e, org("Robots " + n, "Germany", OrgType.MANUFACTURER, "Spain", auto), "Rita Robot", ParticipantType.EXHIBITOR,
					"German,English", "Looking for factories", auto);
			return new World(e, food, auto, buyer, foodEx, autoEx, tomorrow);
		});
	}

	/** An organizer or meeting coordinator of the world's event. */
	public static Participant staff(World w, ParticipantType type, String name) {
		return Db.tx(() -> {
			int n = SEQ.incrementAndGet();
			return person(w.event(), org("Event Team " + n, "Israel", OrgType.ORGANIZER, null, w.food()), name, type, "Hebrew,English", null, w.food());
		});
	}

	/** Someone from the same company (and event) as {@code of}. */
	public static Participant colleague(World w, Participant of, String name, ParticipantType type) {
		return Db.tx(() -> person(w.event(), of.getOrganization(), name, type, "English", "Same team", w.food()));
	}

	/** A blocked time for {@code p}. */
	public static void block(Participant p, LocalDate day, String from, int minutes) {
		Db.tx(() -> {
			var start = EventTime.toInstant(p.getEvent(), day, LocalTime.parse(from));
			Daos.blocks.insert(new AvailabilityBlock(p, start, start.plus(Duration.ofMinutes(minutes)), "busy"));
		});
	}

	/** An API client signed in as {@code p} (a sign-in token made directly, like a demo sign-in). */
	public static ApiClient client(Participant p) {
		TestServer.start();
		String token = Db.tx(() -> {
			Participant fresh = Daos.participants.find(p.getId());
			Long accountId = fresh.getAccount() == null ? null : fresh.getAccount().getId();
			return Sessions.create(new SignedInUser(accountId, fresh.getId(), fresh.getEmail(), "demo", false), false);
		});
		return new ApiClient().token(token);
	}

	/** The current state of a participant (a fresh read in its own transaction). */
	public static Participant reload(Participant p) {
		return Db.tx(() -> Daos.participants.find(p.getId()));
	}

	private static Organization org(String name, String country, OrgType type, String markets, Category cat) {
		Organization o = new Organization();
		o.setName(name);
		o.setCountry(country);
		o.setType(type);
		o.setEmployeeRange("11-50");
		o.setTargetMarkets(markets);
		o.setDescription(name + " produces organic olive oil and spreads for retail.");
		o.getCategories().add(cat);
		return Daos.organizations.insert(o);
	}

	private static Participant person(Event e, Organization o, String name, ParticipantType type, String langs, String need, Category interest) {
		Participant p = new Participant();
		p.setEvent(e);
		p.setOrganization(o);
		p.setFullName(name);
		p.setTitle("Manager");
		p.setType(type);
		p.setCountry(o.getCountry());
		p.setLanguages(langs);
		p.setBusinessNeed(need);
		p.setEmail(name.replace(' ', '.').toLowerCase() + "." + SEQ.incrementAndGet() + "@test.example");
		p.getInterests().add(interest);
		return Daos.participants.insert(p);
	}
}
