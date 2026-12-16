package com.leadspotting.expoconnect;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.scan.StandardJarScanner;

import com.leadspotting.expoconnect.web.Config;
import com.leadspotting.expoconnect.web.Json;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Runs the ExpoConnect webapp in an embedded Tomcat against the configured MySQL database.
 * Usage: DevServer [port] (default 8081).
 */
public final class DevServer {

	private DevServer() {
	}

	public static void main(String[] args) throws Exception {
		int port = args.length > 0 ? Integer.parseInt(args[0]) : 8081;
		// The workstation uses the company database and leaves server jobs to the deployed instance.
		Config.set("expo.db.migrate", "false");
		Config.set("expo.seed", "false");
		Config.set("expo.demo-login", "false");
		Config.set("expo.jobs", "false");
		String apiUrl = Config.get("expo.api-url", null);
		if (apiUrl == null) {
			throw new IllegalStateException("Start the workstation with dev-server.ps1 to set the LSApi URL");
		}
		Tomcat tomcat = new Tomcat();
		tomcat.setBaseDir(Files.createTempDirectory("expo-dev").toString());
		tomcat.setPort(port);
		tomcat.getConnector().setProperty("address", "127.0.0.1");
		Context ctx = tomcat.addWebapp("/expoconnect", new File("src/main/webapp").getAbsolutePath());
		ctx.setParentClassLoader(DevServer.class.getClassLoader());
		Tomcat.addServlet(ctx, "WorkstationConfig", new HttpServlet() {
			@Override
			protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
				response.setContentType("text/javascript;charset=UTF-8");
				response.setHeader("Cache-Control", "no-store");
				response.getWriter().println("var EXPO_WORKSTATION_API = " + Json.write(apiUrl) + ";");
			}
		});
		ctx.addServletMappingDecoded("/js/config.js", "WorkstationConfig");
		StandardJarScanner scanner = new StandardJarScanner();
		scanner.setScanClassPath(false);
		scanner.setScanManifest(false);
		ctx.setJarScanner(scanner);
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			try {
				tomcat.stop();
			} catch (Exception ignored) {
				// stopping anyway
			}
		}));
		tomcat.start();
		if (!ctx.getState().isAvailable()) {
			tomcat.stop();
			tomcat.destroy();
			throw new IllegalStateException("ExpoConnect failed to start in Tomcat");
		}
		System.out.println("ExpoConnect: http://localhost:" + port + "/expoconnect/");
		tomcat.getServer().await();
	}
}
