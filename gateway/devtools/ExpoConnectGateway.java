import java.nio.file.Files;

import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.scan.StandardJarScanner;
import org.apache.tomcat.util.scan.StandardJarScanFilter;

/** Runs the built ExpoConnect gateway on the workstation's Tomcat 9. */
class ExpoConnectGateway {
    public static void main(String[] args) throws Exception {
        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(Files.createTempDirectory("lsapi-expo").toString());
        tomcat.setPort(8080);
        tomcat.getConnector().setProperty("address", "127.0.0.1");

        var app = tomcat.addWebapp("/lsapi-expo", args[0]);
        var scanner = new StandardJarScanner();
        scanner.setScanClassPath(false);
        scanner.setScanManifest(false);
        var filter = new StandardJarScanFilter();
        filter.setTldSkip("*");
        filter.setPluggabilitySkip("*");
        scanner.setJarScanFilter(filter);
        app.setJarScanner(scanner);

        try {
            tomcat.start();
            if (!app.getState().isAvailable()) {
                throw new IllegalStateException("The LSApi gateway did not start.");
            }
            tomcat.getServer().await();
        } finally {
            tomcat.stop();
            tomcat.destroy();
        }
    }
}
