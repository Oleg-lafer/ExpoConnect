package com.leadspotting.expoconnect.seed;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.AvailabilityBlock;
import com.leadspotting.expoconnect.model.AvailabilityRule;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.EventStatus;
import com.leadspotting.expoconnect.model.LocationPreference;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingHistory;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;
import com.leadspotting.expoconnect.model.ResourceType;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventTime;

/**
 * Demo content: a fictional 3-day event that starts today, so every screen has realistic content.
 * All companies and people are made up. Created once, in an empty database (setting expo.seed, on by default).
 */
public final class DemoData {

	private static final Logger log = Logger.getLogger(DemoData.class.getName());
	private static final String TZ = "Asia/Jerusalem";
	private static final String[] COLORS = { "#1B6EC2", "#0F9D7A", "#6C4AB6", "#E07A1F", "#D14D72", "#2F7DF6", "#5E8C14", "#B5651D",
			"#0E7490", "#9D174D", "#4F46E5", "#B45309" };

	/** The demo super-admin (owner of the demo event); signs in from the demo picker. */
	static final String SUPER_ADMIN_KEY = "platform-admin";
	static final String DEMO_SLUG = "global-b2b-expo-2026";

	private Event event;
	private final Instant now;
	private final Map<String, Category> cat = new HashMap<>();
	private final Map<String, Organization> org = new LinkedHashMap<>();
	private final Map<String, Participant> people = new LinkedHashMap<>();
	private final List<MeetingResource> tables = new ArrayList<>();
	private final Map<Long, List<Instant[]>> personBusy = new HashMap<>();
	private final Map<Long, List<Instant[]>> tableBusy = new HashMap<>();
	private int colorIndex;

	private DemoData(Instant now) {
		this.now = now;
	}

	/**
	 * Creates the demo event and people when the database has no event yet. When the saved event is over, it starts a
	 * new edition today (see {@link #startNewEdition}). The newer demo content ({@link DemoExtras}) and the two other
	 * events ({@link DemoMoreEvents}) are added when missing.
	 */
	public static void ensure() {
		Db.tx(() -> {
			Instant now = App.now();
			LocalDate today = LocalDate.now(App.clock().withZone(ZoneId.of(TZ)));
			DemoData d = new DemoData(now);
			Event existing = Daos.events.first().orElse(null);
			if (existing != null) {
				if (existing.getEndDate().isBefore(today)) {
					d.startNewEdition(existing, today);
				} else {
					log.info("Using saved data: event '" + existing.getName() + "' " + existing.getStartDate() + ".." + existing.getEndDate());
				}
				DemoExtras.apply(existing, now);
				DemoMoreEvents.ensure(existing, today, now);
				return;
			}
			d.seedEvent(today);
			d.seedCategories();
			d.seedOrganizations();
			d.seedParticipants();
			d.seedSuperAdmin();
			d.seedTables();
			d.seedAvailability();
			d.seedFeaturedMeetings();
			d.seedBackgroundMeetings();
			DemoExtras.apply(d.event, now);
			DemoMoreEvents.ensure(d.event, today, now);
			log.info("Demo data ready: event '" + d.event.getName() + "' " + d.event.getStartDate() + ".." + d.event.getEndDate() + ", "
					+ d.org.size() + " companies, " + d.people.size() + " participants, " + Daos.meetings.count() + " meetings");
		});
	}

	/**
	 * The saved event is over: move it to start today and regenerate what the fictional people do (meetings, blocked
	 * times, meeting hours). Real participants keep everything, including their meetings from the previous edition,
	 * which simply stay on their old dates.
	 */
	private void startNewEdition(Event e, LocalDate today) {
		event = e;
		LocalDate oldStart = e.getStartDate();
		long length = ChronoUnit.DAYS.between(e.getStartDate(), e.getEndDate());
		e.setStartDate(today);
		e.setEndDate(today.plusDays(length));
		Daos.events.update(e);
		tables.addAll(Daos.resources.byEventAndType(e.getId(), ResourceType.TABLE));
		List<Participant> everyone = Daos.participants.byEvent(e.getId());
		List<Participant> demoPeople = everyone.stream().filter(p -> p.isDemo() && p.getSeedKey() != null).toList();
		demoPeople.forEach(p -> people.put(p.getSeedKey(), p));
		int removed = 0;
		for (Meeting m : Daos.meetings.byEvent(e.getId())) {
			if (m.getRequester().isDemo() && m.getRecipient().isDemo()) {
				Daos.meetings.delete(m); // with its guests, history, notes and notifications
				removed++;
			}
		}
		for (Participant p : demoPeople) {
			Daos.blocks.deleteAll(Daos.blocks.byParticipant(p.getId()));
			Daos.rules.deleteAll(Daos.rules.byParticipant(p.getId()));
		}
		// a new edition: nobody has arrived yet (real participants included)
		for (Participant p : everyone) {
			if (p.getArrivedAt() != null || p.getArrivalMarkedBy() != null) {
				p.setArrivedAt(null);
				p.setArrivalMarkedBy(null);
				Daos.participants.update(p);
			}
		}
		seedAvailability();
		seedFeaturedMeetings();
		seedBackgroundMeetings();
		log.info("Event '" + e.getName() + "' was over (" + oldStart + "): new edition " + e.getStartDate() + ".." + e.getEndDate() + ". Replaced "
				+ removed + " demo meetings; real accounts and their data kept.");
	}

	/** The demo super-admin: an account (no password: demo picker only) that owns the demo event. */
	private void seedSuperAdmin() {
		Participant maya = people.get(SUPER_ADMIN_KEY);
		UserAccount a = Daos.accounts.byEmail(maya.getEmail()).orElseGet(UserAccount::new);
		a.setEmail(maya.getEmail());
		a.setDisplayName(maya.getFullName());
		a.setSuperAdmin(true);
		a.setEmailVerified(true);
		a.setCreatedAt(now);
		Daos.accounts.save(a);
		maya.setAccount(a);
		maya.setRegisteredAt(now);
		Daos.participants.update(maya);
		event.setOwner(a);
		Daos.events.update(event);
	}
	private void seedPlatformCompany() {
		company("leadspotting", "LeadSpotting", "Israel", "Tel Aviv", OrgType.ORGANIZER, "11-50", null, 2012, null,
				"B2B intelligence and meeting platform. Runs ExpoConnect for event organizers.");
	}

	private void personSuperAdmin() {
		person(SUPER_ADMIN_KEY, "leadspotting", "Maya Levi", "Platform admin", ParticipantType.ORGANIZER, "Hebrew,English", 5, null);
	}

	// ------------------------------------------------------------------ event, categories, companies

	private void seedEvent(LocalDate today) {
		Event e = new Event();
		e.setName("Global B2B Expo 2026");
		e.setNameHe("תערוכת B2B הבינלאומית 2026");
		e.setVenue("Harbor Exhibition Center");
		e.setVenueHe("מרכז התערוכות הנמל");
		e.setCity("Tel Aviv");
		e.setCityHe("תל אביב");
		e.setCountry("Israel");
		e.setStartDate(today);
		e.setEndDate(today.plusDays(2));
		e.setTimezone(TZ);
		e.setDayStart(LocalTime.of(9, 0));
		e.setDayEnd(LocalTime.of(18, 0));
		e.setSlotMinutes(30);
		e.setDefaultDurationMinutes(30);
		e.setBufferMinutes(0);
		e.setMaxMeetingsPerDay(12);
		e.setRequestTtlHours(48);
		e.setSlug(DEMO_SLUG);
		e.setStatus(EventStatus.LIVE);
		e.setRequireApproval(true);
		e.setDescription("Three days of pre-scheduled B2B meetings between exhibitors, buyers and investors.");
		e.setDescriptionHe("שלושה ימים של פגישות B2B מתואמות מראש בין מציגים, קניינים ומשקיעים.");
		event = Daos.events.insert(e);
	}

	private void seedCategories() {
		category("MED", "Medical Devices", "ציוד רפואי", "#1B6EC2");
		category("PKG", "Packaging", "אריזות", "#0F9D7A");
		category("AGR", "AgriTech", "חקלאות מתקדמת", "#5E8C14");
		category("CYB", "Cybersecurity", "סייבר", "#6C4AB6");
		category("FNB", "Food & Beverage", "מזון ומשקאות", "#E07A1F");
		category("ENG", "Clean Energy", "אנרגיה נקייה", "#B45309");
		category("LOG", "Logistics", "לוגיסטיקה", "#2F7DF6");
		category("AUT", "Industrial Automation", "אוטומציה תעשייתית", "#D14D72");
	}

	private void category(String code, String en, String he, String color) {
		cat.put(code, Daos.categories.insert(new Category(event, code, en, he, color)));
	}

	private void seedOrganizations() {
		seedPlatformCompany();
		// Exhibitors
		company("medisense", "MediSense Diagnostics", "Israel", "Tel Aviv", OrgType.MANUFACTURER, "51-200", "A12", 2015,
				"Germany, Italy, United States, Netherlands, Greece",
				"Point-of-care diagnostic devices for clinics and hospitals. Rapid blood analysis in 8 minutes with cloud reporting and hospital system integration.",
				"MED");
		company("cardiowave", "CardioWave Medical", "Israel", "Haifa", OrgType.MANUFACTURER, "11-50", "A14", 2019,
				"United Kingdom, Germany, India",
				"Wearable heart-monitoring patches for remote patient monitoring. Cleared for hospital and home-care programs.", "MED");
		company("greenleaf", "GreenLeaf Packaging", "Italy", "Milan", OrgType.MANUFACTURER, "201-500", "B03", 2008,
				"Israel, France, Spain, Germany, Austria",
				"Compostable and recyclable packaging for food brands. Plant-based films, trays and labels that replace plastic.", "PKG", "FNB");
		company("ecobox", "EcoBox Solutions", "Netherlands", "Rotterdam", OrgType.MANUFACTURER, "51-200", "B05", 2014,
				"Israel, Germany, Belgium",
				"Reusable shipping crates and smart pallets for retail and e-commerce logistics. Cuts packaging waste and handling costs.", "PKG", "LOG");
		company("agrosense", "AgroSense", "Israel", "Rehovot", OrgType.MANUFACTURER, "11-50", "C02", 2017, "Spain, India, Kenya, Mexico",
				"Soil and crop sensors with AI irrigation advice. Saves up to 40% water for orchards and greenhouses.", "AGR");
		company("hydrogrow", "HydroGrow Systems", "Spain", "Valencia", OrgType.MANUFACTURER, "51-200", "C04", 2012, "Israel, Portugal, Morocco, India",
				"Vertical farming and hydroponic growing systems powered by solar energy.", "AGR", "ENG");
		company("shieldnet", "ShieldNet Security", "Israel", "Herzliya", OrgType.SERVICES, "51-200", "D01", 2013,
				"United States, Germany, United Kingdom, Singapore",
				"Cyber protection for factories and critical infrastructure. OT network monitoring, hospital device security and incident response.", "CYB");
		company("vaultix", "Vaultix", "Germany", "Berlin", OrgType.SERVICES, "11-50", "D03", 2020, "Israel, Austria, Switzerland",
				"Zero-trust access and data encryption for hospitals, clinics and banks.", "CYB");
		company("galilee", "Galilee Olive Co.", "Israel", "Karmiel", OrgType.MANUFACTURER, "11-50", "E06", 2004,
				"United States, Germany, Japan, Austria",
				"Premium cold-pressed olive oil and spreads. Kosher and organic certified, private label for retail chains.", "FNB");
		company("nordicharvest", "Nordic Harvest", "Sweden", "Malmö", OrgType.MANUFACTURER, "201-500", "E08", 2011, "Israel, Germany, Poland, Denmark",
				"Plant-based dairy alternatives and oat drinks in sustainable packaging for supermarkets.", "FNB", "PKG");
		company("sunpeak", "SunPeak Energy", "Israel", "Beersheba", OrgType.MANUFACTURER, "51-200", "F01", 2010, "Greece, Cyprus, Italy, India, Spain",
				"Solar trackers and battery storage for agricultural and industrial sites.", "ENG");
		company("voltstore", "VoltStore", "United Kingdom", "Manchester", OrgType.MANUFACTURER, "11-50", "F03", 2018, "Israel, Ireland, Netherlands, Spain",
				"Modular battery storage with smart energy management software for factories.", "ENG", "AUT");
		company("swiftroute", "SwiftRoute Logistics", "Israel", "Ashdod", OrgType.SERVICES, "201-500", "G02", 2002,
				"Cyprus, Greece, Turkey, Italy, Germany",
				"Port logistics, cold-chain transport and customs brokerage across the Mediterranean and Europe.", "LOG");
		company("cargolink", "CargoLink AI", "Singapore", "Singapore", OrgType.SERVICES, "11-50", "G04", 2021, "Israel, India, Vietnam",
				"AI route planning and warehouse visibility software for distributors and importers.", "LOG", "AUT");
		company("robofab", "RoboFab Automation", "Germany", "Stuttgart", OrgType.MANUFACTURER, "501-1000", "H01", 1998,
				"Israel, Poland, Czech Republic, Turkey, Spain",
				"Collaborative robots and machine vision for assembly lines and packaging lines.", "AUT");
		company("precisionmotion", "PrecisionMotion", "Israel", "Yokneam", OrgType.MANUFACTURER, "51-200", "H03", 2009,
				"United States, Germany, Japan",
				"Precision motion controllers for medical robots and semiconductor equipment.", "AUT", "MED");
		// Buyers
		company("nordmart", "NordMart Retail", "Germany", "Hamburg", OrgType.RETAILER, "1000+", null, 1987, "Germany, Austria, Denmark",
				"Supermarket chain with 300 stores in Germany, Austria and Denmark, focused on private label and sustainable products.", "FNB", "PKG");
		company("medsupply", "MedSupply Europe", "Netherlands", "Amsterdam", OrgType.DISTRIBUTOR, "201-500", null, 2001,
				"Netherlands, Belgium, Germany", "Distributor of diagnostic and monitoring equipment to hospitals and clinics in Benelux and Germany.", "MED");
		company("agripartners", "Agri Partners India", "India", "Pune", OrgType.IMPORTER, "51-200", null, 2009, "India, Sri Lanka",
				"Imports irrigation, sensor and greenhouse technology for farming cooperatives in India.", "AGR");
		company("aegean", "Aegean Health Group", "Greece", "Athens", OrgType.SERVICES, "1000+", null, 1995, "Greece, Cyprus",
				"Network of 12 private hospitals and clinics in Greece and Cyprus.", "MED");
		company("lombardy", "Lombardy Clinics Network", "Italy", "Milan", OrgType.SERVICES, "501-1000", null, 2003, "Italy",
				"Group of outpatient clinics and diagnostic labs in northern Italy.", "MED");
		company("freshcart", "FreshCart Supermarkets", "Israel", "Petah Tikva", OrgType.RETAILER, "1000+", null, 1999, "Israel",
				"Israeli supermarket chain with 85 branches and a growing online grocery service.", "FNB");
		company("iberia", "Iberia Industrial Supply", "Spain", "Madrid", OrgType.DISTRIBUTOR, "51-200", null, 2006, "Spain, Portugal",
				"Distributor of automation, robotics and energy equipment for Spanish manufacturers.", "AUT", "ENG");
		company("pacific", "Pacific Trade Imports", "United States", "Chicago", OrgType.IMPORTER, "11-50", null, 2012, "United States, Canada",
				"Importer of specialty Mediterranean food products and eco-friendly packaging for US retailers.", "FNB", "PKG");
		// Investors
		company("horizon", "Horizon Ventures", "Israel", "Tel Aviv", OrgType.INVESTOR, "11-50", null, 2011, "Israel, United States",
				"Early-stage venture fund investing in digital health, agritech and cybersecurity.", "MED", "AGR", "CYB");
		company("blueoak", "BlueOak Capital", "United Kingdom", "London", OrgType.INVESTOR, "11-50", null, 2015, "United Kingdom, Israel, Germany",
				"Growth investor in clean energy, industrial automation and logistics technology.", "ENG", "AUT", "LOG");
		// Visitors
		company("techconsult", "TechConsult Partners", "Israel", "Ramat Gan", OrgType.SERVICES, "11-50", null, 2016, "Israel",
				"Technology consultancy helping factories modernize with automation and cybersecurity.", "CYB", "AUT");
		company("medchamber", "Mediterranean Chamber of Commerce", "Cyprus", "Limassol", OrgType.SERVICES, "11-50", null, 1990, "Cyprus, Greece",
				"Chamber of commerce connecting Mediterranean importers with foreign suppliers.", "LOG", "FNB", "MED");
		// Organizer
		company("organizer", "ExpoConnect Events", "Israel", "Tel Aviv", OrgType.ORGANIZER, "11-50", null, 2010, "Israel",
				"Organizer of international B2B trade shows.");
	}

	private void company(String key, String name, String country, String city, OrgType type, String size, String booth, int founded,
			String markets, String description, String... cats) {
		Organization o = new Organization();
		o.setName(name);
		o.setCountry(country);
		o.setCity(city);
		o.setType(type);
		o.setEmployeeRange(size);
		o.setBooth(booth);
		o.setFoundedYear(founded);
		o.setTargetMarkets(markets);
		o.setDescription(description);
		o.setWebsite("https://www." + key + ".example");
		o.setColor(COLORS[colorIndex++ % COLORS.length]);
		for (String c : cats) {
			o.getCategories().add(cat.get(c));
		}
		org.put(key, Daos.organizations.insert(o));
	}

	// ------------------------------------------------------------------ people

	private void seedParticipants() {
		person("tom", "nordmart", "Tom Becker", "Head of Procurement", ParticipantType.BUYER, "German,English", 1,
				"Looking for sustainable packaging suppliers and premium private-label food products for 300 stores in Germany and Austria.",
				"FNB", "PKG");
		person("yael", "medisense", "Yael Cohen", "VP Business Development", ParticipantType.EXHIBITOR, "Hebrew,English", 2,
				"Looking for medical distributors and hospital groups in Europe to launch our rapid blood analyzer.", "MED");
		person("noa", "organizer", "Noa Shapira", "Event Director", ParticipantType.ORGANIZER, "Hebrew,English", 3, null);
		person("ravi", "agripartners", "Ravi Sharma", "Managing Director", ParticipantType.BUYER, "English,Hindi", 4,
				"Sourcing water-saving irrigation sensors and greenhouse systems for 40 farming cooperatives.", "AGR", "ENG");

		person("oren", "medisense", "Oren Katz", "CTO", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for hospital IT and cybersecurity partners for device integration.", "CYB", "MED");
		person("lior", "cardiowave", "Lior Ben-David", "CEO", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for remote-monitoring distributors and hospital networks in Europe and India.", "MED");
		person("giulia", "greenleaf", "Giulia Romano", "Export Manager", ParticipantType.EXHIBITOR, "Italian,English", null,
				"Looking for retail chains and food brands that want to replace plastic packaging.", "FNB", "PKG");
		person("marco", "greenleaf", "Marco Bianchi", "Sales Director", ParticipantType.EXHIBITOR, "Italian,English", null,
				"Looking for importers and supermarket chains for compostable food packaging.", "FNB");
		person("sanne", "ecobox", "Sanne de Vries", "Commercial Director", ParticipantType.EXHIBITOR, "Dutch,English,German", null,
				"Looking for retailers and logistics companies to pilot reusable crates.", "FNB", "LOG");
		person("amit", "agrosense", "Amit Peretz", "CEO", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for agricultural importers and investors to scale irrigation sensors.", "AGR");
		person("shira", "agrosense", "Shira Levy", "Head of Sales", ParticipantType.EXHIBITOR, "Hebrew,English,Spanish", null,
				"Looking for distributors of farming technology in Spain, India and Latin America.", "AGR");
		person("carlos", "hydrogrow", "Carlos Ruiz", "International Sales Manager", ParticipantType.EXHIBITOR, "Spanish,English", null,
				"Looking for greenhouse operators and importers of vertical farming systems.", "AGR");
		person("eitan", "shieldnet", "Eitan Friedman", "VP Sales", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for manufacturers and hospitals that need OT and medical device security.", "AUT", "MED");
		person("maya", "shieldnet", "Maya Golan", "Solutions Architect", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for automation integrators to embed our monitoring.", "AUT");
		person("jonas", "vaultix", "Jonas Weber", "Founder & CEO", ParticipantType.EXHIBITOR, "German,English", null,
				"Looking for hospital groups and investors for zero-trust security.", "MED");
		person("rana", "galilee", "Rana Haddad", "Export Manager", ParticipantType.EXHIBITOR, "Arabic,Hebrew,English", null,
				"Looking for supermarket chains and importers for private label olive oil.", "FNB");
		person("elin", "nordicharvest", "Elin Lindqvist", "Key Account Director", ParticipantType.EXHIBITOR, "Swedish,English,German", null,
				"Looking for supermarket chains in Germany and Israel for plant-based drinks.", "FNB");
		person("avi", "sunpeak", "Avi Shalom", "Business Development Director", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for agricultural cooperatives and industrial sites that need solar and storage.", "AGR", "ENG");
		person("oliver", "voltstore", "Oliver Hughes", "Head of Partnerships", ParticipantType.EXHIBITOR, "English", null,
				"Looking for automation distributors and factories for battery storage.", "AUT", "ENG");
		person("dana", "swiftroute", "Dana Avraham", "Commercial Manager", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for food exporters and retailers that need cold-chain transport to Europe.", "FNB", "LOG");
		person("weilin", "cargolink", "Wei Lin Tan", "Co-founder", ParticipantType.EXHIBITOR, "English,Mandarin", null,
				"Looking for distributors and investors for AI logistics software.", "LOG");
		person("klaus", "robofab", "Klaus Fischer", "Sales Director, Middle East", ParticipantType.EXHIBITOR, "German,English", null,
				"Looking for manufacturers and distributors of automation in Israel, Spain and Turkey.", "AUT", "PKG");
		person("anna", "robofab", "Anna Schmidt", "Application Engineer", ParticipantType.EXHIBITOR, "German,English", null,
				"Looking for packaging lines that need robotic automation.", "PKG");
		person("gil", "precisionmotion", "Gil Rosen", "VP Marketing", ParticipantType.EXHIBITOR, "Hebrew,English", null,
				"Looking for medical device makers that need precision motion control.", "MED", "AUT");

		person("lena", "nordmart", "Lena Hoffmann", "Category Manager, Fresh Food", ParticipantType.BUYER, "German,English", null,
				"Sourcing plant-based dairy alternatives and Mediterranean specialties.", "FNB");
		person("pieter", "medsupply", "Pieter Jansen", "Purchasing Director", ParticipantType.BUYER, "Dutch,English,German", null,
				"Looking for innovative point-of-care diagnostic and remote monitoring devices to distribute.", "MED");
		person("priya", "agripartners", "Priya Nair", "Sourcing Manager", ParticipantType.BUYER, "English,Hindi", null,
				"Looking for soil sensors and solar-powered irrigation.", "AGR", "ENG");
		person("nikos", "aegean", "Nikos Papadopoulos", "Head of Medical Procurement", ParticipantType.BUYER, "Greek,English", null,
				"Looking for diagnostic devices and cybersecurity for our hospital network.", "MED", "CYB");
		person("sofia", "lombardy", "Sofia Marino", "Head of Procurement", ParticipantType.BUYER, "Italian,English", null,
				"Looking for rapid diagnostic devices for outpatient clinics.", "MED");
		person("noam", "freshcart", "Noam Biton", "Purchasing Manager", ParticipantType.BUYER, "Hebrew,English", null,
				"Looking for imported plant-based products and eco-friendly packaging.", "FNB", "PKG");
		person("lucia", "iberia", "Lucia Fernandez", "Procurement Lead", ParticipantType.BUYER, "Spanish,English", null,
				"Looking for collaborative robots and battery storage for Spanish factories.", "AUT", "ENG");
		person("sarah", "pacific", "Sarah Mitchell", "Owner & Buyer", ParticipantType.BUYER, "English", null,
				"Looking for Mediterranean olive oil and compostable packaging for US stores.", "FNB", "PKG");
		person("ronit", "horizon", "Ronit Adler", "Partner", ParticipantType.INVESTOR, "Hebrew,English", null,
				"Investing in digital health, agritech and cybersecurity companies raising Series A–B.", "MED", "AGR", "CYB");
		person("james", "blueoak", "James Carter", "Investment Director", ParticipantType.INVESTOR, "English", null,
				"Looking for growth-stage clean energy, logistics and automation companies.", "ENG", "AUT", "LOG", "MED");
		person("yossi", "techconsult", "Yossi Baruch", "Senior Consultant", ParticipantType.VISITOR, "Hebrew,English", null,
				"Scouting automation and cybersecurity vendors for factory clients.", "AUT", "CYB");
		person("elena", "medchamber", "Elena Georgiou", "Trade Development Officer", ParticipantType.VISITOR, "Greek,English", null,
				"Connecting Cypriot importers with medical, food and logistics suppliers.", "MED", "FNB", "LOG");
		person("tamar", "organizer", "Tamar Klein", "Meeting Coordinator", ParticipantType.COORDINATOR, "Hebrew,English", null, null);
		personSuperAdmin();
	}

	private void person(String key, String orgKey, String name, String title, ParticipantType type, String languages, Integer featured,
			String need, String... interests) {
		Organization o = org.get(orgKey);
		Participant p = new Participant();
		p.setEvent(event);
		p.setOrganization(o);
		p.setFullName(name);
		p.setTitle(title);
		p.setType(type);
		p.setCountry(o.getCountry());
		p.setLanguages(languages);
		p.setBusinessNeed(need);
		p.setFeaturedOrder(featured);
		p.setDemo(true);
		p.setSeedKey(key);
		String slug = name.toLowerCase().replaceAll("[^a-z]+", "-");
		p.setEmail(slug.replaceAll("^-|-$", "") + "@" + orgKey + ".example");
		p.setColor(COLORS[colorIndex++ % COLORS.length]);
		for (String c : interests) {
			p.getInterests().add(cat.get(c));
		}
		people.put(key, Daos.participants.insert(p));
	}

	// ------------------------------------------------------------------ tables and availability

	private void seedTables() {
		for (int i = 1; i <= 20; i++) {
			String zone = i <= 12 ? "B2B Lounge · Hall A" : "B2B Lounge · Hall B";
			MeetingResource r = new MeetingResource(event, String.format("T%02d", i), zone, 4, ResourceType.TABLE);
			r.setCheckinCode(EventSetupService.newCheckinCode());
			tables.add(Daos.resources.insert(r));
		}
		for (int i = 1; i <= 3; i++) {
			MeetingResource r = new MeetingResource(event, "VIP" + i, "VIP Lounge", 6, ResourceType.VIP);
			r.setCheckinCode(EventSetupService.newCheckinCode());
			Daos.resources.insert(r);
		}
	}

	private void seedAvailability() {
		LocalDate d0 = event.getStartDate();
		Daos.rules.insert(new AvailabilityRule(people.get("jonas"), d0, LocalTime.of(12, 0), LocalTime.of(18, 0), true));
		Daos.rules.insert(new AvailabilityRule(people.get("sarah"), d0.plusDays(2), LocalTime.of(9, 0), LocalTime.of(18, 0), false));
		Daos.rules.insert(new AvailabilityRule(people.get("ronit"), d0.plusDays(1), LocalTime.of(9, 0), LocalTime.of(13, 0), true));
		block("tom", 0, "12:30", 60, "Keynote: The future of retail");
		block("yael", 1, "13:00", 60, "Live product demo at booth A12");
		block("ravi", 0, "09:00", 90, "Arrival & registration");
	}

	private void block(String who, int dayOffset, String time, int minutes, String reason) {
		Participant p = people.get(who);
		Instant start = EventTime.toInstant(event, event.getStartDate().plusDays(dayOffset), LocalTime.parse(time));
		Instant end = start.plus(Duration.ofMinutes(minutes));
		Daos.blocks.insert(new AvailabilityBlock(p, start, end, reason));
		personBusy.computeIfAbsent(p.getId(), k -> new ArrayList<>()).add(new Instant[] { start, end });
	}

	// ------------------------------------------------------------------ meetings

	private void seedFeaturedMeetings() {
		// Tom Becker (buyer)
		agreed("tom", "giulia", 0, "10:00", 30, "Compostable trays for our private label", LocationPreference.TABLE);
		agreed("elin", "tom", 0, "11:30", 30, "Oat drinks for German stores", LocationPreference.BOOTH);
		agreed("tom", "rana", 0, "14:00", 30, "Private-label olive oil for 300 stores", LocationPreference.TABLE);
		Meeting cancelled = create("tom", "sanne", 0, "15:30", 30, MeetingStatus.CANCELLED, "Reusable crates", LocationPreference.TABLE);
		if (cancelled != null) {
			cancelled.setCancelReason("Schedule change — let's meet tomorrow instead");
			Daos.meetings.update(cancelled);
		}
		create("weilin", "tom", 0, "09:00", 30, MeetingStatus.EXPIRED, "Route planning for store deliveries", LocationPreference.TABLE);
		create("sanne", "tom", 1, "09:30", 30, MeetingStatus.PENDING, "Reusable crates for fresh produce logistics", LocationPreference.TABLE);
		create("tom", "marco", 1, "11:00", 30, MeetingStatus.PENDING, "Compostable packaging pricing", LocationPreference.BOOTH);
		agreed("tom", "dana", 1, "12:30", 30, "Cold-chain transport Israel → Hamburg", LocationPreference.TABLE);
		Meeting proposal = agreed("tom", "elin", 2, "11:00", 30, "Second round: pricing and volumes", LocationPreference.TABLE);
		if (proposal != null) {
			propose(proposal, "elin", 2, "14:30");
		}
		Meeting declined = create("avi", "tom", 2, "15:00", 30, MeetingStatus.DECLINED, "Solar roofs for distribution centers", LocationPreference.TABLE);
		if (declined != null) {
			declined.setCancelReason("Not relevant for us right now, thank you");
			Daos.meetings.update(declined);
		}

		// Yael Cohen (exhibitor)
		agreed("pieter", "yael", 0, "09:30", 30, "Distribution in Benelux and Germany", LocationPreference.BOOTH);
		agreed("yael", "nikos", 0, "11:00", 30, "Pilot in three hospitals", LocationPreference.TABLE);
		agreed("ronit", "yael", 0, "13:30", 45, "Series B discussion", LocationPreference.TABLE);
		agreed("yael", "gil", 0, "16:00", 30, "Integration partnership", LocationPreference.TABLE);
		create("elena", "yael", 1, "10:30", 30, MeetingStatus.PENDING, "Market entry to Cyprus", LocationPreference.BOOTH);
		create("james", "yael", 1, "15:00", 30, MeetingStatus.PENDING, "Growth investment opportunity", LocationPreference.TABLE);
		create("yael", "sofia", 2, "10:30", 30, MeetingStatus.PENDING, "Rapid blood analysis for outpatient clinics", LocationPreference.TABLE);
		agreed("lior", "yael", 1, "16:30", 30, "Joint offer for remote monitoring", LocationPreference.TABLE);
		// Tom's colleague Lena: a meeting Tom is invited to join (see DemoExtras)
		agreed("lena", "elin", 1, "10:00", 30, "Plant-based range for NordMart", LocationPreference.TABLE);

		// Ravi Sharma (buyer)
		agreed("ravi", "amit", 0, "11:00", 30, "Sensors for 40 cooperatives", LocationPreference.BOOTH);
		agreed("carlos", "ravi", 0, "15:00", 30, "Hydroponics for Pune", LocationPreference.TABLE);
		create("shira", "ravi", 1, "10:00", 30, MeetingStatus.PENDING, "Distribution agreement for India", LocationPreference.TABLE);
		create("ravi", "avi", 1, "14:00", 30, MeetingStatus.PENDING, "Solar-powered irrigation pumps", LocationPreference.TABLE);
	}

	private void seedBackgroundMeetings() {
		Random r = new Random(42);
		List<Participant> seekers = people.values().stream()
				.filter(p -> p.getType() == ParticipantType.BUYER || p.getType() == ParticipantType.INVESTOR || p.getType() == ParticipantType.VISITOR)
				.filter(p -> p.getFeaturedOrder() == null).toList();
		List<Participant> exhibitors = people.values().stream().filter(p -> p.getType() == ParticipantType.EXHIBITOR)
				.filter(p -> p.getFeaturedOrder() == null).toList();
		String[] subjects = { "Introduction and product demo", "Distribution partnership", "Pricing and volumes", "Pilot project",
				"Follow-up from last year", "Joint go-to-market", "Technical deep-dive" };
		for (int dayOffset = 0; dayOffset < 3; dayOffset++) {
			int target = dayOffset == 0 ? 34 : dayOffset == 1 ? 26 : 18;
			int made = 0;
			for (int attempt = 0; attempt < 400 && made < target; attempt++) {
				Participant a = seekers.get(r.nextInt(seekers.size()));
				Participant b = exhibitors.get(r.nextInt(exhibitors.size()));
				boolean relevant = a.getInterests().stream().anyMatch(b.getOrganization().getCategories()::contains);
				if (!relevant && r.nextInt(4) > 0) {
					continue;
				}
				String time = LocalTime.of(9, 0).plusMinutes(30L * r.nextInt(18)).format(EventTime.HHMM);
				boolean requesterIsSeeker = r.nextBoolean();
				Participant req = requesterIsSeeker ? a : b;
				Participant rec = requesterIsSeeker ? b : a;
				int roll = r.nextInt(100);
				MeetingStatus status = roll < 8 ? MeetingStatus.DECLINED : roll < 14 ? MeetingStatus.CANCELLED : roll < 30 ? MeetingStatus.PENDING : null;
				LocationPreference pref = r.nextInt(5) == 0 ? LocationPreference.BOOTH : LocationPreference.TABLE;
				String subject = subjects[r.nextInt(subjects.length)];
				Meeting m = status == null ? agreed(req, rec, dayOffset, time, 30, subject, pref, r) : create(req, rec, dayOffset, time, 30, status, subject, pref);
				if (m != null) {
					made++;
				}
			}
		}
	}

	private Meeting agreed(String requester, String recipient, int dayOffset, String time, int minutes, String subject, LocationPreference pref) {
		return agreed(people.get(requester), people.get(recipient), dayOffset, time, minutes, subject, pref, null);
	}

	/** A meeting both sides accepted; its status follows the clock (confirmed / checked in / completed). */
	private Meeting agreed(Participant req, Participant rec, int dayOffset, String time, int minutes, String subject, LocationPreference pref, Random r) {
		Instant start = EventTime.toInstant(event, event.getStartDate().plusDays(dayOffset), LocalTime.parse(time));
		Instant end = start.plus(Duration.ofMinutes(minutes));
		MeetingStatus status;
		if (!end.isAfter(now)) {
			int roll = r == null ? 0 : r.nextInt(100);
			status = roll < 80 ? MeetingStatus.COMPLETED : roll < 90 ? MeetingStatus.NO_SHOW : MeetingStatus.CONFIRMED;
		} else if (!start.isAfter(now)) {
			status = MeetingStatus.CHECKED_IN;
		} else {
			status = MeetingStatus.CONFIRMED;
		}
		return create(req, rec, dayOffset, time, minutes, status, subject, pref);
	}

	private Meeting create(String requester, String recipient, int dayOffset, String time, int minutes, MeetingStatus status, String subject,
			LocationPreference pref) {
		return create(people.get(requester), people.get(recipient), dayOffset, time, minutes, status, subject, pref);
	}

	private Meeting create(Participant req, Participant rec, int dayOffset, String time, int minutes, MeetingStatus status, String subject,
			LocationPreference pref) {
		LocalDate day = event.getStartDate().plusDays(dayOffset);
		Instant start = EventTime.toInstant(event, day, LocalTime.parse(time));
		Instant end = start.plus(Duration.ofMinutes(minutes));
		boolean occupies = MeetingStatus.OCCUPYING.contains(status) || status == MeetingStatus.NO_SHOW;
		boolean open = MeetingStatus.OPEN.contains(status);
		if (open && !start.isAfter(now)) {
			return null; // an unanswered request in the past would be expired already
		}
		if ((occupies || open) && (busy(personBusy, req.getId(), start, end) || busy(personBusy, rec.getId(), start, end))) {
			return null; // keep the demo tidy: requests only for times both are free
		}
		Meeting m = new Meeting();
		m.setEvent(event);
		m.setRequester(req);
		m.setRecipient(rec);
		m.setStartAt(start);
		m.setEndAt(end);
		m.setStatus(status);
		m.setSubject(subject);
		m.setLocationPreference(pref);
		Instant created = min(now, start).minus(Duration.ofHours(30 + (req.getId() * 7 + rec.getId()) % 60));
		m.setCreatedAt(created);
		m.setUpdatedAt(created.plus(Duration.ofHours(3)));
		// demo data starts "mid-event": no burst of reminders for meetings that were already planned
		m.setReminded24h(true);
		m.setReminded30m(start.isBefore(now.plus(Duration.ofMinutes(45))));
		m.setExpiryWarned(true);
		if (open) {
			Instant ttl = now.plus(Duration.ofHours(event.getRequestTtlHours()));
			m.setExpiresAt(ttl.isBefore(start) ? ttl : start);
			m.setCreatedAt(now.minus(Duration.ofHours(2 + req.getId() % 10)));
			m.setUpdatedAt(m.getCreatedAt());
		}
		if (occupies) {
			if (pref == LocationPreference.BOOTH && (rec.getOrganization().getBooth() != null || req.getOrganization().getBooth() != null)) {
				m.setLocationLabel(rec.getOrganization().getBooth() != null ? rec.getOrganization().getBooth() : req.getOrganization().getBooth());
			} else {
				MeetingResource table = tables.stream().filter(t -> !busy(tableBusy, t.getId(), start, end)).findFirst().orElse(null);
				if (table == null) {
					return null;
				}
				m.setResource(table);
				m.setLocationPreference(LocationPreference.TABLE);
				tableBusy.computeIfAbsent(table.getId(), k -> new ArrayList<>()).add(new Instant[] { start, end });
			}
			personBusy.computeIfAbsent(req.getId(), k -> new ArrayList<>()).add(new Instant[] { start, end });
			personBusy.computeIfAbsent(rec.getId(), k -> new ArrayList<>()).add(new Instant[] { start, end });
			if (status == MeetingStatus.CHECKED_IN || status == MeetingStatus.COMPLETED) {
				m.setRequesterCheckedInAt(start.minus(Duration.ofMinutes(3)));
				m.setRecipientCheckedInAt(start.plus(Duration.ofMinutes(1)));
			}
		}
		Daos.meetings.insert(m);
		Daos.history.insert(new MeetingHistory(m, req, "REQUESTED", null, MeetingStatus.PENDING, null, start, null, m.getCreatedAt()));
		if (occupies) {
			Daos.history.insert(new MeetingHistory(m, rec, "ACCEPTED", MeetingStatus.PENDING, MeetingStatus.CONFIRMED, null, null, null,
					m.getCreatedAt().plus(Duration.ofHours(2))));
		} else if (!open) {
			Participant actor = status == MeetingStatus.DECLINED ? rec : status == MeetingStatus.CANCELLED ? req : null;
			Daos.history.insert(new MeetingHistory(m, actor, status.name(), MeetingStatus.PENDING, status, null, null, null, m.getUpdatedAt()));
		}
		return m;
	}

	/** Turns a confirmed meeting into a proposal to move it, made by {@code proposer}. */
	private void propose(Meeting m, String proposer, int dayOffset, String time) {
		Participant p = people.get(proposer);
		Instant start = EventTime.toInstant(event, event.getStartDate().plusDays(dayOffset), LocalTime.parse(time));
		Instant end = start.plus(Duration.between(m.getStartAt(), m.getEndAt()));
		if (busy(personBusy, m.getRequester().getId(), start, end) || busy(personBusy, m.getRecipient().getId(), start, end)) {
			return;
		}
		m.setStatus(MeetingStatus.RESCHEDULE_PROPOSED);
		m.setPreviouslyConfirmed(true);
		m.setProposedStartAt(start);
		m.setProposedEndAt(end);
		m.setProposedBy(p);
		Instant ttl = now.plus(Duration.ofHours(event.getRequestTtlHours()));
		m.setExpiresAt(ttl.isBefore(start) ? ttl : start);
		Daos.meetings.update(m);
		Daos.history.insert(new MeetingHistory(m, p, "RESCHEDULE_PROPOSED", MeetingStatus.CONFIRMED, MeetingStatus.RESCHEDULE_PROPOSED, m.getStartAt(),
				start, null, now.minus(Duration.ofMinutes(40))));
	}

	private static boolean busy(Map<Long, List<Instant[]>> map, Long id, Instant start, Instant end) {
		return map.getOrDefault(id, List.of()).stream().anyMatch(i -> i[0].isBefore(end) && i[1].isAfter(start));
	}

	private static Instant min(Instant a, Instant b) {
		return a.isBefore(b) ? a : b;
	}
}
