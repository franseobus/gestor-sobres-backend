package com.example.demo.seguridad;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

@Service
public class JwtService {

  public static final String EMISOR = "expense-manager";
  public static final String CLAIM_USUARIO_ID = "usuarioId";

  private final JwtEncoder jwtEncoder;
  private final Clock reloj;
  private final long expirationSeconds;

  public JwtService(
      @Value("${app.jwt.secret}") String secret,
      @Value("${app.jwt.expiration-seconds:900}") long expirationSeconds,
      Clock reloj) {
    this.reloj = reloj;

    byte[] keyBytes = java.util.Base64.getDecoder().decode(secret);

    SecretKey key = new SecretKeySpec(keyBytes, "HmacSHA256");

    this.jwtEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(key.getEncoded()));

    this.expirationSeconds = expirationSeconds;
  }

  public String generarToken(Long usuarioId, String email) {

    Instant ahora = reloj.instant();

    JwtClaimsSet claims =
        JwtClaimsSet.builder()
            .issuer(EMISOR)
            .subject(email)
            .issuedAt(ahora)
            .expiresAt(ahora.plus(expirationSeconds, ChronoUnit.SECONDS))
            .claim(CLAIM_USUARIO_ID, usuarioId)
            .build();

    return jwtEncoder
        .encode(
            JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader.with(MacAlgorithm.HS256).build(),
                claims))
        .getTokenValue();
  }
}
