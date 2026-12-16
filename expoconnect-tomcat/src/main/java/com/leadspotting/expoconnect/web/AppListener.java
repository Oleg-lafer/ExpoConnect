package com.leadspotting.expoconnect.web;

import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.apache.tomcat.jdbc.pool.PoolProperties;

import com.leadspotting.expoconnect.auth.Sessions;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.MySqlSchema;
import com.leadspotting.expoconnect.security.Crypto;
import com.leadspotting.expoconnect.security.EncryptionKeys;
import com.leadspotting.expoconnect.seed.DemoData;
import com.leadspotting.expoconnect.service.ChatService;
import com.leadspotting.expoconnect.service.EmailService;
import com.leadspotting.expoconnect.service.MatchIndex;
import com.leadspotting.expoconnect.service.NotificationService;
import com.leadspotting.expoconnect.service.SchedulingService;
import com.leadspotting.expoconnect.service.WebhookService;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;

/**
 * Starts and stops the application with Tomcat:
 * <ol>
 * <li>settings (see {@link Config});</li>
 * <li>the MySQL connection pool and schema validation or explicit migration;</li>
 * <li>the demo event and people when expo.seed is enabled;</li>
 * <li>the background jobs.</li>
 * </ol>
 */
public class AppListener implements ServletContextListener {

	private static final Logger log = Logger.getLogger(AppListener.class.getName());

	/** Tests can provide their own isolated MySQL pool. */
	private static volatile DataSource provided;

	private org.apache.tomcat.jdbc.pool.DataSource pool;
	private ScheduledExecutorService jobs;

	public static void provideDataSource(DataSource ds) {
		provided = ds;
	}

	@Override
	public void contextInitialized(ServletContextEvent sce) {
		Config.init(sce.getServletContext());
		Crypto.init(new EncryptionKeys(Config.get("expo.encryption-key", null)));
		DataSource testSource = provided;
		DataSource ds = testSource != null ? testSource : createPool();
		Db.init(ds);
		MySqlSchema.prepare(ds, Config.flag("expo.db.migrate", false),
				testSource == null ? MySqlSchema.COMPANY_SCHEMA : null);
		if (Config.flag("expo.seed", false)) {
			DemoData.ensure();
		}
		startJobs();
		log.info("ExpoConnect started");
	}

	@Override
	public void contextDestroyed(ServletContextEvent sce) {
		if (jobs != null) {
			jobs.shutdownNow();
		}
		MatchIndex.stop();
		if (pool != null) {
			pool.close();
		}
	}

	private DataSource createPool() {
		String url = Config.get("expo.db.url", null);
		String username = Config.get("expo.db.user", null);
		String password = Config.get("expo.db.password", null);
		if (url == null || username == null || password == null) {
			throw new IllegalStateException("Set EXPO_DB_URL, EXPO_DB_USER, and EXPO_DB_PASSWORD before starting ExpoConnect");
		}
		if (!url.startsWith("jdbc:mysql://")) {
			throw new IllegalArgumentException("EXPO_DB_URL must use jdbc:mysql://");
		}
		PoolProperties p = new PoolProperties();
		p.setUrl(url);
		p.setUsername(username);
		p.setPassword(password);
		p.setConnectionProperties("sslMode=VERIFY_IDENTITY");
		p.setDriverClassName(Config.flag("expo.perf.trace", false)
				? RequestTiming.TimedMysqlDriver.class.getName() : "com.mysql.cj.jdbc.Driver");
		p.setDefaultTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
		p.setDefaultReadOnly(Config.flag("expo.db.read-only", false));
		p.setMaxActive(Config.number("expo.db.pool-size", 20));
		p.setInitialSize(2);
		p.setMinIdle(2);
		p.setTestOnBorrow(true);
		p.setValidationQuery("select 1");
		p.setValidationInterval(30_000);
		p.setDefaultAutoCommit(true);
		pool = new org.apache.tomcat.jdbc.pool.DataSource(p);
		return pool;
	}

	/**
	 * The background jobs (all off with expo.jobs=false, which the tests use to run them by hand). Each job runs in its
	 * own database transaction(s); one failing doesn't stop the others.
	 */
	private void startJobs() {
		if (!Config.flag("expo.jobs", true)) {
			return;
		}
		jobs = Executors.newScheduledThreadPool(3, r -> {
			Thread t = new Thread(r, "expo-jobs");
			t.setDaemon(true);
			return t;
		});
		every(5, 5, TimeUnit.SECONDS, "email outbox", EmailService::dispatch);
		every(15, 5, TimeUnit.SECONDS, "webhook deliveries", WebhookService::dispatch);
		every(10, 60, TimeUnit.SECONDS, "meeting housekeeping", SchedulingService::housekeeping);
		every(20, 60, TimeUnit.SECONDS, "meeting reminders", NotificationService::reminders);
		every(1, 10, TimeUnit.MINUTES, "daily summaries", NotificationService::dailySummaries);
		every(10, 10, TimeUnit.MINUTES, "expired sign-ins", Sessions::cleanup);
		// chat retention: every night at 03:30 server time
		LocalDateTime now = LocalDateTime.now();
		LocalDateTime next = now.toLocalDate().atTime(LocalTime.of(3, 30));
		if (!next.isAfter(now)) {
			next = next.plusDays(1);
		}
		every(Duration.between(now, next).toMinutes(), 24 * 60, TimeUnit.MINUTES, "chat retention", ChatService::purgeOld);
		// build the matching snapshots of current events before the first visitor asks
		jobs.execute(() -> {
			try {
				Db.tx(MatchIndex::warmUp);
			} catch (RuntimeException e) {
				log.log(Level.WARNING, "Matching warm-up failed", e);
			}
		});
	}

	/** A background job: first after {@code delay}, then {@code period} after each run ends; a failure is logged and it runs again next time. */
	private void every(long delay, long period, TimeUnit unit, String name, Runnable job) {
		jobs.scheduleWithFixedDelay(() -> {
			try {
				job.run();
			} catch (RuntimeException e) {
				log.log(Level.WARNING, "Background job '" + name + "' failed", e);
			}
		}, delay, period, unit);
	}
}
