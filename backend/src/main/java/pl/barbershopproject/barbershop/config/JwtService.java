package pl.barbershopproject.barbershop.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.WeakKeyException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.PropertySource;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import pl.barbershopproject.barbershop.security.UserPrincipal;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

@Service
@EnableConfigurationProperties(JwtProperties.class)
@PropertySource("classpath:jwt.properties")
public class JwtService {

    private final Clock clock;

    private final JwtProperties jwtProperties;
    private final SecretKey signingKey;

    public JwtService(Clock clock, JwtProperties jwtProperties) {
        this.clock = clock;
        this.jwtProperties = jwtProperties;
        try {
            this.signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtProperties.signingSecret()));
        } catch (DecodingException | WeakKeyException exception) {
            throw new IllegalArgumentException("JWT_SECRET_KEY must be a Base64-encoded key of at least 256 bits");
        }
    }

    public String generateAccessToken(UserPrincipal principal) {
        Map<String, Object> extraClaims = new HashMap<>();

        extraClaims.put("role", principal.role().toString());
        extraClaims.put("id", principal.userId());

        return generateAccessToken(extraClaims, principal);
    }

    public String generateAccessToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        final Instant now = clock.instant();
        final Instant expiry = now.plus(jwtProperties.accessTokenLifetime());

        return Jwts.builder()
                .claims(extraClaims)
                .subject(userDetails.getUsername())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }


    @Deprecated
    public String generateToken(UserPrincipal principal) {
        Map<String, Object> extraClaims = new HashMap<>();

        extraClaims.put("role", principal.role().toString());
        extraClaims.put("id", principal.userId());

        return generateToken(extraClaims, principal);
    }

    public String generateToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        final Instant now = clock.instant();
        final Instant expiry = now.plus(jwtProperties.tokenLifetime());

        return Jwts.builder()
                .claims(extraClaims)
                .subject(userDetails.getUsername())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .clock(() -> Date.from(clock.instant()))
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public String extractUserName(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    public boolean isTokenExpired(String token) {
        return extractExpiration(token).before(Date.from(clock.instant()));
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final String userName = extractUserName(token);
        return userName.equals(userDetails.getUsername()) && !isTokenExpired(token);
    }
}
