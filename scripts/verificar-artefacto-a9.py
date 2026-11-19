#!/usr/bin/env python3
"""Comprueba el JAR de producción de A9 sin mostrar el contenido de sus recursos."""

import argparse
from fnmatch import fnmatchcase
import re
import stat
import unicodedata
from zipfile import BadZipFile, ZIP_STORED, ZipFile
import zlib


PRIVATE_NAMES = (
    ".env", ".env.*", "application-*.properties", "application-*.yml", "application-*.yaml",
    "*.dump", "*.backup", "*.bak", "credentials.properties", "credentials.yml",
    "credentials.yaml", "credentials.json", "secrets.properties", "secrets.yml",
    "secrets.yaml", "secrets.json", "private-*.pem", "*-private.pem", "*.key", "*.jks",
    "*.p12", "*.pfx",
)
PREFIX = "BOOT-INF/classes/"
LAUNCHER = "org.springframework.boot.loader.launch.JarLauncher"
START_CLASS = "com.example.demo.ExpenseManagerApplication"
REQUIRED_PROPERTIES = {
    "spring.datasource.url": "${DB_URL:jdbc:postgresql://localhost:5332/gestor_sobres}",
    "spring.datasource.username": "${DB_USERNAME}",
    "spring.datasource.password": "${DB_PASSWORD}",
    "app.jwt.secret": "${JWT_SECRET}",
}
EXTERNAL_VARIABLES = {"DB_URL", "DB_USERNAME", "DB_PASSWORD", "JWT_SECRET"}
PROPERTY_WHITESPACE = " \t\f"
ESCAPED_CONTROLS = {"t": "\t", "n": "\n", "r": "\r", "f": "\f"}


class VerificationError(Exception):
    """Fallo con mensaje fijo y apto para mostrar en consola."""


def index_entries(jar):
    entries = {}
    seen = set()
    files = set()
    directories = set()
    for entry in jar.infolist():
        normalized = unicodedata.normalize("NFKC", entry.filename.removesuffix("/"))
        parts = normalized.split("/")
        if (
            entry.orig_filename != entry.filename
            or normalized.count("/") != entry.filename.removesuffix("/").count("/")
            or "\\" in normalized or ":" in normalized
            or any(not part or part != part.strip() or part.endswith(".") for part in parts)
            or any(unicodedata.category(char) in {"Cc", "Cf", "Cs"} for char in normalized)
            or stat.S_ISLNK(entry.external_attr >> 16)
        ):
            raise VerificationError("El JAR contiene una ruta ambigua.")
        parts = [part.casefold() for part in parts]
        canonical = "/".join(parts)
        if canonical in seen:
            raise VerificationError("El JAR contiene una entrada duplicada o equivalente.")
        seen.add(canonical)
        directories.update("/".join(parts[:i]) for i in range(1, len(parts)))
        if any(
            fnmatchcase(part, pattern) for part in parts for pattern in PRIVATE_NAMES
        ):
            raise VerificationError("El JAR contiene al menos una entrada con nombre privado.")
        if entry.is_dir():
            directories.add(canonical)
        else:
            entries[entry.filename] = entry
            files.add(canonical)
    if files & directories:
        raise VerificationError("El JAR contiene una ruta ambigua que es archivo y directorio.")
    return entries


def read_manifest(jar):
    attributes = {}
    key = None
    text = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
    for line in re.split(r"\r\n|\r|\n", text):
        if not line:
            break  # Las secciones siguientes describen entradas, no el lanzador.
        if line.startswith(" ") and key is not None:
            attributes[key] += line[1:]
            continue
        name, separator, value = line.partition(": ")
        key = name.lower()
        if not separator or not re.fullmatch(r"[a-z0-9_-]+", key) or key in attributes:
            raise VerificationError("El manifiesto de Spring Boot es ambiguo.")
        attributes[key] = value
    return attributes


def verify_boot_layout(jar, entries):
    if "META-INF/MANIFEST.MF" not in entries:
        raise VerificationError("Falta el manifiesto ejecutable de Spring Boot.")
    attributes = read_manifest(jar)
    required = {
        "manifest-version": "1.0",
        "main-class": LAUNCHER,
        "start-class": START_CLASS,
        "spring-boot-classes": PREFIX,
        "spring-boot-lib": "BOOT-INF/lib/",
    }
    if any(attributes.get(key) != value for key, value in required.items()):
        raise VerificationError("El manifiesto no corresponde al JAR ejecutable de Spring Boot del proyecto.")
    version = attributes.get("spring-boot-version", "")
    if (
        not re.fullmatch(r"[0-9][A-Za-z0-9.-]*", version)
        or f"BOOT-INF/lib/spring-boot-{version}.jar" not in entries
        or any(entry.compress_type != ZIP_STORED for name, entry in entries.items()
               if name.startswith("BOOT-INF/lib/") and name.endswith(".jar"))
    ):
        raise VerificationError("La biblioteca requerida de Spring Boot falta o su disposición es incompatible.")
    for name in (LAUNCHER.replace(".", "/") + ".class", PREFIX + START_CLASS.replace(".", "/") + ".class"):
        if name not in entries or jar.read(name)[:4] != b"\xca\xfe\xba\xbe":
            raise VerificationError("Falta una clase obligatoria de Spring Boot o su cabecera es ilegible.")


def logical_property_lines(text):
    if re.search(r"[\x00-\x08\x0b\x0e-\x1f\x7f-\x9f\ufeff]", text):
        raise VerificationError("El archivo de propiedades no se puede interpretar de forma segura.")
    lines = re.split(r"\r\n|\r|\n", text)
    if lines[-1] == "":
        lines.pop()
    pending = ""
    for natural in lines:
        natural = natural.lstrip(PROPERTY_WHITESPACE)
        if not pending and (not natural or natural.startswith(("#", "!"))):
            continue
        line = pending + natural
        if (len(line) - len(line.rstrip("\\"))) % 2:
            pending = line[:-1]
            if not pending:
                raise VerificationError("La continuación de propiedades no se puede interpretar de forma segura.")
        else:
            pending = ""
            yield line
    if pending:
        raise VerificationError("La continuación de propiedades no se puede interpretar de forma segura.")


def unescape_property(token):
    def decode(match):
        escape = match[1]
        if not escape or escape == "u":
            raise VerificationError("El escape de propiedades no se puede interpretar de forma segura.")
        if escape.startswith("u"):
            return chr(int(escape[1:], 16))
        return ESCAPED_CONTROLS.get(escape, escape)

    return re.sub(r"\\(u[0-9A-Fa-f]{4}|.|\Z)", decode, token)


def read_properties(text):
    for line in logical_property_lines(text):
        escaped = False
        end = len(line)
        for i, char in enumerate(line):
            if not escaped and char in "=:" + PROPERTY_WHITESPACE:
                end = i
                break
            escaped = char == "\\" and not escaped
        value = line[end:].lstrip(PROPERTY_WHITESPACE)
        if value.startswith(("=", ":")):
            value = value[1:].lstrip(PROPERTY_WHITESPACE)
        yield unescape_property(line[:end]), unescape_property(value)


def verify_properties(text):
    properties = {}
    for key, value in read_properties(text):
        if any(unicodedata.category(char) in {"Cc", "Cf", "Cs"} for char in key):
            raise VerificationError("La clave de una propiedad no se puede interpretar de forma segura.")
        normalized = unicodedata.normalize("NFKC", key)
        if normalized.upper() in EXTERNAL_VARIABLES:
            raise VerificationError("Una variable externa está definida dentro del JAR.")
        canonical = normalized.lower()
        if canonical not in REQUIRED_PROPERTIES:
            continue
        if key != canonical:
            raise VerificationError("Una propiedad vigilada no se puede interpretar de forma inequívoca.")
        if key in properties:
            raise VerificationError(f"La propiedad {key} está duplicada.")
        properties[key] = value

    for key, reference in REQUIRED_PROPERTIES.items():
        if properties.get(key) != reference:
            if key == "spring.datasource.url":
                raise VerificationError("DB_URL debe conservar su referencia externa y el respaldo local aprobado.")
            raise VerificationError(f"La propiedad {key} debe contener solo su referencia externa.")


def verify_migrations(jar, resources):
    required = {str(n) for n in range(1, 16)}
    migrations = {}
    for name in resources:
        match = re.fullmatch(r"db/migration/V([0-9]+)__[^/]+\.sql", name)
        if not match or (version := match[1].lstrip("0")) not in required:
            continue
        if version in migrations:
            raise VerificationError(f"La migración V{version} está duplicada.")
        if version != match[1]:
            raise VerificationError(f"El nombre de la migración V{version} es ambiguo.")
        migrations[version] = name
    if missing := sorted(required - migrations.keys(), key=int):
        raise VerificationError("Faltan migraciones obligatorias: " + ", ".join("V" + v for v in missing))
    for name in migrations.values():
        try:
            contents = jar.read(PREFIX + name).decode("utf-8")
        except UnicodeError:
            raise VerificationError("Una migración obligatoria no se puede leer como UTF-8.") from None
        if not contents.strip():
            raise VerificationError("Una migración obligatoria está vacía.")


def verify_jar(path):
    with ZipFile(path) as jar:
        entries = index_entries(jar)
        if jar.testzip() is not None:
            raise VerificationError("No se pudo comprobar la integridad ZIP del JAR.")
        verify_boot_layout(jar, entries)
        resources = {name.removeprefix(PREFIX) for name in entries if name.startswith(PREFIX)}
        if any(
            name.startswith("test-config/") or name.endswith("Tests.class")
            or name.startswith("com/example/demo/support/")
            or name.endswith("/org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.imports")
            for name in resources
        ):
            raise VerificationError("El JAR contiene recursos de pruebas.")
        if "application.properties" not in resources:
            raise VerificationError("Falta application.properties.")
        verify_properties(jar.read(PREFIX + "application.properties").decode("utf-8"))
        verify_migrations(jar, resources)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", help="Ruta del JAR ejecutable de producción")
    args = parser.parse_args()
    try:
        verify_jar(args.jar)
    except VerificationError as error:
        raise SystemExit(str(error)) from None
    except (OSError, BadZipFile, UnicodeError, EOFError, RuntimeError, zlib.error):
        raise SystemExit("No se pudo leer el JAR de producción o comprobar su integridad ZIP.") from None
    print("JAR correcto: configuración externa, V1–V15 y ausencia de archivos privados y de pruebas.")


if __name__ == "__main__":
    main()
