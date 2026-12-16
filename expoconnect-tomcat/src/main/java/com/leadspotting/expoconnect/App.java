package com.leadspotting.expoconnect;

import java.time.Clock;
import java.time.Instant;

/**
 * Application-wide things every class can reach: the clock (tests set a fixed one) and whether the fictional demo
 * people may be used. The services are plain classes with static methods or single instances created at startup
 * ({@link com.leadspotting.expoconnect.web.AppListener}).
 */
public final class App {

	private static volatile Clock clock = Clock.systemUTC();

	private App() {
	}

	public static Clock clock() {
		return clock;
	}

	public static Instant now() {
		return clock.instant();
	}

	/** Tests: a fixed or offset clock. */
	public static void setClock(Clock c) {
		clock = c == null ? Clock.systemUTC() : c;
	}
}
