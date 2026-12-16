package com.leadspotting.expoconnect.web;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletResponse;

/** Opt-in timings for one API call. Only fixed labels, counts and durations reach the log. */
public final class RequestTiming {
	static final String HEADER = "X-Expo-Request-Id";
	private static final Pattern REQUEST_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
	private static final Logger log = Logger.getLogger(RequestTiming.class.getName());
	private static final ThreadLocal<RequestTiming> CURRENT = new ThreadLocal<>();

	public enum Phase {
		CHECKOUT, CONNECT, SQL, COMMIT
	}

	private final String id;
	private final long started = System.nanoTime();
	private final long[] nanos = new long[Phase.values().length];
	private final int[] counts = new int[nanos.length];

	private RequestTiming(String id) {
		this.id = id;
	}

	static RequestTiming begin(String upstreamId, HttpServletResponse response) {
		String id = upstreamId != null && REQUEST_ID.matcher(upstreamId).matches() ? upstreamId : UUID.randomUUID().toString();
		response.setHeader(HEADER, id);
		var timing = new RequestTiming(id);
		CURRENT.set(timing);
		return timing;
	}

	void end(String command, int status) {
		CURRENT.remove();
		log.info(() -> "expo_perf backend id=" + id + " command=" + command + " status=" + status
				+ " total_us=" + micros(System.nanoTime() - started)
				+ phase(Phase.CHECKOUT, "checkout") + phase(Phase.CONNECT, "connect")
				+ phase(Phase.SQL, "sql") + phase(Phase.COMMIT, "commit"));
	}

	private String phase(Phase phase, String label) {
		int i = phase.ordinal();
		return " " + label + "_count=" + counts[i] + " " + label + "_us=" + micros(nanos[i]);
	}

	private static long micros(long nanos) {
		return TimeUnit.NANOSECONDS.toMicros(nanos);
	}

	public static long start() {
		return CURRENT.get() == null ? 0 : System.nanoTime();
	}

	public static void finish(Phase phase, long started) {
		if (started != 0) {
			RequestTiming timing = CURRENT.get();
			int i = phase.ordinal();
			timing.counts[i]++;
			timing.nanos[i] += System.nanoTime() - started;
		}
	}

	/** Tomcat uses this driver when tracing is on to time new physical connections within a checkout. */
	public static final class TimedMysqlDriver extends com.mysql.cj.jdbc.NonRegisteringDriver {
		public TimedMysqlDriver() throws SQLException {
			super();
		}

		@Override
		public Connection connect(String url, Properties properties) throws SQLException {
			long started = start();
			try {
				return super.connect(url, properties);
			} finally {
				finish(Phase.CONNECT, started);
			}
		}
	}
}
