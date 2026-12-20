package com.vhgintelligence.auth.config;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration;
import org.springframework.util.StringUtils;

/**
 * Signing keys come only from configuration. A missing or invalid key aborts startup so the service
 * can never issue tokens it cannot later verify, and no key material is ever logged.
 */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class JwkConfig {

    private static final Logger log = LoggerFactory.getLogger(JwkConfig.class);

    @Bean
    JWKSource<SecurityContext> jwkSource(AuthProperties properties) {
        RSAKey rsaKey = parseSigningKey(properties);
        log.info("Auth signing key loaded: kid={} algorithm=RSA issuerConfigured={}",
                rsaKey.getKeyID(), StringUtils.hasText(properties.issuer()));
        return new ImmutableJWKSet<>(new JWKSet(rsaKey));
    }

    @Bean
    JwtDecoder jwtDecoder(JWKSource<SecurityContext> jwkSource) {
        return OAuth2AuthorizationServerConfiguration.jwtDecoder(jwkSource);
    }

    private static RSAKey parseSigningKey(AuthProperties properties) {
        if (!StringUtils.hasText(properties.signingKey())) {
            log.error("Startup aborted: no auth signing key configured");
            throw new IllegalStateException("No auth signing key configured. Set vhg.auth.signing-key "
                    + "(VHG_AUTH_SIGNING_KEY) to a base64 PKCS#8 RSA private key or JSON RSA private JWK.");
        }
        try {
            RSAKey parsed;
            if (properties.signingKey().trim().startsWith("{")) {
                parsed = RSAKey.parse(properties.signingKey());
            } else {
                byte[] der = Base64.getMimeDecoder().decode(properties.signingKey());
                RSAPrivateKey privateKey = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(der));
                parsed = new RSAKey.Builder(publicKeyFrom(privateKey))
                        .privateKey(privateKey)
                        .keyID(keyId(properties))
                        .build();
            }
            if (!parsed.isPrivate()) {
                throw new IllegalStateException("Signing JWK has no private key");
            }
            return parsed;
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Startup aborted: auth signing key could not be parsed");
            throw new IllegalStateException("Invalid auth signing key", ex);
        }
    }

    private static RSAPublicKey publicKeyFrom(RSAPrivateKey privateKey) throws Exception {
        // PKCS#8 RSA keys generated here are CRT keys, which carry the public exponent.
        java.security.interfaces.RSAPrivateCrtKey crt = (java.security.interfaces.RSAPrivateCrtKey) privateKey;
        return (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new java.security.spec.RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
    }

    private static String keyId(AuthProperties properties) {
        return StringUtils.hasText(properties.signingKeyId()) ? properties.signingKeyId() : "vhg-auth-1";
    }
}
