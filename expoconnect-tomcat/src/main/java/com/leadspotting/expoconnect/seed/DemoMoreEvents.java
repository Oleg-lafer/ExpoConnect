package com.leadspotting.expoconnect.seed;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.EventStatus;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventTime;

/**
 * Two more demo events owned by the demo super-admin, so "My events", the Operations event picker and reports have
 * something to compare: one that ended about ten days ago (held meetings, no-shows, ratings) and one starting in a week
 * (registration open with a deadline, packages, sign-ups waiting for approval, upcoming meetings). Also a few "open to
 * meet" times in the main demo event. Each part is added only when it's missing. All companies and people are made up.
 */
final class DemoMoreEvents {

	private static final Logger log = Logger.getLogger(DemoMoreEvents.class.getName());
	static final String PAST_SLUG = "medtech-health-summit-2026";
	static final String NEXT_SLUG = "agrifood-tech-summit-2026";
	private static final String TZ = "Asia/Jerusalem";
	private static final String[] COLORS = { "#0E7490", "#9D174D", "#4F46E5", "#B45309", "#1B6EC2", "#0F9D7A", "#6C4AB6", "#E07A1F", "#D14D72",
			"#5E8C14" };

	private DemoMoreEvents() {
	}

	static void ensure(Event main, LocalDate today, Instant now) {
		UserAccount owner = main.getOwner();
		if (owner == null) {
			return;
		}
		if (Daos.events.findBySlug(PAST_SLUG).isEmpty()) {
			pastEvent(owner, today, now);
		}
		if (Daos.events.findBySlug(NEXT_SLUG).isEmpty()) {
			nextEvent(owner, today, now);
		}
		openToMeet(main, today, now);
	}

	// ---------------------------------------------------------------- the event that ended

	private static void pastEvent(UserAccount owner, LocalDate today, Instant now) {
		LocalDate start = today.minusDays(12);
		Event e = event(PAST_SLUG, "MedTech & Digital Health Summit 2026", "כנס מדטק ובריאות דיגיטלית 2026", "Jerusalem International Convention Center",
				"מרכז הכנסים הבינלאומי", "Jerusalem", "ירושלים", start, start.plusDays(1), EventStatus.ENDED, owner,
				"Two days of B2B meetings between medical device makers, digital health companies, hospitals and distributors.",
				"יומיים של פגישות B2B בין יצרני ציוד רפואי, חברות בריאות דיגיטלית, בתי חולים ומפיצים.", start.minusDays(45), start.minusDays(4));
		Builder b = new Builder(e, now);
		b.category("MED", "Medical Devices", "ציוד רפואי", "#1B6EC2");
		b.category("DHL", "Digital Health", "בריאות דיגיטלית", "#0F9D7A");
		b.category("CYB", "Cybersecurity", "סייבר", "#6C4AB6");
		b.category("PHR", "Pharma & Biotech", "פארמה וביוטק", "#9D174D");

		b.company("pulseview", "PulseView Medical", "Israel", "Haifa", OrgType.MANUFACTURER, "51-200", "B04",
				"Wearable cardiac monitors with hospital dashboards and AI alerts.", "Italy, Greece, United Kingdom", "MED", "DHL");
		b.company("carelink", "CareLink Health", "Germany", "Munich", OrgType.SERVICES, "11-50", "B07",
				"Remote patient monitoring platform for clinics and home care.", "Germany, Austria, United Kingdom", "DHL");
		b.company("securemed", "SecureMed Systems", "Israel", "Herzliya", OrgType.MANUFACTURER, "11-50", "C02",
				"Security for connected medical devices and hospital networks.", "Greece, Germany, Italy", "CYB", "MED");
		b.company("bionova", "BioNova Labs", "Netherlands", "Leiden", OrgType.MANUFACTURER, "51-200", "C05",
				"Rapid molecular tests for respiratory infections.", "Italy, Spain", "PHR", "MED");
		b.company("eastgate", "Eastgate Hospitals", "United Kingdom", "London", OrgType.RETAILER, "1000+", null,
				"Private hospital group with 14 sites.", null, "MED", "DHL");
		b.company("mednet", "MedNet Distribution", "Italy", "Milan", OrgType.DISTRIBUTOR, "201-500", null,
				"Distributor of medical devices to hospitals in Northern Italy.", "Italy", "MED", "PHR");
		b.company("hellas", "Hellas Health Partners", "Greece", "Athens", OrgType.IMPORTER, "51-200", null,
				"Importer of diagnostics and hospital IT for Greek hospitals.", "Greece, Cyprus", "MED", "CYB");
		b.company("cedar", "Cedar Ventures", "Israel", "Tel Aviv", OrgType.INVESTOR, "11-50", null, "Early-stage fund for digital health and medtech.",
				null, "DHL", "MED");
		b.company("medtrade", "MedTrade Consulting", "Israel", "Jerusalem", OrgType.SERVICES, "1-10", null, "Market-entry advice for medical companies.",
				null, "MED");

		b.person("noga", "pulseview", "Noga Peretz", "CEO", ParticipantType.EXHIBITOR, "Hebrew,English",
				"Looking for distributors and hospital groups in Italy, Greece and the UK.", "MED", "DHL");
		b.person("itay", "pulseview", "Itay Mor", "Sales Manager", ParticipantType.EXHIBITOR, "Hebrew,English", "Looking for distributors for wearable monitors.",
				"MED");
		b.person("hanna", "carelink", "Hanna Vogel", "Head of Partnerships", ParticipantType.EXHIBITOR, "German,English",
				"Looking for hospitals that run remote monitoring pilots.", "DHL");
		b.person("avner", "securemed", "Avner Dahan", "VP Sales", ParticipantType.EXHIBITOR, "Hebrew,English",
				"Looking for hospital networks that need device security.", "CYB", "MED");
		b.person("femke", "bionova", "Femke Bakker", "Business Development", ParticipantType.EXHIBITOR, "Dutch,English",
				"Looking for distributors of rapid tests.", "PHR");
		b.person("oliverg", "eastgate", "Oliver Grant", "Director of Procurement", ParticipantType.BUYER, "English",
				"Sourcing remote monitoring and cardiac devices for 14 hospitals.", "MED", "DHL");
		b.person("chiara", "mednet", "Chiara Galli", "Product Manager", ParticipantType.BUYER, "Italian,English",
				"Looking for new diagnostic and monitoring devices to distribute in Italy.", "MED", "PHR");
		b.person("dimitris", "hellas", "Dimitris Kostas", "Procurement Lead", ParticipantType.BUYER, "Greek,English",
				"Looking for diagnostics and hospital network security.", "MED", "CYB");
		b.person("yarden", "cedar", "Yarden Shaked", "Partner", ParticipantType.INVESTOR, "Hebrew,English",
				"Investing in digital health and medtech companies raising seed to Series A.", "DHL", "MED");
		b.person("rina", "medtrade", "Rina Azoulay", "Consultant", ParticipantType.VISITOR, "Hebrew,French,English",
				"Scouting medtech companies for European clients.", "MED");
		b.tables(8, "B2B Area · Hall 1");

		// day, time, requester, recipient, status, subject, ratings (requester, recipient; 0 = none)
		b.past(0, "09:30", "chiara", "noga", MeetingStatus.COMPLETED, "Distribution in Italy", 5, 4);
		b.past(0, "10:00", "oliverg", "hanna", MeetingStatus.COMPLETED, "Remote monitoring pilot for two hospitals", 4, 4);
		b.past(0, "11:00", "avner", "dimitris", MeetingStatus.COMPLETED, "Security audit for the hospital network", 5, 5);
		b.past(0, "11:30", "yarden", "noga", MeetingStatus.COMPLETED, "Seed round follow-up", 4, 0);
		b.past(0, "13:00", "femke", "chiara", MeetingStatus.NO_SHOW, "Rapid tests for Lombardy", 0, 0);
		b.past(0, "14:00", "rina", "itay", MeetingStatus.COMPLETED, "Market overview for France", 3, 0);
		b.past(0, "15:00", "dimitris", "hanna", MeetingStatus.DECLINED, "Home care monitoring", 0, 0);
		b.past(0, "16:00", "oliverg", "avner", MeetingStatus.COMPLETED, "Device security for new wards", 3, 4);
		b.past(1, "09:30", "hanna", "chiara", MeetingStatus.COMPLETED, "Distribution of the CareLink platform", 4, 0);
		b.past(1, "10:30", "noga", "oliverg", MeetingStatus.COMPLETED, "Cardiac monitors for Eastgate", 5, 5);
		b.past(1, "11:00", "itay", "dimitris", MeetingStatus.EXPIRED, "Wearables for Greek clinics", 0, 0);
		b.past(1, "12:00", "femke", "yarden", MeetingStatus.COMPLETED, "Series A plans", 4, 3);
		b.past(1, "13:30", "chiara", "avner", MeetingStatus.CANCELLED, "Security for distributed devices", 0, 0);
		b.past(1, "14:00", "dimitris", "noga", MeetingStatus.COMPLETED, "Pilot in Athens", 4, 4);
		b.past(1, "15:00", "yarden", "femke", MeetingStatus.COMPLETED, "Follow-up: data room", 0, 0);
		b.past(1, "16:00", "rina", "hanna", MeetingStatus.NO_SHOW, "Introduction", 0, 0);
		// arrivals: everyone came on the first morning, except Femke (second day)
		Random rnd = new Random(12);
		b.people.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(x -> {
			int day = "femke".equals(x.getKey()) ? 1 : 0;
			Participant p = x.getValue();
			p.setArrivedAt(EventTime.toInstant(e, start.plusDays(day), LocalTime.of(8, 30)).plus(Duration.ofMinutes(rnd.nextInt(80))));
			p.setArrivalMarkedBy(owner.getDisplayName());
			Daos.participants.update(p);
		});
		log.info("Demo event added: '" + e.getName() + "' (" + e.getStartDate() + ".." + e.getEndDate() + ", ended)");
	}

	// ---------------------------------------------------------------- the event next week

	private static void nextEvent(UserAccount owner, LocalDate today, Instant now) {
		LocalDate start = today.plusDays(7);
		Event e = event(NEXT_SLUG, "AgriFood Tech Summit 2026", "כנס אגרו-פוד טק 2026", "Northern Expo Center", "מרכז התערוכות הצפוני", "Haifa", "חיפה",
				start, start.plusDays(1), EventStatus.OPEN, owner,
				"Meet growers, food brands, water-tech and cold-chain companies. Registration closes two days before the summit.",
				"פגישות עם מגדלים, מותגי מזון, חברות מים ושרשרת קירור. ההרשמה נסגרת יומיים לפני הכנס.", today.minusDays(14), start.minusDays(2));
		Builder b = new Builder(e, now);
		b.category("AGR", "AgriTech", "חקלאות מתקדמת", "#5E8C14");
		b.category("FNB", "Food & Beverage", "מזון ומשקאות", "#E07A1F");
		b.category("WTR", "Water Tech", "טכנולוגיות מים", "#0E7490");
		b.category("LOG", "Cold Chain & Logistics", "שרשרת קירור ולוגיסטיקה", "#2F7DF6");

		ParticipationPackage standard = Daos.packages.insert(new ParticipationPackage(e, "Standard", "רגיל", 10, null, false, "Free", "#64748B"));
		ParticipationPackage pro = Daos.packages.insert(new ParticipationPackage(e, "Pro", "מקצועי", null, 10, false, "€ 350", "#1B6EC2"));
		ParticipationPackage sponsor = Daos.packages.insert(new ParticipationPackage(e, "Sponsor", "חסות", null, 14, true, "€ 1,800", "#B7791F"));

		b.company("fieldsense", "FieldSense", "Israel", "Rehovot", OrgType.MANUFACTURER, "51-200", "A03",
				"Soil and canopy sensors with irrigation advice for orchards.", "Spain, Cyprus, Germany", "AGR", "WTR");
		b.company("aquaroot", "AquaRoot Systems", "Spain", "Valencia", OrgType.MANUFACTURER, "11-50", "A08", "Water recycling for greenhouses.",
				"Israel, Greece, Cyprus", "WTR");
		b.company("freshway", "FreshWay Logistics", "Netherlands", "Rotterdam", OrgType.SERVICES, "201-500", "B02",
				"Cold-chain transport for fresh produce between the Mediterranean and Northern Europe.", "Israel, Spain, Greece", "LOG");
		b.company("olivecrest", "OliveCrest Foods", "Greece", "Kalamata", OrgType.MANUFACTURER, "11-50", "B06",
				"Organic olive oil and table olives for private label.", "Germany, Israel", "FNB");
		b.company("greenbasket", "GreenBasket Retail", "Germany", "Cologne", OrgType.RETAILER, "1000+", null, "Organic supermarket chain with 120 stores.",
				null, "FNB");
		b.company("deltafarms", "Delta Farms Cooperative", "Israel", "Beit She'an", OrgType.RETAILER, "201-500", null,
				"Cooperative of 60 farms growing dates, citrus and vegetables.", null, "AGR", "WTR");
		b.company("medagro", "Med Agro Imports", "Cyprus", "Limassol", OrgType.IMPORTER, "11-50", null,
				"Importer of farming equipment and food products for Cyprus.", null, "AGR", "FNB");
		b.company("harvestcap", "Harvest Capital", "United Kingdom", "London", OrgType.INVESTOR, "11-50", null,
				"Growth fund for food and agriculture technology.", null, "AGR", "FNB", "WTR");
		b.company("agriconsult", "AgriConsult", "Israel", "Tel Aviv", OrgType.SERVICES, "1-10", null, "Advisers to farms adopting new technology.", null,
				"AGR");
		b.company("fieldtrip", "FieldTrip Media", "Israel", "Tel Aviv", OrgType.SERVICES, "1-10", null, "Agritech news and podcasts.", null, "AGR");
		b.company("biomarche", "BioMarché", "France", "Lyon", OrgType.RETAILER, "201-500", null, "Organic grocery chain in France.", null, "FNB");

		b.person("ofer", "fieldsense", "Ofer Ben-Ami", "CEO", ParticipantType.EXHIBITOR, "Hebrew,English",
				"Looking for growers' cooperatives and importers in Spain and Cyprus.", "AGR", "WTR");
		b.person("marta", "aquaroot", "Marta Ortega", "Export Director", ParticipantType.EXHIBITOR, "Spanish,English",
				"Looking for greenhouse operators and cooperatives.", "WTR");
		b.person("bram", "freshway", "Bram Visser", "Commercial Manager", ParticipantType.EXHIBITOR, "Dutch,English",
				"Looking for exporters of fresh produce and retailers.", "LOG", "FNB");
		b.person("eleni", "olivecrest", "Eleni Pappas", "Export Manager", ParticipantType.EXHIBITOR, "Greek,English",
				"Looking for supermarket chains for private-label olive oil.", "FNB");
		b.person("katrin", "greenbasket", "Katrin Wolf", "Category Manager", ParticipantType.BUYER, "German,English",
				"Sourcing organic olive oil, dates and sustainable cold-chain partners.", "FNB", "LOG");
		b.person("moshe", "deltafarms", "Moshe Amar", "Operations Manager", ParticipantType.BUYER, "Hebrew,English",
				"Looking for soil sensors and water recycling for 60 farms.", "AGR", "WTR");
		b.person("andreas", "medagro", "Andreas Christou", "Owner", ParticipantType.BUYER, "Greek,English",
				"Importing irrigation equipment and Mediterranean foods.", "AGR", "FNB");
		b.person("emma", "harvestcap", "Emma Clarke", "Investment Manager", ParticipantType.INVESTOR, "English",
				"Investing in water and farming technology at Series A–B.", "AGR", "WTR");
		b.person("tal", "agriconsult", "Tal Shani", "Senior Advisor", ParticipantType.VISITOR, "Hebrew,English",
				"Scouting sensor and water companies for client farms.", "AGR");
		// new sign-ups the organizer still has to approve
		b.pending(b.person("ilan", "fieldtrip", "Ilan Gross", "Editor", ParticipantType.VISITOR, "Hebrew,English", "Covering the summit.", "AGR"));
		b.pending(b.person("sophie", "biomarche", "Sophie Martin", "Buyer, Fresh Food", ParticipantType.BUYER, "French,English",
				"Looking for organic dates and olive oil.", "FNB"));
		b.tables(10, "Meeting Hall · Level 1");

		// packages: the sponsor was given by the organizer; Katrin and Moshe bought theirs themselves
		b.pack("ofer", sponsor, null);
		b.pack("katrin", pro, now.minus(Duration.ofDays(2)));
		b.pack("moshe", standard, now.minus(Duration.ofHours(20)));

		b.upcoming(0, "10:00", "katrin", "ofer", MeetingStatus.CONFIRMED, "Sensors for our date growers");
		b.upcoming(0, "11:00", "moshe", "ofer", MeetingStatus.CONFIRMED, "Pilot on 10 farms");
		b.upcoming(0, "12:00", "andreas", "eleni", MeetingStatus.CONFIRMED, "Olive oil for Cyprus");
		b.upcoming(0, "14:00", "emma", "ofer", MeetingStatus.PENDING, "Growth round");
		b.upcoming(0, "15:00", "katrin", "eleni", MeetingStatus.PENDING, "Private-label olive oil");
		b.upcoming(1, "10:00", "bram", "katrin", MeetingStatus.CONFIRMED, "Cold chain Greece → Cologne");
		b.upcoming(1, "11:30", "marta", "moshe", MeetingStatus.PENDING, "Water recycling for greenhouses");
		b.upcoming(1, "13:00", "tal", "bram", MeetingStatus.CONFIRMED, "Introduction");
		b.open("ofer", 1, "15:00", 120, "Demo of the new canopy sensor at stand A03");
		log.info("Demo event added: '" + e.getName() + "' (" + e.getStartDate() + ".." + e.getEndDate() + ", registration open until "
				+ e.getRegistrationCloses() + ")");
	}

	/**
	 * "Open to meet" times for a few people of the main demo event: the next two days of the event (tomorrow and the day
	 * after on a fresh start; the remaining days when the event is already under way). Added again when all have passed.
	 */
	private static void openToMeet(Event main, LocalDate today, Instant now) {
		Map<String, Participant> people = DemoExtras.demoPeople(main);
		if (!people.containsKey("elin")
				|| Daos.blocks.byParticipant(people.get("elin").getId()).stream().anyMatch(x -> x.isOpen() && x.getEndAt().isAfter(now))) {
			return;
		}
		long last = ChronoUnit.DAYS.between(main.getStartDate(), main.getEndDate());
		long base = Math.max(0, ChronoUnit.DAYS.between(main.getStartDate(), today));
		if (base > last) {
			return;
		}
		int first = (int) Math.min(base + 1, last);
		int second = (int) Math.min(base + 2, last);
		Builder b = new Builder(main, now);
		b.people.putAll(people);
		b.open("elin", first, "14:00", 120, "Tasting of the new oat range");
		b.open("giulia", second, "09:00", 120, "Samples of the compostable trays at the stand");
		b.open("pieter", second, "13:00", 90, null);
		b.open("ronit", first, "16:00", 60, "Office hours for founders");
	}

	private static Event event(String slug, String name, String nameHe, String venue, String venueHe, String city, String cityHe, LocalDate start,
			LocalDate end, EventStatus status, UserAccount owner, String description, String descriptionHe, LocalDate regOpens, LocalDate regCloses) {
		Event e = new Event();
		e.setSlug(slug);
		e.setName(name);
		e.setNameHe(nameHe);
		e.setVenue(venue);
		e.setVenueHe(venueHe);
		e.setCity(city);
		e.setCityHe(cityHe);
		e.setCountry("Israel");
		e.setStartDate(start);
		e.setEndDate(end);
		e.setTimezone(TZ);
		e.setDayStart(LocalTime.of(9, 0));
		e.setDayEnd(LocalTime.of(17, 30));
		e.setSlotMinutes(30);
		e.setDefaultDurationMinutes(30);
		e.setMaxMeetingsPerDay(10);
		e.setRequestTtlHours(48);
		e.setStatus(status);
		e.setOwner(owner);
		e.setRequireApproval(true);
		e.setDescription(description);
		e.setDescriptionHe(descriptionHe);
		e.setRegistrationOpens(regOpens);
		e.setRegistrationCloses(regCloses);
		return Daos.events.insert(e);
	}

	/** Builds one event's companies, people, tables and meetings. */
	private static final class Builder {
		final Event event;
		final Instant now;
		final Map<String, Category> cats = new HashMap<>();
		final Map<String, Organization> orgs = new HashMap<>();
		final Map<String, Participant> people = new HashMap<>();
		final List<MeetingResource> tables = new ArrayList<>();
		final Map<Long, List<Instant[]>> tableBusy = new HashMap<>();
		int color;

		Builder(Event event, Instant now) {
			this.event = event;
			this.now = now;
		}

		void category(String code, String en, String he, String c) {
			cats.put(code, Daos.categories.insert(new Category(event, code, en, he, c)));
		}

		void company(String key, String name, String country, String city, OrgType type, String size, String booth, String description, String markets,
				String... catCodes) {
			Organization o = new Organization();
			o.setName(name);
			o.setCountry(country);
			o.setCity(city);
			o.setType(type);
			o.setEmployeeRange(size);
			o.setBooth(booth);
			o.setDescription(description);
			o.setTargetMarkets(markets);
			o.setWebsite("https://www." + key + ".example");
			o.setColor(COLORS[color++ % COLORS.length]);
			for (String c : catCodes) {
				o.getCategories().add(cats.get(c));
			}
			orgs.put(key, Daos.organizations.insert(o));
		}

		Participant person(String key, String orgKey, String name, String title, ParticipantType type, String languages, String need, String... interests) {
			Organization o = orgs.get(orgKey);
			Participant p = new Participant();
			p.setEvent(event);
			p.setOrganization(o);
			p.setFullName(name);
			p.setTitle(title);
			p.setType(type);
			p.setCountry(o.getCountry());
			p.setLanguages(languages);
			p.setBusinessNeed(need);
			p.setDemo(true);
			p.setSeedKey(event.getSlug() + ":" + key);
			p.setEmail(name.toLowerCase().replaceAll("[^a-z]+", "-").replaceAll("^-|-$", "") + "@" + orgKey + ".example");
			p.setColor(COLORS[color++ % COLORS.length]);
			p.setRegisteredAt(EventTime.toInstant(event, event.getStartDate().minusDays(20), LocalTime.NOON));
			for (String c : interests) {
				p.getInterests().add(cats.get(c));
			}
			// the first person of each company manages its team
			p.setCompanyAdmin(people.values().stream().noneMatch(x -> x.getOrganization().getId().equals(o.getId())));
			people.put(key, Daos.participants.insert(p));
			return p;
		}

		void pending(Participant p) {
			p.setApproval(ApprovalStatus.PENDING);
			Daos.participants.update(p);
		}

		void pack(String who, ParticipationPackage pkg, Instant boughtAt) {
			Participant p = people.get(who);
			p.setParticipationPackage(pkg);
			p.setPackageBoughtAt(boughtAt);
			Daos.participants.update(p);
		}

		void tables(int n, String zone) {
			for (int i = 1; i <= n; i++) {
				MeetingResource r = new MeetingResource(event, String.format("T%02d", i), zone, 4, ResourceType.TABLE);
				r.setCheckinCode(EventSetupService.newCheckinCode());
				tables.add(Daos.resources.insert(r));
			}
		}

		/** A meeting in the past: held (with check-ins and ratings), a no-show, or one that never happened. */
		void past(int day, String time, String requester, String recipient, MeetingStatus status, String subject, int requesterRating,
				int recipientRating) {
			Meeting m = meeting(day, time, requester, recipient, status, subject);
			Instant created = m.getStartAt().minus(Duration.ofDays(6));
			m.setCreatedAt(created);
			m.setUpdatedAt(m.getEndAt());
			m.setReminded24h(true);
			m.setReminded30m(true);
			m.setExpiryWarned(true);
			if (status == MeetingStatus.COMPLETED) {
				m.setRequesterCheckedInAt(m.getStartAt().minus(Duration.ofMinutes(2)));
				m.setRecipientCheckedInAt(m.getStartAt().plus(Duration.ofMinutes(1)));
			}
			if (status == MeetingStatus.CANCELLED) {
				m.setCancelReason("Flight changed — we'll follow up by e-mail");
			}
			Daos.meetings.insert(m);
			Daos.history.insert(new MeetingHistory(m, m.getRequester(), "REQUESTED", null, MeetingStatus.PENDING, null, m.getStartAt(), null, created));
			if (status == MeetingStatus.COMPLETED || status == MeetingStatus.NO_SHOW || status == MeetingStatus.CANCELLED) {
				Daos.history.insert(new MeetingHistory(m, m.getRecipient(), "ACCEPTED", MeetingStatus.PENDING, MeetingStatus.CONFIRMED, null, null, null,
						created.plus(Duration.ofHours(5))));
			}
			if (status != MeetingStatus.COMPLETED) {
				Participant actor = status == MeetingStatus.DECLINED ? m.getRecipient() : status == MeetingStatus.CANCELLED ? m.getRequester() : null;
				Daos.history.insert(new MeetingHistory(m, actor, status.name(), MeetingStatus.CONFIRMED, status, null, null, null, m.getUpdatedAt()));
			}
			note(m, m.getRequester(), requesterRating);
			note(m, m.getRecipient(), recipientRating);
		}

		private void note(Meeting m, Participant owner, int rating) {
			if (rating <= 0) {
				return;
			}
			MeetingNote n = new MeetingNote(m, owner, m.getEndAt().plus(Duration.ofHours(2)));
			n.setRating(rating);
			n.setLeadStatus(rating >= 4 ? LeadStatus.OPPORTUNITY : LeadStatus.IN_PROGRESS);
			n.setNotes(rating >= 4 ? "Strong fit. Sending a proposal." : "Interesting, but not a priority this year.");
			Daos.notes.insert(n);
		}

		/** A meeting next week: confirmed (with a table) or an open request. */
		void upcoming(int day, String time, String requester, String recipient, MeetingStatus status, String subject) {
			Meeting m = meeting(day, time, requester, recipient, status, subject);
			m.setCreatedAt(now.minus(Duration.ofHours(30)));
			m.setUpdatedAt(m.getCreatedAt());
			if (status == MeetingStatus.PENDING) {
				Instant ttl = now.plus(Duration.ofHours(event.getRequestTtlHours()));
				m.setExpiresAt(ttl.isBefore(m.getStartAt()) ? ttl : m.getStartAt());
				m.setResource(null);
			}
			Daos.meetings.insert(m);
			Daos.history.insert(new MeetingHistory(m, m.getRequester(), "REQUESTED", null, MeetingStatus.PENDING, null, m.getStartAt(), null, m.getCreatedAt()));
			if (status == MeetingStatus.CONFIRMED) {
				Daos.history.insert(new MeetingHistory(m, m.getRecipient(), "ACCEPTED", MeetingStatus.PENDING, MeetingStatus.CONFIRMED, null, null, null,
						m.getCreatedAt().plus(Duration.ofHours(3))));
			}
		}

		private Meeting meeting(int day, String time, String requester, String recipient, MeetingStatus status, String subject) {
			Instant start = EventTime.toInstant(event, event.getStartDate().plusDays(day), LocalTime.parse(time));
			Instant end = start.plus(Duration.ofMinutes(30));
			Meeting m = new Meeting();
			m.setEvent(event);
			m.setRequester(people.get(requester));
			m.setRecipient(people.get(recipient));
			m.setStartAt(start);
			m.setEndAt(end);
			m.setStatus(status);
			m.setSubject(subject);
			m.setLocationPreference(LocationPreference.TABLE);
			if (status == MeetingStatus.COMPLETED || status == MeetingStatus.NO_SHOW || status == MeetingStatus.CONFIRMED) {
				MeetingResource table = tables.stream()
						.filter(t -> tableBusy.getOrDefault(t.getId(), List.of()).stream().noneMatch(i -> i[0].isBefore(end) && i[1].isAfter(start)))
						.findFirst().orElse(null);
				if (table != null) {
					m.setResource(table);
					tableBusy.computeIfAbsent(table.getId(), k -> new ArrayList<>()).add(new Instant[] { start, end });
				}
			}
			return m;
		}

		void open(String who, int day, String time, int minutes, String reason) {
			Participant p = people.get(who);
			if (p == null) {
				return;
			}
			Instant start = EventTime.toInstant(event, event.getStartDate().plusDays(day), LocalTime.parse(time));
			Daos.blocks.insert(new AvailabilityBlock(p, start, start.plus(Duration.ofMinutes(minutes)), reason, AvailabilityBlock.OPEN));
		}
	}
}
