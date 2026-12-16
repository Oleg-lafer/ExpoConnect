package com.leadspotting.expoconnect.integration;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.integration.SalesBriefModels.BriefInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.CompanyInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.PersonInfo;
import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;

/**
 * Calls the LeadSpotting SalesBrief API:
 * GET {endpoint}?Command=GetSalesBriefInfo&UserId={userId}&LinkednUrl=https://www.linkedin.com/in/{username}/
 *
 * The response is a flat JSON object with human-readable keys (some with typos or trailing spaces,
 * e.g. "Company desription", "ice break "). Keys are matched case-insensitively after trimming,
 * and placeholder values ("", "N/A", "For VIP users only", ...) are dropped.
 * Participants without a LinkedIn username get sample data.
 */
public class HttpSalesBriefClient implements SalesBriefClient {

	private static final Logger log = Logger.getLogger(HttpSalesBriefClient.class.getName());
	private static final Duration CACHE_TTL = Duration.ofHours(6);
	private static final Set<String> PLACEHOLDERS = Set.of("", "n/a", "na", "null", "none", "unknown", "for vip users only",
			"no seniority level detected", "[]");

	private final HttpClient http;
	private final String endpoint;
	private final String userId;
	private final MockSalesBriefClient sample;
	private final Map<String, Cached> cache = new ConcurrentHashMap<>();

	private record Cached(Instant at, SalesBriefInfo info) {
	}

	public HttpSalesBriefClient(String endpoint, String userId, MockSalesBriefClient sample) {
		this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		this.endpoint = endpoint;
		this.userId = userId;
		this.sample = sample;
	}

	@Override
	public SalesBriefInfo lookup(Participant p) {
		String username = p.getLinkedinUsername();
		if (username == null || username.isBlank()) {
			return sample.lookup(p);
		}
		String key = username.toLowerCase(Locale.ROOT);
		Cached c = cache.get(key);
		if (c != null && c.at().plus(CACHE_TTL).isAfter(Instant.now())) {
			return c.info();
		}
		String linkedinUrl = "https://www.linkedin.com/in/" + username + "/";
		URI uri = URI.create(endpoint + (endpoint.contains("?") ? "&" : "?") + "Command=GetSalesBriefInfo&UserId="
				+ URLEncoder.encode(userId, StandardCharsets.UTF_8) + "&LinkednUrl=" + URLEncoder.encode(linkedinUrl, StandardCharsets.UTF_8));
		try {
			HttpResponse<String> r = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(90)).GET().build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (r.statusCode() / 100 != 2) {
				throw new java.io.IOException("HTTP " + r.statusCode());
			}
			@SuppressWarnings("unchecked")
			Map<String, Object> json = r.body().isBlank() ? null : com.leadspotting.expoconnect.web.Json.read(r.body(), Map.class);
			SalesBriefInfo info = json == null ? notFound(linkedinUrl) : map(json, linkedinUrl);
			cache.put(key, new Cached(Instant.now(), info));
			return info;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return new SalesBriefInfo("error", linkedinUrl, null, null, null);
		} catch (java.io.IOException | RuntimeException e) {
			log.warning("SalesBrief lookup for '" + username + "' failed: " + e.getMessage());
			return new SalesBriefInfo("error", linkedinUrl, null, null, null);
		}
	}

	static SalesBriefInfo map(Map<String, Object> raw, String linkedinUrl) {
		Map<String, Object> j = new HashMap<>();
		raw.forEach((k, v) -> j.put(k.trim().toLowerCase(Locale.ROOT), v));
		String name = s(j, "prospect name");
		if (name == null) {
			return notFound(linkedinUrl);
		}
		PersonInfo person = new PersonInfo(name,
				first(s(j, "prospect geo"), s(j, "geoenrichment geo")),
				s(j, "prospect summary"),
				s(j, "prospect image"),
				s(j, "prospect email"),
				s(j, "role"),
				s(j, "how long in the company?", "how long in the company"),
				cleanExperience(s(j, "past exerpeience", "past experience")),
				cleanEducation(s(j, "education summary")),
				first(s(j, "senriority", "seniority"), s(j, "decsion making", "decision making")));
		CompanyInfo company = s(j, "company") == null ? null : new CompanyInfo(
				s(j, "company"),
				s(j, "logo"),
				s(j, "company sites", "company site"),
				s(j, "company desription", "company description"),
				s(j, "company industry"),
				s(j, "company audience"),
				s(j, "company location"),
				s(j, "company size"),
				s(j, "founded year"),
				s(j, "company maturity"),
				s(j, "company fudn raise", "company fund raise"),
				s(j, "business model"),
				s(j, "leading clients"),
				s(j, "related companies"),
				s(j, "company tech stack"),
				s(j, "company events"));
		BriefInfo brief = new BriefInfo(
				list(j.get("role pain posts")),
				s(j, "ice break", "ice breaker"),
				s(j, "things you can talk about"),
				s(j, "cross pass exierience", "cross pass experience"),
				s(j, "common grounds"),
				s(j, "personal post summary"),
				list(j.get("last personal posts")),
				s(j, "company post summary"),
				list(j.get("last company posts")));
		String url = first(s(j, "linkednurl"), linkedinUrl);
		return new SalesBriefInfo("salesbrief", url, person, company, brief);
	}

	private static SalesBriefInfo notFound(String linkedinUrl) {
		return new SalesBriefInfo("notFound", linkedinUrl, null, null, null);
	}

	/** First non-placeholder string among the given (normalized) keys. */
	private static String s(Map<String, Object> j, String... keys) {
		for (String k : keys) {
			Object v = j.get(k);
			if (v == null) {
				continue;
			}
			String text = String.valueOf(v).trim();
			String lower = text.toLowerCase(Locale.ROOT);
			if (PLACEHOLDERS.contains(lower) || lower.startsWith("[unknown") || lower.startsWith("unknown ")) {
				continue;
			}
			return text;
		}
		return null;
	}

	private static String first(String a, String b) {
		return a != null ? a : b;
	}

	/** Pain points come either as a JSON array or as a string like "[First point., Second point.]". */
	static List<String> list(Object v) {
		List<String> out = new ArrayList<>();
		if (v instanceof List<?> l) {
			for (Object o : l) {
				String text = o instanceof Map<?, ?> m ? postText(m) : String.valueOf(o);
				if (text != null && !text.isBlank()) {
					out.add(text.trim());
				}
			}
		} else if (v instanceof String str) {
			String body = str.trim();
			if (body.toLowerCase(Locale.ROOT).contains("unknown role type")) {
				return out; // SalesBrief's "could not determine pain points" placeholder
			}
			if (body.startsWith("[") && body.endsWith("]")) {
				body = body.substring(1, body.length() - 1);
			}
			// items are sentences separated by ", " — split only where a new sentence starts
			for (String part : body.split("(?<=[.!?])\\s*,\\s+(?=\\p{Lu})")) {
				String t = part.trim();
				if (!t.isEmpty()) {
					out.add(t);
				}
			}
		}
		return out;
	}

	private static String postText(Map<?, ?> m) {
		for (String k : List.of("text", "content", "post", "body", "title", "summary")) {
			Object v = m.get(k);
			if (v != null) {
				return String.valueOf(v);
			}
		}
		return String.valueOf(m);
	}

	static String cleanEducation(String s) {
		if (s == null) {
			return null;
		}
		String t = s.replaceAll("\\s+in\\s+from\\s+", " ").replaceAll("\\s{2,}", " ").trim();
		return t.replaceFirst("^Educational background includes:\\s*", "");
	}

	static String cleanExperience(String s) {
		if (s == null) {
			return null;
		}
		return s.replaceFirst("^Career highlights include:\\s*", "").replaceAll("\\s{2,}", " ").trim();
	}
}
