package com.leadspotting.expoconnect.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** LinkedIn usernames as typed by people: "jane-doe", "@jane-doe" or a full profile URL. */
public final class LinkedIn {

	private static final Pattern IN_URL = Pattern.compile("linkedin\\.com/in/([^/?#]+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9\\-_.%]{2,100}");

	private LinkedIn() {
	}

	/** The username part, or null for blank input; 400 when it can't be a LinkedIn username. */
	public static String normalizeUsername(String input) {
		if (input == null || input.isBlank()) {
			return null;
		}
		String value = input.trim();
		Matcher m = IN_URL.matcher(value);
		if (m.find()) {
			value = m.group(1);
		}
		value = value.replaceAll("^/+|/+$", "");
		if (value.startsWith("@")) {
			value = value.substring(1);
		}
		if (!USERNAME.matcher(value).matches()) {
			throw ApiException.badRequest("validation");
		}
		return value;
	}
}
