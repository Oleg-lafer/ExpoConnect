<%--
    TOP LEVEL WORKFLOW:

    google-callback.jsp(request, response)
           |
           v
    Clear the JSP content type
           |
           v
    Forward to the ExpoConnect gateway servlet

    ========================================================================
    TOP_LEVEL_WORKFLOW_FUNCTIONS
    ========================================================================

    ========================================================================
    APPLICATION ENTRY POINT
    WORKFLOW ORCHESTRATION - google-callback.jsp
    ========================================================================
    Input:  The browser request returning from Google.
    Output: The callback response produced by the gateway servlet.

    Responsibility: Hand off the callback on its original request path so
    the gateway selects the Google route and relays its redirect and cookie.
    ========================================================================

    ========================================================================
    STEP_LEVEL_HELPER_FUNCTIONS
    ========================================================================

    response.setContentType(null) - Clear the JSP default media type.
    RequestDispatcher.forward(...) - Run the named gateway with this request.
    ========================================================================
--%><%@ page session="false" pageEncoding="UTF-8" trimDirectiveWhitespaces="true" %><%
    response.setContentType(null);
    application.getNamedDispatcher("ExpoConnect").forward(request, response);
%>
