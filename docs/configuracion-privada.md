# Configuración privada de PostgreSQL y Spring Boot

## Instalación nueva

1. Copia `.env.example` a `.env` y protege el archivo con permisos `0600` en Linux. Rellena `DB_USERNAME` y `DB_PASSWORD` con un usuario y una contraseña propios. Compose usa el archivo para inicializar PostgreSQL. Deja `JWT_SECRET` fuera del archivo de Compose.
2. Desde la raíz del proyecto, verifica la interpolación y arranca PostgreSQL.

   ```sh
   docker compose --env-file .env config --quiet
   docker compose --env-file .env up -d db
   ```

   Las variables `DB_USERNAME` y `DB_PASSWORD` ya exportadas en la sesión tienen prioridad sobre `--env-file`. Usa una sesión con los valores previstos o retira las variables exportadas para que se lean las del archivo.

3. Proporciona `DB_USERNAME`, `DB_PASSWORD` y `JWT_SECRET` al proceso de Spring Boot desde el entorno del sistema o un archivo externo. El backend no carga `.env` automáticamente. Si PostgreSQL se ejecuta con el puerto publicado por el Compose del proyecto, puedes conservar la URL local predeterminada. En otros entornos establece `DB_URL` explícitamente.

## Secreto JWT y perfil local externo

HS256 usa una clave aleatoria de al menos 32 bytes. La aplicación espera esos bytes codificados en Base64. Este ejemplo crea un archivo externo nuevo sin imprimir la clave ni sobrescribir un archivo existente. La variable `config_dir` debe contener una ruta absoluta fuera del repositorio.

```sh
(umask 077; mkdir -p "$config_dir"; set -C
  { printf 'app.jwt.secret='; openssl rand -base64 32; } > "$config_dir/application-local.properties")
```

En ese archivo, establece `spring.datasource.username` y `spring.datasource.password` con las credenciales de PostgreSQL. Si cambias el destino, especifica también `spring.datasource.url`. Como alternativa, suministra `JWT_SECRET` y las variables `DB_*` desde el entorno del proceso. Conserva una misma clave en los reinicios si quieres mantener la validez de los tokens emitidos.

Para usar el archivo desde STS u otro IDE, configura `SPRING_PROFILES_ACTIVE=local` y `SPRING_CONFIG_ADDITIONAL_LOCATION=file:<ruta-absoluta>/` en el lanzador. La ubicación apunta a un directorio y termina en `/`. Usa una ruta externa equivalente en cada sistema y evita guardar los secretos en un lanzador versionado.

Con el entorno del backend configurado, puedes arrancar mediante Maven o ejecutar el JAR.

```sh
./mvnw spring-boot:run
./mvnw -DskipTests clean package
java -jar target/expense-manager-0.0.1-SNAPSHOT.jar
```

En Windows, usa `mvnw.cmd` para los comandos del wrapper desde el host. Si trabajas en WSL, usa `./mvnw` dentro de la distribución.

## Instalación con volumen existente

Conserva el volumen PostgreSQL y usa el usuario y la contraseña vigentes en la base. Cambiar `DB_PASSWORD` en `.env` cambia el valor suministrado a Compose. En un volumen inicializado, la contraseña del rol solo cambia mediante una operación autorizada en PostgreSQL. Para una futura rotación, usa una sesión administrativa y un mecanismo interactivo como `\password` de `psql`, y coordina después la actualización de ambos entornos. No borres el volumen para aplicar un cambio de contraseña.

## Protección y comprobación del artefacto

Mantén fuera del repositorio y de `src/main/resources` los archivos `.env`, `application-<perfil>.properties` o YAML, y los respaldos. Las convenciones de nombres privados incluyen `credentials.*` y `secrets.*` en formatos Properties, YAML o JSON, almacenes `.jks`, `.p12` y `.pfx`, claves `.key` y PEM privados con prefijo `private-` o sufijo `-private`. Usa `.env.example` y la extensión final `.example` para plantillas públicas. Protege las configuraciones privadas y volcados con permisos del propietario. Si verificas un entorno real, usa `config --quiet` y consultas de metadatos limitadas al puerto publicado. Volcar el entorno de Compose o del contenedor puede exponer credenciales.

Antes de distribuir un JAR, compila desde un `target` limpio. Una compilación incremental puede conservar en `target/classes` archivos copiados por una compilación anterior. El verificador requiere Python 3.9 o posterior y muestra solo el resultado de las comprobaciones.

```sh
./mvnw -DskipTests clean package
python3 scripts/verificar-artefacto-a9.py target/expense-manager-0.0.1-SNAPSHOT.jar
```

En Windows, compila con `mvnw.cmd -DskipTests clean package` y ejecuta el verificador con `python` o con el lanzador `py`:

```powershell
py -3 scripts/verificar-artefacto-a9.py target/expense-manager-0.0.1-SNAPSHOT.jar
```

El verificador comprueba los nombres de las entradas del JAR exterior, rechaza rutas ambiguas y entradas duplicadas, y comprueba la integridad ZIP, la estructura ejecutable de Spring Boot y la legibilidad de V1–V15. En `application.properties` exige una única definición válida por propiedad vigilada, con las referencias externas y el respaldo local previstos.

La comprobación se limita a las convenciones de nombres y a las propiedades indicadas. No busca secretos arbitrarios en archivos con nombres públicos ni analiza el contenido de las dependencias empaquetadas. Los controles ZIP y de estructura tampoco acreditan el origen del artefacto ni la corrección del SQL.

Puedes ejecutar las regresiones dirigidas con `python3 -B -m unittest discover -s scripts -p test_verificar_artefacto_a9.py`. Usa `python` o `py -3` en Windows.

## Antes de migrar a Windows 11

- Comprueba con Java 25 el wrapper y el arranque desde el IDE, usando un directorio externo protegido por permisos del usuario.
- Repite el arranque del JAR contra PostgreSQL temporal. Prueba desde el mismo lado de Windows o WSL donde se ejecutará Java. Verifica que `127.0.0.1` funciona y que la interfaz de red no loopback queda inaccesible.
- Decide la rotación de las credenciales actuales antes del traslado y comprueba la restauración con un volumen de pruebas independiente.
