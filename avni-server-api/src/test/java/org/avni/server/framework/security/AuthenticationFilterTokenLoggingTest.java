package org.avni.server.framework.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import org.avni.server.config.IdpType;
import org.avni.server.domain.UserContext;
import org.avni.server.web.util.ErrorBodyBuilder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class AuthenticationFilterTokenLoggingTest {
    private String token;
    private String signature;

    private ListAppender<ILoggingEvent> logs;
    private Logger filterLogger;
    private AuthenticationFilter filter;

    @Before
    public void setup() throws Exception {
        token = JWT.create()
                .withClaim("preferred_username", "user@org")
                .withExpiresAt(new Date(System.currentTimeMillis() + 3600_000L))
                .sign(Algorithm.HMAC256("test-only-secret"));
        signature = token.substring(token.lastIndexOf('.') + 1);
        AuthService authService = mock(AuthService.class);
        UserContext userContext = mock(UserContext.class);
        when(userContext.getUserName()).thenReturn("user@org");
        when(userContext.getOrganisationName()).thenReturn("org");
        when(authService.authenticateByToken(anyString(), any())).thenReturn(userContext);
        filter = new AuthenticationFilter(authService, IdpType.keycloak, null, null, mock(ErrorBodyBuilder.class));

        filterLogger = (Logger) LoggerFactory.getLogger(AuthenticationFilter.class);
        logs = new ListAppender<>();
        logs.start();
        filterLogger.addAppender(logs);
    }

    @After
    public void tearDown() {
        filterLogger.detachAppender(logs);
    }

    private List<String> infoLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
    }

    @Test
    public void bothRequestLogLinesMaskTheTokenInTheLinkAndKeepTheOtherParameters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/web/subjectType");
        request.setQueryString("page=2&AUTH-TOKEN=" + token + "&size=10");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(infoLines(), contains(
                is("Received request GET /web/subjectType?page=2&AUTH-TOKEN=***&size=10"),
                startsWith("GET /web/subjectType?page=2&AUTH-TOKEN=***&size=10 Status: 200 User: user@org")));
        for (String line : infoLines()) assertThat(line, not(containsString(signature)));
    }

    @Test
    public void theAccessLogPatternLeavesOutTheQueryString() throws Exception {
        Properties properties = mainProperties();
        String pattern = properties.getProperty("server.tomcat.accesslog.pattern");

        assertThat("server.tomcat.accesslog.pattern must be set in application.properties; Tomcat's default writes the full request line", pattern, is(notNullValue()));
        assertThat(pattern, not(anyOf(containsString("%r"), containsString("%q"), equalToIgnoringCase("common"), equalToIgnoringCase("combined"))));
        assertThat(pattern, containsString("%U"));
    }

    @Test
    public void tomcatDoesNotLogTheRequestTargetOfAMalformedRequest() throws Exception {
        String level = mainProperties().getProperty("logging.level.org.apache.coyote.http11.Http11Processor");

        assertThat("Http11Processor logs a rejected request's full target, token included, at INFO", level, is(notNullValue()));
        assertThat(level.trim().toUpperCase(), is(oneOf("WARN", "ERROR", "OFF")));
    }

    private Properties mainProperties() throws Exception {
        Path mainProperties = Paths.get(System.getProperty("user.dir"), "src", "main", "resources", "application.properties");
        Properties properties = new Properties();
        try (InputStream in = new FileInputStream(mainProperties.toFile())) {
            properties.load(in);
        }
        return properties;
    }
}
