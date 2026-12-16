// Where the pages find the ExpoConnect API (ExpoConnect.jsp on Tomcat).
//
// - Pages served by Tomcat (http://…/expoconnect/index.html): leave EXPO_API empty: the API next to the pages is used.
// - Pages hosted somewhere else (e.g. S3, sent to a client as a link): set EXPO_API to the API's full address,
//   e.g. 'https://api.leadspotting.com/expoconnect/ExpoConnect.jsp'.
// - Pages opened straight from disk (file://): EXPO_API_FROM_DISK is used (a Tomcat running on this computer).
//
// Any page also accepts ?Api=<address> (only http://localhost or https://*.leadspotting.com); the browser remembers it.
var EXPO_API = '';
var EXPO_API_FROM_DISK = 'http://localhost:8080/lsapi-expo/expoconnect/ExpoConnect.jsp';
