package pl.barbershopproject.barbershop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.resilience.annotation.EnableResilientMethods;
import org.springframework.scheduling.annotation.EnableAsync;
import pl.barbershopproject.barbershop.config.StartupConfigurationInitializer;

@SpringBootApplication
@EnableAsync
@EnableResilientMethods
public class BarbershopApplication {

    /** Every executable launch uses the runtime policy, regardless of the supplied profiles. */
    static void main(String[] args) {
        var application = new SpringApplication(BarbershopApplication.class);
        application.addInitializers(new StartupConfigurationInitializer());
        application.run(args);
    }
}
