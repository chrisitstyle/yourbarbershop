package pl.barbershopproject.barbershop.config;

import org.springframework.core.env.Environment;

/** An explicit, exclusive environment. Spring default profiles never authorize a launch. */
enum EnvironmentProfile {
    DEV("dev"), PROD("prod"), TEST("test"), INTEGRATION_TEST("integration-test");

    private final String name;

    EnvironmentProfile(String name) {
        this.name = name;
    }

    boolean isSoleProfile(Environment environment) {
        String[] active = environment.getActiveProfiles();
        return active.length == 1 && name.equals(active[0]);
    }

    boolean isTest() {
        return this == TEST || this == INTEGRATION_TEST;
    }

    /**
     * Resolves the sole explicit profile. Each initializer decides which profiles it permits.
     *
     * @param environment effective Spring environment after profile activation
     * @return the active dev, prod, test or integration-test profile
     * @throws IllegalStateException if no profile, multiple profiles or an unknown profile is active
     */
    static EnvironmentProfile require(Environment environment) {
        String[] active = environment.getActiveProfiles();
        if (active.length == 0) {
            throw new IllegalStateException("No active profile. Set SPRING_PROFILES_ACTIVE to dev or prod.");
        }
        if (active.length > 1) {
            throw new IllegalStateException("Conflicting profiles. Activate exactly one environment profile.");
        }
        for (var profile : values()) {
            if (profile.name.equals(active[0])) {
                return profile;
            }
        }
        throw new IllegalStateException("Unknown profile. Use dev or prod for the application, test or integration-test for tests.");
    }
}
