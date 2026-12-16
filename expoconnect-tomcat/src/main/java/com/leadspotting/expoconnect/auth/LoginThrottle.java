package com.leadspotting.expoconnect.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.HttpStatus;

/** Slows down password guessing: 5 wrong passwords for an email lock it for 5 minutes (in memory). */
public final class LoginThrottle {

	static final int MAX_FAILURES = 5;
	static final Duration LOCK = Duration.ofMinutes(5);

	private record State(int failures, Instant lockedUntil) {
	}

	private static final Map<String, State> states = new ConcurrentHashMap<>();

	private LoginThrottle() {
	}

	public static void check(String key) {
		State s = states.get(key);
		if (s != null && s.lockedUntil() != null && s.lockedUntil().isAfter(App.now())) {
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "tooManyAttempts");
		}
	}

	public static void failed(String key) {
		states.compute(key, (k, s) -> {
			int failures = (s == null || s.lockedUntil() != null ? 0 : s.failures()) + 1;
			return failures >= MAX_FAILURES ? new State(0, App.now().plus(LOCK)) : new State(failures, null);
		});
	}

	public static void succeeded(String key) {
		states.remove(key);
	}

	/** Tests: forget all failures. */
	public static void reset() {
		states.clear();
	}
}
