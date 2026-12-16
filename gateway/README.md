# ExpoConnect gateway

The gateway serves the two public ExpoConnect JSP routes on Tomcat 9. It forwards requests to the ExpoConnect backend on Tomcat 10.1.

Use Java 17 and Maven. Run `mvn package` from this directory. The package is `target/lsapi-expo.war`. Deploy it in Tomcat 9 and set `EXPOCONNECT_BACKEND_URL` to the private backend base URL, ending in `/expoconnect/`.

On Windows, set `CATALINA_HOME` to your Tomcat 9 installation and run `devtools/Start-ExpoConnectGateway.ps1`. The local launcher listens on port 8080 and forwards to `http://127.0.0.1:8081/expoconnect/`.

See the [setup guide](../SETUP.md) and [staging checks](docs/staging.md).
