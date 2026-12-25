package app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

@SpringBootApplication
public class Application {
    public static void main(String[] args) {
        var context = (ServletWebServerApplicationContext) SpringApplication.run(Application.class, args);
        System.out.println("READY http://127.0.0.1:" + context.getWebServer().getPort() + "/");
        if (Boolean.getBoolean("bonus.launcher")) {
            // The launcher owns this pipe. EOF also closes the database if the launcher exits.
            try { System.in.read(); } catch (java.io.IOException ignored) { }
            context.close();
        }
    }
}
