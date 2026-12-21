package com.forgecore.app.auth;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.*;
import java.security.interfaces.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
@Service
public class JwtService {
  private final JwtEncoder encoder;
  private final JwtDecoder decoder;
  private final String issuer;
  public JwtService(@Value("${forgecore.security.jwt.issuer:forgecore-local}") String issuer) {
    this.issuer = issuer;
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048);
      KeyPair pair = generator.generateKeyPair();
      com.nimbusds.jose.jwk.RSAKey key = new com.nimbusds.jose.jwk.RSAKey.Builder((RSAPublicKey) pair.getPublic()).privateKey((RSAPrivateKey) pair.getPrivate()).keyID("forgecore-local").build();
      this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new com.nimbusds.jose.jwk.JWKSet(key)));
      NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) pair.getPublic()).build(); decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer)); this.decoder = decoder;
    } catch (Exception ex) { throw new IllegalStateException("Cannot initialize local JWT keys", ex); }
  }
  public String issueAccessToken(LoginUser user) {
    Instant now = Instant.now();
    JwtClaimsSet claims = JwtClaimsSet.builder().issuer(issuer).issuedAt(now).expiresAt(now.plus(15, ChronoUnit.MINUTES)).subject(user.userId().toString()).claim("org_id", user.organizationId().toString()).claim("username", user.username()).claim("display_name", user.displayName()).claim("roles", user.roles()).build();
    return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
  }
  public JwtDecoder decoder() { return decoder; }
}
