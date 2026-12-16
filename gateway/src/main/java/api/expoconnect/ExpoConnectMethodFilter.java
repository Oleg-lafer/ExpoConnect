/*
 * TOP LEVEL WORKFLOW:
 *
 * doFilter(request, response, chain)
 *        |
 *        +--> GET, HEAD, or POST --> continue to the ExpoConnect JSP
 *        |
 *        +--> other methods     --> dispatch to the gateway servlet
 */
package api.expoconnect;

import java.io.IOException;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;

/** Sends preflight and unsupported methods to the gateway before Tomcat handles them as JSP requests. */
public final class ExpoConnectMethodFilter implements Filter {
    @Override
    public void init(FilterConfig config) {
    }

    @Override
    public void destroy() {
    }

    /*
     * ========================================================================
     * TOP_LEVEL_WORKFLOW_FUNCTIONS
     * ========================================================================
     */

    /*
     * ========================================================================
     * APPLICATION ENTRY POINT
     * WORKFLOW ORCHESTRATION - doFilter(...)
     * ========================================================================
     * Input:  An ExpoConnect request, its response, and the Tomcat filter chain.
     * Output: A dispatch to the JSP or directly to the gateway servlet.
     *
     * Responsibility: Choose the dispatch path so the gateway can answer
     * preflight and unsupported methods before Tomcat handles the JSP.
     * ========================================================================
     */
    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest http = (HttpServletRequest) request;
        if (ExpoConnectServlet.isJspMethod(http.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        request.getServletContext().getNamedDispatcher("ExpoConnect").forward(request, response);
    }

    /*
     * ========================================================================
     * STEP_LEVEL_HELPER_FUNCTIONS
     * ========================================================================
     *
     * ExpoConnectServlet.isJspMethod(...) - Check whether the JSP can run.
     * FilterChain.doFilter(...)           - Continue to the configured JSP.
     * RequestDispatcher.forward(...)      - Dispatch to the gateway by name.
     * ========================================================================
     */
}
