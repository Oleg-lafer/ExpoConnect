package com.leadspotting.expoconnect.commands;

import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.model.EmailMessage;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.ExpoMetrics;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.WebhookService;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.Config;
import com.leadspotting.expoconnect.web.FileResult;
import com.leadspotting.expoconnect.web.RateLimiter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Super-admin system status (spec 24.1): data volumes, email outbox, webhooks, memory, settings; and the metrics for
 * Prometheus. Backups: the database is MySQL, so backups use its own tools (mysqldump, managed
 * snapshots), not from the app.
 */
public final class SystemCommands {

	private SystemCommands() {
	}

	/** GetSystemStatus. */
	public static Object status(Call c) {
		c.requireSuperAdmin();
		Runtime rt = Runtime.getRuntime();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("uptime", Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime()).toString());
		out.put("javaVersion", System.getProperty("java.version"));
		out.put("memoryUsedMb", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
		out.put("memoryMaxMb", rt.maxMemory() / (1024 * 1024));
		out.put("events", Daos.events.count());
		out.put("participants", Daos.participants.count());
		out.put("meetings", Daos.meetings.count());
		out.put("accounts", Daos.accounts.count());
		Map<String, Long> mail = new LinkedHashMap<>();
		for (EmailMessage.Status s : EmailMessage.Status.values()) {
			mail.put(s.name(), Daos.emails.countByStatus(s));
		}
		out.put("outbox", mail);
		out.put("smtp", EmailService.smtpConfigured());
		out.put("webhookFailuresLastDay", WebhookService.failedLastDay());
		out.put("backupsSupported", false);
		out.put("backupDirectory", null);
		out.put("backups", List.of());
		out.put("encryptionKey", "environment");
		out.put("demoLogin", AccountService.demoLoginEnabled());
		out.put("rateLimit", RateLimiter.enabled());
		out.put("require2faForAdmins", Config.flag("expo.require-2fa-for-admins", false));
		return out;
	}

	/** CreateBackup: use the MySQL backup tools. */
	public static Object backup(Call c) {
		c.requireSuperAdmin();
		throw new ApiException(HttpStatus.CONFLICT, "backupUnsupported");
	}

	/** VerifyBackup: use the MySQL restore tools. */
	public static Object verifyBackup(Call c) {
		c.requireSuperAdmin();
		throw new ApiException(HttpStatus.CONFLICT, "backupUnsupported");
	}

	/**
	 * GetMetrics (GET, for Prometheus): counts and timings in Prometheus text format, no personal data, but not for the
	 * public either. With expo.metrics-token (EXPO_METRICS_TOKEN) set, any scraper that sends "Authorization: Bearer
	 * &lt;token&gt;"; without it, only this machine itself (a Prometheus agent next to the app, no proxy in between).
	 */
	public static Object health(Call c) {
		// GetHealth: the database answers (for uptime checks; replaces Spring's /actuator/health)
		com.leadspotting.expoconnect.db.Db.number("select 1");
		return Map.of("status", "UP");
	}

	public static Object metrics(Call c) {
		if (!metricsAllowed(c.request())) {
			c.response().setHeader("WWW-Authenticate", "Bearer");
			throw new ApiException(HttpStatus.UNAUTHORIZED, "metricsTokenRequired");
		}
		return FileResult.inline("text/plain; version=0.0.4; charset=utf-8", ExpoMetrics.prometheus().getBytes(StandardCharsets.UTF_8), 0);
	}

	private static boolean metricsAllowed(HttpServletRequest request) {
		String token = Config.get("expo.metrics-token", "");
		if (!token.isEmpty()) {
			String auth = request.getHeader("Authorization");
			return auth != null && auth.startsWith("Bearer ")
					&& MessageDigest.isEqual(auth.substring(7).trim().getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
		}
		String peer = request.getRemoteAddr();
		if (request.getHeader("X-Forwarded-For") != null || peer == null || !peer.matches("[0-9A-Fa-f:.%]+")) {
			return false; // behind a proxy the request comes from the proxy: then a token is needed
		}
		try {
			return InetAddress.getByName(peer).isLoopbackAddress();
		} catch (UnknownHostException e) {
			return false;
		}
	}
}
