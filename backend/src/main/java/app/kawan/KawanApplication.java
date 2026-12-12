package app.kawan;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class KawanApplication {
    public static void main(String[] args) {
        SpringApplication.run(KawanApplication.class, args);
    }
}
