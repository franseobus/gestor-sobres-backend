package com.example.demo.seguridad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.example.demo.support.IsolatedPostgres;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jwt.JWTClaimsSet;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@IsolatedPostgres
class ContratoJwtTests {
  private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  @LocalServerPort private int puerto;
  @Value("${app.jwt.secret}") private String claveAislada;
  @Autowired private ObjectMapper json;
  @Autowired private JdbcClient jdbc;
  @Autowired private JwtDecoder decoder;
  @Autowired private JwtService jwtService;

  @Test
  void elLoginRealPermiteConsultarLosNueveControladoresYRespetaLaTitularidad() throws Exception {
    Cuenta propia = registrarYEntrar();
    Cuenta ajena = registrarYEntrar();
    assertThat(peticion("POST", "/api/sobres", propia.token(), Map.of("nombre", "Sobre propio M3")).statusCode())
        .isEqualTo(201);
    var altaAjena = peticion("POST", "/api/sobres", ajena.token(), Map.of("nombre", "Sobre ajeno M3"));
    assertThat(altaAjena.statusCode()).isEqualTo(201);
    long idAjeno = json.readTree(altaAjena.body()).path("id").longValue();

    for (String ruta : new String[] {"/api/sobres", "/api/movimientos", "/api/presupuestos/movimientos",
        "/api/presupuesto/resumen", "/api/ingresos-recurrentes", "/api/gastos-recurrentes",
        "/api/notificaciones", "/api/usuarios/me"}) {
      assertThat(peticion("GET", ruta, propia.token(), null).statusCode()).as(ruta).isEqualTo(200);
    }
    var lista = json.readTree(peticion("GET", "/api/sobres", propia.token(), null).body());
    assertThat(lista.size()).isOne();
    assertThat(lista.path(0).path("nombre").asString("")).isEqualTo("Sobre propio M3");
    long idPropio = lista.path(0).path("id").longValue();
    assertThat(peticion("GET", "/api/presupuesto/sobres/" + idPropio + "/movimientos", propia.token(), null)
        .statusCode()).isEqualTo(200);
    assertThat(peticion("GET", "/api/sobres/" + idAjeno, propia.token(), null).statusCode()).isEqualTo(404);
  }

  @Test
  void unaFirmaIncorrectaNoModificaElSobreYElLoginConservaLosErroresDeNegocio() throws Exception {
    Cuenta cuenta = registrarYEntrar();
    var alta = peticion("POST", "/api/sobres", cuenta.token(), Map.of("nombre", "Sobre original M3"));
    assertThat(alta.statusCode()).isEqualTo(201);
    long sobre = json.readTree(alta.body()).path("id").longValue();
    String ruta = "/api/sobres/" + sobre;
    String firmaIncorrecta = controlCriptografico(cuenta.id(), RechazoHttp.FIRMA_INVALIDA);
    var cambio = Map.of("nombre", "Sobre editado M3", "prioridad", 2);
    Map<String, Object> antes = jdbc.sql("SELECT * FROM sobres WHERE id = :id")
        .param("id", sobre).query().singleRow();

    assertThat(peticion("PUT", ruta, firmaIncorrecta, cambio).statusCode()).isEqualTo(401);
    assertThat(peticion("POST", "/api/presupuestos/asignaciones", firmaIncorrecta,
        Map.of("sobreId", sobre, "importe", 1)).statusCode()).isEqualTo(401);
    assertThat(jdbc.sql("SELECT * FROM sobres WHERE id = :id").param("id", sobre).query().singleRow())
        .isEqualTo(antes);

    assertThat(peticion("PUT", ruta, cuenta.token(), cambio).statusCode()).isEqualTo(200);
    assertThat(jdbc.sql("SELECT nombre FROM sobres WHERE id = :id").param("id", sobre)
        .query(String.class).single()).isEqualTo(cambio.get("nombre"));
    assertThat(peticion("POST", "/api/presupuestos/asignaciones", cuenta.token(),
        Map.of("sobreId", sobre, "importe", 1)).statusCode()).isEqualTo(409);
    assertThat(peticion("POST", "/api/presupuestos/asignaciones", cuenta.token(),
        Map.of("sobreId", sobre, "importe", 0)).statusCode()).isEqualTo(400);
  }

  @ParameterizedTest
  @ValueSource(longs = {1L, 2147483648L, Long.MAX_VALUE})
  void unIdentificadorIntegralMantieneSuPrecisionAlDecodificar(long id) {
    Jwt jwt = decoder.decode(jwtService.generarToken(id, "magnitud-m3@example.test"));
    Object valor = jwt.getClaim("usuarioId");
    assertThat(valor).as("identificador integral decodificado sin pérdida")
        .isExactlyInstanceOf(Long.class).isEqualTo(id);
  }

  @ParameterizedTest
  @ValueSource(strings = {"1", "5", "9223372036854775807"})
  void elAnalizadorDeClaimsConservaEnterosJsonExactos(String numero) throws Exception {
    Object id = leerIdentificadorJson(numero);

    assertThat(id).isExactlyInstanceOf(Long.class).isEqualTo(Long.valueOf(numero));
  }

  @ParameterizedTest
  @ValueSource(strings = {"5.0", "5e0", "5.25", "5.0000000000000001", "9223372036854775808"})
  void elAnalizadorRepresentaComoDoubleLasFormasNoAdmitidasPorElContrato(String numero) throws Exception {
    assertThat(leerIdentificadorJson(numero)).isExactlyInstanceOf(Double.class);
  }

  @Test
  void elAnalizadorPuedePerderLaFormaYLaPrecisionOriginalDelNumero() throws Exception {
    assertAll(
        () -> assertThat(leerIdentificadorJson("5.0")).isEqualTo(leerIdentificadorJson("5e0")),
        () -> assertThat(leerIdentificadorJson("5.0000000000000001")).isEqualTo(5.0d),
        () -> assertThat(leerIdentificadorJson("5.0000000000000001")).isNotEqualTo(leerIdentificadorJson("5")));
  }

  @Test
  void elJsonOriginalDistingueUsuarioIdAusenteDeUsuarioIdNulo() throws Exception {
    String ausente = "{}";
    String nulo = "{\"usuarioId\":null}";

    assertAll(
        () -> assertThat(json.readTree(ausente).has("usuarioId")).isFalse(),
        () -> assertThat(json.readTree(nulo).path("usuarioId").isNull()).isTrue(),
        () -> assertThat(JWTClaimsSet.parse(ausente).getClaims()).doesNotContainKey("usuarioId"),
        () -> assertThat(JWTClaimsSet.parse(nulo).getClaims()).containsEntry("usuarioId", null));
  }

  private Object leerIdentificadorJson(String numero) throws Exception {
    // Caracteriza el analizador de Nimbus usando únicamente JSON sintético, sin construir un JWT.
    return JWTClaimsSet.parse("{\"usuarioId\":" + numero + "}").getClaim("usuarioId");
  }

  @ParameterizedTest
  @EnumSource(RechazoHttp.class)
  void laCadenaRechazaUnaEscrituraAntesDeCambiarElEstado(RechazoHttp caso) throws Exception {
    Cuenta cuenta = registrarYEntrar();
    Map<String, Object> antes = estado();
    String token = switch (caso) {
      case SIN_TOKEN -> null;
      case MALFORMADO -> "token-no-jwt";
      case FIRMA_INVALIDA, ALGORITMO_NO_ADMITIDO, EXPIRADO, NO_VIGENTE -> controlCriptografico(cuenta.id(), caso);
    };
    var respuesta = peticion("POST", "/api/sobres", token, Map.of("nombre", "Escritura de prueba M3"));
    assertAll(
        () -> assertThat(respuesta.statusCode()).isEqualTo(401),
        () -> assertThat(estado()).isEqualTo(antes));
  }

  @ParameterizedTest
  @EnumSource(ClaimInvalido.class)
  void losValidadoresConfiguradosDebenRechazarClaimsInvalidosEnMemoria(ClaimInvalido caso) {
    var claims = new LinkedHashMap<String, Object>();
    claims.put("iss", "expense-manager");
    claims.put("exp", Instant.now().plusSeconds(600));
    claims.put("usuarioId", 1L);
    switch (caso) {
      case SIN_EXP -> claims.remove("exp");
      case SIN_ISS -> claims.remove("iss");
      case ISS_INCORRECTO -> claims.put("iss", "emisor-sintetico-distinto");
      case SIN_ID -> claims.remove("usuarioId");
      case ID_NULO -> claims.put("usuarioId", null);
      case CADENA_NUMERICA -> claims.put("usuarioId", "1");
      case BOOLEANO -> claims.put("usuarioId", true);
      case CERO -> claims.put("usuarioId", 0);
      case NEGATIVO -> claims.put("usuarioId", -1);
      case FRACCIONARIO -> claims.put("usuarioId", 1.5);
      case FUERA_DE_RANGO -> claims.put("usuarioId", BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));
    }

    // Ejercita el validador de la aplicación directamente, sin firmar este conjunto ni enviarlo por HTTP.
    var convertidos = MappedJwtClaimSetConverter.withDefaults(Map.of()).convert(claims);
    Jwt jwt = Jwt.withTokenValue("solo-validacion-local").header("alg", "HS256")
        .claims(c -> c.putAll(convertidos)).build();
    assertThat(validadorConfigurado().validate(jwt).hasErrors()).as("claim inválido: %s", caso).isTrue();
  }

  @ParameterizedTest
  @ValueSource(longs = {0L, -1L})
  void losValidadoresRechazanUnLongNoPositivo(long id) {
    Instant expiracion = Instant.now().plusSeconds(600);
    Jwt valido = Jwt.withTokenValue("solo-validacion-local").header("alg", "HS256")
        .issuer("expense-manager").expiresAt(expiracion).claim("usuarioId", 1L).build();
    Jwt noPositivo = Jwt.withTokenValue(valido.getTokenValue()).headers(h -> h.putAll(valido.getHeaders()))
        .claims(c -> c.putAll(valido.getClaims())).claim("usuarioId", id).build();

    assertThat((Object) noPositivo.getClaim("usuarioId")).isExactlyInstanceOf(Long.class).isEqualTo(id);
    var validador = validadorConfigurado();
    assertThat(validador.validate(valido).hasErrors()).isFalse();
    assertThat(validador.validate(noPositivo).hasErrors()).isTrue();
  }

  @SuppressWarnings("unchecked")
  private OAuth2TokenValidator<Jwt> validadorConfigurado() {
    return (OAuth2TokenValidator<Jwt>) ReflectionTestUtils.getField(decoder, "jwtValidator");
  }

  private String controlCriptografico(long id, RechazoHttp caso) {
    byte[] clave = Base64.getDecoder().decode(claveAislada);
    if (caso == RechazoHttp.FIRMA_INVALIDA) {
      clave[0] ^= 1;
    }
    MacAlgorithm algoritmo = caso == RechazoHttp.ALGORITMO_NO_ADMITIDO ? MacAlgorithm.HS384 : MacAlgorithm.HS256;
    if (algoritmo == MacAlgorithm.HS384 && clave.length < 48) {
      clave = Arrays.copyOf(clave, 48);
    }
    Instant ahora = Instant.now();
    var claims = JwtClaimsSet.builder().issuer("expense-manager").subject("control-m3@example.test")
        .issuedAt(ahora.minusSeconds(3600))
        .expiresAt(caso == RechazoHttp.EXPIRADO ? ahora.minusSeconds(180) : ahora.plusSeconds(1200))
        .claim("usuarioId", id);
    if (caso == RechazoHttp.NO_VIGENTE) {
      claims.notBefore(ahora.plusSeconds(180));
    }
    var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(clave, algoritmo.getName())));
    return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(algoritmo).build(), claims.build())).getTokenValue();
  }

  private Cuenta registrarYEntrar() throws Exception {
    String email = "m3-" + UUID.randomUUID() + "@example.test";
    String clave = "fixture-" + UUID.randomUUID();
    var registro = peticion("POST", "/api/usuarios/registro", null,
        Map.of("nombre", "Titular sintético M3", "email", email, "contrasena", clave));
    assertThat(registro.statusCode()).isEqualTo(201);
    var login = peticion("POST", "/api/usuarios/login", null, Map.of("email", email, "contrasena", clave));
    assertThat(login.statusCode()).isEqualTo(200);
    var token = json.readTree(login.body()).path("token");
    assertThat(token.isTextual()).isTrue();
    return new Cuenta(json.readTree(registro.body()).path("id").longValue(), token.stringValue());
  }

  private HttpResponse<byte[]> peticion(String metodo, String ruta, String token, Object cuerpo) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
        .timeout(Duration.ofSeconds(15)).header("Accept", "application/json");
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (cuerpo == null) {
      request.method(metodo, HttpRequest.BodyPublishers.noBody());
    } else {
      request.header("Content-Type", "application/json")
          .method(metodo, HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(cuerpo)));
    }
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private Map<String, Object> estado() {
    return jdbc.sql("""
        SELECT (SELECT count(*) FROM usuarios) AS usuarios,
               (SELECT count(*) FROM sobres) AS sobres,
               (SELECT count(*) FROM movimientos) AS movimientos,
               (SELECT count(*) FROM movimientos_presupuesto) AS presupuesto,
               (SELECT count(*) FROM ingresos_recurrentes) AS ingresos,
               (SELECT count(*) FROM gastos_recurrentes) AS gastos,
               (SELECT count(*) FROM ingresos_recurrentes_ejecuciones) AS obligaciones_ingreso,
               (SELECT count(*) FROM gastos_recurrentes_ejecuciones) AS obligaciones_gasto,
               (SELECT count(*) FROM ingresos_recurrentes_ejecuciones_intentos) AS intentos_ingreso,
               (SELECT count(*) FROM gastos_recurrentes_ejecuciones_intentos) AS intentos_gasto,
               (SELECT count(*) FROM notificaciones) AS notificaciones
        """).query().singleRow();
  }

  private enum RechazoHttp { SIN_TOKEN, MALFORMADO, FIRMA_INVALIDA, ALGORITMO_NO_ADMITIDO, EXPIRADO, NO_VIGENTE }
  private enum ClaimInvalido {
    SIN_EXP, SIN_ISS, ISS_INCORRECTO, SIN_ID, ID_NULO, CADENA_NUMERICA, BOOLEANO, CERO, NEGATIVO, FRACCIONARIO,
    FUERA_DE_RANGO
  }
  private record Cuenta(long id, String token) {}
}
