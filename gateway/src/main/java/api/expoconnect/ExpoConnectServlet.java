/*
 * TOP LEVEL WORKFLOW:
 *
 * service(request, response)
 *        |
 *        v
 * runGatewayWorkflow(request, response)
 *        |
 *        +--> completeLocalRequest(...) --> preflight or error response
 *        |
 *        +--> resolveBackendTarget(...) --> backend URI or query error
 *        |
 *        +--> exchangeWithBackend(...) --> relayed response or gateway error
 */
package api.expoconnect;

import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.RequestBuilder;
import org.apache.http.conn.ConnectTimeoutException;
import org.apache.http.conn.ConnectionPoolTimeoutException;
import org.apache.http.entity.InputStreamEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** Forwards the public ExpoConnect routes to the separately deployed backend. */
public final class ExpoConnectServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private static final String API = "ExpoConnect.jsp";
    private static final String CALLBACK = "google-callback.jsp";
    private static final String STATE_COOKIE = "expo_google_state";
    private static final String REQUEST_ID = "X-Expo-Request-Id";
    private static final Logger LOG = Logger.getLogger(ExpoConnectServlet.class.getName());
    private static final String METHODS = "GET, HEAD, POST, OPTIONS";
    private static final List<String> REQUEST_HEADERS = List.of(
            "Accept", "Content-Type", "Authorization", "User-Agent", "X-Lang",
            "X-Expo-Event", "X-Expo-Timestamp", "X-Expo-Signature");
    private static final Set<String> RESPONSE_HEADERS = Set.of(
            "content-type", "content-length", "content-encoding", "content-disposition",
            "cache-control", "retry-after", "www-authenticate", "location",
            "content-security-policy", "referrer-policy", "strict-transport-security",
            "x-content-type-options", "x-frame-options");

    private final CloseableHttpClient client;
    private final boolean traceRequests;
    private URI backend;

    public ExpoConnectServlet() {
        this(null, 32, 5_000, 60_000, Boolean.parseBoolean(System.getenv("EXPO_PERF_TRACE")));
    }

    ExpoConnectServlet(URI backend, int connections, int poolTimeoutMs, int readTimeoutMs) {
        this(backend, connections, poolTimeoutMs, readTimeoutMs, false);
    }

    ExpoConnectServlet(URI backend, int connections, int poolTimeoutMs, int readTimeoutMs, boolean traceRequests) {
        this.backend = backend;
        this.traceRequests = traceRequests;
        client = HttpClients.custom()
                .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().disableContentCompression()
                .setMaxConnTotal(connections).setMaxConnPerRoute(connections)
                .setDefaultRequestConfig(RequestConfig.custom().setAuthenticationEnabled(false).setNormalizeUri(false)
                        .setConnectionRequestTimeout(poolTimeoutMs).setConnectTimeout(5_000)
                        .setSocketTimeout(readTimeoutMs).build())
                .build();
    }

    @Override
    public void init() {
        String configured = System.getenv("EXPOCONNECT_BACKEND_URL");
        if (configured == null || configured.isBlank()) {
            configured = System.getProperty("lsapi.expoconnect.backend-url");
        }
        if (configured != null && !configured.isBlank()) {
            try {
                backend = backendDirectory(configured.trim());
                return;
            } catch (IllegalArgumentException invalid) {
                getServletContext().log("ExpoConnect is disabled: invalid EXPOCONNECT_BACKEND_URL.");
                return;
            }
        }
        getServletContext().log("ExpoConnect is disabled: EXPOCONNECT_BACKEND_URL is missing.");
    }

    @Override
    public void destroy() {
        try {
            client.close();
        } catch (IOException failure) {
            getServletContext().log("Could not close the ExpoConnect HTTP client.");
        }
    }

    /*
     * ========================================================================
     * TOP_LEVEL_WORKFLOW_FUNCTIONS
     * ========================================================================
     */

    /*
     * ========================================================================
     * APPLICATION ENTRY POINT - service(...)
     * ========================================================================
     * Input:  Request dispatched from an ExpoConnect JSP or method filter.
     * Output: HTTP response written through the gateway workflow.
     *
     * Responsibility: Start the gateway workflow for this Tomcat dispatch.
     * ========================================================================
     */
    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!traceRequests) {
            runGatewayWorkflow(request, response, null);
            return;
        }
        var timing = new RequestTiming();
        try {
            runGatewayWorkflow(request, response, timing);
        } finally {
            String method = request.getMethod();
            timing.log(isJspMethod(method) || "OPTIONS".equals(method) ? method : "OTHER", response.getStatus());
        }
    }

    /*
     * ========================================================================
     * WORKFLOW ORCHESTRATION - runGatewayWorkflow(...)
     * ========================================================================
     * Input:  The current request and response from Tomcat.
     * Output: A local response or the result of a backend exchange.
     *
     * Responsibility: Complete requests that LSApi can answer, resolve the
     * destination of the rest, and send valid requests to ExpoConnect.
     * ========================================================================
     */
    private void runGatewayWorkflow(HttpServletRequest request, HttpServletResponse response, RequestTiming timing) throws IOException {
        addCommonHeaders(response);
        if (timing != null) {
            timing.addHeaders(response);
        }
        String method = request.getMethod();
        if (completeLocalRequest(request, response, method)) {
            return;
        }

        boolean callback = request.getServletPath().endsWith("/" + CALLBACK);
        URI target = resolveBackendTarget(request, response, callback);
        if (target != null) {
            exchangeWithBackend(request, response, method, target, callback, timing);
        }
    }

    /*
     * ========================================================================
     * LOCAL REQUEST HANDLING - completeLocalRequest(...)
     * ========================================================================
     * Input:  The request method, the response, and the backend configuration.
     * Output: True when LSApi has written the response.
     *
     * Responsibility: Answer browser preflight, reject unsupported methods,
     * and report a missing backend before attempting a connection.
     * ========================================================================
     */
    private boolean completeLocalRequest(HttpServletRequest request, HttpServletResponse response,
            String method) throws IOException {
        if ("OPTIONS".equals(method)) {
            response.setHeader("Allow", METHODS);
            response.setHeader("Access-Control-Allow-Methods", METHODS);
            response.setHeader("Access-Control-Allow-Headers",
                    "Authorization, Content-Type, X-Lang, X-Expo-Event, X-Expo-Timestamp, X-Expo-Signature");
            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return true;
        }
        if (!isJspMethod(method)) {
            response.setHeader("Allow", METHODS);
            error(request, response, 405, "methodNotAllowed", "Use GET or POST for the ExpoConnect API.");
            return true;
        }
        if (backend == null) {
            error(request, response, 503, "expoBackendNotConfigured", "ExpoConnect is not configured.");
            return true;
        }
        return false;
    }

    /*
     * ========================================================================
     * BACKEND TARGET RESOLUTION - resolveBackendTarget(...)
     * ========================================================================
     * Input:  The configured backend, route selection, and raw query string.
     * Output: The backend URI, or null after writing a bad request response.
     *
     * Responsibility: Select the backend endpoint and preserve the encoded
     * query string while rejecting malformed URLs.
     * ========================================================================
     */
    private URI resolveBackendTarget(HttpServletRequest request, HttpServletResponse response,
            boolean callback) throws IOException {
        String query = request.getQueryString();
        try {
            URI endpoint = backend.resolve(callback ? CALLBACK : API);
            URI target = query == null ? endpoint : URI.create(endpoint.toASCIIString() + "?" + query);
            if (target.getRawFragment() != null) {
                throw new IllegalArgumentException("Unexpected request fragment.");
            }
            return target;
        } catch (IllegalArgumentException invalid) {
            error(request, response, 400, "invalidRequest", "Invalid query string.");
            return null;
        }
    }

    /*
     * ========================================================================
     * BACKEND REQUEST AND RESPONSE - exchangeWithBackend(...)
     * ========================================================================
     * Input:  A request, its validated backend URI, method, and route selection.
     * Output: The backend status, headers, and body or a gateway error.
     *
     * Responsibility: Stream the request and response, release the connection,
     * and map connection failures to the gateway responses clients expect.
     * ========================================================================
     */
    private void exchangeWithBackend(HttpServletRequest request, HttpServletResponse response,
            String method, URI target, boolean callback, RequestTiming timing) throws IOException {
        try {
            RequestBuilder upstream = RequestBuilder.create(method).setUri(target);
            copyRequestHeaders(request, upstream, callback);
            if (timing != null) {
                upstream.setHeader(REQUEST_ID, timing.id);
                timing.upstreamStart = System.nanoTime();
            }
            try (InputStream body = "POST".equals(method) ? request.getInputStream() : null) {
                if (body != null) {
                    upstream.setEntity(new InputStreamEntity(body, request.getContentLength()));
                }
                try (CloseableHttpResponse answer = client.execute(upstream.build())) {
                    if (timing != null) {
                        timing.upstreamHeaders = System.nanoTime();
                    }
                    forwardResponse(request, response, answer);
                }
            }
        } catch (ConnectionPoolTimeoutException busy) {
            upstreamError(request, response, timing, 503, "expoBackendBusy", "ExpoConnect connections are busy. Try again shortly.");
        } catch (ConnectTimeoutException | SocketTimeoutException timeout) {
            upstreamError(request, response, timing, 504, "expoBackendTimeout", "ExpoConnect took too long to respond.");
        } catch (IOException failure) {
            upstreamError(request, response, timing, 502, "expoBackendUnavailable", "Could not reach ExpoConnect.");
        } finally {
            if (timing != null && timing.upstreamStart != 0) {
                timing.upstreamEnd = System.nanoTime();
            }
        }
    }

    /*
     * ========================================================================
     * STEP_LEVEL_HELPER_FUNCTIONS
     * ========================================================================
     *
     * backendDirectory(...)    - Validate and normalize the backend base URL.
     * isJspMethod(...)          - Identify methods Tomcat dispatches to JSPs.
     * copyRequestHeaders(...)   - Forward allowed headers and callback state.
     * forwardResponse(...)      - Relay the backend status, headers, and body.
     * stateCookie(...)          - Use the public path for the Google state cookie.
     * addCommonHeaders(...)     - Set the standard headers on gateway responses.
     * upstreamError(...)        - Write a backend failure before output commits.
     * error(...)                - Write the status and JSON for a gateway error.
     * ========================================================================
     */
    private static URI backendDirectory(String value) {
        URI uri = URI.create(value);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Expected the HTTP(S) address of the backend application.");
        }
        return URI.create(value.endsWith("/") ? value : value + "/");
    }

    static boolean isJspMethod(String method) {
        return "GET".equals(method) || "HEAD".equals(method) || "POST".equals(method);
    }

    private static void copyRequestHeaders(HttpServletRequest request, RequestBuilder upstream, boolean callback) {
        for (String name : REQUEST_HEADERS) {
            String value = request.getHeader(name);
            if (value != null) {
                upstream.setHeader(name, value);
            }
        }
        // The container resolves the peer address. Do not pass the browser's forwarded headers or LSApi cookies.
        upstream.setHeader("X-Forwarded-For", request.getRemoteAddr());
        Cookie[] cookies = callback ? request.getCookies() : null;
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (STATE_COOKIE.equals(cookie.getName())) {
                    upstream.setHeader("Cookie", STATE_COOKIE + "=" + cookie.getValue());
                    break;
                }
            }
        }
    }

    private static void forwardResponse(HttpServletRequest request, HttpServletResponse response,
            CloseableHttpResponse answer) throws IOException {
        int status = answer.getStatusLine().getStatusCode();
        if (status < 200 || status > 599) {
            throw new IOException("Invalid ExpoConnect response status.");
        }
        response.setStatus(status);
        for (Header header : answer.getAllHeaders()) {
            String name = header.getName().toLowerCase(Locale.ROOT);
            String value = header.getValue();
            if (RESPONSE_HEADERS.contains(name)) {
                response.setHeader(name, value);
            } else if ("set-cookie".equals(name) && value.startsWith(STATE_COOKIE + "=")) {
                response.addHeader(name, stateCookie(value, request));
            }
        }
        HttpEntity body = answer.getEntity();
        if ("HEAD".equals(request.getMethod()) || body == null) {
            return;
        }
        try (InputStream stream = body.getContent()) {
            stream.transferTo(response.getOutputStream());
        }
    }

    private static String stateCookie(String value, HttpServletRequest request) {
        String[] parts = value.split(";");
        StringBuilder cookie = new StringBuilder(parts[0])
                .append("; Path=").append(request.getContextPath()).append("/expoconnect/");
        boolean secure = request.isSecure();
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            String name = attribute.split("=", 2)[0].trim().toLowerCase(Locale.ROOT);
            if ("secure".equals(name)) {
                secure = true;
            } else if (!"path".equals(name) && !"domain".equals(name)) {
                cookie.append("; ").append(attribute);
            }
        }
        if (secure) {
            cookie.append("; Secure");
        }
        return cookie.toString();
    }

    private static void addCommonHeaders(HttpServletResponse response) {
        response.setHeader("Access-Control-Allow-Origin", "*");
        response.setHeader("Access-Control-Expose-Headers", "Content-Disposition, Retry-After");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("X-Content-Type-Options", "nosniff");
    }

    private static void upstreamError(HttpServletRequest request, HttpServletResponse response, RequestTiming timing, int status,
            String code, String message) throws IOException {
        if (response.isCommitted()) {
            throw new IOException("ExpoConnect response was interrupted.");
        }
        response.reset();
        addCommonHeaders(response);
        if (timing != null) {
            timing.addHeaders(response);
        }
        error(request, response, status, code, message);
    }

    private static final class RequestTiming {
        final String id = UUID.randomUUID().toString();
        final long started = System.nanoTime();
        long upstreamStart;
        long upstreamHeaders;
        long upstreamEnd;

        void addHeaders(HttpServletResponse response) {
            response.setHeader(REQUEST_ID, id);
            response.setHeader("Access-Control-Expose-Headers", "Content-Disposition, Retry-After, " + REQUEST_ID);
        }

        void log(String method, int status) {
            LOG.info(() -> "expo_perf gateway id=" + id + " method=" + method + " status=" + status
                    + " total_us=" + micros(started, System.nanoTime())
                    + " upstream_headers_us=" + micros(upstreamStart, upstreamHeaders)
                    + " upstream_total_us=" + micros(upstreamStart, upstreamEnd));
        }

        private static long micros(long start, long end) {
            return end == 0 ? 0 : TimeUnit.NANOSECONDS.toMicros(end - start);
        }
    }

    private static void error(HttpServletRequest request, HttpServletResponse response, int status,
            String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json; charset=UTF-8");
        if (!"HEAD".equals(request.getMethod())) {
            String json = "{\"status\":\"error\",\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}";
            response.getOutputStream().write(json.getBytes(StandardCharsets.UTF_8));
        }
    }
}
