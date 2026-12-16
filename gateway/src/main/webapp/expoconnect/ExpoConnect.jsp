<%--
    TOP LEVEL WORKFLOW:

    ExpoConnect.jsp(request, response)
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
    WORKFLOW ORCHESTRATION - ExpoConnect.jsp
    ========================================================================
    Input:  A request to the public ExpoConnect command URL.
    Output: The response produced by the gateway servlet.

    Responsibility: Hand off the command request so the gateway can use the
    media type for the actual response, including JSON and downloads.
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
