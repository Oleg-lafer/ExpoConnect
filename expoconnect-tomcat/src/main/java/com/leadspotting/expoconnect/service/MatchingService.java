package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;


import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.ParticipantType;

/**
 * Rule-based match score 0–100 between two participants (spec 6.2):
 * activity 30%, business need 25%, products/services 20%, geography 10%, availability 10%, extras 5%.
 * Each criterion is scored 0..1, weighted, and the strongest one becomes the "recommended because…" TextMatcher.
 */
public final class MatchingService {

	private MatchingService() {
	}


	static final double W_ACTIVITY = 30, W_NEED = 25, W_PRODUCTS = 20, W_GEO = 10, W_AVAILABILITY = 10, W_EXTRA = 5;

	private static final Set<String> STOPWORDS = Set.of("the", "and", "for", "with", "our", "we", "are", "from", "into", "that", "this",
			"of", "to", "in", "a", "an", "on", "by", "is", "at", "as", "or", "be", "looking", "new", "partners", "partner", "products",
			"solutions", "company", "companies", "based", "their", "your", "across", "more", "all", "who", "can", "per");


	/**
	 * Everything scoring needs about an event: how much free time each person still has, and how rare each word is
	 * (for text matching). Comes from the event's matching snapshot (MatchIndex), so it costs nothing per request.
	 */
	public record Context(List<Meeting> eventMeetings, Map<Long, Double> freeRatio, double freeDefault, Map<String, Double> idf) {
	}

	public static Context context(com.leadspotting.expoconnect.model.Event e) {
		return MatchIndex.snapshot(e).context();
	}

	// ---------------------------------------------------------------- fast ranking over a snapshot

	/** The person looking, read fresh for each request (their own edits count at once). */
	public record Viewer(long id, ParticipantType type, String country, List<String> languages, List<String> orgMarkets, long[] interestIds,
			long[] orgCategoryIds, TextMatcher.Vec need) {
	}

	public static Viewer viewer(Participant me, Map<String, Double> idf) {
		return new Viewer(me.getId(), me.getType(), me.getCountry(), me.languageList(), me.getOrganization().targetMarketList(),
				MatchIndex.ids(me.getInterests()), MatchIndex.ids(me.getOrganization().getCategories()), TextMatcher.vector(needText(me), idf));
	}

	public record Ranked(MatchIndex.Entry entry, int score) {
	}

	/**
	 * Everyone in the snapshot who passes the filter, scored for me and sorted best first. Only numbers: the words
	 * explaining a score are added for the people actually shown ({@link #score(Participant, Participant, Context, String)}).
	 */
	public static List<Ranked> rank(Participant me, MatchIndex.Snapshot s, java.util.function.Predicate<MatchIndex.Entry> filter) {
		java.util.function.Supplier<List<Ranked>> work = () -> {
			Viewer v = viewer(me, s.idf());
			List<Ranked> out = new ArrayList<>();
			for (MatchIndex.Entry e : s.entries()) {
				if (filter.test(e)) {
					out.add(new Ranked(e, total(breakdown(v, e, s.freeRatios(), s.freeDefault()))));
				}
			}
			out.sort(Comparator.comparingInt(Ranked::score).reversed().thenComparing(r -> r.entry().name(),
					Comparator.nullsLast(Comparator.naturalOrder())));
			return out;
		};
		return ExpoMetrics.timeMatching(work);
	}

	/** The same six numbers as {@link #score(Participant, Participant, Context, String)}, from the snapshot. */
	static Breakdown breakdown(Viewer me, MatchIndex.Entry other, Map<Long, Double> freeRatios, double freeDefault) {
		boolean complementary = sells(me.type()) != sells(other.type());
		int wanted = me.interestIds().length;
		double activity = wanted == 0 ? 0.3 : Math.min(1.0, common(me.interestIds(), other.orgCategoryIds()) / Math.min(2.0, wanted));
		activity *= complementary ? 1.0 : 0.35;

		double need = 0.6 * typeFit(me.type(), other.type()) + 0.4 * TextMatcher.cosine(me.need(), other.offer());

		int theirWants = other.interestIds().length;
		double products = theirWants == 0 ? 0.3 : Math.min(1.0, common(other.interestIds(), me.orgCategoryIds()) / Math.min(2.0, theirWants));
		products *= sells(me.type()) ? (complementary ? 1.0 : 0.35) : 0.15;

		String myCountry = me.country();
		double geo;
		if (other.markets().stream().anyMatch(c -> c.equalsIgnoreCase(myCountry))) {
			geo = 1.0;
		} else if (other.country() != null && other.country().equalsIgnoreCase(myCountry)) {
			geo = 0.7;
		} else if (me.orgMarkets().stream().anyMatch(c -> c.equalsIgnoreCase(other.country()))) {
			geo = 0.6;
		} else {
			geo = 0.2;
		}
		geo *= complementary ? 1.0 : 0.4;

		double avail = freeRatios.getOrDefault(other.id(), freeDefault);

		boolean shared = false, sharedLocal = false;
		for (String l : other.languages()) {
			if (me.languages().contains(l)) {
				shared = true;
				sharedLocal |= !l.equalsIgnoreCase("English");
			}
		}
		double extra = sharedLocal ? 1.0 : shared ? 0.6 : 0.0;
		return new Breakdown(pts(activity, W_ACTIVITY), pts(need, W_NEED), pts(products, W_PRODUCTS), pts(geo, W_GEO),
				pts(avail, W_AVAILABILITY), pts(extra, W_EXTRA));
	}

	static int total(Breakdown b) {
		return Math.min(100, b.activity() + b.need() + b.products() + b.geography() + b.availability() + b.extra());
	}

	/** How many ids two sorted arrays share. */
	private static int common(long[] a, long[] b) {
		int n = 0, i = 0, j = 0;
		while (i < a.length && j < b.length) {
			if (a[i] == b[j]) {
				n++;
				i++;
				j++;
			} else if (a[i] < b[j]) {
				i++;
			} else {
				j++;
			}
		}
		return n;
	}

	/** What I am looking for: my stated need and my sectors of interest. */
	static String needText(Participant p) {
		StringBuilder sb = new StringBuilder(nullToEmpty(p.getBusinessNeed()));
		p.getInterests().forEach(c -> sb.append(" ").append(c.getNameEn()).append(" ").append(c.getNameHe()));
		return sb.toString();
	}

	/** What they do: company description, products, their need, sectors and job title. */
	static String offerText(Participant p) {
		StringBuilder sb = new StringBuilder();
		sb.append(nullToEmpty(p.getOrganization().getDescription())).append(" ").append(nullToEmpty(p.getOrganization().getProducts())).append(" ")
				.append(nullToEmpty(p.getBusinessNeed())).append(" ").append(nullToEmpty(p.getTitle()));
		p.getOrganization().getCategories().forEach(c -> sb.append(" ").append(c.getNameEn()).append(" ").append(c.getNameHe()));
		return sb.toString();
	}

	public record Breakdown(int activity, int need, int products, int geography, int availability, int extra) {
	}

	public record Match(Participant participant, int score, Breakdown breakdown, String reason) {
	}

	/** Scores all candidates for {@code me}, best first. */
	public static List<Match> rank(Participant me, List<Participant> candidates, String lang) {
		Context ctx = context(me.getEvent());
		List<Match> out = new ArrayList<>();
		for (Participant other : candidates) {
			out.add(score(me, other, ctx, lang));
		}
		out.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(m -> m.participant().getFullName()));
		return out;
	}

	/** One pair, working out the event context first (use the Context version when scoring many). */
	public static Match score(Participant me, Participant other, List<Meeting> eventMeetings, String lang) {
		return score(me, other, context(me.getEvent()), lang);
	}

	public static Match score(Participant me, Participant other, Context ctx, String lang) {
		// 1. Activity: what I am looking for vs. what their company does
		// Sector overlap only means "business" between complementary roles (seller ↔ buyer/investor/visitor);
		// between two sellers it mostly means competitors, between two buyers it means peers.
		boolean complementary = sells(me.getType()) != sells(other.getType());
		Set<Category> wanted = me.getInterests();
		List<Category> activityHits = intersect(wanted, other.getOrganization().getCategories());
		double activity = wanted.isEmpty() ? 0.3 : Math.min(1.0, activityHits.size() / Math.min(2.0, wanted.size()));
		activity *= complementary ? 1.0 : 0.35;

		// 2. Business need: complementary roles + how close my stated need is to what they do (related words count too)
		double typeFit = typeFit(me.getType(), other.getType());
		TextMatcher.Similarity sim = TextMatcher.similarity(needText(me), offerText(other), ctx.idf());
		double need = 0.6 * typeFit + 0.4 * sim.score();

		// 3. Products: do they look for what my company offers? (mutual interest)
		List<Category> mutualHits = intersect(other.getInterests(), me.getOrganization().getCategories());
		double products = other.getInterests().isEmpty() ? 0.3 : Math.min(1.0, mutualHits.size() / Math.min(2.0, other.getInterests().size()));
		products *= sells(me.getType()) ? (complementary ? 1.0 : 0.35) : 0.15;

		// 4. Geography
		String myCountry = me.getCountry();
		double geo;
		boolean theySellToMe = other.getOrganization().targetMarketList().stream().anyMatch(c -> c.equalsIgnoreCase(myCountry));
		if (theySellToMe) {
			geo = 1.0;
		} else if (other.getCountry() != null && other.getCountry().equalsIgnoreCase(myCountry)) {
			geo = 0.7;
		} else if (me.getOrganization().targetMarketList().stream().anyMatch(c -> c.equalsIgnoreCase(other.getCountry()))) {
			geo = 0.6;
		} else {
			geo = 0.2;
		}
		geo *= complementary ? 1.0 : 0.4;

		// 5. Availability: how much free meeting time they still have
		double avail = ctx.freeRatio().getOrDefault(other.getId(), ctx.freeDefault());

		// 6. Extras: shared language (a non-English shared language counts fully)
		List<String> sharedLanguages = other.languageList().stream().filter(me.languageList()::contains).toList();
		String sharedLocalLanguage = sharedLanguages.stream().filter(l -> !l.equalsIgnoreCase("English")).findFirst().orElse(null);
		double extra = sharedLocalLanguage != null ? 1.0 : sharedLanguages.isEmpty() ? 0.0 : 0.6;

		Breakdown b = new Breakdown(pts(activity, W_ACTIVITY), pts(need, W_NEED), pts(products, W_PRODUCTS), pts(geo, W_GEO),
				pts(avail, W_AVAILABILITY), pts(extra, W_EXTRA));
		int total = Math.min(100, b.activity() + b.need() + b.products() + b.geography() + b.availability() + b.extra());

		// Reason: the strongest explainable contribution
		Map<String, Double> contributions = new LinkedHashMap<>();
		Map<String, Map<String, Object>> params = new LinkedHashMap<>();
		if (!activityHits.isEmpty() && complementary) {
			contributions.put("reason.interest", activity * W_ACTIVITY);
			params.put("reason.interest", Map.of("category", activityHits.get(0).name(lang)));
		}
		if (!mutualHits.isEmpty() && complementary) {
			contributions.put("reason.mutual", products * W_PRODUCTS);
			params.put("reason.mutual", Map.of("category", mutualHits.get(0).name(lang)));
		}
		if (typeFit >= 0.8) {
			contributions.put("reason.complement", typeFit * W_NEED * 0.7);
			params.put("reason.complement", Map.of("a", Messages.get(lang, "type." + me.getType()), "b", Messages.get(lang, "type." + other.getType())));
		}
		if (sim.mine() != null && sim.theirs() != null && sim.score() >= 0.2) {
			boolean same = sim.mine().equalsIgnoreCase(sim.theirs());
			String code = same ? "reason.keywords" : "reason.related";
			contributions.put(code, sim.score() * W_NEED * 0.4 + 1);
			params.put(code, same ? Map.of("word", sim.mine()) : Map.of("mine", sim.mine(), "theirs", sim.theirs()));
		}
		if (theySellToMe && complementary) {
			contributions.put("reason.market", W_GEO);
			params.put("reason.market", Map.of("country", myCountry));
		}
		if (sharedLocalLanguage != null) {
			contributions.put("reason.language", W_EXTRA);
			params.put("reason.language", Map.of("language", sharedLocalLanguage));
		}
		String reasonCode = contributions.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
				.orElse("reason.available");
		String reason = Messages.get(lang, reasonCode, params.getOrDefault(reasonCode, Map.of()));
		return new Match(other, total, b, reason);
	}

	/** Exhibitors present products/services at the event; everyone else mainly looks for them. */
	static boolean sells(ParticipantType t) {
		return t == ParticipantType.EXHIBITOR;
	}

	static double typeFit(ParticipantType me, ParticipantType other) {
		return switch (me) {
			case BUYER -> switch (other) {
				case EXHIBITOR -> 1.0;
				case VISITOR, INVESTOR -> 0.2;
				default -> 0.2;
			};
			case EXHIBITOR -> switch (other) {
				case BUYER -> 1.0;
				case INVESTOR -> 0.8;
				case EXHIBITOR -> 0.5;
				case VISITOR -> 0.5;
				default -> 0.2;
			};
			case INVESTOR -> other == ParticipantType.EXHIBITOR ? 0.9 : 0.2;
			case VISITOR -> other == ParticipantType.EXHIBITOR ? 0.8 : 0.3;
			default -> 0.0;
		};
	}

	private static List<Category> intersect(Set<Category> a, Set<Category> b) {
		Set<Long> ids = new HashSet<>();
		b.forEach(c -> ids.add(c.getId()));
		return a.stream().filter(c -> ids.contains(c.getId())).toList();
	}

	static Set<String> words(String text) {
		Set<String> out = new HashSet<>();
		if (text == null) {
			return out;
		}
		for (String w : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{Nd}]+")) {
			if (w.length() >= 4 && !STOPWORDS.contains(w)) {
				out.add(w.endsWith("s") && w.length() > 4 ? w.substring(0, w.length() - 1) : w);
			}
		}
		return out;
	}

	private static int pts(double value, double weight) {
		return (int) Math.round(Math.max(0, Math.min(1, value)) * weight);
	}

	private static String nullToEmpty(String s) {
		return s == null ? "" : s;
	}
}
