package com.leadspotting.expoconnect.seed;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.dao.EventDao.ImageKind;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.ContactMark;
import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.InterestLevel;
import com.leadspotting.expoconnect.model.LeadStatus;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingGuest;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingResource;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipationPackage;
import com.leadspotting.expoconnect.model.ProfileView;
import com.leadspotting.expoconnect.model.SavedSearch;
import com.leadspotting.expoconnect.service.EventSetupService;
import com.leadspotting.expoconnect.service.EventTime;

/**
 * Demo content for the newer features, added when missing: company admins, QR codes for tables, the venue map with
 * tables and booths on it, the event logo, and for the fictional people some favorites, saved searches, profile views,
 * a group meeting, a "meet the company" request, meeting notes / leads, packages and arrivals. All of it is made up.
 */
final class DemoExtras {

	private static final Logger log = Logger.getLogger(DemoExtras.class.getName());
	private static final Set<MeetingStatus> AGREED = EnumSet.of(MeetingStatus.CONFIRMED, MeetingStatus.CHECKED_IN, MeetingStatus.COMPLETED,
			MeetingStatus.NO_SHOW, MeetingStatus.RESCHEDULE_PROPOSED);

	private DemoExtras() {
	}

	static void apply(Event e, Instant now) {
		companyAdmins(e);
		checkinCodes(e);
		if (!DemoData.DEMO_SLUG.equals(e.getSlug())) {
			return;
		}
		Map<String, Participant> people = demoPeople(e);
		if (!people.containsKey("tom") || !people.containsKey("yael")) {
			return;
		}
		venue(e);
		logo(e);
		marks(people, now);
		savedSearches(e, people, now);
		profileViews(people, now);
		groupMeetings(people, now);
		companyRequest(people);
		leads(e, people, now);
		packages(e, people, now);
		arrivals(e, now);
	}

	static Map<String, Participant> demoPeople(Event e) {
		Map<String, Participant> people = new LinkedHashMap<>();
		Daos.participants.byEvent(e.getId()).stream().filter(p -> p.isDemo() && p.getSeedKey() != null).forEach(p -> people.put(p.getSeedKey(), p));
		return people;
	}

	/**
	 * Once the doors are open (30 minutes before the first day starts): about half of the expected people have arrived,
	 * at times between opening and now. The featured demo people (Tom, Yael, Ravi…) are left for testers to mark. Only
	 * while nobody in the event has arrived yet.
	 */
	private static void arrivals(Event e, Instant now) {
		List<Participant> all = Daos.participants.byEvent(e.getId());
		if (all.stream().anyMatch(p -> p.getArrivedAt() != null)) {
			return;
		}
		Instant doors = EventTime.dayStart(e, e.getStartDate()).minus(Duration.ofMinutes(30));
		long minutes = Math.min(Duration.between(doors, now).toMinutes(), 240);
		if (minutes < 10) {
			return;
		}
		String desk = all.stream().filter(p -> "noa".equals(p.getSeedKey())).map(Participant::getFullName).findFirst().orElse("Registration desk");
		Random rnd = new Random(31);
		int n = 0;
		for (Participant p : all) {
			if (!p.isApproved() || p.getType().isStaff() || !p.isDemo() || p.getFeaturedOrder() != null || rnd.nextInt(100) >= 55) {
				continue;
			}
			p.setArrivedAt(doors.plus(Duration.ofMinutes(rnd.nextLong(minutes))));
			p.setArrivalMarkedBy(desk);
			Daos.participants.update(p);
			n++;
		}
		log.info("Demo arrivals: " + n + " people arrived");
	}

	/**
	 * Three participation packages; Yael's company is the sponsor (shown first in Discover), Tom bought Premium himself
	 * three days ago, Ravi was given Basic by the organizer.
	 */
	private static void packages(Event e, Map<String, Participant> people, Instant now) {
		if (!EventSetupService.packages(e).isEmpty()) {
			return;
		}
		ParticipationPackage basic = EventSetupService.savePackage(e, null,
				new EventSetupService.PackageInput("Basic", "בסיסי", 15, null, false, "Free", "#64748B"));
		ParticipationPackage premium = EventSetupService.savePackage(e, null,
				new EventSetupService.PackageInput("Premium", "פרימיום", null, 12, false, "€ 490", "#1B6EC2"));
		ParticipationPackage sponsor = EventSetupService.savePackage(e, null,
				new EventSetupService.PackageInput("Sponsor", "חסות", null, 16, true, "€ 2,500", "#B7791F"));
		Participant yael = people.get("yael");
		for (Participant p : Daos.participants.byEvent(e.getId())) {
			if (p.getOrganization().getId().equals(yael.getOrganization().getId())) {
				p.setParticipationPackage(sponsor);
				Daos.participants.update(p);
			}
		}
		Participant tom = people.get("tom");
		tom.setParticipationPackage(premium);
		tom.setPackageBoughtAt(now.minus(Duration.ofDays(3)));
		Daos.participants.update(tom);
		if (people.containsKey("ravi")) {
			people.get("ravi").setParticipationPackage(basic);
			Daos.participants.update(people.get("ravi"));
		}
		log.info("Demo packages: Basic, Premium, Sponsor");
	}

	// ---------------------------------------------------------------- any event

	/** Every company gets an admin: its first person (featured demo people first). */
	private static void companyAdmins(Event e) {
		List<Participant> all = Daos.participants.byEvent(e.getId());
		if (all.stream().anyMatch(Participant::isCompanyAdmin)) {
			return;
		}
		Map<Long, Participant> first = new LinkedHashMap<>();
		all.stream().filter(p -> p.getType().canMeet())
				.sorted(Comparator.comparing((Participant p) -> p.getFeaturedOrder() == null ? Integer.MAX_VALUE : p.getFeaturedOrder())
						.thenComparing(Participant::getId))
				.forEach(p -> first.putIfAbsent(p.getOrganization().getId(), p));
		for (Participant p : first.values()) {
			p.setCompanyAdmin(true);
			Daos.participants.update(p);
		}
		log.info("Company admins set for " + first.size() + " companies");
	}

	private static void checkinCodes(Event e) {
		for (MeetingResource r : Daos.resources.byEvent(e.getId())) {
			if (r.getCheckinCode() == null) {
				r.setCheckinCode(EventSetupService.newCheckinCode());
				Daos.resources.update(r);
			}
		}
	}

	// ---------------------------------------------------------------- venue map and logo

	private static final double W = 1000;
	private static final double H = 640;

	private static void venue(Event e) {
		if (e.getMapVersion() != null) {
			return;
		}
		Map<String, double[]> tablePos = new LinkedHashMap<>();
		for (int i = 0; i < 12; i++) {
			tablePos.put(String.format("T%02d", i + 1), new double[] { 110 + (i % 4) * 110, 145 + (i / 4) * 92 });
		}
		for (int i = 0; i < 8; i++) {
			tablePos.put(String.format("T%02d", i + 13), new double[] { 630 + (i % 4) * 95, 135 + (i / 4) * 78 });
		}
		for (int i = 0; i < 3; i++) {
			tablePos.put("VIP" + (i + 1), new double[] { 665 + i * 105, 338 });
		}
		List<Organization> withBooth = EventSetupService.companies(e).stream().filter(o -> o.getBooth() != null && o.getBooth().matches("[A-H]\\d+"))
				.sorted(Comparator.comparing(Organization::getBooth)).toList();
		Map<Organization, double[]> boothPos = new LinkedHashMap<>();
		Map<Character, Integer> perLetter = new LinkedHashMap<>();
		for (Organization o : withBooth) {
			char letter = o.getBooth().charAt(0);
			int row = perLetter.merge(letter, 1, Integer::sum) - 1;
			if (row > 1) {
				continue;
			}
			boothPos.put(o, new double[] { 95 + (letter - 'A') * 115, 492 + row * 72 });
		}

		StringBuilder s = new StringBuilder();
		s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1000 640\" font-family=\"Arial, Helvetica, sans-serif\">");
		s.append("<rect width=\"1000\" height=\"640\" fill=\"#EEF2F7\"/>");
		hall(s, 30, 50, 500, 330, "HALL A · B2B LOUNGE");
		hall(s, 560, 50, 410, 205, "HALL B · B2B LOUNGE");
		hall(s, 560, 270, 410, 110, "VIP LOUNGE");
		hall(s, 30, 400, 940, 210, "EXHIBITION FLOOR · BOOTHS");
		s.append("<rect x=\"440\" y=\"616\" width=\"120\" height=\"20\" rx=\"4\" fill=\"#0F9D7A\"/>");
		s.append("<text x=\"500\" y=\"630\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"700\" fill=\"#fff\">ENTRANCE</text>");
		s.append("<rect x=\"30\" y=\"14\" width=\"200\" height=\"26\" rx=\"6\" fill=\"#0B1D3A\"/>");
		s.append("<text x=\"130\" y=\"32\" text-anchor=\"middle\" font-size=\"12\" font-weight=\"700\" fill=\"#fff\">REGISTRATION · INFO</text>");
		for (MeetingResource r : Daos.resources.byEvent(e.getId())) {
			double[] p = tablePos.get(r.getCode());
			if (p == null) {
				continue;
			}
			boolean vip = r.getCode().startsWith("VIP");
			s.append("<circle cx=\"").append(p[0]).append("\" cy=\"").append(p[1]).append("\" r=\"24\" fill=\"").append(vip ? "#F1ECFB" : "#EAF2FC")
					.append("\" stroke=\"").append(vip ? "#6C4AB6" : "#1B6EC2").append("\" stroke-width=\"2\"/>");
			s.append("<text x=\"").append(p[0]).append("\" y=\"").append(p[1] + 1).append("\" text-anchor=\"middle\" font-size=\"12\" font-weight=\"700\" fill=\"")
					.append(vip ? "#6C4AB6" : "#155A9F").append("\">").append(xml(r.getCode())).append("</text>");
			// the marker sits under the label, inside the circle, so it never hides the table code
			r.setMapX(pct(p[0], W));
			r.setMapY(pct(p[1] + 15, H));
			Daos.resources.update(r);
		}
		for (Map.Entry<Organization, double[]> b : boothPos.entrySet()) {
			double[] p = b.getValue();
			Organization o = b.getKey();
			String name = o.getName().length() > 15 ? o.getName().substring(0, 14) + "…" : o.getName();
			s.append("<rect x=\"").append(p[0] - 50).append("\" y=\"").append(p[1] - 28).append("\" width=\"100\" height=\"56\" rx=\"6\" fill=\"#FFF7ED\" stroke=\"")
					.append(o.getColor() == null ? "#E07A1F" : o.getColor()).append("\" stroke-width=\"2\"/>");
			s.append("<text x=\"").append(p[0]).append("\" y=\"").append(p[1] - 10).append("\" text-anchor=\"middle\" font-size=\"13\" font-weight=\"700\" fill=\"#0B1D3A\">")
					.append(xml(o.getBooth())).append("</text>");
			s.append("<text x=\"").append(p[0]).append("\" y=\"").append(p[1] + 5).append("\" text-anchor=\"middle\" font-size=\"10\" fill=\"#475569\">")
					.append(xml(name)).append("</text>");
			o.setMapX(pct(p[0], W));
			o.setMapY(pct(p[1] + 20, H));
			Daos.organizations.update(o);
		}
		s.append("</svg>");
		asset(e, ImageKind.MAP, s.toString());
		log.info("Venue map added to '" + e.getName() + "' (" + tablePos.size() + " tables, " + boothPos.size() + " booths placed)");
	}

	private static void asset(Event e, ImageKind kind, String svg) {
		Daos.events.saveImage(e.getId(), kind, svg.getBytes(StandardCharsets.UTF_8), "image/svg+xml", System.currentTimeMillis());
	}

	private static void hall(StringBuilder s, int x, int y, int w, int h, String label) {
		s.append("<rect x=\"").append(x).append("\" y=\"").append(y).append("\" width=\"").append(w).append("\" height=\"").append(h)
				.append("\" rx=\"14\" fill=\"#fff\" stroke=\"#CBD5E1\" stroke-width=\"2\"/>");
		s.append("<text x=\"").append(x + 18).append("\" y=\"").append(y + 26).append("\" font-size=\"13\" font-weight=\"700\" letter-spacing=\"1\" fill=\"#64748B\">")
				.append(xml(label)).append("</text>");
	}

	private static void logo(Event e) {
		if (e.getLogoVersion() != null) {
			return;
		}
		String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 120 120\"><defs><linearGradient id=\"g\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"1\">"
				+ "<stop offset=\"0\" stop-color=\"#0B1D3A\"/><stop offset=\"1\" stop-color=\"#0F9D7A\"/></linearGradient></defs>"
				+ "<rect width=\"120\" height=\"120\" rx=\"26\" fill=\"url(#g)\"/>"
				+ "<circle cx=\"60\" cy=\"46\" r=\"24\" fill=\"none\" stroke=\"#A8D431\" stroke-width=\"4\"/>"
				+ "<path d=\"M36 46h48M60 22c-12 14-12 34 0 48M60 22c12 14 12 34 0 48\" fill=\"none\" stroke=\"#A8D431\" stroke-width=\"3\"/>"
				+ "<text x=\"60\" y=\"96\" text-anchor=\"middle\" font-family=\"Arial, Helvetica, sans-serif\" font-size=\"18\" font-weight=\"700\" fill=\"#fff\">B2B EXPO</text>"
				+ "<text x=\"60\" y=\"110\" text-anchor=\"middle\" font-family=\"Arial, Helvetica, sans-serif\" font-size=\"10\" font-weight=\"700\" fill=\"#A8D431\">2026</text></svg>";
		asset(e, ImageKind.LOGO, svg);
	}

	private static double pct(double v, double total) {
		return Math.round(10000.0 * v / total) / 100.0;
	}

	private static String xml(String s) {
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}

	// ---------------------------------------------------------------- the fictional people's activity

	private static void marks(Map<String, Participant> people, Instant now) {
		Participant tom = people.get("tom");
		if (!Daos.marks.byOwner(tom.getId()).isEmpty()) {
			return;
		}
		mark(tom, people.get("rana"), ContactMark.Kind.FAVORITE, now);
		mark(tom, people.get("giulia"), ContactMark.Kind.FAVORITE, now);
		mark(tom, people.get("weilin"), ContactMark.Kind.HIDDEN, now);
		mark(people.get("yael"), people.get("pieter"), ContactMark.Kind.FAVORITE, now);
		mark(people.get("yael"), people.get("sofia"), ContactMark.Kind.FAVORITE, now);
	}

	private static void mark(Participant owner, Participant target, ContactMark.Kind kind, Instant now) {
		if (owner != null && target != null) {
			Daos.marks.insert(new ContactMark(owner, target, kind, now.minus(Duration.ofHours(20))));
		}
	}

	private static void savedSearches(Event e, Map<String, Participant> people, Instant now) {
		Participant tom = people.get("tom");
		if (Daos.savedSearches.countByOwner(tom.getId()) > 0) {
			return;
		}
		Map<String, Long> cat = new LinkedHashMap<>();
		for (Category c : Daos.categories.byEvent(e.getId())) {
			cat.put(c.getCode(), c.getId());
		}
		if (cat.containsKey("PKG")) {
			Daos.savedSearches.insert(new SavedSearch(tom, "Packaging from Italy", "category=" + cat.get("PKG") + "&country=Italy", now.minus(Duration.ofHours(30))));
		}
		if (cat.containsKey("FNB")) {
			Daos.savedSearches.insert(new SavedSearch(tom, "Food exhibitors free tomorrow", "category=" + cat.get("FNB") + "&type=EXHIBITOR",
					now.minus(Duration.ofHours(26))));
		}
	}

	private static void profileViews(Map<String, Participant> people, Instant now) {
		Participant yael = people.get("yael");
		if (!Daos.profileViews.byViewedIn(List.of(yael.getId())).isEmpty()) {
			return;
		}
		Random r = new Random(11);
		List<Participant> viewers = people.values().stream().filter(p -> p.getType().canMeet()).toList();
		// a fixed order, so the same people view the same profiles on every fresh start
		Map<String, Integer> targets = new LinkedHashMap<>();
		targets.put("yael", 23);
		targets.put("oren", 9);
		targets.put("tom", 14);
		targets.put("ravi", 8);
		targets.put("lena", 5);
		targets.put("priya", 4);
		for (Map.Entry<String, Integer> t : targets.entrySet()) {
			Participant target = people.get(t.getKey());
			if (target == null) {
				continue;
			}
			List<Participant> others = viewers.stream().filter(v -> !v.isColleagueOf(target)).toList();
			for (int i = 0; i < t.getValue(); i++) {
				Participant viewer = others.get(r.nextInt(others.size()));
				Daos.profileViews.insert(new ProfileView(viewer, target, now.minus(Duration.ofMinutes(10 + r.nextInt(40 * 60)))));
			}
		}
	}

	/** Yael brings her CTO Oren to the hospital pilot meeting; Lena invites her colleague Tom to her meeting. */
	private static void groupMeetings(Map<String, Participant> people, Instant now) {
		addGuest(find(people.get("yael"), people.get("nikos")), people.get("oren"), people.get("yael"), true, now);
		addGuest(find(people.get("lena"), people.get("elin")), people.get("tom"), people.get("lena"), false, now);
	}

	private static void addGuest(Meeting m, Participant guest, Participant by, boolean accepted, Instant now) {
		if (m == null || guest == null || !m.getGuests().isEmpty() || !m.getEndAt().isAfter(now.minus(Duration.ofHours(8)))) {
			return;
		}
		boolean busy = Daos.meetings.forParticipantBetween(guest.getId(), m.getStartAt(), m.getEndAt()).stream()
				.anyMatch(x -> !x.getId().equals(m.getId()) && x.occupiesSlot() && x.attends(guest));
		if (busy) {
			return;
		}
		MeetingGuest g = new MeetingGuest(m, guest, by, now.minus(Duration.ofHours(3)));
		g.setAccepted(accepted);
		if (accepted) {
			g.setAnsweredAt(now.minus(Duration.ofHours(2)));
			if (m.getRequesterCheckedInAt() != null) {
				g.setCheckedInAt(m.getRequesterCheckedInAt());
			}
		}
		Daos.guests.insert(g);
		m.getGuests().add(g);
		m.setFeedbackAsked(m.getEndAt().isBefore(now));
		Daos.meetings.update(m);
	}

	/** Elena asked to meet "MediSense Diagnostics" as a company; the system picked Yael. */
	private static void companyRequest(Map<String, Participant> people) {
		Participant elena = people.get("elena");
		Participant yael = people.get("yael");
		if (elena == null) {
			return;
		}
		Daos.meetings.forParticipant(elena.getId()).stream()
				.filter(m -> m.getRequester().getId().equals(elena.getId()) && m.getRecipient().getId().equals(yael.getId())
						&& m.getStatus() == MeetingStatus.PENDING && !m.isViaCompany())
				.findFirst().ifPresent(m -> {
					m.setViaCompany(true);
					Daos.meetings.update(m);
				});
	}

	private static void leads(Event e, Map<String, Participant> people, Instant now) {
		LocalDate today = EventTime.localDate(e, now);
		lead(people, "tom", "giulia", 5, InterestLevel.HIGH,
				"Their PLA trays fit our ready-meal line. Samples arrive next week. Price needed for about 2 million trays a year.",
				"Ready-meal packaging, compostable labels", "Send our volume forecast and ask for a price", today, LeadStatus.OPPORTUNITY, 180_000L, "EUR",
				null, now);
		lead(people, "tom", "elin", 4, InterestLevel.MEDIUM, "Good taste test. Shelf life 9 months. They asked about our listing fee.",
				"Barista oat drink", "Ask the category team about the listing fee", today.plusDays(1), LeadStatus.IN_PROGRESS, null, null, "lena", now);
		lead(people, "tom", "rana", 4, InterestLevel.HIGH, "Private label possible from 50,000 bottles. Kosher and organic certified.", null,
				"Ask for a quote for 1 L glass bottles", today.plusDays(2), LeadStatus.NEW, 75_000L, "EUR", null, now);
		lead(people, "tom", "dana", null, null, "Ask about reefer capacity Haifa → Hamburg and weekly sailings.", null, null, null, LeadStatus.NEW, null,
				null, null, now);
		lead(people, "yael", "pieter", 5, InterestLevel.HIGH, "Wants exclusive distribution for Benelux. Asked for the CE certificate and price list.",
				"Home-care version of the analyzer", "Send the CE certificate and distributor price list", today, LeadStatus.OPPORTUNITY, 250_000L, "EUR",
				null, now);
		lead(people, "yael", "nikos", 4, InterestLevel.HIGH, "Pilot in three hospitals in Athens. Procurement decides in Q1.", null,
				"Draft the pilot proposal", today.plusDays(3), LeadStatus.IN_PROGRESS, 120_000L, "EUR", "oren", now);
		lead(people, "oren", "nikos", 4, InterestLevel.HIGH, "Their IT team needs HL7 / FHIR integration details and a security review.", null,
				"Send the integration spec", today.plusDays(2), LeadStatus.IN_PROGRESS, null, null, null, now);
		lead(people, "yael", "ronit", 3, InterestLevel.MEDIUM, "Interested, but wants to see European revenue first.", null,
				"Share Q4 numbers when ready", today.plusDays(5), LeadStatus.NEW, null, null, null, now);
		lead(people, "ravi", "amit", 5, InterestLevel.HIGH, "Sensors fit our cooperatives. Wants a 3-farm trial before the monsoon season.", null,
				"Choose 3 farms for the trial", today.plusDays(1), LeadStatus.OPPORTUNITY, 60_000L, "USD", null, now);
		lead(people, "ravi", "carlos", 3, InterestLevel.LOW, "Systems are too expensive for small farmers right now.", null, null, null,
				LeadStatus.NOT_RELEVANT, null, null, null, now);
	}

	private static void lead(Map<String, Participant> people, String ownerKey, String otherKey, Integer rating, InterestLevel interest, String text,
			String discovered, String followUp, LocalDate followUpDate, LeadStatus status, Long value, String currency, String assigneeKey, Instant now) {
		Participant owner = people.get(ownerKey);
		Participant other = people.get(otherKey);
		if (owner == null || other == null) {
			return;
		}
		Meeting m = Daos.meetings.forParticipant(owner.getId()).stream().filter(x -> x.attends(owner) && x.involves(other))
				.filter(x -> AGREED.contains(x.getStatus()) && (x.getStatus() != MeetingStatus.RESCHEDULE_PROPOSED || x.isPreviouslyConfirmed()))
				.findFirst().orElse(null);
		if (m == null || Daos.notes.byMeetingAndOwner(m.getId(), owner.getId()).isPresent()) {
			return;
		}
		boolean started = !m.getStartAt().isAfter(now);
		Instant at = started ? (m.getEndAt().plus(Duration.ofMinutes(5)).isBefore(now) ? m.getEndAt().plus(Duration.ofMinutes(5)) : now)
				: now.minus(Duration.ofHours(1));
		MeetingNote n = new MeetingNote(m, owner, at);
		n.setNotes(text);
		if (started) {
			n.setRating(rating);
			n.setInterest(interest);
			n.setDiscoveredInterests(discovered);
			n.setFollowUp(followUp);
			n.setFollowUpDate(followUpDate);
			n.setLeadStatus(status);
			n.setEstimatedValue(value);
			n.setCurrency(currency);
			if (assigneeKey != null && people.get(assigneeKey) != null && people.get(assigneeKey).isColleagueOf(owner)) {
				n.setAssignee(people.get(assigneeKey));
			}
		}
		Daos.notes.insert(n);
	}

	private static Meeting find(Participant requester, Participant recipient) {
		if (requester == null || recipient == null) {
			return null;
		}
		return Daos.meetings.forParticipant(requester.getId()).stream()
				.filter(m -> m.getRequester().getId().equals(requester.getId()) && m.getRecipient().getId().equals(recipient.getId()))
				.filter(m -> AGREED.contains(m.getStatus())).findFirst().orElse(null);
	}
}
