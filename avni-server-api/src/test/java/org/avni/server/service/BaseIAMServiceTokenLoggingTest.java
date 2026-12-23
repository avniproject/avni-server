package org.avni.server.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.auth0.jwk.SigningKeyNotFoundException;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.TokenExpiredException;
import com.auth0.jwt.interfaces.Verification;
import com.sun.net.httpserver.HttpServer;
import org.avni.server.dao.UserRepository;
import org.avni.server.domain.accessControl.AvniNoUserSessionException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;

public class BaseIAMServiceTokenLoggingTest {
    private static final String USERNAME_FIELD = "cognito:username";
    private static final String ISSUER = "https://issuer.test";
    private static final String AUDIENCE = "avni-client";
    private static final String KID = "kid-1";
    private static final String USERNAME = "leak-check@org";

    private HttpServer keyServer;
    private String jwksUrl;
    private RSAPrivateKey privateKey;
    private RSAPublicKey publicKey;
    private ListAppender<ILoggingEvent> logs;
    private Logger serviceLogger;

    @Before
    public void setup() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        privateKey = (RSAPrivateKey) keyPair.getPrivate();
        publicKey = (RSAPublicKey) keyPair.getPublic();

        byte[] jwks = jwksJson().getBytes(StandardCharsets.UTF_8);
        keyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keyServer.createContext("/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            exchange.getResponseBody().write(jwks);
            exchange.close();
        });
        keyServer.start();
        jwksUrl = "http://127.0.0.1:" + keyServer.getAddress().getPort() + "/jwks.json";

        serviceLogger = (Logger) LoggerFactory.getLogger(BaseIAMService.class);
        logs = new ListAppender<>();
        logs.start();
        serviceLogger.addAppender(logs);
    }

    @After
    public void tearDown() {
        serviceLogger.detachAppender(logs);
        keyServer.stop(0);
    }

    private String jwksJson() {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String n = encoder.encodeToString(unsigned(publicKey.getModulus().toByteArray()));
        String e = encoder.encodeToString(unsigned(publicKey.getPublicExponent().toByteArray()));
        return String.format("{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"%s\",\"use\":\"sig\",\"alg\":\"RS256\",\"n\":\"%s\",\"e\":\"%s\"}]}", KID, n, e);
    }

    private static byte[] unsigned(byte[] bytes) {
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    private BaseIAMService service(String jwkProviderUrl) {
        return new BaseIAMService(mock(UserRepository.class)) {
            @Override protected String getUserUuidField() { return "custom:userUUID"; }
            @Override protected String getUsernameField() { return USERNAME_FIELD; }
            @Override protected void addClaim(Verification verification) { }
            @Override protected String getAudience() { return AUDIENCE; }
            @Override protected String getJwkProviderUrl() { return jwkProviderUrl; }
            @Override protected String getIssuer() { return ISSUER; }
            @Override public void logConfiguration() { }
            @Override public String generateTokenForUser(String username, String password) { return null; }
        };
    }

    private String token(String audience, Date expiresAt) {
        return JWT.create()
                .withKeyId(KID)
                .withIssuer(ISSUER)
                .withAudience(audience)
                .withClaim(USERNAME_FIELD, USERNAME)
                .withExpiresAt(expiresAt)
                .sign(Algorithm.RSA256(publicKey, privateKey));
    }

    private Date hoursFromNow(int hours) {
        return new Date(System.currentTimeMillis() + hours * 3600_000L);
    }

    private List<String> loggedText() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : logs.list) {
            StringBuilder line = new StringBuilder(event.getFormattedMessage());
            for (IThrowableProxy t = event.getThrowableProxy(); t != null; t = t.getCause()) {
                line.append(" | ").append(t.getClassName()).append(": ").append(t.getMessage());
            }
            lines.add(line.toString());
        }
        return lines;
    }

    private void assertTokenNotLogged(String token) {
        String signature = token.substring(token.lastIndexOf('.') + 1);
        for (String line : loggedText()) {
            assertThat(line, not(containsString(token)));
            assertThat(line, not(containsString(signature)));
        }
    }

    @Test
    public void aValidTokenIsAcceptedAndNothingIsLogged() throws Exception {
        String token = token(AUDIENCE, hoursFromNow(1));
        assertThat(service(jwksUrl).verifyAndDecodeToken(token).getClaim(USERNAME_FIELD).asString(), is(USERNAME));
        assertThat(loggedText(), is(empty()));
    }

    @Test
    public void anExpiredTokenLogsTheUserNotTheToken() throws Exception {
        String token = token(AUDIENCE, hoursFromNow(-2));
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected TokenExpiredException");
        } catch (TokenExpiredException expected) {
        }
        assertThat(loggedText(), contains(containsString("Token expired, claiming user " + USERNAME)));
        assertTokenNotLogged(token);
    }

    @Test
    public void aTokenThatFailsVerificationLogsTheUserNotTheToken() throws Exception {
        String token = token("some-other-client", hoursFromNow(1));
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected RuntimeException");
        } catch (RuntimeException expected) {
        }
        assertThat(loggedText(), contains(containsString("Could not verify token claiming user " + USERNAME)));
        assertTokenNotLogged(token);
    }

    @Test
    public void aTokenWithABadSignatureLogsTheUserNotTheToken() throws Exception {
        String good = token(AUDIENCE, hoursFromNow(1));
        String token = good.substring(0, good.lastIndexOf('.') + 1) + "AAAA" + good.substring(good.lastIndexOf('.') + 5);
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected RuntimeException");
        } catch (RuntimeException expected) {
        }
        assertThat(loggedText(), contains(containsString("Could not verify token claiming user " + USERNAME)));
        assertTokenNotLogged(token);
    }

    @Test
    public void somethingThatIsNotATokenIsNotLogged() throws Exception {
        String token = "not-a-jwt-secretvalue123";
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected AvniNoUserSessionException");
        } catch (AvniNoUserSessionException expected) {
        }
        assertThat(loggedText(), contains(containsString("Could not decode token")));
        for (String line : loggedText()) assertThat(line, not(containsString("secretvalue123")));
    }

    @Test
    public void whenTheKeyServiceCannotBeReachedTheTokenIsNotLogged() throws Exception {
        String token = token(AUDIENCE, hoursFromNow(1));
        keyServer.stop(0);
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected SigningKeyNotFoundException");
        } catch (SigningKeyNotFoundException expected) {
        }
        assertThat(loggedText(), is(empty()));
    }

    @Test
    public void aUsernameClaimCannotAddLinesToTheLog() throws Exception {
        String token = JWT.create()
                .withKeyId(KID)
                .withIssuer(ISSUER)
                .withAudience("some-other-client")
                .withClaim(USERNAME_FIELD, "x\r\n2026-12-10 INFO fake line User: admin@org")
                .withExpiresAt(hoursFromNow(1))
                .sign(Algorithm.RSA256(publicKey, privateKey));
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected RuntimeException");
        } catch (RuntimeException expected) {
        }
        assertThat(logs.list.get(0).getFormattedMessage(), is("Could not verify token claiming user x??2026-12-10 INFO fake line User: admin@org"));
    }

    @Test
    public void aTokenWithNoUsernameClaimSaysSo() throws Exception {
        String token = JWT.create()
                .withKeyId(KID)
                .withIssuer(ISSUER)
                .withAudience(AUDIENCE)
                .withExpiresAt(hoursFromNow(-2))
                .sign(Algorithm.RSA256(publicKey, privateKey));
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected TokenExpiredException");
        } catch (TokenExpiredException expected) {
        }
        assertThat(loggedText(), contains("Token expired, claiming user <no username claim>"));
    }

    @Test
    public void unicodeLineBreaksInTheUsernameClaimAreReplacedToo() throws Exception {
        String token = JWT.create()
                .withKeyId(KID)
                .withIssuer(ISSUER)
                .withAudience("some-other-client")
                .withClaim(USERNAME_FIELD, "a\u0085b\u2028c\u2029d")
                .withExpiresAt(hoursFromNow(1))
                .sign(Algorithm.RSA256(publicKey, privateKey));
        try {
            service(jwksUrl).verifyAndDecodeToken(token);
            fail("expected RuntimeException");
        } catch (RuntimeException expected) {
        }
        assertThat(logs.list.get(0).getFormattedMessage(), is("Could not verify token claiming user a?b?c?d"));
    }
}
