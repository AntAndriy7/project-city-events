package com.cityevents;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class CityEventsApplication {

    public static void main(String[] args) {
        // Set a stable JVM time zone before JDBC opens any connections.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(CityEventsApplication.class, args);
    }
}
