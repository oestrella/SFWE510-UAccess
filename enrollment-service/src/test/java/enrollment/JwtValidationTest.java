package enrollment;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;

// Check signed tokens with test keys instead of real account credentials
class JwtValidationTest {
    // Use temporary keys and a local server to test real token validation
    @Test
    void validatesSignatureIssuerAudienceExpiryAndSubject() throws Exception {
        RSAKey key = new RSAKeyGenerator(2048).keyID("test-key").generate();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/keys",
                exchange -> {
                    byte[] body =
                            new JWKSet(key.toPublicJWK())
                                    .toString()
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        try {
            var decoder =
                    new ApiSecurity()
                            .jwtDecoder(
                                    "https://issuer.example.test",
                                    "http://127.0.0.1:" + server.getAddress().getPort() + "/keys");
            assertEquals(
                    "student-one",
                    decoder.decode(
                                    token(
                                            key,
                                            "https://issuer.example.test",
                                            "uaccess-api",
                                            "student-one",
                                            300))
                            .getSubject());
            assertThrows(
                    JwtException.class,
                    () ->
                            decoder.decode(
                                    token(
                                            key,
                                            "https://wrong.example.test",
                                            "uaccess-api",
                                            "student-one",
                                            300)));
            assertThrows(
                    JwtException.class,
                    () ->
                            decoder.decode(
                                    token(
                                            key,
                                            "https://issuer.example.test",
                                            "other-api",
                                            "student-one",
                                            300)));
            assertThrows(
                    JwtException.class,
                    () ->
                            decoder.decode(
                                    token(
                                            key,
                                            "https://issuer.example.test",
                                            "uaccess-api",
                                            null,
                                            300)));
            assertThrows(
                    JwtException.class,
                    () ->
                            decoder.decode(
                                    token(
                                            key,
                                            "https://issuer.example.test",
                                            "uaccess-api",
                                            "student-one",
                                            -120)));
            RSAKey otherKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
            assertThrows(
                    JwtException.class,
                    () ->
                            decoder.decode(
                                    token(
                                            otherKey,
                                            "https://issuer.example.test",
                                            "uaccess-api",
                                            "student-one",
                                            300)));
        } finally {
            server.stop(0);
        }
    }


    // Sign a test token with the claims chosen by the test
    private String token(RSAKey key, String issuer, String audience, String subject, int expiresIn)
            throws Exception {
        var claims =
                new JWTClaimsSet.Builder()
                        .issuer(issuer)
                        .audience(audience)
                        .subject(subject)
                        .issueTime(Date.from(Instant.now().minusSeconds(200)))
                        .expirationTime(Date.from(Instant.now().plusSeconds(expiresIn)))
                        .build();
        var signed =
                new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                        claims);
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }
}
