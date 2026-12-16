package com.leadspotting.expoconnect.web;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.DbException;
import com.leadspotting.expoconnect.model.ApprovalStatus;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.ExpoMetrics;
import com.leadspotting.expoconnect.service.HttpStatus;
import com.leadspotting.expoconnect.service.Messages;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Runs the API: {@link ExpoConnectEndpointServlet} registers command names, roles, and handlers and calls
 * {@link #run()}. One call = one command:
 * <pre>
 * POST ExpoConnect.jsp   Command=GetMe &amp; Token=… &amp; Lang=he &amp; (fields…) &amp; Data={json}
 * </pre>
 * Answers {@code {"status":"ok","result":…}}, or {@code {"status":"error","error":{"code":…,"message":…}}} with an HTTP
 * error status. Calls are plain form posts (or GETs for the commands marked {@link Option#GET}), which browsers
 * send to another site without a CORS "preflight", so the pages work from any address: Tomcat, S3, or a file on disk.
 * Each command runs in one database transaction. A command may also answer with a file ({@link FileResult}) or send
 * the browser elsewhere ({@link Redirect}). Before a command runs, the {@link RateLimiter} counts the call; every error
 * answer is counted in ExpoMetrics.
 */
public final class Api {

	private static final Logger log = Logger.getLogger(Api.class.getName());

	/** The Java code behind a command: gets the call, returns what to answer (an object for JSON, or a {@link FileResult}). */
	@FunctionalInterface
	public interface Handler {
		Object handle(Call call) throws Exception;
	}

	public enum Option {
		/** May also be called with GET (public reads such as images and calendar feeds). */
		GET,
		/** Still allowed when the organizer rejected the caller's registration (account and privacy commands). */
		ALLOW_REJECTED,
		/** Runs without a surrounding transaction (long outside calls; the command uses Db.tx itself where needed). */
		NO_TRANSACTION
	}

	/** Short names for options in the command table. */
	public static final Option GET = Option.GET;
	public static final Option ALLOW_REJECTED = Option.ALLOW_REJECTED;
	public static final Option NO_TRANSACTION = Option.NO_TRANSACTION;

	private record Command(String name, Role role, Handler handler, Set<Option> options) {
	}

	private final HttpServletRequest request;
	private final HttpServletResponse response;
	private final Map<String, Command> commands = new LinkedHashMap<>();

	private Api(HttpServletRequest request, HttpServletResponse response) {
		this.request = request;
		this.response = response;
	}

	public static Api of(HttpServletRequest request, HttpServletResponse response) {
		return new Api(request, response);
	}

	/** Adds a command to the table. */
	public Api command(String name, Role role, Handler handler, Option... options) {
		Set<Option> set = EnumSet.noneOf(Option.class);
		set.addAll(List.of(options));
		commands.put(name, new Command(name, role, handler, set));
		return this;
	}

	/** Handles the request: finds the command named in the "Command" field, checks who may call it, runs it, writes the answer. */
	public void run() throws IOException {
		runTimed(() -> Params.get(request, "Command"));
	}

	/**
	 * Runs a fixed command at a dedicated endpoint, such as the Google callback.
	 */
	public void run(String name) throws IOException {
		runTimed(() -> name);
	}

	private void runTimed(Supplier<String> command) throws IOException {
		if (!Config.flag("expo.perf.trace", false)) {
			runCommand(command.get(), false);
			return;
		}
		var timing = RequestTiming.begin(request.getHeader(RequestTiming.HEADER), response);
		String label = "unknown";
		try {
			String name = command.get();
			if (commands.containsKey(name) || "ListCommands".equals(name)) {
				label = name;
			}
			runCommand(name, true);
		} finally {
			timing.end(label, response.getStatus());
		}
	}

	private void runCommand(String name, boolean trace) throws IOException {
		response.setHeader("Access-Control-Allow-Origin", "*");
		response.setHeader("Access-Control-Expose-Headers", trace
				? "Content-Disposition, Retry-After, " + RequestTiming.HEADER : "Content-Disposition, Retry-After");
		response.setHeader("Cache-Control", "no-store");
		// the security headers Spring Security used to add, as far as they matter for an API (CORS stays "*", no credentials)
		response.setHeader("X-Content-Type-Options", "nosniff");
		response.setHeader("X-Frame-Options", "DENY");
		response.setHeader("Referrer-Policy", "no-referrer");
		if (request.isSecure()) {
			response.setHeader("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains");
		}
		Call call = new Call(request, response, name);
		Call.begin(call);
		try {
			if (Params.tooLarge(request)) {
				error(new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "requestTooLarge"), call.lang());
				return;
			}
			long retry = RateLimiter.check(call, name);
			if (retry > 0) {
				response.setHeader("Retry-After", String.valueOf(Math.max(1, retry / 1000)));
				error(new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rateLimited"), call.lang());
				return;
			}
			if ("ListCommands".equals(name)) {
				ok(listCommands());
				return;
			}
			Command c = name == null ? null : commands.get(name);
			if (c == null) {
				unsupported(name, call.lang());
				return;
			}
			if (!"POST".equals(request.getMethod()) && !c.options().contains(Option.GET)) {
				error(new ApiException(HttpStatus.METHOD_NOT_ALLOWED, "postOnly"), call.lang());
				return;
			}
			Object result = c.options().contains(Option.NO_TRANSACTION) ? executeUnchecked(c, call) : Db.tx(() -> execute(c, call));
			if (result instanceof FileResult f) {
				file(f);
			} else if (result instanceof Redirect r) {
				redirect(r);
			} else {
				ok(result);
			}
		} catch (ApiException e) {
			error(e, call.lang());
		} catch (DbException e) {
			if (e.isConstraintViolation()) {
				log.info("Concurrent change rejected: " + e.getMessage());
				error(new ApiException(HttpStatus.CONFLICT, "duplicateRequest"), call.lang());
			} else {
				log.log(Level.SEVERE, "Database error in " + name, e);
				error(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "serverError"), call.lang());
			}
		} catch (RuntimeException e) {
			log.log(Level.SEVERE, "Error in " + name, e);
			error(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "serverError"), call.lang());
		} finally {
			Call.end();
		}
	}

	private Object execute(Command c, Call call) throws Exception {
		switch (c.role()) {
			case ANYONE -> {
			}
			case SIGNED_IN -> call.requireUser();
			case PARTICIPANT -> call.me();
			case STAFF -> call.staff();
			case ORGANIZER -> call.organizer();
			case SUPER_ADMIN -> call.requireSuperAdmin();
		}
		// a rejected registration sees nothing of the event: only their account, settings and sign-out
		if (c.role() != Role.ANYONE && !c.options().contains(Option.ALLOW_REJECTED)) {
			call.user().map(u -> u.participantId()).flatMap(Daos.participants::approvalOf).filter(a -> a == ApprovalStatus.REJECTED)
					.ifPresent(a -> {
						throw new ApiException(HttpStatus.FORBIDDEN, "registrationRejected");
					});
		}
		return c.handler().handle(call);
	}

	private Object executeUnchecked(Command c, Call call) {
		try {
			return execute(c, call);
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private List<Map<String, Object>> listCommands() {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Command c : commands.values()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("command", c.name());
			m.put("role", c.role().name());
			m.put("options", c.options().stream().map(Enum::name).toList());
			out.add(m);
		}
		return out;
	}

	// ------------------------------------------------------------------ answers

	private void ok(Object result) throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("status", "ok");
		body.put("result", result);
		json(HttpServletResponse.SC_OK, body);
	}

	/** An unknown command: the same answer as the Agent API's ("errorCode": "UNSUPPORTED_COMMAND"). */
	private void unsupported(String name, String lang) throws IOException {
		Map<String, Object> error = new LinkedHashMap<>();
		error.put("code", "UNSUPPORTED_COMMAND");
		error.put("message", Messages.get(lang, "unsupportedCommand", Map.of("command", name == null ? "" : name)));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("status", "error");
		body.put("errorCode", "UNSUPPORTED_COMMAND");
		body.put("error", error);
		json(HttpServletResponse.SC_BAD_REQUEST, body);
	}

	private void error(ApiException e, String lang) throws IOException {
		ExpoMetrics.apiError(e.getCode(), e.getStatus().value());
		Map<String, Object> error = new LinkedHashMap<>();
		error.put("code", e.getCode());
		error.put("message", Messages.get(lang, e.getCode(), e.getParams()));
		if (e instanceof ErrorDetails details) {
			details.addTo(error, lang);
		}
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("status", "error");
		body.put("error", error);
		json(e.getStatus().value(), body);
	}

	/** GET (a browser navigation): 302 to the address. POST (the page's script): {"redirect": address} for it to open. */
	private void redirect(Redirect r) throws IOException {
		if ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) {
			response.setStatus(HttpServletResponse.SC_FOUND);
			response.setHeader("Location", r.url());
			response.setContentLength(0);
		} else {
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("redirect", r.url());
			ok(result);
		}
	}

	private void json(int status, Object body) throws IOException {
		response.setStatus(status);
		// JSON is never a page: nothing in it may run or be framed if someone opens it in the browser
		response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
		response.setContentType("application/json; charset=UTF-8");
		byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
		response.setContentLength(bytes.length);
		response.getOutputStream().write(bytes);
	}

	private void file(FileResult f) throws IOException {
		response.setStatus(HttpServletResponse.SC_OK);
		response.setContentType(f.contentType());
		if (f.fileName() != null) {
			response.setHeader("Content-Disposition", "attachment; filename=\"" + f.fileName().replaceAll("[^A-Za-z0-9._-]", "_")
					+ "\"; filename*=UTF-8''" + URLEncoder.encode(f.fileName(), StandardCharsets.UTF_8).replace("+", "%20"));
		}
		if (f.cacheSeconds() > 0) {
			response.setHeader("Cache-Control", "private, max-age=" + f.cacheSeconds());
		}
		response.setContentLength(f.bytes().length);
		response.getOutputStream().write(f.bytes());
	}
}
