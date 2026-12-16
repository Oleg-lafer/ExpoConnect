package api.expoconnect;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import javax.servlet.ServletInputStream;
import javax.servlet.ServletOutputStream;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ExpoConnectServletTest {
    private static final String API = "/expoconnect/ExpoConnect.jsp";
    private static final String CALLBACK = "/expoconnect/google-callback.jsp";
    private static final String FORM = "application/x-www-form-urlencoded";

    @Test void forwardsFormBytesAndPreservesAnAuthenticationError() throws Exception {
        byte[] form = "Command=GetMe&Token=example%2Btoken&Lang=he".getBytes(StandardCharsets.UTF_8);
        AtomicReference<byte[]> received = new AtomicReference<>();
        AtomicReference<String> requestDetails = new AtomicReference<>();
        AtomicReference<String> requestId = new AtomicReference<>();
        String error = "{\"status\":\"error\",\"error\":{\"code\":\"notLoggedIn\"}}";
        HttpServer upstream = server();
        upstream.createContext("/internal/ExpoConnect.jsp", exchange -> {
            received.set(exchange.getRequestBody().readAllBytes());
            requestId.set(exchange.getRequestHeaders().getFirst("X-Expo-Request-Id"));
            requestDetails.set(String.join("|", exchange.getRequestMethod(), exchange.getRequestURI().getRawQuery(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("X-Forwarded-For"),
                    exchange.getRequestHeaders().getFirst("Authorization")));
            assertNull(exchange.getRequestHeaders().getFirst("Cookie"));
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
            reply(exchange, 401, "application/json", error.getBytes(StandardCharsets.UTF_8));
        });
        upstream.start();
        ExpoConnectServlet servlet = gateway(upstream, 4, 1_000, 5_000, true);
        try {
            Reply answer = call(servlet, "POST", API, "event=a%2Bb+c", form, -1,
                    Map.of("Content-Type", FORM, "X-Forwarded-For", "192.0.2.55", "Authorization", "Bearer example",
                            "X-Expo-Request-Id", "client-supplied"),
                    new Cookie("JSESSIONID", "unrelated"));
            assertArrayEquals(form, received.get());
            assertEquals("POST|event=a%2Bb+c|" + FORM + "|203.0.113.10|Bearer example", requestDetails.get());
            assertEquals(401, answer.status);
            assertEquals("Bearer", answer.headers.get("WWW-Authenticate"));
            assertEquals(error, answer.body.toString(StandardCharsets.UTF_8));
            assertEquals("*", answer.headers.get("Access-Control-Allow-Origin"));
            assertNotNull(requestId.get());
            assertNotEquals("client-supplied", requestId.get());
            assertEquals(requestId.get(), answer.headers.get("X-Expo-Request-Id"));
        } finally {
            servlet.destroy();
            upstream.stop(0);
        }
    }

    @Test void streamsDownloadsAndKeepsTheRetryHeader() throws Exception {
        byte[] file = { 0, 42, (byte) 255, 13, 10 };
        HttpServer upstream = server();
        upstream.createContext("/internal/ExpoConnect.jsp", exchange -> {
            if ("Command=GetLogo".equals(exchange.getRequestURI().getRawQuery())) {
                exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"logo.png\"");
                exchange.getResponseHeaders().set("Cache-Control", "private, max-age=300");
                reply(exchange, 200, "image/png", file);
            } else {
                exchange.getResponseHeaders().set("Retry-After", "15");
                reply(exchange, 429, "application/json", new byte[] { '{', '}' });
            }
        });
        upstream.start();
        ExpoConnectServlet servlet = gateway(upstream);
        try {
            Reply download = call(servlet, "GET", API, "Command=GetLogo", new byte[0], 0, Map.of());
            assertEquals(200, download.status);
            assertEquals("image/png", download.headers.get("Content-Type"));
            assertEquals("attachment; filename=\"logo.png\"", download.headers.get("Content-Disposition"));
            assertEquals("private, max-age=300", download.headers.get("Cache-Control"));
            assertArrayEquals(file, download.body.toByteArray());

            Reply limited = call(servlet, "POST", API, "Command=GetMe", new byte[0], 0, Map.of());
            assertEquals(429, limited.status);
            assertEquals("15", limited.headers.get("Retry-After"));
            assertEquals("{}", limited.body.toString(StandardCharsets.UTF_8));
        } finally {
            servlet.destroy();
            upstream.stop(0);
        }
    }

    @Test void preservesGoogleRedirectsWithThePublicCookiePath() throws Exception {
        AtomicReference<String> callbackCookie = new AtomicReference<>();
        String google = "https://accounts.google.com/o/oauth2/v2/auth?state=example";
        String frontend = "https://expo.example.com/index.html#token=example&next=home.html";
        HttpServer upstream = server();
        upstream.createContext("/internal/ExpoConnect.jsp", exchange -> {
            exchange.getResponseHeaders().set("Location", google);
            exchange.getResponseHeaders().add("Set-Cookie",
                    "expo_google_state=example; Path=/internal/; Max-Age=600; HttpOnly; SameSite=Lax");
            exchange.getResponseHeaders().add("Set-Cookie", "JSESSIONID=unexpected; Path=/");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        upstream.createContext("/internal/google-callback.jsp", exchange -> {
            callbackCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            exchange.getResponseHeaders().set("Location", frontend);
            exchange.getResponseHeaders().add("Set-Cookie",
                    "expo_google_state=; Path=/internal/; Max-Age=0; HttpOnly; SameSite=Lax");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        upstream.start();
        ExpoConnectServlet servlet = gateway(upstream);
        try {
            Reply start = call(servlet, "GET", API, "Command=SignInWithGoogle", new byte[0], 0, Map.of());
            assertEquals(302, start.status);
            assertEquals(google, start.headers.get("Location"));
            assertEquals("expo_google_state=example; Path=/LSApi/expoconnect/; Max-Age=600; HttpOnly; SameSite=Lax; Secure",
                    start.headers.get("Set-Cookie"));

            Reply finish = call(servlet, "GET", CALLBACK, "state=example&code=example", new byte[0], 0,
                    Map.of(), new Cookie("JSESSIONID", "unrelated"), new Cookie("expo_google_state", "example"));
            assertEquals("expo_google_state=example", callbackCookie.get());
            assertEquals(302, finish.status);
            assertEquals(frontend, finish.headers.get("Location"));
            assertEquals("expo_google_state=; Path=/LSApi/expoconnect/; Max-Age=0; HttpOnly; SameSite=Lax; Secure",
                    finish.headers.get("Set-Cookie"));
        } finally {
            servlet.destroy();
            upstream.stop(0);
        }
    }

    @Test void handlesPreflightEvenWhenTheBackendIsNotConfigured() throws Exception {
        ExpoConnectServlet servlet = new ExpoConnectServlet();
        try {
            Reply preflight = call(servlet, "OPTIONS", API, null, new byte[0], 0, Map.of());
            assertEquals(204, preflight.status);
            assertEquals("*", preflight.headers.get("Access-Control-Allow-Origin"));
            assertTrue(preflight.headers.get("Access-Control-Allow-Methods").contains("POST"));
            assertEquals(0, preflight.body.size());

            Reply offline = call(servlet, "GET", API, "Command=GetHealth", new byte[0], 0, Map.of());
            assertEquals(503, offline.status);
            assertTrue(offline.body.toString(StandardCharsets.UTF_8).contains("expoBackendNotConfigured"));
        } finally {
            servlet.destroy();
        }
    }

    @Test void returnsGatewayTimeoutWhenTheBackendDoesNotRespond() throws Exception {
        HttpServer upstream = server();
        CountDownLatch release = new CountDownLatch(1);
        upstream.createContext("/internal/ExpoConnect.jsp", exchange -> {
            awaitRelease(release);
            exchange.close();
        });
        upstream.start();
        ExpoConnectServlet servlet = gateway(upstream, 1, 1_000, 250, true);
        try {
            Reply answer = call(servlet, "GET", API, "Command=GetHealth", new byte[0], 0, Map.of());
            assertFailure(answer, 504, "expoBackendTimeout");
            assertNotNull(answer.headers.get("X-Expo-Request-Id"));
            assertTrue(answer.headers.get("Access-Control-Expose-Headers").contains("X-Expo-Request-Id"));
        } finally {
            release.countDown();
            servlet.destroy();
            upstream.stop(0);
        }
    }

    @Test void returnsBadGatewayWhenTheBackendCannotBeReached() throws Exception {
        HttpServer upstream = server();
        ExpoConnectServlet servlet = gateway(upstream);
        upstream.start();
        upstream.stop(0);
        try {
            Reply answer = call(servlet, "GET", API, "Command=GetHealth", new byte[0], 0, Map.of());
            assertFailure(answer, 502, "expoBackendUnavailable");
        } finally {
            servlet.destroy();
        }
    }

    @Test void returnsServiceUnavailableWhenAllConnectionsAreBusy() throws Exception {
        HttpServer upstream = server();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        upstream.createContext("/internal/ExpoConnect.jsp", exchange -> {
            entered.countDown();
            awaitRelease(release);
            reply(exchange, 200, "application/json", new byte[] { '{', '}' });
        });
        upstream.start();
        ExpoConnectServlet servlet = gateway(upstream, 1, 250, 8_000);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() ->
                    call(servlet, "GET", API, "Command=GetHealth", new byte[0], 0, Map.of()));
            assertTrue(entered.await(5, TimeUnit.SECONDS), "First request must occupy the only connection");
            Reply busy = call(servlet, "GET", API, "Command=GetHealth", new byte[0], 0, Map.of());
            assertFailure(busy, 503, "expoBackendBusy");
            release.countDown();
            assertEquals(200, first.get(5, TimeUnit.SECONDS).status);
        } finally {
            release.countDown();
            executor.shutdownNow();
            servlet.destroy();
            upstream.stop(0);
        }
    }

    private static void awaitRelease(CountDownLatch release) throws IOException {
        try {
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IOException("Test did not release the backend.");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    private static void assertFailure(Reply answer, int status, String code) {
        assertEquals(status, answer.status);
        assertEquals("*", answer.headers.get("Access-Control-Allow-Origin"));
        assertEquals("no-store", answer.headers.get("Cache-Control"));
        assertEquals("application/json; charset=UTF-8", answer.headers.get("Content-Type"));
        assertTrue(answer.body.toString(StandardCharsets.UTF_8).contains("\"code\":\"" + code + "\""));
    }

    private static HttpServer server() throws IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private static ExpoConnectServlet gateway(HttpServer upstream) {
        return gateway(upstream, 4, 1_000, 5_000);
    }

    private static ExpoConnectServlet gateway(HttpServer upstream, int connections, int poolTimeoutMs, int readTimeoutMs) {
        return gateway(upstream, connections, poolTimeoutMs, readTimeoutMs, false);
    }

    private static ExpoConnectServlet gateway(HttpServer upstream, int connections, int poolTimeoutMs, int readTimeoutMs, boolean trace) {
        URI backend = URI.create("http://127.0.0.1:" + upstream.getAddress().getPort() + "/internal/");
        return new ExpoConnectServlet(backend, connections, poolTimeoutMs, readTimeoutMs, trace);
    }

    private static void reply(HttpExchange exchange, int status, String type, byte[] data) throws IOException {
        try {
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.sendResponseHeaders(status, data.length);
            exchange.getResponseBody().write(data);
        } finally {
            exchange.close();
        }
    }

    private static Reply call(ExpoConnectServlet servlet, String method, String path, String query, byte[] payload,
            int length, Map<String, String> headers, Cookie... cookies) throws IOException {
        ByteArrayInputStream body = new ByteArrayInputStream(payload);
        HttpServletRequest request = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(), new Class<?>[] { HttpServletRequest.class },
                (proxy, invoked, args) -> {
                    switch (invoked.getName()) {
                        case "getMethod": return method;
                        case "getServletPath": return path;
                        case "getQueryString": return query;
                        case "getHeader": return headers.get((String) args[0]);
                        case "getRemoteAddr": return "203.0.113.10";
                        case "getContextPath": return "/LSApi";
                        case "getCookies": return cookies;
                        case "isSecure": return true;
                        case "getContentLength": return length;
                        case "getInputStream":
                            return new ServletInputStream() {
                                @Override public int read() { return body.read(); }
                                @Override public int read(byte[] bytes, int offset, int size) {
                                    return body.read(bytes, offset, size);
                                }
                            };
                        default: throw new AssertionError(invoked.getName());
                    }
                });
        Reply reply = new Reply();
        HttpServletResponse response = (HttpServletResponse) Proxy.newProxyInstance(
                HttpServletResponse.class.getClassLoader(), new Class<?>[] { HttpServletResponse.class },
                (proxy, invoked, args) -> {
                    switch (invoked.getName()) {
                        case "setStatus": reply.status = (int) args[0]; break;
                        case "getStatus": return reply.status;
                        case "setHeader": reply.headers.put((String) args[0], (String) args[1]); break;
                        case "addHeader": reply.headers.merge((String) args[0], (String) args[1], (a, b) -> a + "|" + b); break;
                        case "setContentType": reply.headers.put("Content-Type", (String) args[0]); break;
                        case "reset":
                            reply.status = 0;
                            reply.headers.clear();
                            reply.body.reset();
                            break;
                        case "getOutputStream":
                            return new ServletOutputStream() {
                                @Override public void write(int value) { reply.body.write(value); }
                            };
                        case "isCommitted": return false;
                        default: throw new AssertionError(invoked.getName());
                    }
                    return null;
                });
        servlet.service(request, response);
        return reply;
    }

    private static final class Reply {
        int status;
        final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
    }
}
