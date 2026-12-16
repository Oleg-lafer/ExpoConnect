package com.leadspotting.expoconnect.web;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.ServletContext;

/**
 * Settings. Each one has a name like {@code expo.db.url} and is looked up in this order:
 * <ol>
 * <li>an environment variable with the name in capitals, dots and dashes as underscores: {@code EXPO_DB_URL};</li>
 * <li>a Java system property with the same name ({@code -Dexpo.db.url=…});</li>
 * <li>a {@code <Parameter>} in Tomcat's context.xml (or a context-param in web.xml);</li>
 * <li>the default written in the code.</li>
 * </ol>
 */
public final class Config {

	private static volatile ServletContext context;
	/** Values set by code (tests, the dev runner); they win over everything else. */
	private static final Map<String, String> overrides = new ConcurrentHashMap<>();

	private Config() {
	}

	static void init(ServletContext c) {
		context = c;
	}

	public static void set(String key, String value) {
		if (value == null) {
			overrides.remove(key);
		} else {
			overrides.put(key, value);
		}
	}

	public static void clearOverrides() {
		overrides.clear();
	}

	public static String get(String key, String def) {
		String v = overrides.get(key);
		if (v == null) {
			v = System.getenv(key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_'));
		}
		if (v == null) {
			v = System.getProperty(key);
		}
		if (v == null && context != null) {
			v = context.getInitParameter(key);
		}
		return v == null || v.isBlank() ? def : v.trim();
	}

	public static boolean flag(String key, boolean def) {
		String v = get(key, null);
		return v == null ? def : Boolean.parseBoolean(v);
	}

	public static int number(String key, int def) {
		String v = get(key, null);
		try {
			return v == null ? def : Integer.parseInt(v);
		} catch (NumberFormatException e) {
			return def;
		}
	}
}
