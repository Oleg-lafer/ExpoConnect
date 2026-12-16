package com.leadspotting.expoconnect;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Base64;
import java.util.UUID;

import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.jdbc.pool.PoolProperties;
import org.apache.tomcat.util.scan.StandardJarScanner;

import com.leadspotting.expoconnect.web.AppListener;
import com.leadspotting.expoconnect.web.Config;

/**
 * Runs Tomcat against a fresh schema on the loopback-only MySQL test server.
 * The tests call the real API servlet and use the production migrations.
 */
public final class TestServer {

	private static final String DB_PORT = System.getenv("EXPO_TEST_DB_PORT");
	private static final String DB_USER = System.getenv("EXPO_TEST_DB_USER");
	private static final String DB_PASSWORD = System.getenv("EXPO_TEST_DB_PASSWORD");
	private static final String DB_OPTIONS = "?sslMode=DISABLED&allowPublicKeyRetrieval=true";
	private static final String DB_SCHEMA = "expo_test_" + UUID.randomUUID().toString().replace("-", "");
	private static org.apache.tomcat.jdbc.pool.DataSource source;
	private static Tomcat tomcat;
	private static int port;

	private TestServer() {
	}

	public static synchronized void start() {
		if (tomcat != null) {
			return;
		}
		assumeTrue(DB_PORT != null && !DB_PORT.isBlank() && DB_USER != null && DB_PASSWORD != null,
				"Set the credentials and port for an isolated MySQL test server to run this test");
		try {
			try (var connection = DriverManager.getConnection(dbUrl("") + DB_OPTIONS, DB_USER, DB_PASSWORD);
					var sql = connection.createStatement()) {
				sql.executeUpdate("create database " + DB_SCHEMA + " character set utf8mb4 collate utf8mb4_0900_bin");
			}
			Runtime.getRuntime().addShutdownHook(new Thread(TestServer::stop));
			try (var connection = DriverManager.getConnection(dbUrl(DB_SCHEMA) + DB_OPTIONS, DB_USER, DB_PASSWORD);
					var sql = connection.createStatement()) {
				// Rehearse a shared database with another application's table already present.
				sql.executeUpdate("create table leads (test_marker integer not null primary key)");
				sql.executeUpdate("insert into leads values (42)");
			}
			source = pool();
			AppListener.provideDataSource(source);
			byte[] key = new byte[32];
			new SecureRandom().nextBytes(key);
			Config.set("expo.encryption-key", Base64.getEncoder().encodeToString(key));
			Config.set("expo.db.migrate", "true");
			Config.set("expo.seed", "true");
			Config.set("expo.demo-login", "true");
			// strict: a changed object that isn't saved before the next query or the commit fails the test
			Config.set("expo.unsaved-changes", "fail");
			// background jobs off: tests run them by hand (EmailService.dispatch(), SchedulingService.housekeeping()…)
			Config.set("expo.jobs", "false");
			// many sign-ins from one address; the rate-limit test switches it on for itself
			Config.set("expo.rate-limit.enabled", "false");

			File base = Files.createTempDirectory("expo-tomcat").toFile();
			tomcat = new Tomcat();
			tomcat.setBaseDir(base.getAbsolutePath());
			tomcat.setPort(0);
			tomcat.getConnector();
			Context ctx = tomcat.addWebapp("/expoconnect", new File("src/main/webapp").getAbsolutePath());
			ctx.setParentClassLoader(TestServer.class.getClassLoader());
			StandardJarScanner scanner = new StandardJarScanner();
			scanner.setScanClassPath(false);
			scanner.setScanManifest(false);
			ctx.setJarScanner(scanner);
			tomcat.start();
			if (!ctx.getState().isAvailable()) {
				throw new IllegalStateException("ExpoConnect failed to start in Tomcat");
			}
			port = tomcat.getConnector().getLocalPort();
		} catch (IOException | LifecycleException | SQLException e) {
			throw new IllegalStateException("Couldn't start the test server", e);
		}
	}

	private static String dbUrl(String schema) {
		return "jdbc:mysql://127.0.0.1:" + Integer.parseInt(DB_PORT) + "/" + schema;
	}

	private static org.apache.tomcat.jdbc.pool.DataSource pool() {
		PoolProperties p = new PoolProperties();
		p.setUrl(dbUrl(DB_SCHEMA) + DB_OPTIONS);
		p.setUsername(DB_USER);
		p.setPassword(DB_PASSWORD);
		p.setDriverClassName("com.mysql.cj.jdbc.Driver");
		p.setMaxActive(60);
		p.setMaxIdle(60);
		p.setInitialSize(4);
		p.setMinIdle(4);
		p.setDefaultAutoCommit(true);
		p.setDefaultTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
		return new org.apache.tomcat.jdbc.pool.DataSource(p);
	}

	/** The API address, e.g. http://localhost:51234/expoconnect/ExpoConnect.jsp. */
	public static String apiUrl() {
		start();
		return "http://localhost:" + port + "/expoconnect/ExpoConnect.jsp";
	}

	public static String baseUrl() {
		start();
		return "http://localhost:" + port + "/expoconnect/";
	}

	private static void stop() {
		try {
			if (tomcat != null) {
				tomcat.stop();
				tomcat.destroy();
			}
		} catch (Exception ignored) {
			// shutting down anyway
		}
		if (source != null) {
			source.close();
		}
		try (var connection = DriverManager.getConnection(dbUrl("") + DB_OPTIONS, DB_USER, DB_PASSWORD);
				var sql = connection.createStatement()) {
			sql.executeUpdate("drop database " + DB_SCHEMA);
		} catch (SQLException e) {
			System.err.println("Could not clean up test database " + DB_SCHEMA + " (SQL state " + e.getSQLState() + ")");
		}
	}
}
