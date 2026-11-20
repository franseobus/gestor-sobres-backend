"""Regresiones sintéticas del verificador A9. Se ejecutan con unittest."""

from io import BytesIO
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
import warnings
from zipfile import ZIP_STORED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts/verificar-artefacto-a9.py"
PREFIX = "BOOT-INF/classes/"
PROPERTIES = PREFIX + "application.properties"
LOADER = "org/springframework/boot/loader/launch/JarLauncher.class"
MAIN = PREFIX + "com/example/demo/ExpenseManagerApplication.class"
LIB = "BOOT-INF/lib/spring-boot-4.1.1.jar"
MANIFEST = "META-INF/MANIFEST.MF"
SYNTHETIC = "MARCADOR_PRIVADO_SINTETICO_A9"
GOOD_PROPERTIES = """\
spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5332/gestor_sobres}
spring.datasource.username=${DB_USERNAME}
spring.datasource.password=${DB_PASSWORD}
app.jwt.secret=${JWT_SECRET}
"""
GOOD_MANIFEST = """\
Manifest-Version: 1.0
Main-Class: org.springframework.boot.loader.launch.JarLauncher
Start-Class: com.example.demo.ExpenseManagerApplication
Spring-Boot-Version: 4.1.1
Spring-Boot-Classes: BOOT-INF/classes/
Spring-Boot-Lib: BOOT-INF/lib/

"""


def migration(number):
    return f"{PREFIX}db/migration/V{number}__synthetic.sql"


class VerifierTests(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory(prefix="a9-verifier-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def make_jar(self, properties=GOOD_PROPERTIES, extras=(), without=(), replacements=None):
        target = self.root / "synthetic.jar"
        nested = BytesIO()
        with ZipFile(nested, "w") as lib:
            lib.writestr("synthetic.txt", "synthetic")

        entries = {
            PROPERTIES: properties,
            MANIFEST: GOOD_MANIFEST,
            LOADER: b"\xca\xfe\xba\xbe synthetic loader",
            MAIN: b"\xca\xfe\xba\xbe synthetic main",
            LIB: nested.getvalue(),
            **{migration(n): f"SELECT 777; -- A9 synthetic V{n}.\n" for n in range(1, 18)},
        }
        entries.update(replacements or {})
        with warnings.catch_warnings(), ZipFile(target, "w", compression=ZIP_STORED) as jar:
            warnings.filterwarnings("ignore", message=r"Duplicate name:")
            for name, value in entries.items():
                if name not in without:
                    jar.writestr(name, value)
            for name, value in extras:
                entry = ZipInfo(name)
                entry.filename = name  # Conserva la ruta sintética exacta en Windows.
                jar.writestr(entry, value)
        return target

    def verify(self, target, accepted, expected=None):
        run = subprocess.run(
            [sys.executable, "-X", "utf8", str(SCRIPT), str(target)],
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=5,
        )
        output = run.stdout + run.stderr
        self.assertFalse(SYNTHETIC in output, "El verificador mostró un valor privado sintético")
        self.assertEqual(run.returncode, 0 if accepted else 1, "Código de salida inesperado")
        self.assertNotIn("Traceback", output)
        if accepted:
            self.assertIn("JAR correcto", run.stdout)
            self.assertEqual(run.stderr, "")
        elif expected:
            self.assertIn(expected, run.stderr)
            self.assertNotIn("JAR correcto", run.stdout)

    def test_jar_valido_con_configuracion_y_migraciones(self):
        self.verify(self.make_jar(), True)

    def test_propiedades_validas_con_otros_separadores_y_espacios(self):
        properties = "  ! Comentario\r\n" + GOOD_PROPERTIES.replace("=", " : ", 1)
        properties = properties.replace(
            "spring.datasource.username=", "\tspring.datasource.username \t"
        ).replace("app.jwt.secret=", " app.jwt.secret\t = \f")
        self.verify(self.make_jar(properties), True)

    def test_propiedades_validas_con_continuaciones_y_escapes(self):
        properties = GOOD_PROPERTIES.replace(
            "spring.datasource.password=", "spring.datasource.pass\\\r\n  word = "
        ).replace("${JWT_SECRET}", "\\u0024{JWT_\\\n    SECRET}")
        self.verify(self.make_jar(properties), True)

    def test_no_se_abren_los_recursos_dentro_de_dependencias(self):
        nested = BytesIO()
        with ZipFile(nested, "w") as lib:
            lib.writestr(".env", SYNTHETIC)
        self.verify(self.make_jar(replacements={LIB: nested.getvalue()}), True)

    def test_literal_seguido_de_definicion_duplicada(self):
        for key in ("spring.datasource.password", "app.jwt.secret"):
            with self.subTest(key=key):
                self.verify(self.make_jar(f"{key}={SYNTHETIC}\n" + GOOD_PROPERTIES),
                            False, "duplicada")

    def test_duplicado_con_dos_referencias_identicas(self):
        self.verify(self.make_jar(GOOD_PROPERTIES + "app.jwt.secret=${JWT_SECRET}\n"),
                    False, "duplicada")

    def test_literales_ocultos_con_separadores_alternativos(self):
        for separator in (":", "\t", " \f : "):
            with self.subTest(separator=repr(separator)):
                properties = f" \tspring.datasource.password{separator}{SYNTHETIC}\r\n" + GOOD_PROPERTIES
                self.verify(self.make_jar(properties), False, "duplicada")

    def test_literal_sin_referencia_externa(self):
        properties = GOOD_PROPERTIES.replace("app.jwt.secret=${JWT_SECRET}", f"app.jwt.secret: {SYNTHETIC}")
        self.verify(self.make_jar(properties), False, "referencia externa")

    def test_clave_escapada_o_continuada_que_oculta_un_duplicado(self):
        for key in (
            r"\u0073pring.datasource.password",
            r"spring.datasource.pass\word",
            "spring.datasource.pass\\\r\n\tword",
        ):
            with self.subTest(key=repr(key)):
                self.verify(self.make_jar(f"{key}={SYNTHETIC}\n" + GOOD_PROPERTIES), False, "duplicada")

    def test_escape_unicode_ambiguo(self):
        for key in (r"\u007Xpring.datasource.password", r"spring.datasource.pass\u0000word"):
            with self.subTest(key=key):
                properties = f"{key}={SYNTHETIC}\n" + GOOD_PROPERTIES
                self.verify(self.make_jar(properties), False, "no se puede interpretar")

    def test_respaldo_db_url_distinto_del_aprobado(self):
        self.verify(self.make_jar(GOOD_PROPERTIES.replace(":5332/", ":5532/")), False, "DB_URL")

    def test_no_se_puede_definir_una_variable_externa_en_el_jar(self):
        self.verify(self.make_jar(f"DB_PASSWORD={SYNTHETIC}\n" + GOOD_PROPERTIES), False, "externa")

    def test_env_privado_en_la_raiz(self):
        self.verify(self.make_jar(extras=((".env", SYNTHETIC),)), False, "nombre privado")

    def test_secrets_privado_en_meta_inf(self):
        self.verify(self.make_jar(extras=(("META-INF/secrets.json", SYNTHETIC),)), False, "nombre privado")

    def test_privados_en_otras_ubicaciones_del_jar_exterior(self):
        for name in ("ASSETS/PRIVATE-SERVICE.PEM", "BOOT-INF/lib/samples/.env.production"):
            with self.subTest(name=name):
                self.verify(self.make_jar(extras=((name, SYNTHETIC),)), False, "nombre privado")

    def test_perfil_privado_antiguo_copiado_desde_target(self):
        self.verify(self.make_jar(extras=((PREFIX + "config/application-local.yml", SYNTHETIC),)),
                    False, "nombre privado")

    def test_entrada_obligatoria_duplicada_en_el_zip(self):
        self.verify(self.make_jar(extras=((PROPERTIES, GOOD_PROPERTIES),)), False, "duplicada")

    def test_rutas_ambiguas_en_las_entradas(self):
        for name in (r"META-INF\secrets.json", "META-INF/../other.txt", "META-INF/secrets.json."):
            with self.subTest(name=name):
                self.verify(self.make_jar(extras=((name, SYNTHETIC),)), False, "ambigua")

    def test_aliases_por_mayusculas_en_dos_entradas(self):
        self.verify(self.make_jar(extras=(("public/a.txt", "a"), ("PUBLIC/A.TXT", "b"))),
                    False, "duplicada")

    def test_zip_sin_estructura_de_spring_boot(self):
        self.verify(self.make_jar(without=(MANIFEST, LOADER, MAIN, LIB)), False, "Spring Boot")

    def test_manifiesto_con_otro_lanzador(self):
        manifest = GOOD_MANIFEST.replace("org.springframework.boot.loader.launch.JarLauncher", "example.Other")
        self.verify(self.make_jar(replacements={MANIFEST: manifest}), False, "Spring Boot")

    def test_ausencia_de_clase_o_dependencia_obligatoria(self):
        for name in (LOADER, MAIN, LIB):
            with self.subTest(name=name):
                self.verify(self.make_jar(without=(name,)), False, "Spring Boot")

    def test_migracion_obligatoria_ausente(self):
        self.verify(self.make_jar(without=(migration(7),)), False, "Faltan migraciones")

    def test_version_de_migracion_obligatoria_duplicada(self):
        self.verify(self.make_jar(extras=((PREFIX + "db/migration/V7__other.sql", "SELECT 7;"),)),
                    False, "duplicada")

    def test_migracion_con_crc_danado(self):
        target = self.make_jar()
        contents = target.read_bytes()
        payload = b"SELECT 777; -- A9 synthetic V7.\n"
        self.assertEqual(contents.count(payload), 1)
        target.write_bytes(contents.replace(payload, payload.replace(b"777", b"888"), 1))
        self.verify(target, False, "integridad ZIP")

    def test_migracion_obligatoria_ilegible(self):
        self.verify(self.make_jar(replacements={migration(7): b"\xff\xfe\xfd"}), False, "migración")

    def test_v16_ausente(self):
        self.verify(self.make_jar(without=(migration(16),)), False, "V16")

    def test_v16_duplicada(self):
        self.verify(self.make_jar(extras=((PREFIX + "db/migration/V16__other.sql", "SELECT 16;"),)),
                    False, "duplicada")

    def test_v16_ilegible(self):
        self.verify(self.make_jar(replacements={migration(16): b"\xff\xfe\xfd"}), False, "migración")

    def test_v17_ausente(self):
        self.verify(self.make_jar(without=(migration(17),)), False, "V17")

    def test_v17_duplicada(self):
        self.verify(self.make_jar(extras=((PREFIX + "db/migration/V17__other.sql", "SELECT 17;"),)),
                    False, "duplicada")

    def test_v17_ilegible(self):
        self.verify(self.make_jar(replacements={migration(17): b"\xff\xfe\xfd"}), False, "migración")

    def test_archivo_inexistente_o_formato_incompatible(self):
        self.verify(self.root / "missing.jar", False, "No se pudo leer")
        invalid = self.root / "invalid.jar"
        invalid.write_text(SYNTHETIC, encoding="utf-8")
        self.verify(invalid, False, "No se pudo leer")


class GitIgnoreTests(unittest.TestCase):
    def ignored(self, path):
        check = subprocess.run(
            ["git", "check-ignore", "--no-index", "--quiet", "--", path],
            cwd=ROOT, capture_output=True, timeout=5,
        )
        self.assertIn(check.returncode, (0, 1))
        return check.returncode == 0

    def test_perfiles_privados_accidentales_en_test(self):
        for path in (
            "src/test/resources/config/application-prod.properties",
            "src/test/resources/application-local.yml",
        ):
            with self.subTest(path=path):
                self.assertTrue(self.ignored(path))

    def test_perfiles_privados_principales_siguen_ignorados(self):
        self.assertTrue(self.ignored("src/main/resources/config/application-prod.properties"))
        self.assertTrue(self.ignored("src/main/resources/application-local.yml"))

    def test_perfil_sintetico_y_recursos_publicos_son_admisibles(self):
        for path in (
            "src/test/resources/test-config/application-test.properties",
            ".env.example",
            "src/main/resources/application.properties",
            "src/main/resources/db/migration/V15__recuperacion_historica_de_obligaciones.sql",
            "src/main/resources/db/migration/V16__unificar_marcas_temporales_y_alta_de_negocio.sql",
            "src/main/resources/db/migration/V17__indices_consultas_financieras.sql",
            "docs/application-prod.properties.example",
        ):
            with self.subTest(path=path):
                self.assertFalse(self.ignored(path))


if __name__ == "__main__":
    unittest.main()
