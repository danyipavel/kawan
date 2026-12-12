package app.kawan.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class TestSupportConfig {
    @Bean @Primary MutableClock mutableClock() { return new MutableClock(); }
    @Bean @Primary RecordingMailer recordingMailer() { return new RecordingMailer(); }
}
