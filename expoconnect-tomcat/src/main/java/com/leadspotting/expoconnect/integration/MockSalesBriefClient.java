package com.leadspotting.expoconnect.integration;

import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.integration.SalesBriefModels.BriefInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.CompanyInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.PersonInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;

/**
 * Deterministic sample brief (same shape as SalesBrief) built from the participant and company
 * records, for participants without a real LinkedIn username. All content is fictional.
 */
public class MockSalesBriefClient implements SalesBriefClient {

	private static final String[] SCHOOLS = { "Tel Aviv University", "Technion", "Ben-Gurion University of the Negev",
			"University of Manchester", "Technical University of Munich", "Bocconi University", "University of Toronto",
			"National University of Singapore", "University of Barcelona", "Erasmus University Rotterdam" };
	private static final String[] PREV_TITLES = { "Business Development Manager", "Senior Product Manager", "Regional Sales Director",
			"Procurement Lead", "Head of Partnerships", "Category Manager", "Operations Manager", "Key Account Manager" };
	private static final String[] PREV_COMPANIES = { "Altamira Group", "Brightway Holdings", "Corvel Industries", "Delphin Trading",
			"Everest Components", "Fairline Retail", "Granite Ventures", "Helix Systems" };

	@Override
	public SalesBriefInfo lookup(Participant p) {
		Organization o = p.getOrganization();
		Random r = new Random(p.getId() * 104729L);
		int startYear = Year.now().getValue() - 1 - r.nextInt(8);
		int tenure = Year.now().getValue() - startYear;

		List<String> career = new ArrayList<>();
		career.add(p.getTitle() + " at " + o.getName() + " (" + startYear + "–present)");
		int end = startYear;
		for (int i = 0; i < 2; i++) {
			int begin = end - 2 - r.nextInt(4);
			career.add(PREV_TITLES[r.nextInt(PREV_TITLES.length)] + " at " + PREV_COMPANIES[r.nextInt(PREV_COMPANIES.length)] + " (" + begin + "–" + end + ")");
			end = begin;
		}
		String school = SCHOOLS[r.nextInt(SCHOOLS.length)];
		String focus = o.getCategories().isEmpty() ? "business" : o.getCategories().iterator().next().getNameEn().toLowerCase();

		PersonInfo person = new PersonInfo(p.getFullName(), (o.getCity() != null ? o.getCity() + ", " : "") + o.getCountry(),
				p.getBusinessNeed(), null, p.getEmail(), p.getTitle(), tenure + (tenure == 1 ? " year" : " years"),
				String.join("; ", career) + ".", school + ".", seniority(p.getTitle()));

		List<String> markets = o.targetMarketList();
		CompanyInfo company = new CompanyInfo(o.getName(), null, null, o.getDescription(), categoryNames(o), audience(o),
				(o.getCity() != null ? o.getCity() + ", " : "") + o.getCountry(), o.getEmployeeRange() + " employees",
				o.getFoundedYear() == null ? null : String.valueOf(o.getFoundedYear()),
				o.getFoundedYear() != null && o.getFoundedYear() > Year.now().getValue() - 8 ? "Startup" : "Established", null,
				"B2B", null, null, null, null);

		List<String> pains = switch (p.getType()) {
			case BUYER -> List.of("Finding reliable suppliers that can scale with demand.",
					"Balancing price pressure with sustainability targets.", "Long onboarding of new vendors.");
			case EXHIBITOR -> List.of("Getting in front of decision makers at large accounts.",
					"Entering new markets without a local partner.", "Long sales cycles with enterprise customers.");
			case INVESTOR -> List.of("Finding companies with proven traction in new markets.", "Assessing technology risk quickly.");
			default -> List.of("Keeping up with new vendors and technologies.");
		};
		String market = markets.isEmpty() ? o.getCountry() : markets.get(r.nextInt(markets.size()));
		BriefInfo brief = new BriefInfo(pains,
				"Ask how the " + focus + " market in " + market + " has changed this year.",
				"Their plans for " + (markets.isEmpty() ? "new markets" : String.join(", ", markets)) + "; " + focus + " trends; this expo's highlights.",
				p.getType().name().equals("BUYER") ? "Purchasing decision maker" : "Commercial lead",
				null,
				"Recently posted about " + focus + " and meeting partners at the expo.",
				List.of("Looking forward to meeting partners at the expo this week" + (o.getBooth() != null ? " — find us at booth " + o.getBooth() : "") + "!"),
				o.getName() + " shares product news and market updates about " + focus + ".",
				List.of("Proud to share that our " + focus + " offering now reaches " + (markets.isEmpty() ? "new markets" : String.join(", ", markets)) + "."));
		return new SalesBriefInfo("sample", null, person, company, brief);
	}

	private static String categoryNames(Organization o) {
		List<String> names = new ArrayList<>();
		for (Category c : o.getCategories()) {
			names.add(c.getNameEn());
		}
		return names.isEmpty() ? null : String.join(", ", names);
	}

	private static String audience(Organization o) {
		return switch (o.getType()) {
			case MANUFACTURER -> "Distributors, retailers and industrial customers";
			case RETAILER -> "Consumers";
			case DISTRIBUTOR, IMPORTER -> "Retailers and end customers in " + o.getCountry();
			case SERVICES -> "Enterprises and public institutions";
			case INVESTOR -> "Growth-stage companies";
			case ORGANIZER -> "Exhibitors and visitors";
		};
	}

	private static String seniority(String title) {
		String t = title.toLowerCase();
		if (t.contains("ceo") || t.contains("founder") || t.contains("owner") || t.contains("managing director") || t.contains("partner")) {
			return "C-level / Owner";
		}
		if (t.contains("vp") || t.contains("director") || t.contains("head")) {
			return "Senior management";
		}
		return "Manager";
	}
}
