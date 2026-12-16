package com.leadspotting.expoconnect.web;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A call's fields: the query string plus the body of a form post. Read here instead of with
 * {@code request.getParameter}, so uploads (logos and venue maps arrive as data URLs) aren't cut off by Tomcat's
 * connector limit for form posts (maxPostSize, 2 MB by default), which would silently drop every field. Our own limit
 * is the setting expo.max-post-bytes (20 MB). Other bodies (e.g. JSON sent to ReceiveWebhookEcho) are left unread.
 */
final class Params {

	private static final String KEY = Params.class.getName();
	private static final String TOO_LARGE = KEY + ".tooLarge";

	private Params() {
	}

	/** The first value of a field (the query string's before the body's, as Tomcat does); null when missing. */
	static String get(HttpServletRequest r, String name) {
		List<String> v = all(r).get(name);
		return v == null || v.isEmpty() ? null : v.get(0);
	}

	/** The form post was larger than expo.max-post-bytes (then it reads as having no fields). */
	static boolean tooLarge(HttpServletRequest r) {
		all(r);
		return Boolean.TRUE.equals(r.getAttribute(TOO_LARGE));
	}

	@SuppressWarnings("unchecked")
	static Map<String, List<String>> all(HttpServletRequest r) {
		Object cached = r.getAttribute(KEY);
		if (cached != null) {
			return (Map<String, List<String>>) cached;
		}
		Map<String, List<String>> out = new LinkedHashMap<>();
		parse(r.getQueryString(), out);
		String type = r.getContentType();
		if ("POST".equals(r.getMethod()) && type != null && type.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
			int max = Config.number("expo.max-post-bytes", 20 * 1024 * 1024);
			try (InputStream in = r.getInputStream()) {
				byte[] body = in.readNBytes(max + 1);
				if (body.length > max) {
					r.setAttribute(TOO_LARGE, Boolean.TRUE);
					out.clear();
				} else {
					parse(new String(body, StandardCharsets.UTF_8), out);
				}
			} catch (IOException e) {
				// the browser went away: no fields
			}
		}
		r.setAttribute(KEY, out);
		return out;
	}

	private static void parse(String s, Map<String, List<String>> out) {
		if (s == null || s.isEmpty()) {
			return;
		}
		for (String pair : s.split("&")) {
			if (pair.isEmpty()) {
				continue;
			}
			int eq = pair.indexOf('=');
			String k = decode(eq < 0 ? pair : pair.substring(0, eq));
			String v = eq < 0 ? "" : decode(pair.substring(eq + 1));
			out.computeIfAbsent(k, x -> new ArrayList<>()).add(v);
		}
	}

	private static String decode(String s) {
		try {
			return URLDecoder.decode(s, StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			return ""; // a broken %-escape
		}
	}
}
