package com.leadspotting.expoconnect.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;


/**
 * Text understanding for matching (spec 6.3, without an outside AI service): a buyer looking for "biodegradable
 * packaging" also matches a supplier of "compostable trays". Words are reduced to stems, grouped into business
 * concepts (English and Hebrew), weighted by how rare they are in the event (TF-IDF) and compared by cosine
 * similarity. The strongest shared word or concept explains the match.
 */
public class TextMatcher {

	/** Concept → word beginnings (stems) that mean the same kind of thing. */
	private static final Map<String, List<String>> CONCEPTS = new LinkedHashMap<>();

	static {
		concept("packaging", "packag", "tray", "film", "label", "container", "box", "crate", "pallet", "wrap", "bottl", "jar", "carton", "pouch",
				"אריז", "מארז", "קרטון", "בקבוק");
		concept("sustainable", "compost", "biodegrad", "recycl", "plant-based", "plant", "eco", "sustainab", "renewab", "reusab", "green",
				"plastic-free", "circular", "zero-waste", "מתכל", "ממוחזר", "מחזור", "ירוק", "בר-קיימא", "קיימות");
		concept("medical", "medic", "diagnos", "hospital", "clinic", "health", "patient", "device", "monitor", "blood", "cardio", "analyz",
				"רפוא", "בית-חולים", "חולים", "מרפא", "אבחון", "בריאות", "מטופל");
		concept("agriculture", "agri", "farm", "irrigat", "crop", "greenhouse", "soil", "orchard", "cooperativ", "hydropon", "vertical", "seed",
				"water-saving", "water", "חקלא", "השקי", "חממ", "קרקע", "מטע", "גידול");
		concept("energy", "solar", "battery", "batteri", "storage", "energy", "power", "photovolta", "tracker", "grid", "סולאר", "אנרגי", "סוללה",
				"אגירה", "חשמל");
		concept("logistics", "logistic", "shipping", "transport", "freight", "cold-chain", "reefer", "warehous", "delivery", "port", "customs",
				"route", "distribution-center", "לוגיסט", "שילוח", "הובלה", "מחסן", "נמל", "מכס");
		concept("food", "food", "olive", "oil", "dairy", "drink", "beverag", "oat", "grocer", "snack", "meal", "kosher", "organic", "spread",
				"מזון", "שמן", "זית", "חלב", "משקה", "כשר", "אורגני");
		concept("retail", "retail", "supermarket", "store", "chain", "private-label", "private", "shop", "e-commerce", "קמעונ", "סופרמרקט",
				"רשת", "חנות", "מותג-פרטי");
		concept("security", "secur", "cyber", "encrypt", "zero-trust", "protect", "threat", "firewall", "ot", "סייבר", "אבטח", "הצפנ");
		concept("automation", "automat", "robot", "cobot", "machine", "vision", "assembl", "motion", "controller", "industrial", "factori",
				"manufactur", "אוטומצ", "רובוט", "מפעל", "ייצור", "תעשי");
		concept("investment", "invest", "funding", "fund", "capital", "series", "venture", "growth", "equity", "השקע", "משקיע", "גיוס", "הון");
		concept("distribution", "distribut", "import", "reseller", "wholesal", "dealer", "agent", "export", "יבוא", "יבואן", "הפצ", "מפיץ",
				"סיטונ", "ייצוא");
		concept("software", "software", "saas", "platform", "ai", "cloud", "data", "analytic", "app", "תוכנ", "פלטפורמ", "ענן", "נתונ");
	}

	private static final Set<String> STOP = Set.of("the", "and", "for", "with", "our", "we", "are", "from", "into", "that", "this", "of", "to",
			"in", "a", "an", "on", "by", "is", "at", "as", "or", "be", "looking", "look", "new", "partner", "product", "solution", "company", "based",
			"their", "your", "across", "more", "all", "who", "can", "per", "want", "need", "seek", "sourcing", "find", "about", "also", "them", "they",
			"will", "have", "has", "use", "used", "like", "של", "עם", "את", "על", "גם", "או", "אנחנו", "מחפשים", "לנו", "כמו");

	public record Similarity(double score, String mine, String theirs) {
	}

	private static void concept(String name, String... stems) {
		CONCEPTS.put(name, List.of(stems));
	}

	/** Words of a text, with the original word kept for explanations: stem → original. */
	static Map<String, String> tokens(String text) {
		Map<String, String> out = new LinkedHashMap<>();
		if (text == null) {
			return out;
		}
		String t = text.toLowerCase(Locale.ROOT).replace("plant based", "plant-based").replace("private label", "private-label")
				.replace("cold chain", "cold-chain").replace("zero trust", "zero-trust").replace("water saving", "water-saving");
		for (String w : t.split("[^\\p{L}\\p{Nd}-]+")) {
			String word = w.replaceAll("^-+|-+$", "");
			if (word.length() < 3 || STOP.contains(word) || word.chars().allMatch(Character::isDigit)) {
				continue;
			}
			out.putIfAbsent(stem(word), word);
		}
		return out;
	}

	static String stem(String w) {
		if (w.chars().anyMatch(c -> c >= 0x0590 && c <= 0x05FF)) {
			return w.length() > 3 && "הובלמש".indexOf(w.charAt(0)) >= 0 && w.length() > 4 ? w.substring(1) : w; // Hebrew prefix letters
		}
		if (w.length() > 5 && w.endsWith("ing")) {
			return w.substring(0, w.length() - 3);
		}
		if (w.length() > 4 && w.endsWith("ies")) {
			return w.substring(0, w.length() - 3) + "y";
		}
		// "boxes", "dishes", "tomatoes", "glasses" lose "es"; "stores", "packages", "devices" only "s" (not "stor", which
		// would read as "storage")
		if (w.length() > 4 && (w.endsWith("sses") || w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes") || w.endsWith("zes")
				|| w.endsWith("oes"))) {
			return w.substring(0, w.length() - 2);
		}
		if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) {
			return w.substring(0, w.length() - 1);
		}
		if (w.length() > 5 && w.endsWith("ed")) {
			return w.substring(0, w.length() - 2);
		}
		return w;
	}

	private static final Map<String, String> CONCEPT_OF = new ConcurrentHashMap<>();

	static String conceptOf(String stem) {
		return CONCEPT_OF.computeIfAbsent(stem, s -> {
			for (Map.Entry<String, List<String>> e : CONCEPTS.entrySet()) {
				for (String prefix : e.getValue()) {
					if (s.startsWith(prefix) || (prefix.length() >= 5 && prefix.startsWith(s) && s.length() >= 4)) {
						return e.getKey();
					}
				}
			}
			return "";
		});
	}

	/** Features of a text: each stem, plus the concept it belongs to (weaker). */
	static Map<String, Double> features(Map<String, String> tokens) {
		Map<String, Double> f = new HashMap<>();
		for (String s : tokens.keySet()) {
			f.merge("t:" + s, 1.0, Double::sum);
			String c = conceptOf(s);
			if (!c.isEmpty()) {
				f.merge("c:" + c, 0.7, Double::sum);
			}
		}
		return f;
	}

	private record Parsed(Map<String, String> tokens, Map<String, Double> features) {
	}

	/**
	 * Profile texts change rarely but are compared thousands of times (every Discover page scores everyone): their
	 * stems and concepts are kept, keyed by the text itself (so an edited profile is simply a new key).
	 */
	private static final Map<String, Parsed> parsedCache = new ConcurrentHashMap<>();
	private static final int PARSED_CACHE_MAX = 50_000;

	private static Parsed parsed(String text) {
		String key = text == null ? "" : text;
		Parsed p = parsedCache.get(key);
		if (p == null) {
			Map<String, String> tokens = tokens(key);
			p = new Parsed(tokens, features(tokens));
			if (parsedCache.size() >= PARSED_CACHE_MAX) {
				parsedCache.clear();
			}
			parsedCache.put(key, p);
		}
		return p;
	}

	// ---------------------------------------------------------------- vectors

	/** Every feature ("t:stem" / "c:concept") gets a number once, so vectors are sorted int arrays (fast to compare). */
	private static final Map<String, Integer> FEATURE_IDS = new ConcurrentHashMap<>();
	private static final List<String> FEATURE_NAMES = new java.util.concurrent.CopyOnWriteArrayList<>();

	private static int featureId(String feature) {
		Integer id = FEATURE_IDS.get(feature);
		if (id != null) {
			return id;
		}
		synchronized (FEATURE_IDS) {
			return FEATURE_IDS.computeIfAbsent(feature, f -> {
				FEATURE_NAMES.add(f);
				return FEATURE_NAMES.size() - 1;
			});
		}
	}

	/**
	 * A text as TF-IDF weights, sorted by feature number, with its length (norm). Worked out once per profile and
	 * event snapshot (MatchIndex), then compared with thousands of others by {@link #cosine}.
	 */
	public record Vec(int[] ids, double[] weights, double norm, boolean empty) {
	}

	private static final Vec EMPTY = new Vec(new int[0], new double[0], 1, true);

	public static Vec vector(String text, Map<String, Double> idf) {
		Parsed p = parsed(text);
		if (p.tokens().isEmpty()) {
			return EMPTY;
		}
		int n = p.features().size();
		int[] ids = new int[n];
		Map<Integer, Double> byId = new HashMap<>();
		int i = 0;
		for (Map.Entry<String, Double> e : p.features().entrySet()) {
			int id = featureId(e.getKey());
			ids[i++] = id;
			byId.put(id, e.getValue() * idf.getOrDefault(e.getKey(), 1.5));
		}
		java.util.Arrays.sort(ids);
		double[] w = new double[n];
		double sum = 0;
		for (int k = 0; k < n; k++) {
			w[k] = byId.get(ids[k]);
			sum += w[k] * w[k];
		}
		double norm = Math.sqrt(sum);
		return new Vec(ids, w, norm == 0 ? 1 : norm, false);
	}

	/** Similarity 0..1 of two vectors (the score part of {@link #similarity}, without the explaining words). */
	public static double cosine(Vec a, Vec b) {
		if (a.empty() || b.empty()) {
			return 0;
		}
		double dot = 0;
		int i = 0, j = 0;
		int[] x = a.ids(), y = b.ids();
		while (i < x.length && j < y.length) {
			if (x[i] == y[j]) {
				dot += a.weights()[i++] * b.weights()[j++];
			} else if (x[i] < y[j]) {
				i++;
			} else {
				j++;
			}
		}
		// short texts sharing one strong concept are a good sign: lift the raw cosine into a usable 0..1 range
		return Math.min(1.0, Math.sqrt(dot / (a.norm() * b.norm())) * 1.15);
	}

	/** How close what I'm looking for is to what they do, 0..1, with the words that connect them. */
	public static Similarity similarity(String mine, String theirs, Map<String, Double> idf) {
		Parsed pa = parsed(mine);
		Parsed pb = parsed(theirs);
		Map<String, String> a = pa.tokens();
		Map<String, String> b = pb.tokens();
		if (a.isEmpty() || b.isEmpty()) {
			return new Similarity(0, null, null);
		}
		Vec va = vector(mine, idf);
		Vec vb = vector(theirs, idf);
		double score = cosine(va, vb);
		// the feature that contributes most explains the match
		String best = null;
		double bestPart = 0;
		int i = 0, j = 0;
		while (i < va.ids().length && j < vb.ids().length) {
			if (va.ids()[i] == vb.ids()[j]) {
				double part = va.weights()[i] * vb.weights()[j];
				if (part > bestPart) {
					bestPart = part;
					best = FEATURE_NAMES.get(va.ids()[i]);
				}
				i++;
				j++;
			} else if (va.ids()[i] < vb.ids()[j]) {
				i++;
			} else {
				j++;
			}
		}
		String m = null, t = null;
		if (best != null) {
			if (best.startsWith("t:")) {
				m = a.get(best.substring(2));
				t = b.get(best.substring(2));
			} else {
				String concept = best.substring(2);
				m = firstInConcept(a, concept);
				t = firstInConcept(b, concept);
			}
		}
		return new Similarity(score, m, t);
	}

	private static String firstInConcept(Map<String, String> tokens, String concept) {
		List<String> hits = new ArrayList<>();
		tokens.forEach((stem, word) -> {
			if (concept.equals(conceptOf(stem))) {
				hits.add(word);
			}
		});
		return hits.isEmpty() ? null : hits.get(0);
	}

	/** Inverse document frequency over the given texts (an event's people), worked out fresh. */
	public static Map<String, Double> idf(List<String> docs) {
		Map<String, Integer> df = new HashMap<>();
		for (String d : docs) {
			for (String k : parsed(d).features().keySet()) {
				df.merge(k, 1, Integer::sum);
			}
		}
		Map<String, Double> idf = new HashMap<>();
		int n = docs.size();
		df.forEach((k, v) -> idf.put(k, Math.log((n + 1.0) / (v + 1.0)) + 1.0));
		return idf;
	}
}
