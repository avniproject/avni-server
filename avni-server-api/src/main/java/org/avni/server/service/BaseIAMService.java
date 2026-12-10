package org.avni.server.service;

import com.auth0.jwk.*;
import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTDecodeException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.exceptions.TokenExpiredException;
import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.auth0.jwt.interfaces.Verification;
import com.google.common.base.Strings;
import org.avni.server.dao.UserRepository;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.AvniNoUserSessionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.net.MalformedURLException;
import java.net.URL;
import java.security.interfaces.RSAPublicKey;

public abstract class BaseIAMService implements IAMAuthService {
    private final Logger logger = LoggerFactory.getLogger(BaseIAMService.class);
    private final UserRepository userRepository;

    protected BaseIAMService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    private String getValueInToken(DecodedJWT jwt, String name) {
        Claim claim = jwt.getClaim(name);
        if (claim.isNull()) return null;
        return claim.asString();
    }

    @Override
    public User getUserFromToken(String token) throws SigningKeyNotFoundException {
        if (StringUtils.isEmpty(token)) return null;

        DecodedJWT jwt = verifyAndDecodeToken(token);
        if (jwt == null) return null;

        return getUserFromDecodedToken(jwt);
    }

    protected User getUserFromDecodedToken(DecodedJWT jwt) {
        String username = getValueInToken(jwt, getUsernameField());
        String userUUID = getValueInToken(jwt, getUserUuidField());
        if (Strings.isNullOrEmpty(userUUID)) {
            return userRepository.findByUsername(username);
        }
        User user = userRepository.findByUuid(userUUID);
        if (user == null) return null;
        if (username == null || !username.equals(user.getUsername())) {
            logger.error(String.format("Rejecting token: username claim '%s' does not match the user resolved from the userUUID claim ('%s'). Possible impersonation attempt.", username, user.getUsername()));
            return null;
        }
        return user;
    }

    protected DecodedJWT verifyAndDecodeToken(String token) throws SigningKeyNotFoundException {
        Jwk jwk;
        DecodedJWT unverifiedJwt = null;
        try {
            unverifiedJwt = JWT.decode(token);
            JwkProvider provider = new GuavaCachedJwkProvider(new UrlJwkProvider(new URL(getJwkProviderUrl())));
            jwk = provider.get(unverifiedJwt.getKeyId());
        } catch (MalformedURLException e) {
            logger.error("Check the settings for public key " + getIssuer(), e);
            throw new RuntimeException(e);
        } catch (SigningKeyNotFoundException signingKeyNotFoundException) {
            throw signingKeyNotFoundException;
        } catch (JwkException e) {
            logger.error(String.format("Could not get public key for key id %s in the token claiming user %s", forLog(unverifiedJwt.getKeyId()), claimedUsername(unverifiedJwt)), e);
            throw new RuntimeException(e);
        }
        catch (JWTDecodeException e) {
            logger.error("Could not decode token: it is not a valid JWT", e);
            throw new AvniNoUserSessionException(e);
        }

        try {
            RSAPublicKey publicKey = (RSAPublicKey) jwk.getPublicKey();
            Algorithm algorithm = Algorithm.RSA256(publicKey, null);
            Verification verification = JWT.require(algorithm)
                    .withIssuer(getIssuer())
                    .withAudience(getAudience())
                    .acceptLeeway(240);
            addClaim(verification);
            JWTVerifier verifier = verification.build();
            logger.trace(String.format("Verifying token for issuer: %s, token_use: id and audience: %s", this.getIssuer(), getAudience()));
            return verifier.verify(token);

        } catch (InvalidPublicKeyException e) {
            logger.error("Check the settings for public key " + getIssuer(), e);
            throw new RuntimeException(e);
        } catch (JWTDecodeException e) {
            logger.error("Could not decode token claiming user " + claimedUsername(unverifiedJwt), e);
            throw new AvniNoUserSessionException(e);
        } catch (TokenExpiredException tokenExpiredException) {
            logger.error("Token expired, claiming user " + claimedUsername(unverifiedJwt));
            throw tokenExpiredException;
        } catch (JWTVerificationException e) {
            logger.error("Could not verify token claiming user " + claimedUsername(unverifiedJwt), e);
            throw new RuntimeException(e);
        }
    }

    protected abstract String getUserUuidField();

    protected abstract String getUsernameField();

    protected abstract void addClaim(Verification verification);

    protected abstract String getAudience();

    protected abstract String getJwkProviderUrl();

    protected abstract String getIssuer();

    public abstract void logConfiguration();

    private String claimedUsername(DecodedJWT unverifiedJwt) {
        String username = getValueInToken(unverifiedJwt, getUsernameField());
        return username == null ? "<no username claim>" : forLog(username);
    }

    private static String forLog(String unverifiedValue) {
        if (unverifiedValue == null) return "<none>";
        String printable = unverifiedValue.replaceAll("[\\p{Cntrl}\\u0085\\u2028\\u2029]", "?");
        return printable.length() > 100 ? printable.substring(0, 100) + "..." : printable;
    }
}
