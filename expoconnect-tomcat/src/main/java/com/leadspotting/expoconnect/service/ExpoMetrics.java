package com.leadspotting.expoconnect.service;

import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.EmailMessage;

/**
 * Business metrics for monitoring (spec 18), in Prometheus text format (ExpoConnect.jsp?Command=Metrics). Names
 * start with "expo_":
 * <ul>
 * <li>{@code expo_meeting_changes_total{action}}: REQUESTED, ACCEPTED, DECLINED, CANCELLED, RESCHEDULE_PROPOSED…</li>
 * <li>{@code expo_api_errors_total{error,status}}: e.g. busy / 409, rateLimited / 429, notLoggedIn / 401</li>
 * <li>{@code expo_matching_seconds}: time to score one person against the event (count, sum, max)</li>
 * <li>gauges: e-mails waiting / failed, webhook failures in the last day, participants, meetings</li>
 * </ul>
 */
public final class ExpoMetrics {

	private static final Map<String, LongAdder> counters = new ConcurrentHashMap<>();
	private static final LongAdder matchingCount = new LongAdder();
	private static final LongAdder matchingNanos = new LongAdder();
	private static final AtomicLong matchingMaxNanos = new AtomicLong();

	private ExpoMetrics() {
	}

	/** A meeting changed (the same action names as the meeting history). */
	public static void meetingChange(String action) {
		counters.computeIfAbsent("expo_meeting_changes_total{action=\"" + action + "\"}", k -> new LongAdder()).increment();
	}

	/** An API call ended with an error the caller sees. */
	public static void apiError(String code, int status) {
		counters.computeIfAbsent("expo_api_errors_total{error=\"" + code + "\",status=\"" + status + "\"}", k -> new LongAdder()).increment();
	}

	public static <T> T timeMatching(Supplier<T> work) {
		long t0 = System.nanoTime();
		try {
			return work.get();
		} finally {
			long n = System.nanoTime() - t0;
			matchingCount.increment();
			matchingNanos.add(n);
			matchingMaxNanos.accumulateAndGet(n, Math::max);
		}
	}

	/** Everything in Prometheus text format. */
	public static String prometheus() {
		StringBuilder sb = new StringBuilder();
		Map<String, Long> sorted = new TreeMap<>();
		counters.forEach((k, v) -> sorted.put(k, v.sum()));
		sb.append("# TYPE expo_meeting_changes_total counter\n# TYPE expo_api_errors_total counter\n");
		sorted.forEach((k, v) -> sb.append(k).append(' ').append(v).append('\n'));
		sb.append("# TYPE expo_matching_seconds summary\n");
		sb.append("expo_matching_seconds_count ").append(matchingCount.sum()).append('\n');
		sb.append("expo_matching_seconds_sum ").append(matchingNanos.sum() / 1e9).append('\n');
		sb.append("expo_matching_seconds_max ").append(matchingMaxNanos.get() / 1e9).append('\n');
		Db.tx(() -> {
			gauge(sb, "expo_mail_queued", Daos.emails.countByStatus(EmailMessage.Status.QUEUED));
			gauge(sb, "expo_mail_failed", Daos.emails.countByStatus(EmailMessage.Status.FAILED));
			gauge(sb, "expo_webhooks_failed_last_day", Daos.deliveries.failedSince(App.now().minus(Duration.ofDays(1))));
			gauge(sb, "expo_participants", Daos.participants.count());
			gauge(sb, "expo_meetings", Daos.meetings.count());
		});
		Runtime rt = Runtime.getRuntime();
		gauge(sb, "jvm_memory_used_bytes", rt.totalMemory() - rt.freeMemory());
		gauge(sb, "jvm_memory_max_bytes", rt.maxMemory());
		return sb.toString();
	}

	private static void gauge(StringBuilder sb, String name, long value) {
		sb.append("# TYPE ").append(name).append(" gauge\n").append(name).append(' ').append(value).append('\n');
	}
}
