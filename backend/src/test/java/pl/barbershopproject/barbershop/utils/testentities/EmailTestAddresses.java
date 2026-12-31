package pl.barbershopproject.barbershop.utils.testentities;

/** Builds syntactically valid test addresses without exceeding local-part or DNS label limits. */
public final class EmailTestAddresses {

    private EmailTestAddresses() {
    }

    /**
     * @param length requested ASCII address length between 13 and 255
     * @return an address under the reserved example.com domain
     */
    public static String email(int length) {
        if (length < 13 || length > 255) {
            throw new IllegalArgumentException("Expected a length between 13 and 255");
        }

        String domain = "example.com";
        int localLength = length - domain.length() - 1;
        while (localLength > 64) {
            domain = "b".repeat(60) + "." + domain;
            localLength -= 61;
        }
        return "a".repeat(localLength) + "@" + domain;
    }
}
