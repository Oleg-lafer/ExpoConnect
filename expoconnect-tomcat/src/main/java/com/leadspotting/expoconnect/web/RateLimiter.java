package com.leadspotting.expoconnect.web;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.servlet.http.HttpServletRequest;

/**
 * API-wide rate limits (spec 17.1), checked by {@link Api} before a command runs: per sign-in (or per IP address when
 * signed out) a cap on calls and on changes per minute, and a stricter per-IP cap on the sign-in commands (password
 * guessing, sign-up spam). Over the limit the API answers 429 "rateLimited" with Retry-After. Counts are kept in memory
 * (one server).
 * <p>
 * Settings: expo.rate-limit.enabled (default true; the old EXPO_RATE_LIMIT works too),
 * expo.rate-limit.requests-per-minute (600), expo.rate-limit.writes-per-minute (90), expo.rate-limit.auth-per-5-minutes
 * (30). Calls from this machine itself without a proxy in between (tests, health checks) are not limited.
 */
public final class RateLimiter {

	private record Window(long start, AtomicInteger count) {
	}

	/** Commands that try a password, a code or create an account. */
	static final Set<String> SIGN_IN = Set.of("SignIn", "SignUp", "JoinEvent", "ForgotPassword", "ResetPassword", "VerifyTwoFactor", "AcceptInvite");
	/** Commands named like this only read (everything is a POST now, so the name tells reads from changes). */
	private static final List<String> READ_VERBS = List.of("Get", "List", "Search", "Export", "Download", "Find");

	private static final Map<String, Window> windows = new ConcurrentHashMap<>();
	private static final AtomicLong lastCleanup = new AtomicLong(System.currentTimeMillis());

	private RateLimiter() {
	}

	public static boolean enabled() {
		return Config.flag("expo.rate-limit.enabled", Config.flag("expo.rate-limit", true));
	}

	/** Counts this call; 0 when it may run, else the milliseconds until the caller may try again. */
	static long check(Call call, String command) {
		if (!enabled()) {
			return 0;
		}
		HttpServletRequest request = call.request();
		String ip = clientAddress(request);
		if (ip == null) {
			return 0;
		}
		cleanup();
		boolean write = !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod()) && !isRead(command);
		String who = call.session().map(s -> "s:" + s.id()).orElse("ip:" + ip);
		long retry = 0;
		if (write && command != null && SIGN_IN.contains(command)) {
			retry = hit("auth:" + ip, 300_000, Config.number("expo.rate-limit.auth-per-5-minutes", 30));
		}
		if (retry == 0) {
			retry = hit("all:" + who, 60_000, Config.number("expo.rate-limit.requests-per-minute", 600));
		}
		if (retry == 0 && write) {
			retry = hit("write:" + who, 60_000, Config.number("expo.rate-limit.writes-per-minute", 90));
		}
		return retry;
	}

	private static boolean isRead(String command) {
		if (command == null) {
			return true;
		}
		for (String verb : READ_VERBS) {
			if (command.startsWith(verb)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The caller's address: the connection's, or behind a proxy on this machine / the private network the address that
	 * proxy saw (the last X-Forwarded-For entry; earlier ones are whatever the client claimed). null for a call from this
	 * machine itself without a proxy.
	 */
	static String clientAddress(HttpServletRequest request) {
		String peer = request.getRemoteAddr();
		String fwd = request.getHeader("X-Forwarded-For");
		InetAddress a = parse(peer);
		boolean loopback = a != null && a.isLoopbackAddress();
		if (fwd != null && !fwd.isBlank() && a != null && (loopback || a.isSiteLocalAddress() || a.isLinkLocalAddress())) {
			String[] parts = fwd.split(",");
			String last = parts[parts.length - 1].trim();
			return last.isEmpty() ? peer : last;
		}
		return loopback && (fwd == null || fwd.isBlank()) ? null : peer;
	}

	private static InetAddress parse(String ip) {
		if (ip == null || ip.isBlank() || !ip.matches("[0-9A-Fa-f:.%]+")) {
			return null; // only IP literals: no name lookups
		}
		try {
			return InetAddress.getByName(ip);
		} catch (UnknownHostException e) {
			return null;
		}
	}

	/** Counts one hit; returns 0 if allowed, else the milliseconds until the window resets. */
	private static long hit(String key, long windowMs, int limit) {
		long now = System.currentTimeMillis();
		Window w = windows.compute(key, (k, old) -> old == null || now - old.start() >= windowMs ? new Window(now, new AtomicInteger()) : old);
		return w.count().incrementAndGet() > limit ? Math.max(1, windowMs - (now - w.start())) : 0;
	}

	/** Old windows are dropped every few minutes so the map stays small. */
	private static void cleanup() {
		long now = System.currentTimeMillis();
		long last = lastCleanup.get();
		if (now - last > 300_000 && lastCleanup.compareAndSet(last, now)) {
			windows.entrySet().removeIf(e -> now - e.getValue().start() > 600_000);
		}
	}

	/** Tests: forget all counts. */
	public static void reset() {
		windows.clear();
	}
}
